package dev.lumen.chat

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

fun main(){
    val policy=ReasoningStepGeometry
    check(policy.TRACK_DP==6&&policy.SELECTED_DP in 22..26&&policy.TOUCH_DP>=48)
    for(dpWidth in listOf(250,280,296,320,360,411,520))for(density in listOf(1f,1.5f,2.75f,3.5f))for(count in 2..7){
        val width=(dpWidth*density).roundToInt()
        val axis=policy.axis(width,density,count)
        check(axis.centers.size==count&&axis.cell>0&&axis.gap/density in 0f..4f)
        check(abs(axis.centers.first()-axis.inset)<.01f&&abs(axis.centers.last()-(width-axis.inset))<.01f)
        val half=(axis.cell-axis.gap)/2
        axis.centers.forEachIndexed{i,x->
            val ring=1.38f*minOf(policy.SELECTED_DP*density/2,axis.cell*.36f)
            check(x-ring>=0f && x+ring<=width && ring*2<axis.cell)
            // Native SeekBar must hit the same index across the thumb.
            fun nativeAt(v:Float)=(((v-axis.inset)/(width-2f*axis.inset)).coerceIn(0f,1f)*(count-1)).roundToInt()
            check(nativeAt(x-ring)==i&&nativeAt(x+ring)==i)
            check(nativeAt(x)==i&&nativeAt(x-half+.01f)==i&&nativeAt(x+half-.01f)==i)
        }
    }
    fun luminance(color:Int):Double{
        fun linear(shift:Int):Double{
            val x=((color ushr shift) and 255)/255.0
            return if(x<=.04045)x/12.92 else ((x+.055)/1.055).pow(2.4)
        }
        return .2126*linear(16)+.7152*linear(8)+.0722*linear(0)
    }
    for(dark in listOf(false,true)){
        val palette=SparkDesignTokens.palette(dark)
        val a=luminance(palette.surface);val b=luminance(SettingsChrome.mix(palette.surface,palette.ink,.55f))
        check((maxOf(a,b)+.05)/(minOf(a,b)+.05)>=3.0)
    }
    val available=listOf(ReasoningChoice("","Auto",ReasoningSource.DEFAULT),
        ReasoningChoice("high","High",ReasoningSource.DECLARED),
        ReasoningChoice("low","Low",ReasoningSource.PROFILE),
        ReasoningChoice("ultra","Ultra",ReasoningSource.EXPERIMENTAL),
        ReasoningChoice("max","Max",ReasoningSource.EXPERIMENTAL))
    val ranked=QuickReasoningPolicy.ranked(available)
    check(ranked.map{it.id}==listOf("low","high","max")&&QuickReasoningPolicy.at(ranked,-1)==null)
    check(QuickReasoningPolicy.requiresWarning(ranked.last(),"low")&&!QuickReasoningPolicy.requiresWarning(ranked.last(),"max"))
    val exact=ReasoningSelectionGuard()
    check(exact.take(true)&&exact.closed&&!exact.take(true)&&!exact.take(false))
    val dismissed=ReasoningSelectionGuard()
    check(!dismissed.take(false)&&!dismissed.closed)
    // A native click and release can target the same step; only the first
    // open-sheet callback is allowed to reach choose/experimental warning.
    val callbacks=ReasoningSelectionGuard()
    val accepted=(1..4).count{callbacks.take(true)}
    check(accepted==1)
    println("PASS 168 discrete slider layouts: centers, gaps and native touch positions agree at 2–7 levels; inactive ticks ≥3:1 contrast in light/dark palette")
    println("PASS exact model IDs, Auto/unranked modes remain separate, experimental warning and once-only live-dialog commit")
}
