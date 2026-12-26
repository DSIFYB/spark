package dev.lumen.chat

import android.content.Context
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Simulates durable visual preferences, not Android rendering. */
fun main() {
    val context=Context()
    val visual=context.getSharedPreferences("spark_visual",Context.MODE_PRIVATE)
    val existingLocalPrefs=mapOf("accent_style" to "sage","answer_font" to "book","answer_size" to "21")
    for((key,value) in existingLocalPrefs)check(visual.edit().putString(key,value).commit())
    val appTheme=context.getSharedPreferences("theme-test",Context.MODE_PRIVATE)
    check(appTheme.edit().putString("theme","system").commit())

    check(SparkVisualStyle.current(context)==SparkAppearance.CLASSIC)
    check(SparkVisualStyle.palette(context,true)==SparkDesignTokens.dark)
    check(SparkVisualStyle.palette(context,false)==SparkDesignTokens.light)
    check(!context.contains("spark_visual","appearance_style"))
    check(SparkVisualStyle.save(context,SparkAppearance.SIGNAL))
    val restarted=context.restarted()
    check(SparkVisualStyle.isSignal(restarted))
    check(SparkVisualStyle.current(restarted).title(restarted)=="Signal (Beta)")
    check(SparkVisualStyle.palette(restarted,true)==SparkDesignTokens.signalDark)
    check(SparkVisualStyle.palette(restarted,false)==SparkDesignTokens.signalLight)
    check(existingLocalPrefs.all{(k,v)->restarted.getSharedPreferences("spark_visual",Context.MODE_PRIVATE).getString(k,null)==v})
    check(restarted.getSharedPreferences("theme-test",Context.MODE_PRIVATE).getString("theme",null)=="system")
    context.failWrites=true
    check(!SparkVisualStyle.save(context,SparkAppearance.CLASSIC))
    check(SparkVisualStyle.isSignal(context))
    context.failWrites=false
    check(SparkVisualStyle.save(context,SparkAppearance.CLASSIC))
    check(SparkVisualStyle.palette(context.restarted(),true)==SparkDesignTokens.dark)
    check(visual.edit().putString("appearance_style","future_style").commit())
    check(!SparkVisualStyle.isSignal(context.restarted()))
    println("PASS: missing/unknown → Classic, Signal persists through reload and switches back, failed save reported; brightness/theme and other settings unchanged")

    fun luminance(color:Int):Double {
        fun channel(shift:Int):Double {
            val x=((color ushr shift)and 255)/255.0
            return if(x<=.04045)x/12.92 else ((x+.055)/1.055).pow(2.4)
        }
        return channel(16)*.2126+channel(8)*.7152+channel(0)*.0722
    }
    fun ratio(a:Int,b:Int):Double {
        val x=luminance(a);val y=luminance(b)
        return (max(x,y)+.05)/(min(x,y)+.05)
    }
    check(SparkDesignTokens.signalDark.bg==0xFF0D0E0F.toInt())
    check(SparkDesignTokens.signalDark.surface==0xFF1B1C1E.toInt())
    check(SparkDesignTokens.signalDark.ink==0xFFF2F2EF.toInt())
    check(SparkDesignTokens.Type.SIGNAL_HEADING==800)
    for(p in listOf(SparkDesignTokens.signalDark,SparkDesignTokens.signalLight)){
        for(surface in listOf(p.bg,p.surface,p.soft)){
            check(ratio(p.ink,surface)>=4.5)
            check(ratio(p.muted,surface)>=4.5)
            check(ratio(p.accent,surface)>=4.5)
        }
        check(ratio(p.accent,p.accentInk)>=4.5)
        check(ratio(p.ink,p.paper)>=4.5)
    }
    println("PASS: Signal dark/light foreground, secondary labels and controls meet 4.5:1 on all base surfaces")
}
