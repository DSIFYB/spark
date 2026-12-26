package dev.lumen.chat

import org.json.JSONObject
import org.json.JSONArray
import java.nio.file.Files

private fun action(attempt:Int,tool:String,result:CodingToolProtocol.Result)=WorkCodingReceipt(attempt,tool,result.summary,"a".repeat(64),result.modelData,result.ok)
private fun terminal(attempt:Int,workspace:CodingWorkspace,command:String):WorkCodingReceipt {
    val out=CodingTerminal.run(workspace,command)
    return WorkCodingReceipt(attempt,"terminal","Код завершения: ${out.exitCode}","b".repeat(64),
        JSONObject().put("stdout",out.stdout).put("stderr",out.stderr).put("exitCode",out.exitCode).put("truncated",out.truncated).toString(),out.exitCode==0)
}
fun main(){
    val temp=Files.createTempDirectory("spark142-work-result-").toFile()
    try{
        val workspace=CodingWorkspace(temp,newLocalId())
        val other=CodingWorkspace(temp,newLocalId())
        // Actual phone case: agent wrote JS to output 100. UI uses only receipt
        // projection, not the model's final prose, and opens verified local bytes.
        val write=action(2,"file_write",CodingToolProtocol.execute(workspace,CodingToolProtocol.Call.Write("app.js","console.log(100);")))
        val run=terminal(3,workspace,"js app.js")
        val files=WorkResultProjection.files(listOf(write,run))
        check(files.size==1&&files.single().path=="app.js"&&files.single().sizeBytes==workspace.readBytes("app.js").size)
        check(WorkResultProjection.verify(files){workspace.readBytes(it)}.single().state==WorkResultProjection.FileState.MATCH)
        check(WorkResultProjection.terminals(listOf(write,run)).single().result.let{it.stdout.trim()=="100"&&it.exitCode==0&&it.stderr.isEmpty()})
        // Same name in another scope never substitutes for the exact expected bytes.
        check(WorkResultProjection.verify(files){other.readBytes(it)}.single().state==WorkResultProjection.FileState.UNAVAILABLE)
        workspace.write("app.js","console.log(101);",files.single().sha256)
        check(WorkResultProjection.verify(files){workspace.readBytes(it)}.single().state==WorkResultProjection.FileState.CHANGED)
        val next=action(4,"file_patch",CodingToolProtocol.execute(workspace,CodingToolProtocol.Call.Patch("app.js","101","102",workspace.list().single().sha256)))
        val updated=WorkResultProjection.files(listOf(write,run,next)).single()
        check(updated.sha256!=files.single().sha256&&WorkResultProjection.verify(listOf(updated)){workspace.readBytes(it)}.single().state==WorkResultProjection.FileState.MATCH)
        println("PASS 1 — actual JS write app.js, terminal stdout 100/exit 0, scoped digest match; changed/missing output blocked; last real edit selected")

        val list=action(1,"files_list",CodingToolProtocol.execute(workspace,CodingToolProtocol.Call.ListFiles()))
        check(WorkResultProjection.files(listOf(list)).isEmpty()) // no inferred writes from list, read or assistant prose
        val pending=write.copy(result=null,success=null)
        val withheld=write.copy(result="{\"result\":\"withheld\"}")
        check(WorkResultProjection.files(listOf(pending,withheld,write.copy(success=false))).isEmpty())
        check(WorkResultProjection.terminals(listOf(run.copy(result="{\"stdout\":\"100\"}"),run.copy(success=false))).isEmpty())
        val failing=terminal(4,workspace,"js missing.js")
        check(WorkResultProjection.terminals(listOf(failing)).single().result.exitCode!=0)
        val sourceJson=JSONObject().put("ok",true).put("tool","web_search").put("data",JSONObject().put("sources",JSONArray()
            .put(JSONObject().put("title","MDN").put("url","https://developer.mozilla.org/en-US/docs/Web/JavaScript"))
            .put(JSONObject().put("title","unsafe").put("url","http://example.org"))
            .put(JSONObject().put("title","private").put("url","https://localhost/a"))
            .put(JSONObject().put("title","secret").put("url","https://developer.mozilla.org/?api_key=SECRET"))))
        val source=WorkCodingReceipt(5,"web_search","Actual search","c".repeat(64),sourceJson.toString(),true)
        check(WorkResultProjection.sources(listOf(source)).single().title=="MDN")
        check(WorkResultProjection.sources(listOf(source.copy(success=false))).isEmpty())
        println("PASS 2 — no fake file cards from lists/failed/pending/withheld receipts; terminal nonzero is preserved, malformed/false receipts rejected; validated search sources only")
    }finally{temp.deleteRecursively()}
}
