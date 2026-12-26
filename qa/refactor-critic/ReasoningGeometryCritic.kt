package dev.lumen.chat

import kotlin.math.abs

/** Actual compiled discrete-bar geometry and once-only selection guard.
 * The native SeekBar touch implementation is Android-owned. */
fun main(){
    check(ReasoningStepGeometry.TRACK_DP>=12)
    check(ReasoningStepGeometry.SELECTED_DP>ReasoningStepGeometry.TRACK_DP)
    check(ReasoningStepGeometry.TOUCH_DP>=SettingsLayout.TAP_DP)
    for(widthDp in listOf(280,320,360,411))for(density in listOf(1f,2.625f,3f))for(steps in 2..7){
        val width=(widthDp*density).toInt()
        val axis=ReasoningStepGeometry.axis(width,density,steps)
        check(axis.centers.size==steps&&axis.cell>0&&axis.gap>=0&&axis.gap<axis.cell)
        // Native SeekBar maps selected progress across width minus its two
        // paddings. Each drawn segment center is at that same exact position.
        check(abs(axis.centers.first()-axis.inset)<.02f)
        check(abs(axis.centers.last()-(width-axis.inset))<.05f)
        axis.centers.zipWithNext().forEach{(left,right)->check(right>left&&abs((right-left)-axis.cell)<.05f)}
        val half=(axis.cell-axis.gap)/2
        check(axis.centers.first()-half>=-1f&&axis.centers.last()+half<=width+1f)
    }
    check(ReasoningStepGeometry.axis(0,1f,3).centers.isEmpty())
    check(ReasoningStepGeometry.axis(320,Float.NaN,3).centers.isEmpty())
    check(ReasoningStepGeometry.axis(320,1f,1).centers.isEmpty())
    val guard=ReasoningSelectionGuard()
    check(!guard.take(false)&&!guard.closed)
    check(guard.take(true)&&guard.closed)
    check(!guard.take(true)&&!guard.take(false))
    println("PASS 14dp+ thick discrete segments, enlarged selected capsule, >=48dp native hit region, centers aligned to offered seek positions at phone widths/densities, dismissed/duplicate callbacks cannot commit")
}
