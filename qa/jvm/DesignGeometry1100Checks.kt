package dev.lumen.chat

import kotlin.math.roundToInt

/** Actual pure functions used by revised Android layouts, no fake measured
 * Android hierarchy. Device measurement remains a separate acceptance gate. */
fun main(){
    check(SettingsLayout.TAP_DP>=48&&SettingsLayout.ROW_DP>=SettingsLayout.TAP_DP)
    val densities=listOf(1f,1.5f,2f,2.625f,3f,3.5f)
    val widths=listOf(280,320,360,411,720,1000)
    var tested=0
    for(density in densities)for(w in widths){
        val px=(w*density).roundToInt()
        val actual=SettingsLayout.width(px,density)
        val inset=if(px/density<320f)8 else 12
        val maximum=minOf(px-(2*inset*density).roundToInt(),(SettingsLayout.SHEET_WIDTH_DP*density).roundToInt())
        check(actual in 1..maximum)
        check(actual/density>=SettingsLayout.TAP_DP*2+32){ "Save/Cancel cannot each retain a target at width $w" }
        for(height in listOf(160,280,400,640,900)){
            val h=(height*density).roundToInt()
            val cap=SettingsLayout.heightCap(h)
            check(cap in 1..h&&cap<=((h*.8f).roundToInt()).coerceAtLeast(1))
            tested++
        }
    }
    println("PASS $tested actual sheet width/height cap combinations, 48dp target minimum, 280–1000dp and fractional density")

    for(w in widths)for(scale in listOf(1f,1.1f,1.15f,1.2f,1.3f,2f))for(count in listOf(1,2,3,7,12)){
        val columns=QuickReasoningPolicy.columns(count,w,scale)
        check(columns in 1..2)
        if(w<360||scale>1.15f||count<3)check(columns==1)
        if(columns==2)check((w-24-32-8)/2>=48)
    }
    println("PASS actual quick-reasoning grid falls back to one column for narrow/large-font, no minimum target conflict")

    for(density in densities)for(w in widths)for(scale in listOf(1f,1.2f,1.3f,2f)){
        val space=((w-24)*density).roundToInt()
        for(toolDp in listOf(192,225,255,300)){
            val tools=(toolDp*density).roundToInt()
            val field=(116*density).roundToInt()
            val expected=scale<=1.2f&&space>=tools+field
            check(ChatChromeSizing.condenseComposer(space,tools,field,scale,false,false,false,false,false)==expected)
            for(flag in 0..4){
                check(!ChatChromeSizing.condenseComposer(space,tools,field,scale,flag==0,flag==1,flag==2,flag==3,flag==4))
            }
            check(ChatChromeSizing.fitSourceAction(space,tools,field)==(space>=tools+field))
        }
    }
    check(!ChatChromeSizing.fitSourceAction(Int.MAX_VALUE,Int.MAX_VALUE,48))
    println("PASS actual composer/source sizing, no overlapping hidden tools or overflow; focus/draft/badge/deep/file/large-font fallback")
}
