package dev.lumen.chat

import dev.lumen.chat.SparkGestureNavigation.Action
import dev.lumen.chat.SparkGestureNavigation.Destination
import dev.lumen.chat.SparkGestureNavigation.Surface

private fun session(surface:Surface=Surface.HEADER,destination:Destination=Destination.CHAT,
                    rtl:Boolean=false,safe:Boolean=true,slop:Float=8f)=
    SparkGestureNavigation.SwipeSession(surface,destination,rtl,safe,slop)

fun main(){
    // Opt-in affects only durable Chat/Agent. Work/Settings and temporary
    // conversations retain the previous access/explicit leave controls.
    for(pref in listOf(false,true))for(chat in listOf(false,true))for(temp in listOf(false,true))
        check(SparkGestureNavigation.enabled(pref,chat,temp)==(pref&&chat&&!temp))
    for(width in listOf(320,411))for(density in listOf(1,2,3))for(systemEdge in listOf(20,40,56)){
        val pixels=width*density;val guard=maxOf(40,systemEdge)*density
        val lane=SparkGestureNavigation.lane(pixels,guard,48*density)
        check(lane.safeForSwipes&&lane.inset>=guard)
        check(pixels-2*lane.inset>=48*density)
    }
    for(width in listOf(0,30,70,120,127)){
        val lane=SparkGestureNavigation.lane(width,40,48)
        check(!lane.safeForSwipes&&lane.inset>=0)
        if(width>=48)check(width-2*lane.inset>=48)
    }
    check(SparkGestureNavigation.lane(128,40,48).safeForSwipes)
    check(!SparkGestureNavigation.lane(320,150,48).safeForSwipes)
    println("PASS 1 opt-in, Chat/Agent-only, temporary fallback, real-width 320/411 and larger system-edge guard")

    for(surface in listOf(Surface.HEADER,Surface.DOCK)){
        check(session(surface,Destination.CHAT).finish(-60f,0f,false)==Action.AGENT)
        check(session(surface,Destination.AGENT).finish(60f,0f,false)==Action.CHAT)
        check(session(surface,Destination.CHAT).finish(60f,0f,false)==null)
        check(session(surface,Destination.AGENT).finish(-60f,0f,false)==null)
        check(session(surface,Destination.CHAT,rtl=true).finish(60f,0f,false)==Action.AGENT)
        check(session(surface,Destination.AGENT,rtl=true).finish(-60f,0f,false)==Action.CHAT)
        check(session(surface).finish(-47f,0f,false)==null)
        check(session(surface).finish(-48f,0f,false)==Action.AGENT)
        check(session(surface).finish(-48f,30f,false)==null)
        check(session(surface).finish(-70f,60f,false)==null)
        check(session(surface).finish(3f,-3f,true)==Action.MENU)
        check(session(surface).finish(3f,-3f,false)==null)
        check(session(surface,safe=false).finish(-95f,0f,false)==null)
        check(session(surface,safe=false).finish(0f,0f,true)==Action.MENU)
    }
    check(session(Surface.HEADER).finish(0f,60f,false)==Action.HISTORY)
    check(session(Surface.HEADER).finish(0f,-60f,false)==null)
    check(session(Surface.DOCK).finish(0f,-60f,false)==Action.FILES)
    check(session(Surface.DOCK).finish(0f,60f,false)==null)
    println("PASS 2 deliberate mode/history/files directions, RTL, threshold, diagonals, tap fallback")

    val reordered=session()
    reordered.move(-35f,0f)
    reordered.move(4f,50f)
    check(reordered.finish(-80f,0f,false)==null)
    val reversed=session()
    reversed.move(30f,0f);reversed.move(-35f,0f)
    check(reversed.finish(-75f,0f,false)==null)
    val dragBack=session()
    dragBack.move(-30f,0f)
    check(dragBack.finish(1f,0f,true)==null)
    val diagonal=session()
    diagonal.move(-30f,25f)
    check(diagonal.finish(-90f,0f,false)==null)
    val transient=session()
    transient.move(-9f,8f);transient.move(-20f,4f)
    check(transient.finish(-68f,3f,false)==Action.AGENT)
    val cancel=session()
    cancel.move(-55f,0f);cancel.cancel()
    check(cancel.finish(-99f,0f,false)==null&&cancel.finish(0f,0f,true)==null)
    val single=session()
    check(single.finish(-60f,0f,false)==Action.AGENT)
    check(single.finish(-80f,0f,false)==null)
    for(bad in listOf(Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY)){
        check(session().finish(bad,0f,true)==null)
        check(session().finish(0f,bad,true)==null)
    }
    val tooNarrow=session(safe=false)
    tooNarrow.move(12f,0f);check(tooNarrow.finish(0f,0f,true)==null)
    println("PASS 3 irreversible cancellation, axis/direction lock, no click after drag, one UP result")

    for(d in Destination.entries){
        val menu=SparkGestureNavigation.menu(d)
        check(menu.toSet().size==menu.size)
        check(menu.containsAll(listOf(SparkGestureNavigation.Menu.HISTORY,SparkGestureNavigation.Menu.FILES,
            SparkGestureNavigation.Menu.NEW_CHAT,SparkGestureNavigation.Menu.PROJECTS,SparkGestureNavigation.Menu.SETTINGS,
            SparkGestureNavigation.Menu.NORMAL_CHROME)))
        check((SparkGestureNavigation.Menu.AGENT in menu)==(d==Destination.CHAT))
        check((SparkGestureNavigation.Menu.CHAT in menu)==(d==Destination.AGENT))
        check((SparkGestureNavigation.Menu.AGENT_MEMORY in menu)==(d==Destination.AGENT))
    }
    println("PASS 4 all alternate native menu actions, Agent memory, restore normal buttons")
}
