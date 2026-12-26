package dev.lumen.chat

/** Actual pure Arena chooser/selection functions, independent of Android runtime. */
fun main(){
    val malformed=listOf("", "  ", "bad\ncontrol", "x".repeat(513),"model-b","model-b","model-a","model-c","model-d")
    check(ArenaUiState.restoreSelection(malformed)==listOf("model-b","model-a","model-c"))
    check(ArenaUiState.restoreSelection(null).isEmpty()&&ArenaUiState.restoreSelection(emptyList()).isEmpty())
    check(ArenaUiState.restoreSelection(listOf("exact/model:tag","another"))==listOf("exact/model:tag","another"))
    println("PASS bounded model selection state preserves order and exact IDs, filters invalid/duplicates, max3")
    // Width/height are the window's currently reported DP size. Include a small
    // split-screen, portrait phone, Samsung-like phone, landscape and tablet.
    val windows=listOf(220 to 320,280 to 400,320 to 480,360 to 640,411 to 891,640 to 320,891 to 411,768 to 1024,1200 to 900)
    for((w,h) in windows){
        val size=ArenaUiState.chooserSize(w,h)
        check(size.widthDp in 1..minOf(w-24,520)&&size.heightDp in 1..minOf(h-24,560)) { "$w × $h : $size" }
    }
    check(ArenaUiState.chooserSize(280,400).widthDp==256) // no oversized enforced 280dp min
    check(ArenaUiState.chooserSize(640,320).heightDp==296) // model list takes remaining height
    check(ArenaUiState.chooserSize(411,891)==ArenaUiState.ChooserSize(387,560))
    check(ArenaUiState.chooserSize(0,0)==ArenaUiState.ChooserSize(1,1))
    println("PASS ${windows.size} narrow/portrait/landscape/tablet window budgets; dialog fits reported window, no fixed oversized minimum")
}
