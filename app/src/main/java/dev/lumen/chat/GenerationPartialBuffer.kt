package dev.lumen.chat

internal interface GenerationPartialSink {
    fun save(thread:ChatThread,text:String,createdAt:Long):Boolean
    fun clear():Boolean
}

/** The service owns one sink for its exact reservation. A mismatch cannot
 * retarget the journal to whatever chat/user/provider happens to be open. */
internal class ChatGenerationCheckpoint(
    private val store:ChatStore, private val request:GenerationRequest,private val assistantId:String
):GenerationPartialSink {
    private var anchor:PartialGenerationAnchor?=null
    override fun save(thread:ChatThread,text:String,createdAt:Long):Boolean{
        if(request.thread.temporary||thread.temporary||thread.id!=request.thread.id||thread.projectId!=request.projectScope||
            thread.messages.lastOrNull()?.id!=request.messages.lastOrNull()?.id)return false
        val clean=PartialGenerationJournal.visiblePrefix(text,request.config.apiKey.trim())
        if(clean.isBlank())return false
        val fixed=anchor?:store.startPartialGeneration(thread,request.config.baseUrl,assistantId)?.also{anchor=it}?:return false
        return store.savePartialGeneration(PartialGenerationRecord(fixed,clean,createdAt))
    }
    override fun clear()=anchor?.let{store.clearPartialGeneration(it.chatId,it.assistantId)}?:true
}

/** Coalescing on the runner's actual monotonic transport events, independent
 * of the view polling/animation. First useful output is saved immediately.
 * Crash loss is bounded to the last durable prefix, not every SSE character. */
internal class GenerationPartialBuffer(private val sink:GenerationPartialSink?,private val secret:String) {
    private var attemptedAt:Long?=null
    private var length=0
    fun offer(thread:ChatThread,body:CharSequence,now:Long,createdAt:Long){
        val destination=sink?:return
        if(thread.temporary||body.isEmpty())return
        val count=minOf(body.length,PartialGenerationJournal.MAX_CHARS)
        val previous=attemptedAt
        if(previous==null&&body.isBlank())return
        if(previous!=null){
            if(count==length)return
            val elapsed=(now-previous).coerceAtLeast(0)
            if(elapsed<2_000L||count-length<512&&elapsed<5_000L)return
        }
        attemptedAt=now;length=count
        val text=PartialGenerationJournal.visiblePrefix(body,secret)
        if(text.isNotBlank())runCatching{destination.save(thread,text,createdAt)}
    }
    fun clear():Boolean {
        val cleared=runCatching{sink?.clear()!=false}.getOrDefault(false)
        if(cleared){attemptedAt=null;length=0}
        return cleared
    }
}
