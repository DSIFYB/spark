package dev.lumen.chat

/** Optional display pacing, not measured provider performance. */
internal enum class ReplyRevealSpeed(val id:String,val charsPerSecond:Int){
    SLOW("slow",96), NORMAL("normal",150), FAST("fast",240);
    companion object {
        fun fromId(raw:String?)=entries.firstOrNull{it.id==raw}?:NORMAL
    }
}

/** Keeps only one visible job's already received text and a bounded tail.
 * This class has no request, clock, transport, or persistence side effects.
 * The injected boundary rounds FORWARD to a whole grapheme (never split
 * surrogate pairs, combining characters, flags or emoji sequences). */
internal class SmoothReplyReveal(private val boundary:(String,Int)->Int){
    private var target=""
    private var visible=0
    private var began:Long?=null
    private var origin=0
    val hasPending:Boolean get()=visible<target.length
    fun shownText():String=target.substring(0,visible)

    /** The currently painted prefix can seed a fresh terminal presentation;
     * parser rewrites and history restoration never replay backwards. */
    fun seed(visiblePrefix:String){
        target=visiblePrefix;visible=visiblePrefix.length;began=null;origin=visible
    }
    fun clear()=seed("")

    fun project(next:String,nowMs:Long,speed:ReplyRevealSpeed?):Int{
        fun flush():Int {seed(next);return visible}
        if(speed==null||next.length>MAX_BODY_CHARS||!next.startsWith(target))return flush()
        target=next
        val at=began
        if(at==null){
            // Genuine small SSE increments remain instantaneous. A burst only
            // paces its tail; a full paragraph is never held back behind a timer.
            if(next.length-visible<=DIRECT_DELTA_CHARS)return flush()
            visible=aligned(next,maxOf(visible+FIRST_BURST_CHARS,next.length-MAX_TAIL_CHARS))
            if(visible>=next.length)return flush()
            began=nowMs;origin=visible
            return visible
        }
        if(nowMs<at||nowMs-at>=MAX_DELAY_MS)return flush()
        val elapsed=nowMs-at
        val advance=(speed.charsPerSecond*elapsed/1000).toInt()
        val maxTail=(MAX_TAIL_CHARS-advance).coerceAtLeast(0)
        // Joining a still-pending run never refreshes its deadline. A second
        // burst catches up in one frame rather than lengthening the queue.
        visible=aligned(next,maxOf(visible,origin+advance,next.length-maxTail))
        if(visible>=next.length)return flush()
        return visible
    }

    private fun aligned(text:String,requested:Int):Int {
        val point=requested.coerceIn(0,text.length)
        if(point==0||point==text.length)return point
        val cut=boundary(text,point).coerceIn(point,text.length)
        // Safety even against a misbehaving injected boundary.
        return if(cut<text.length&&text[cut].isLowSurrogate()&&text[cut-1].isHighSurrogate())cut+1 else cut
    }

    companion object{
        const val MAX_DELAY_MS=640L
        const val MAX_BODY_CHARS=12_000
        const val DIRECT_DELTA_CHARS=24
        const val MAX_TAIL_CHARS=60
        private const val FIRST_BURST_CHARS=14
    }
}
