package dev.lumen.chat

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.abs

/** Pure compiled presentation policy, not Android pixel measurement. */
fun main(){
    fun luminance(color:Int):Double {
        fun channel(s:Int):Double { val x=((color ushr s)and 255)/255.0;return if(x<=.04045)x/12.92 else ((x+.055)/1.055).pow(2.4) }
        return channel(16)*.2126+channel(8)*.7152+channel(0)*.0722
    }
    fun contrast(a:Int,b:Int):Double {val x=luminance(a);val y=luminance(b);return(max(x,y)+.05)/(min(x,y)+.05)}
    for(dark in listOf(false,true)){
        val p=SparkDesignTokens.palette(dark,false)
        check(p==SparkDesignTokens.palette(dark,true)) // same approved shell, instrument preference separate
        check(p.bg==if(dark)0xFF141517.toInt() else 0xFFF7F8F9.toInt())
        check(p.ink==if(dark)0xFFF3F4F6.toInt() else 0xFF131416.toInt())
        check(contrast(p.accent,p.accentInk)>=4.5)
        for(bg in listOf(p.bg,p.surface,p.soft,p.user,p.selection)){
            check(contrast(p.ink,bg)>=4.5){"ink ${contrast(p.ink,bg)} $dark"}
            check(contrast(p.muted,bg)>=4.5){"muted ${contrast(p.muted,bg)} $dark"}
        }
        check(contrast(p.highlight,p.bg)>=4.5)
        check(contrast(p.highlight,p.quietHighlight)>=3.0)
        check(contrast(p.subtle,p.bg)>=4.5)
    }
    with(SparkDesignTokens.Shape){check(TAP_DP>=48);check(HEADER_DP in 54..64);check(DOCK_DP in 54..64);check(COMPOSER_RADIUS_DP in 22..28)}
    with(SparkDesignTokens.Type){check(REGULAR==400&&HEADING>=750&&BODY_SP==16f);check(ANSWER_LINE_MULTIPLIER in 1.4f..1.6f);check(SANS_READING_FONT.endsWith("golos.ttf")&&UI_FONT.endsWith("manrope.ttf"))}
    check(SparkChromeMotion.slides(0,1,false)&&SparkChromeMotion.slides(1,2,false)&&SparkChromeMotion.slides(2,0,false))
    check(!SparkChromeMotion.slides(0,2,true)&&!SparkChromeMotion.slides(1,1,false)&&!SparkChromeMotion.slides(null,0,false))
    check(SparkDesignTokens.Motion.duration(220,true)==0L)
    for(width in listOf(360,411)){
        val available=width-24
        val idle=ChatChromeSizing.composerLayout(available,48,48,48,124,true)
        check(idle.inline&&idle.editorWidth>=124)
        val large=ChatChromeSizing.composerLayout(available,48,48,48,248,true)
        check(!large.inline&&large.editorWidth==available)
    }
    val timer=SparkTimerCardPresentation
    for((ms,text) in listOf(300_000L to "05:00",299_999L to "05:00",229_001L to "03:50",229_000L to "03:49",1L to "00:01",0L to "00:00",86_400_000L to "24:00:00")){
        check(timer.timeText(ms)==text)
        check(SparkSignalMatrix.layout(text)!=null)
    }
    check(SparkSignalMatrix.layout("недоступно")==null)
    check(timer.fraction(0,300_000)==0f && timer.fraction(999_999,300_000)==1f)
    check(abs(timer.fraction(229_000,300_000)-229f/300f)<.00001f)
    check(timer.eligible(true,true,true,true)&&!timer.eligible(true,true,true,false))
    println("PASS approved palette, measured WCAG ratios, soft 48dp target policy, three-way reduced motion, actual 360/411 composer policy, truthful timer values")
}
