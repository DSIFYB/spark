package dev.lumen.chat

/** Exact playback-free data presentation, not simulated Android rendering. */
fun main(){
    val expectedClassicDark=listOf(0xFF111214,0xFF181A1D,0xFF24272B,0xFF31353A,0xFFF2F3F4,0xFFA9AFB7,0xFFC8CDD2,0xFF16181B).map{it.toInt()}
    val expectedClassicLight=listOf(0xFFF6F7F8,0xFFFFFFFF,0xFFEBEDF0,0xFFD8DDE2,0xFF1D2024,0xFF686E76,0xFF626C77,0xFFFFFFFF).map{it.toInt()}
    fun values(p:SparkDesignTokens.Palette)=listOf(p.bg,p.surface,p.soft,p.line,p.ink,p.muted,p.accent,p.accentInk)
    check(values(SparkDesignTokens.palette(true,false))==expectedClassicDark)
    check(values(SparkDesignTokens.palette(false,false))==expectedClassicLight)
    val tick=SparkTimerCardPresentation
    for((ms,t) in listOf(300_000L to "05:00",299_999L to "05:00",229_001L to "03:50",
        229_000L to "03:49",1L to "00:01",0L to "00:00",86_400_000L to "24:00:00")){
        check(tick.timeText(ms)==t)
        val grid=checkNotNull(SparkSignalMatrix.layout(t))
        check(grid.columns>0)
        check(SparkSignalMatrix.pitch(grid.columns,144f,88f,72f,2.1f)!=null)
    }
    check(SparkSignalMatrix.layout("—")==null)
    check(SparkSignalMatrix.layout("недоступно")==null)
    check(tick.fraction(0,300_000)==0f)
    check(kotlin.math.abs(tick.fraction(229_000,300_000)-229f/300f)<.00001f)
    check(tick.fraction(999_999,300_000)==1f)
    check(tick.eligible(true,true,true,true)&&!tick.eligible(true,true,true,false))
    println("PASS exact Classic palettes unchanged; real countdown label fed into dot matrix, unavailable state stays text, fraction uses actual duration and viewport gating")
}
