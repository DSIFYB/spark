package dev.lumen.chat

/** Pure prompt semantics; does not initialize Android or read any user profile. */
fun main() {
    val none=BehaviorProfile()
    val original="  User's custom instruction\nKeep this punctuation: \"x\".  "
    check(BehaviorPreferences.instructions(none)=="")
    check(BehaviorPreferences.merge("",none)=="")
    check(BehaviorPreferences.merge(original,none)==original)
    check(BehaviorPreferences.merge(" \n ",none)==" \n ")
    val friendly=BehaviorProfile(tone=BehaviorTone.FRIENDLY,emoji=BehaviorLevel.MORE)
    val style=BehaviorPreferences.instructions(friendly)
    check(style.contains("friendly, conversational")&&style.contains("occasional relevant emoji"))
    check(!style.contains("headings")&&!style.contains("enthusiasm"))
    check(BehaviorPreferences.merge(original,friendly)==original+"\n\n"+style)
    check(BehaviorPreferences.merge("",friendly)==style)
    for(tone in BehaviorTone.values()) for(warm in BehaviorLevel.values())
    for(enthusiasm in BehaviorLevel.values()) for(structure in BehaviorLevel.values()) for(emoji in BehaviorLevel.values()) {
        val profile=BehaviorProfile(tone,warm,enthusiasm,structure,emoji)
        val text=BehaviorPreferences.instructions(profile)
        check(text.length<=BehaviorPreferences.MAX_STYLE_CHARS)
        check((profile==none)==text.isEmpty())
        check(!text.contains("You are")&&!text.contains("search",ignoreCase=true)&&!text.contains("API",ignoreCase=true))
        if(tone==BehaviorTone.DEFAULT)check(!text.contains("professional, polished")&&!text.contains("friendly, conversational")&&!text.contains("concise and direct"))
        if(warm==BehaviorLevel.DEFAULT)check(!text.contains("warmth")&&!text.contains("warmer"))
        if(enthusiasm==BehaviorLevel.DEFAULT)check(!text.contains("enthusiasm"))
        if(structure==BehaviorLevel.DEFAULT)check(!text.contains("headings"))
        if(emoji==BehaviorLevel.DEFAULT)check(!text.contains("emoji"))
    }
    val full=BehaviorProfile(BehaviorTone.PROFESSIONAL,BehaviorLevel.MORE,BehaviorLevel.MORE,BehaviorLevel.MORE,BehaviorLevel.MORE)
    val custom="a".repeat(8000)
    check(BehaviorPreferences.merge(custom,full).startsWith(custom+"\n\n"))
    check(BehaviorPreferences.merge(custom,full).length<=BehaviorPreferences.MAX_MERGED_CHARS)
    val imported="x".repeat(BehaviorPreferences.MAX_MERGED_CHARS+1)
    check(BehaviorPreferences.merge(imported,full)==imported)
    println("PASS: all 324 style profiles, defaults emit no prompt, explicit settings only, bounded micro-prompts, original user prompt preserved")
}
