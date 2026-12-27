package dev.lumen.chat

import org.json.JSONObject
import java.util.concurrent.CancellationException

/** UI evidence can only come from the durable, app-issued tool receipts. Never
 * read assistant prose as a file, command, source URL or completion receipt. */
internal object WorkResultProjection {
    data class FileReceipt(val path:String,val sizeBytes:Int,val sha256:String)
    enum class FileState { MATCH, CHANGED, UNAVAILABLE }
    data class FileResult(val receipt:FileReceipt,val state:FileState)
    data class Terminal(val receipt:WorkCodingReceipt,val result:CodingTerminal.Result)

    private fun parsed(receipt:WorkCodingReceipt):JSONObject?=receipt.result?.let{
        runCatching{JSONObject(it)}.getOrNull()
    }
    private fun successData(receipt:WorkCodingReceipt):JSONObject? {
        if(receipt.success!=true)return null
        val result=parsed(receipt)?:return null
        if(result.opt("ok")!=true || result.opt("tool")!=receipt.tool)return null
        return result.optJSONObject("data")
    }
    private fun exactInt(value:Any?):Int?=when(value){
        is Int->value
        is Long->value.takeIf{it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()}?.toInt()
        else->null
    }
    /** Last successful mutation per file in this turn. A read or list is not a deliverable. */
    fun files(receipts:List<WorkCodingReceipt>):List<FileReceipt>{
        val results=linkedMapOf<String,FileReceipt>()
        for(receipt in receipts){
            if(receipt.tool=="files_create"){
                WorkCodingJournal.batchExact(receipt)?.forEach{m->results[m.path]=FileReceipt(m.path,m.afterSizeBytes,m.afterSha256)}
                continue
            }
            if(receipt.tool !in setOf("file_write","file_patch"))continue
            val data=successData(receipt)?:continue
            val path=(data.opt("path") as? String)?.takeIf{it.length in 1..CodingWorkspace.MAX_PATH_CHARS&&
                !it.startsWith('/')&&it.none{c->c.isISOControl()||Character.getType(c)==Character.FORMAT.toInt()||c=='\\'}
                &&it.split('/').none{part->part.isBlank()||part=="."||part==".."}}?:continue
            val size=exactInt(data.opt("sizeBytes"))?.takeIf{it in 0..CodingWorkspace.MAX_FILE_BYTES}?:continue
            val digest=(data.opt("sha256") as? String)?.takeIf{it.matches(Regex("[0-9a-f]{64}"))}?:continue
            results[path]=FileReceipt(path,size,digest)
        }
        return results.values.toList()
    }
    fun verify(receipts:List<FileReceipt>,read:(String)->ByteArray):List<FileResult> = receipts.map { receipt->
        val state=try {
            val bytes=read(receipt.path)
            if(bytes.size==receipt.sizeBytes&&sha256(bytes)==receipt.sha256)FileState.MATCH else FileState.CHANGED
        }catch(e:CancellationException){throw e}catch(e:Exception){FileState.UNAVAILABLE}
        FileResult(receipt,state)
    }
    fun sha256(bytes:ByteArray):String = CodingWorkspace.sha256(bytes)

    fun terminals(receipts:List<WorkCodingReceipt>):List<Terminal> = receipts.mapNotNull { receipt->
        if(receipt.tool!="terminal"||receipt.success==null)return@mapNotNull null
        val data=parsed(receipt)?:return@mapNotNull null
        val exit=exactInt(data.opt("exitCode"))?.takeIf{(it==0)==receipt.success}?:return@mapNotNull null
        val stdout=data.opt("stdout") as? String?:return@mapNotNull null
        val stderr=data.opt("stderr") as? String?:return@mapNotNull null
        val truncated=data.opt("truncated") as? Boolean?:return@mapNotNull null
        if(stdout.length>CodingTerminal.MAX_OUTPUT_CHARS||stderr.length>CodingTerminal.MAX_OUTPUT_CHARS)return@mapNotNull null
        Terminal(receipt,CodingTerminal.Result(stdout,stderr,exit,truncated))
    }
    fun sources(receipts:List<WorkCodingReceipt>):List<WebSource> = validatedWebSources(receipts.flatMap{receipt->
        if(receipt.tool !in setOf("web_search","web_read"))return@flatMap emptyList()
        val data=successData(receipt)?:return@flatMap emptyList()
        if(receipt.tool=="web_read"){
            val url=data.opt("url") as? String?:return@flatMap emptyList()
            val title=data.opt("title") as? String?:return@flatMap emptyList()
            val text=data.opt("text") as? String?:return@flatMap emptyList()
            return@flatMap listOf(WebSource(title,url,text))
        }
        val sources=data.optJSONArray("sources")?:return@flatMap emptyList()
        (0 until minOf(sources.length(),30)).mapNotNull{i->
            val item=sources.optJSONObject(i)?:return@mapNotNull null
            val url=item.opt("url") as? String?:return@mapNotNull null
            val title=item.opt("title") as? String?:return@mapNotNull null
            WebSource(title,url,item.opt("snippet") as? String?:"")
        }
    })
}
