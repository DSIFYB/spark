package dev.lumen.chat

fun main() {
    with(InlineWidgetPresentation) {
        for(max in listOf(220,320,540)){
            for(raw in listOf(null,Double.NaN,Double.POSITIVE_INFINITY,-1.0,0.0)) check(measuredHeight(raw,max)==null)
            check(measuredHeight(1.0,max)==72)
            check(measuredHeight(100.2,max)==103)
            check(measuredHeight(1e9,max)==max)
        }
        check(shouldReveal(false,true,false,true))
        for(flags in 0..15){
            val ready=flags and 1!=0;val attached=flags and 2!=0
            val paused=flags and 4!=0;val motion=flags and 8!=0
            check(shouldReveal(ready,attached,paused,motion)==(!ready&&attached&&!paused&&motion))
        }
        check((0..10).map(::probeDelay).zipWithNext().all{(a,b)->a<=b})
        check(probeDelay(0)==600L&&probeDelay(8)==1500L)
    }
    val raw="""<svg width="280" height="180"><circle cx="90" cy="90" r="44"/></svg><button>Reset</button>"""
    for(dark in listOf(false,true)){
        val html=InlineWidgetMarkup.page(raw,dark)
        check("sandbox=\"allow-scripts\"" in html&&"allow-same-origin" !in html)
        check("prefers-reduced-motion:reduce" in html&&"focus-visible" in html&&"min-height:48px" in html)
        check("connect-src 'none'" in html)
        check(if(dark)"accent-color:#F2F2F1" in html else "accent-color:#191919" in html)
    }
    println("PASS widget lifecycle policy: first positive bounded measure, one-shot reveal only when appropriate, idle backoff, accessible responsive controls and reduced motion CSS")
}
