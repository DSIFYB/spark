package dev.lumen.chat

/** Touch epochs are local presentation state, never persisted or fed to a model.
 * Automatic follow must not override a manual read/drag occurring after it was queued. */
internal class ChatFollowGate {
    enum class Touch { DOWN, MOVE, END }
    var epoch:Long=0L
        private set
    private var touching=false
    private var lastTouchAt:Long?=null
    fun touch(event:Touch,now:Long){
        lastTouchAt=now
        when(event){
            Touch.DOWN->{epoch++;touching=true}
            Touch.MOVE->Unit
            Touch.END->{epoch++;touching=false}
        }
    }
    fun canFollow(queuedEpoch:Long,priorY:Int,currentY:Int,now:Long):Boolean=
        epoch==queuedEpoch&&!touching&&currentY>=priorY&&(lastTouchAt?.let{now-it>=180L}!=false)
}

/** The selected visible fragment becomes ordinary editable draft text in this
 * conversation. Reject overlong selections rather than silently dropping text. */
internal object ChatQuoteDraft {
    const val MAX_SELECTION=2000
    fun prepare(fragment:String,existing:String):String? {
        if(fragment.isBlank()||fragment.length>MAX_SELECTION)return null
        val quoted=fragment.replace("\r\n","\n").replace('\r','\n').split('\n').joinToString("\n"){"> "+it}
        return "Цитата из сообщения:\n"+quoted+"\n\n"+existing
    }
}
