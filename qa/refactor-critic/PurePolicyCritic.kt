package dev.lumen.chat

import dev.lumen.chat.SparkNavigation.Route
import dev.lumen.chat.SparkNavigation.Mode
import dev.lumen.chat.SparkNavigation.Drawer
import dev.lumen.chat.SparkNavigation.Event
import dev.lumen.chat.SparkNavigation.State
import dev.lumen.chat.SparkNavigation.ViewState
import dev.lumen.chat.SparkNavigation.ScrollAnchor
import dev.lumen.chat.SparkNavigation.Draft
import java.util.regex.Pattern

/** Same fixture runs against independently compiled Android-free policies
 * and against the exact release JAR. Not an Android rendering test. */
fun main() {
    with(SparkNavigation) {
        val chat=Route(Mode.CHAT,"same-local-id")
        val work=Route(Mode.WORK,"same-local-id")
        val chatState=ViewState(ScrollAnchor("message",17,140),Draft("chat draft",2,4))
        val workState=ViewState(ScrollAnchor("work-turn",11,90),Draft("work draft",1,5))
        var s=reduce(State(),Event.Open(chat))
        s=reduce(s,Event.Snapshot(chat,chatState))
        s=reduce(s,Event.SwitchMode(Mode.WORK))
        s=reduce(s,Event.Open(work))
        s=reduce(s,Event.Snapshot(work,workState))
        s=reduce(s,Event.ShowDrawer(Drawer.HISTORY))
        s=reduce(s,Event.Back)
        check(s.route==work&&s.drawer==null)
        s=reduce(s,Event.SwitchMode(Mode.CHAT))
        check(s.route==chat&&s.views[chat]==chatState&&s.views[work]==workState)
        check(swipe(s,-100f,8f,startsInInteractive=true)==null)
        s=reduce(s,Event.Forget(work))
        check(chat in s.views&&work !in s.views)
    }
    val normal=ChatChromeSizing.composerLayout(320-28,48,48,48,124,true)
    val enlarged=ChatChromeSizing.composerLayout(320-28,48,48,48,248,true)
    check(normal.inline&&!enlarged.inline&&enlarged.editorWidth==292)
    check(ChatChromeSizing.composerLayout(170,80,150,48,248,true).splitTools)
    check(!DrawerSwipe.accepts(DrawerSwipe.Action.CLOSE_FILES,30f,90f,48f,false))
    val graphemes=Pattern.compile("\\X")
    fun aligned(text:String,at:Int):Int{
        val m=graphemes.matcher(text)
        while(m.find())if(m.end()>=at)return m.end()
        return text.length
    }
    val reveal=SmoothReplyReveal(::aligned)
    val first="Привет"
    check(reveal.project(first,0L,ReplyRevealSpeed.NORMAL)==first.length)
    val burst=first+" 🌱 👩🏽‍🚀 é".repeat(90)
    val start=10L
    val cut=reveal.project(burst,start,ReplyRevealSpeed.NORMAL)
    check(cut<burst.length&&cut==aligned(burst,cut)&&reveal.hasPending)
    check(reveal.project(burst,start+SmoothReplyReveal.MAX_DELAY_MS,ReplyRevealSpeed.NORMAL)==burst.length)
    check(!reveal.hasPending&&reveal.shownText()==burst)
    check(reveal.project("Переписанный ответ",900L,null)=="Переписанный ответ".length)
    println("PASS Android-free navigation scope/drafts, compact large-font layout policy and real received-text bounded grapheme reveal")
}
