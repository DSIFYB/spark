package dev.lumen.chat

import dev.lumen.chat.SparkNavigation.Route
import dev.lumen.chat.SparkNavigation.Mode
import dev.lumen.chat.SparkNavigation.Drawer
import dev.lumen.chat.SparkNavigation.Event
import dev.lumen.chat.SparkNavigation.State
import dev.lumen.chat.SparkNavigation.ViewState
import dev.lumen.chat.SparkNavigation.ScrollAnchor
import dev.lumen.chat.SparkNavigation.Draft
import dev.lumen.chat.SparkNavigation.HistoryItem
fun main() {
    with(SparkNavigation){
        val chat=Route(Mode.CHAT,"same")
        val work=Route(Mode.WORK,"same")
        val other=Route(Mode.CHAT,"other")
        var s=State()
        s=reduce(s,Event.Open(chat))
        val chatView=ViewState(ScrollAnchor("m-1",15,100),Draft("chat",2,4))
        s=reduce(s,Event.Snapshot(chat,chatView))
        s=reduce(s,Event.Open(work))
        val workView=ViewState(ScrollAnchor("turn-7",-10,215),Draft("work",1,3))
        s=reduce(s,Event.Snapshot(work,workView))
        s=reduce(s,Event.Open(other))
        s=reduce(s,Event.SwitchMode(Mode.WORK))
        check(s.route==work)
        check(s.views[work]==workView&&s.views[chat]==chatView)
        check(workView.scroll.clampedY(120)==120)
        s=reduce(s,Event.SwitchMode(Mode.CHAT));check(s.route==other)
        s=reduce(s,Event.Open(chat));check(s.views[chat]==chatView)
        val rows=history(listOf(HistoryItem(chat,"A",9),HistoryItem(other,"B",1,true)),listOf(HistoryItem(work,"W",11)))
        check(rows.map{it.route}==listOf(other,work,chat))
        println("PASS 1 — shared history, namespaced identities and independent scroll/drafts")
        s=reduce(s,Event.SwitchMode(Mode.WORK))
        s=reduce(s,swipe(s,-90f,10f)!!);check(s.drawer==Drawer.FILES)
        check(swipe(s,-90f,10f)==null)
        check(swipe(s,90f,110f)==null)
        s=reduce(s,swipe(s,90f,10f)!!);check(s.drawer==null)
        s=reduce(s,swipe(s,90f,10f)!!);check(s.drawer==Drawer.HISTORY)
        check(swipe(s,-90f,10f,startsInInteractive=true)==null)
        s=reduce(s,swipe(s,-90f,10f)!!);check(s.drawer==null)
        s=reduce(s,Event.ShowDrawer(Drawer.HISTORY));s=reduce(s,Event.Back);check(s.route==work&&s.drawer==null)
        s=reduce(s,Event.Agent);s=reduce(s,Event.Back);check(!s.agent&&s.route==work)
        s=reduce(s,Event.Back);check(s.route==chat)
        s=reduce(s,Event.Forget(work));s=reduce(s,Event.SwitchMode(Mode.WORK));check(s.route==Route(Mode.WORK)&&work !in s.views)
        val openHistory=DrawerSwipe.candidate(null,10f,320,36f,true)
        val openFiles=DrawerSwipe.candidate(null,310f,320,36f,true)
        check(openHistory==DrawerSwipe.Action.OPEN_START&&openFiles==DrawerSwipe.Action.OPEN_FILES)
        check(DrawerSwipe.accepts(openHistory!!,100f,8f,48f,false)&&DrawerSwipe.accepts(openFiles!!,-100f,8f,48f,false))
        check(DrawerSwipe.accepts(DrawerSwipe.Action.CLOSE_FILES,100f,5f,48f,false))
        check(DrawerSwipe.accepts(DrawerSwipe.Action.CLOSE_START,-100f,5f,48f,false))
        check(!DrawerSwipe.accepts(DrawerSwipe.Action.CLOSE_FILES,40f,95f,48f,false))
        println("PASS 2 — opposite swipes, editor guard, Back and deletion")
    }
}
