package dev.lumen.chat

/** Small, offline policy for native Chat/Agent presentation only. */
internal object ChatMessagePresentation {
    fun answerStyle(stored:String?):String=if(stored=="book"||stored=="serif")"book" else "sans"

    /** Additional baseline leading in pixels. Real font metrics already
     * account for font size, fallback glyphs and Android accessibility. */
    fun answerLeadingPx(textSizePx:Float,naturalLinePx:Float):Float {
        if(!textSizePx.isFinite()||!naturalLinePx.isFinite()||textSizePx<=0f||naturalLinePx<=0f)return 0f
        return (textSizePx*1.45f-naturalLinePx).coerceAtLeast(0f)
    }

    private val routineStages=setOf("Готовлю ответ","Обдумываю","Формирую ответ")
    fun showHistoryStages(labels:List<String>):Boolean=
        labels.any{it.trim().trimEnd('…') !in routineStages}

    /** A published plan/status is not an answer body. A genuine local tool
     * action and a quiet-but-still-running stream also deserve a live signal. */
    fun isToolProgress(label:String?):Boolean=
        !label.isNullOrBlank()&&label.trim().trimEnd('…') !in routineStages
    const val QUIET_STREAM_MS=4000L
    fun streamQuiet(hasOutput:Boolean,lastOutputAt:Long,now:Long):Boolean=
        hasOutput&&lastOutputAt>=0&&now>=lastOutputAt&&now-lastOutputAt>=QUIET_STREAM_MS
    fun showLiveStatus(hasBody:Boolean,searching:Boolean,expanded:Boolean,quiet:Boolean=false,toolProgress:Boolean=false):Boolean=
        !hasBody||searching||expanded||quiet||toolProgress
}
