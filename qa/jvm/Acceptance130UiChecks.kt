package dev.lumen.chat

/** Policy only; actual physical gestures, typography and accessibility layout
 * still require an Android runtime. Check representative narrow/large-font
 * and gesture decisions rather than dozens of golden string assertions. */
fun main(){
    check(SettingsLayout.TAP_DP>=48)
    check(!ChatChromeSizing.condenseComposer(320-24,207,116,1f,false,false,false,false,false))
    check(!ChatChromeSizing.condenseComposer(411-24,207,116,2f,false,false,false,false,false))
    check(ChatChromeSizing.condenseComposer(360-24,207,116,1f,false,false,false,false,false))
    check(!ChatChromeSizing.fitSourceAction(320-24,240,100))
    check(DocumentPreview.fontSize("Title")>DocumentPreview.fontSize("Heading1"))
    check(DocumentPreview.fontSize("Heading1")>DocumentPreview.fontSize("Normal"))
    check(DocumentPreview.columns(280,4,96).all{it>=96}) // scrollable table, not unreadable tiny cells
    val open=checkNotNull(DrawerSwipe.candidate(null,304f,320,28f,true))
    check(open==DrawerSwipe.Action.OPEN_FILES&&DrawerSwipe.accepts(open,-64f,8f,48f,false))
    check(!DrawerSwipe.accepts(open,-64f,80f,48f,false)&&DrawerSwipe.candidate(null,220f,320,28f,true)==null)
    check(DrawerSwipe.candidate(null,304f,320,28f,false)==null)
    check(DrawerSwipe.accepts(DrawerSwipe.Action.CLOSE_START,-60f,10f,48f,false))
    check(DrawerSwipe.accepts(DrawerSwipe.Action.CLOSE_FILES,60f,10f,48f,false))
    check(!DrawerSwipe.accepts(DrawerSwipe.Action.CLOSE_START,60f,10f,48f,false))
    for(lang in listOf("ru","en","de")){
        check(!SparkLocale.resolve(SparkLanguage.RUSSIAN,lang)&&SparkLocale.resolve(SparkLanguage.ENGLISH,lang))
        check(SparkLocale.resolve(SparkLanguage.SYSTEM,lang)==(lang!="ru"))
    }
    check(SparkLanguage.stored("unknown")==SparkLanguage.SYSTEM)
    println("PASS representative production UI policies: 48dp touch target, 320dp / large-font fallback, headings and horizontally scrollable table policy, directional drawer gestures, RU/EN/System resolution (no Android layout/animation claim)")
}
