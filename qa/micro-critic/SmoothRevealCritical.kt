package dev.lumen.chat

/** Strongly overlapping grapheme and timing inputs; no Android runtime or provider transport. */
fun smoothRevealCritical() {
    val cluster=Regex("\\X")
    fun ending(t:String,a:Int):Int = cluster.findAll(t).firstOrNull{a <= it.range.last+1}?.let { it.range.last+1 } ?: t.length
    fun clusterBoundary(t:String,index:Int):Boolean=index == 0 || cluster.findAll(t).any { it.range.last+1==index }
    fun reveal()=SmoothReplyReveal(::ending)
    val speed=ReplyRevealSpeed.NORMAL
    val base=173L
    val sample="я\u0301👩🏿‍🔬🇷🇺1️⃣🌔e\u0301👨‍👩‍👧‍👦".repeat(35)
    val state=reveal()
    var painted=0
    for(t in 0L..SmoothReplyReveal.MAX_DELAY_MS step 13){
        val cut=state.project(sample,base+t,speed)
        check(cut>=painted && cut<=sample.length && clusterBoundary(sample,cut)){"Unsafe cluster cut $cut at $t"}
        check(state.shownText() == sample.take(cut))
        painted=cut
    }
    check(state.project(sample,base+SmoothReplyReveal.MAX_DELAY_MS,speed)==sample.length && !state.hasPending)
    val revised="Уточнённая строка после нормализации 🇷🇺"
    check(state.project(revised,base+700,speed)==revised.length && state.shownText()==revised)
    state.clear()
    val first="Первый реальный "
    val second=first+"токен."
    check(state.project(first,2000,speed)==first.length && !state.hasPending)
    check(state.project(second,2048,speed)==second.length && !state.hasPending)
    check(state.project(sample,2100,speed)==sample.length && !state.hasPending) // authoritative rewrite; no rewind
    val pending=reveal()
    val burst="Абзац: "+sample
    pending.project(burst,base,speed).also{check(it<burst.length && pending.hasPending)}
    val huge=burst+sample.repeat(3)
    val caught=pending.project(huge,base+SmoothReplyReveal.MAX_DELAY_MS-1,speed)
    check(huge.length-caught<=1 && clusterBoundary(huge,caught))
    check(pending.project(huge,base+SmoothReplyReveal.MAX_DELAY_MS,speed)==huge.length)
    val reduced=reveal()
    reduced.project(sample,base,ReplyRevealSpeed.SLOW).also{check(it<sample.length)}
    check(reduced.project(sample,base+20,null)==sample.length && !reduced.hasPending)
    val over="👩🏿‍🔬".repeat(3100)
    check(over.length>SmoothReplyReveal.MAX_BODY_CHARS)
    val oversized=reveal()
    check(oversized.project(over,base,speed)==over.length && !oversized.hasPending)
    val drained=reveal()
    drained.project(sample,base,speed)
    check(drained.project(sample,base-1,speed)==sample.length)
    val swapped=reveal()
    swapped.project(sample,base,speed)
    swapped.clear()
    check(swapped.shownText().isEmpty() && !swapped.hasPending)
    check(swapped.project("Другой чат",base+10,speed)==10 && !swapped.hasPending)
    check(ReplyRevealSpeed.fromId("unrecognized")==ReplyRevealSpeed.NORMAL)
    println("PASS optional reveal: genuine small chunks immediate, whole emoji/combining/flags, at-most ${SmoothReplyReveal.MAX_DELAY_MS}ms / bounded bursts, instant reduced motion/oversize/rewrite, clear scopes and no replay")
}
