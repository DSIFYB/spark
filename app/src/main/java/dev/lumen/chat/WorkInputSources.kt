package dev.lumen.chat

import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Original bytes are private Work resources, never a provider argument or
 * general filesystem path. The file's generated local ID is the only name. */
data class WorkOriginalRef(val sizeBytes:Long,val sha256:String) {
    init {
        require(sizeBytes in 1L..(12L*1024L*1024L)&&sha256.matches(Regex("[0-9a-f]{64}")))
    }
}

internal fun WorkInput.documentAttachment():ChatAttachment?=original?.let{
    ChatAttachment(id,name,mime,it.sizeBytes,text=text,truncated=truncated,originalPath=id,originalSha256=it.sha256)
}

/** One strict codec for both frozen tasks and the unsent draft. Old records
 * lack original metadata and remain honestly extracted-text-only. */
internal object WorkInputCodec {
    const val MAX_NEW_PREVIEW_CHARS=24_000
    fun valid(value:WorkInput):Boolean =
        validLocalId(value.id)&&value.name.length in 1..256&&value.mime.length in 1..160&&
        value.text.length<=WorkspaceRepository.MAX_INPUT_CHARS&&
        (value.text.isNotBlank()||value.original!=null&&value.mime=="application/pdf"&&value.truncated)

    fun encode(value:WorkInput)=JSONObject().apply{
        require(valid(value))
        put("id",value.id);put("name",value.name);put("mime",value.mime)
        put("text",value.text);put("truncated",value.truncated)
        value.original?.let{put("original",JSONObject().put("sizeBytes",it.sizeBytes).put("sha256",it.sha256))}
    }
    fun decode(value:JSONObject):WorkInput {
        val original=if(value.has("original")){
            val o=value.getJSONObject("original")
            require(o.keys().asSequence().toSet()==setOf("sizeBytes","sha256"))
            val size=o.get("sizeBytes") as? Number?:error("Invalid original size")
            require(size.toDouble()==size.toLong().toDouble())
            WorkOriginalRef(size.toLong(),o.get("sha256") as? String?:error("Invalid original hash"))
        }else null
        return WorkInput(value.getString("id"),value.getString("name"),value.getString("mime"),
            value.getString("text"),value.optBoolean("truncated"),original).also{require(valid(it))}
    }
}

/**
 * One Work-only lock for task/draft references, independent of Chat storage.
 * The import parser runs outside it; in-flight imports prevent reclamation
 * until their generated IDs become protected pending resources or fail.
 */
internal object WorkSourceLifecycle {
    val lock=Any()
    private data class Pending(val draftId:String,val input:WorkInput)
    private val pending=HashMap<String,MutableMap<String,Pending>>()
    private val imports=HashMap<String,Int>()
    private val cleanup=Executors.newSingleThreadExecutor{job->
        Thread(job,"spark-work-source-cleanup").apply{isDaemon=true}
    }
    private fun scope(root:File)=root.absolutePath
    fun begin(root:File)=synchronized(lock){val key=scope(root);imports[key]=(imports[key]?:0)+1}
    fun finish(root:File,draftId:String,retained:WorkInput?)=synchronized(lock){
        require(validLocalId(draftId))
        val key=scope(root)
        if(retained!=null)pending.getOrPut(key){HashMap()}[retained.id]=Pending(draftId,retained)
        val remaining=(imports[key]?:1)-1
        if(remaining>0)imports[key]=remaining else imports.remove(key)
    }
    fun release(root:File,ids:Collection<String>)=synchronized(lock){
        val key=scope(root)
        pending[key]?.let{refs->ids.forEach(refs::remove);if(refs.isEmpty())pending.remove(key)}
    }
    fun authorized(root:File,draftId:String?,value:WorkInput):Boolean=synchronized(lock){
        draftId!=null&&pending[scope(root)]?.get(value.id)==Pending(draftId,value)
    }
    fun protected(root:File):Set<String> = synchronized(lock){pending[scope(root)]?.keys?.toSet().orEmpty()}
    fun importing(root:File):Boolean=synchronized(lock){(imports[scope(root)]?:0)>0}
    fun cleanupAsync(action:()->Unit){cleanup.execute{runCatching(action)}}
}
