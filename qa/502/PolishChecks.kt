package dev.lumen.chat

import dev.lumen.chat.SparkGestureNavigation.Action
import dev.lumen.chat.SparkGestureNavigation.Destination
import dev.lumen.chat.SparkGestureNavigation.Surface

fun main() {
    var count=0
    for(w in listOf(320,360,411))for(d in listOf(1,2,3))for(inset in listOf(20,40,64)){
        val lane=SparkGestureNavigation.lane(w*d,maxOf(40,inset)*d,48*d)
        check(lane.safeForSwipes&&lane.inset>=maxOf(40,inset)*d&&w*d-2*lane.inset>=48*d);count++
    }
    for(rtl in listOf(false,true))for(dest in Destination.entries)for(surface in Surface.entries){
        fun session()=SparkGestureNavigation.SwipeSession(surface,dest,rtl,true,8f)
        fun checkDrag(dx:Float,dy:Float,action:Action?){
            val s=session()
            s.move(dx/2,dy/2)
            val a=s.preview(dx/2,dy/2);check(a?.action==action&&a?.ready!=true)
            s.move(dx,dy);val b=s.preview(dx,dy);check(b?.action==action&&(action==null||b?.ready==true))
            check(s.finish(dx,dy,false)==action);check(s.finish(dx,dy,false)==null)
            val cancelled=session();cancelled.move(dx,dy);cancelled.cancel()
            check(cancelled.preview(dx,dy)==null&&cancelled.finish(dx,dy,true)==null)
            val retreat=session();retreat.move(dx,dy);retreat.move(dx/3,dy/3)
            check(retreat.finish(dx/3,dy/3,true)==null);count++
        }
        checkDrag(0f,60f,when(surface){Surface.HEADER->Action.HISTORY;Surface.SHEET->Action.DISMISS;else->null})
        checkDrag(0f,-60f,if(surface==Surface.DOCK)Action.FILES else null)
        checkDrag((if((dest==Destination.CHAT)!=rtl)-60f else 60f),0f,if(surface==Surface.SHEET)null else if(dest==Destination.CHAT)Action.AGENT else Action.CHAT)
        check(session().finish(0f,0f,true)==Action.MENU)
    }
    println("PASS $count safe lane sizes and directional preview/release/cancel/retreat cases")
    val html="<!DOCTYPE html><html lang='ru'><body><canvas></canvas><script>void 0</script></body></html>"
    val ticks=96.toChar().toString().repeat(3);val fence="${ticks}html\n$html\n$ticks"
    for(q in listOf("интерактивную пирамиду 3д","интерактивная 3D-пирамида","interactive 3D cube","Интерактивный конус!")){
        val history=listOf(ChatMessage("user",q))
        check(ChatCapabilities.spatialRequest(q)&&ChatCapabilities.shouldPresentWidget(history))
        check(ChatCapabilities.prepare(history).last().text.contains("one-finger"))
        check(InteractiveReply.single("Вот результат:\n$fence")?.code==html)
    }
    for(q in listOf("дай исходник интерактивной пирамиды 3д","что такое интерактивная пирамида","переведи «интерактивную пирамиду 3д»","без интерактива","interactive 3D pyramid code only")){
        check(!ChatCapabilities.spatialRequest(q));check(!ChatCapabilities.shouldPresentWidget(listOf(ChatMessage("user",q))))
    }
    check(InteractiveReply.single("$fence\n$fence")==null)
    check(InteractiveReply.single(fence.substringBeforeLast("\n"))==null)
    check(InteractiveReply.single(fence.replace("</html>",""))==null)
    check(InteractiveReply.single(fence.replace("<script>","<script src='https://invalid.invalid/test'>"))==null)
    check(InteractiveReply.single(fence.replace("<canvas>","<iframe src='https://invalid.invalid/'></iframe><canvas>"))==null)
    println("PASS explicit RU/EN intent, prompt, source-only/definition/quote/negative, incomplete, duplicate, foreign-script/frame rejection")
    val source=("1234567890\n").repeat(2048)
    check(SourceExcerpt.fold("x") == null)
    check(SourceExcerpt.fold(source)!!.lines().size==7&&SourceExcerpt.fold(source)!!.length<source.length)
    check(SourceExcerpt.fold("a".repeat(559)+"😀"+"x".repeat(5))!!.dropLast(1).length==559)
    println("PASS source excerpt bounded lines/code units, surrogate integrity")
}
