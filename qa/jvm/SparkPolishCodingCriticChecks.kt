package dev.lumen.chat

import java.nio.file.Files
import org.json.JSONObject
import java.util.concurrent.CancellationException

/** Adversarial but benign workspace file. Tests actual code and exact bytes,
 * no host shell/OS programming or model calls. */
fun main(){
    val base=Files.createTempDirectory("spark-polish-read").toFile()
    try{
        val ws=CodingWorkspace(base,newLocalId())
        val source=("Привет🌱\\\"/\t".repeat(4700))+"\r\n"+"second line😀"+"\n"+"last"
        val written=ws.write("docs/wide.txt",source)
        var line=1;var column=1;var receipts=0
        val result=StringBuilder()
        while(true){
            val response=CodingToolProtocol.execute(ws,CodingToolProtocol.Call.Read("docs/wide.txt",line,1,column))
            check(response.ok&&response.modelData.length<=16_000)
            val data=JSONObject(response.modelData).getJSONObject("data")
            check(data.getInt("startLine")==line&&data.getInt("startColumn")==column)
            check(data.getString("sha256")==written.sha256)
            val piece=data.getString("text");check(piece.isNotEmpty());result.append(piece);receipts++
            check(receipts<100)
            if(!data.getBoolean("truncated"))break
            val l=data.getInt("nextStartLine");val c=data.getInt("nextStartColumn")
            check(l>line||l==line&&c>column){"nonprogress cursor $line/$column→$l/$c"}
            line=l;column=c
        }
        check(receipts>4&&result.toString()==source&&ws.readText("docs/wide.txt")==source)
        // Request begins between a surrogate pair. Must reject rather than corrupt.
        val emoji=source.indexOf("🌱")
        check(!CodingToolProtocol.execute(ws,CodingToolProtocol.Call.Read("docs/wide.txt",1,1,emoji+2)).ok)
        check(runCatching{ws.readChunk("docs/wide.txt",1,1,1){throw CancellationException("cancelled")}}.exceptionOrNull() is CancellationException)
        println("PASS JSON-bounded long row, cursor proves complete UTF-16/CRLF reconstruction and unchanged digest; invalid split/cancellation rejected")
        val large=("\\\"\t😀/".repeat(1400)).take(8000).let{if(it.last().isHighSurrogate())it.dropLast(1)else it}
        val errors=("Ошибка😀\n\"\\".repeat(500))
        val raw=JSONObject().put("stdout",large).put("stderr",errors).put("exitCode",7).put("truncated",false).toString()
        check(raw.length>16_000)
        val bounded=checkNotNull(CodingToolProtocol.boundedTerminalData(raw,false))
        val parsed=JSONObject(bounded)
        check(bounded.length<=16_000&&parsed.getInt("exitCode")==7&&parsed.getBoolean("truncated"))
        check(large.startsWith(parsed.getString("stdout"))&&errors.startsWith(parsed.getString("stderr")))
        check(!parsed.getString("stdout").last().isHighSurrogate()&&!parsed.getString("stderr").last().isHighSurrogate())
        check(CodingToolProtocol.boundedTerminalData(raw,true)==null)
        check(CodingToolProtocol.boundedTerminalData(JSONObject(raw).put("exitCode","7").toString(),false)==null)
        println("PASS long terminal receipt retains genuine stdout/stderr prefixes and nonzero exit/truncated; mismatched status rejected")
    }finally{base.deleteRecursively()}
}
