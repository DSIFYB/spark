package dev.lumen.chat

import kotlin.math.abs
import kotlin.math.pow

private fun luminance(color:Int):Double {
    fun l(shift:Int):Double {val s=((color ushr shift)and 255)/255.0;return if(s<=.04045)s/12.92 else ((s+.055)/1.055).pow(2.4)}
    return .2126*l(16)+.7152*l(8)+.0722*l(0)
}
private fun contrast(a:Int,b:Int):Double {
    val aa=luminance(a);val bb=luminance(b)
    return (maxOf(aa,bb)+.05)/(minOf(aa,bb)+.05)
}

fun main(){
    for(dark in listOf(false,true))for(compact in listOf(false,true)){
        val colors=SparkDesignTokens.palette(dark)
        val tones=SparkGlassMaterial.tones(dark,compact)
        for(fill in listOf(tones.top,tones.middle,tones.bottom)){
            check((fill ushr 24)==255)
            check(contrast(colors.ink,fill)>=4.5)
            check(contrast(colors.muted,fill)>=4.5)
        }
        check(tones.top!=tones.bottom)
        check(SparkGlassMaterial.mix(tones.top,tones.bottom,0f)==tones.top)
        check(SparkGlassMaterial.mix(tones.top,tones.bottom,1f)==tones.bottom)
    }
    for(n in listOf(10,36))for(fraction in listOf(0f,.002f,.24f,.5f,.77f,1f)){
        val sum=(0 until n).sumOf{SparkInstrumentScale.cellFraction(fraction,it,n).toDouble()}
        check(abs(sum/n-fraction)<1e-6)
    }
    check(SparkInstrumentScale.cellFraction(Float.NaN,0,10)==0f)
    check(SparkInstrumentScale.cellFraction(.8f,10,10)==0f)
    check(WeatherConditionMark.kind("Ясно")==WeatherConditionMark.Kind.SUN)
    check(WeatherConditionMark.kind("Морось")==WeatherConditionMark.Kind.RAIN)
    check(WeatherConditionMark.kind("Состояние не определено")==null)
    println("PASS glass legibility in both themes and numeric/known-condition-only complication policy.")
}
