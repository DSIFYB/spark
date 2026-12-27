package dev.lumen.chat

fun main(){
    check(ChatChromeSizing.editorLimit(134,6,48)==80)
    check(ChatChromeSizing.editorLimit(134,6,0)==128)
    check(ChatChromeSizing.editorLimit(48,6,48)==0)
    fun dock(space:Int,leading:Int=48,tools:Int=100,trailing:Int=48,reserve:Int=48,
             fontScale:Float=1f,editor:Boolean=true)=ChatChromeSizing.composerLayout(
        space,leading,tools,trailing,(124*fontScale).toInt(),editor,reserve)
    // A reduced row with a single tool, as in temporary chat.
    // Neither a jump button nor an Auto chip is reserved in this row.
    for(width in listOf(320,360,411)){
        // Ordinary chat shows model, search and image alongside attach and send.
        val full=dock(width-28,tools=144,reserve=0)
        check(full.inline==(width==411))
        check(full.editorWidth==if(full.inline)width-28-240 else width-28)
        check(!full.splitTools&&!full.splitTrailing)
        val large=dock(width-28,tools=144,reserve=0,fontScale=2f)
        check(!large.inline&&large.editorWidth==width-28)
        val idle=dock(width-28,tools=48,reserve=0)
        check(idle.inline&&idle.editorWidth==width-28-3*48)
        check(!dock(width-28,tools=48,reserve=0,fontScale=2f).inline)
        check(dock(width-28,tools=0,reserve=0).inline) // Work or temporary chat
    }
    // 320dp / 200% text never share a squeezed input column with the actions.
    check(dock(296).editorWidth==296&&!dock(296).inline)
    check(!dock(387,fontScale=2f).inline&&!dock(296,fontScale=2f).splitTrailing)
    check(!dock(336).inline&&dock(387).inline) // 360dp / 411dp minus the gutters.
    check(dock(296,tools=70,reserve=0).editorWidth==130) // Work's narrower tools.
    // A scroll jump's reserved target does not flip portrait row count.
    check(dock(368).inline&&dock(368,tools=148,reserve=0).inline)
    check(!dock(367).inline&&!dock(367,tools=148,reserve=0).inline)
    // Even wider tools and trailing groups fall into distinct accessory rows.
    val narrow=dock(166,tools=145,reserve=0)
    check(narrow.splitTools&&narrow.splitTrailing&&narrow.editorWidth==166)
    // With no editor the row is action-only, and no placeholder field is measured.
    check(!dock(300,editor=false).inline&&dock(300,editor=false).editorWidth==0)
    check(ChatChromeSizing.composerLeft(296,0,48,false)==0)
    check(ChatChromeSizing.composerLeft(296,0,48,true)==248)
    check(ChatChromeSizing.composerLeft(296,248,48,true)==0)
    check(ChatChromeSizing.fitSourceAction(368,240,111))
    check(!ChatChromeSizing.fitSourceAction(328,240,111))
    check(ChatChromeSizing.fitSourceAction(350,240,110))
    check(!ChatChromeSizing.fitSourceAction(349,240,110))
    println("PASS composer layout: 320/360/411dp three-tool and reduced rows, 2x-font fallback, width splits, editor absent, RTL")
}
