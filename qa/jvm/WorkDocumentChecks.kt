package dev.lumen.chat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.json.JSONArray

fun main(){
    val damaged="Интеграл: \u000crac{1}{2}, матрица: \begin{pmatrix}1&2\\\\3&4\\end{pmatrix}"
    val expected="Интеграл: \\frac{1}{2}, матрица: \\begin{pmatrix}1&2\\\\3&4\\end{pmatrix}"
    check(WorkDocumentText.normalize(ArtifactFormat.DOCX,damaged)==expected)
    check(WorkDocumentText.normalize(ArtifactFormat.DOCX,expected)==expected)
    check(runCatching{WorkDocumentText.normalize(ArtifactFormat.TXT,damaged)}.isFailure)
    for(bad in listOf("a\u0000b","a\u000cracing","a\bquery","a\uD800","a\uFFFF")){
        check(runCatching{WorkDocumentText.normalize(ArtifactFormat.DOCX,bad)}.isFailure)
    }
    val tooLarge="x".repeat(WorkDocumentText.MAX_DOCUMENT_CHARS+1)
    check(runCatching{WorkDocumentText.normalize(ArtifactFormat.DOCX,tooLarge)}.exceptionOrNull()?.message?.contains("200000")==true)
    check(runCatching{WorkDocumentText.normalize(ArtifactFormat.MD,"x".repeat(100_001))}.isFailure)
    println("PASS document-only math escapes, strict unknown controls & Unicode, differentiated 200k/100k source limits")

    val paged=WorkDocumentText.normalize(ArtifactFormat.DOCX,"Первая страница\n\u000c\nВторая страница")
    check(paged=="Первая страница\n[PAGE_BREAK]\nВторая страница"&&WorkDocumentText.sections(paged).size==2)
    for(bad in listOf("[PAGE_BREAK]\nТекст","Текст\n[PAGE_BREAK]","A\n[PAGE_BREAK]\n\n[PAGE_BREAK]\nB")){
        check(runCatching{WorkDocumentText.normalize(ArtifactFormat.DOCX,bad)}.isFailure)
    }
    val doc=ByteArrayOutputStream()
    ArtifactEncoding.write(ArtifactFormat.DOCX,paged,doc,workDocument=true)
    val xml=ZipInputStream(ByteArrayInputStream(doc.toByteArray())).use{zip->
        var text:String?=null
        while(true){val entry=zip.nextEntry?:break;if(entry.name=="word/document.xml")text=String(zip.readBytes(),Charsets.UTF_8)}
        checkNotNull(text)
    }
    check(xml.contains("<w:br w:type=\"page\"/>")&&xml.contains("Первая страница")&&xml.contains("Вторая страница")&&!xml.contains("[PAGE_BREAK]"))
    val ordinary=ByteArrayOutputStream()
    check(runCatching{ArtifactEncoding.write(ArtifactFormat.DOCX,"x".repeat(100_001),ordinary)}.isFailure)
    println("PASS explicit nonempty page sections, actual OOXML page break, ordinary editor/Chat limits unchanged")

    fun transport(reason:String,json:Boolean):ApiResponseInfo{
        val metadata=JSONObject().put("choices",JSONArray().put(JSONObject()
            .put(if(json)"message" else "delta",JSONObject().put("content","partial"))
            .put("finish_reason",reason)))
        val body=if(json)metadata.toString() else "data: $metadata\n\ndata: [DONE]\n\n"
        val http=OpenAiTransport{url->
            object:HttpURLConnection(url){
                override fun connect(){}
                override fun usingProxy()=false
                override fun disconnect(){}
                override fun getResponseCode()=200
                override fun getContentType()=if(json)"application/json" else "text/event-stream"
                override fun getOutputStream()=ByteArrayOutputStream()
                override fun getInputStream()=ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
                override fun setRequestProperty(key:String,value:String){}
            }
        }
        var info=ApiResponseInfo();val answer=StringBuilder()
        http.streamWithInfo(ApiConfig("https://work-docs.example.invalid/v1","synthetic"),"fixture",
            listOf(RequestMessage("user","document")),null,null,ApiCall(),{info=it},{answer.append(it)})
        check(answer.toString()=="partial")
        return info
    }
    check(transport("length",false).outputTruncated&&transport("length",true).outputTruncated)
    check(transport("max_tokens",false).outputTruncated&&!transport("stop",false).outputTruncated)
    println("PASS real JSON/SSE transport publishes genuine token-limit metadata, ordinary completion remains unchanged")
}
