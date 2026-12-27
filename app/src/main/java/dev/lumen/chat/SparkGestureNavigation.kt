package dev.lumen.chat

import kotlin.math.abs
import kotlin.math.min

/**
 * Gesture-first chrome owns only its two dedicated lanes. There is deliberately
 * no recognizer over the conversation, composer, WebView or system Back edges.
 * Coordinates are density-independent after the native view performs conversion.
 */
internal object SparkGestureNavigation {
    const val PREFERENCE = "spark_gesture_navigation"
    const val EDGE_DP = 40
    const val TAP_DP = 48
    const val SWIPE_DP = 48f
    private const val DOMINANCE = 1.6f

    enum class Surface { HEADER, DOCK, SHEET }
    enum class Destination { CHAT, AGENT }
    enum class Action { CHAT, AGENT, HISTORY, FILES, MENU, DISMISS }
    data class Preview(val action:Action,val ready:Boolean)
    enum class Menu { CHAT, AGENT, HISTORY, FILES, NEW_CHAT, PROJECTS, AGENT_MEMORY, SETTINGS, NORMAL_CHROME }
    data class Lane(val inset:Int,val safeForSwipes:Boolean)

    // Ephemeral conversations have explicit leave/close controls: a swipe
    // must not accidentally retire their local draft or cancel their request.
    fun enabled(preference:Boolean,chatPage:Boolean,temporary:Boolean):Boolean =
        preference&&chatPage&&!temporary

    fun lane(width:Int,edge:Int,target:Int):Lane {
        val w=width.coerceAtLeast(0)
        val e=edge.coerceAtLeast(0)
        val t=target.coerceAtLeast(1)
        val inset=min(e,((w-t)/2).coerceAtLeast(0))
        return Lane(inset,e>0&&w.toLong()>=e.toLong()*2L+t)
    }

    /** The tap menu never depends on performing a gesture or on font scale. */
    fun menu(destination:Destination):List<Menu> = buildList {
        add(if(destination==Destination.AGENT)Menu.CHAT else Menu.AGENT)
        add(Menu.HISTORY);add(Menu.FILES);add(Menu.NEW_CHAT);add(Menu.PROJECTS)
        if(destination==Destination.AGENT)add(Menu.AGENT_MEMORY)
        add(Menu.SETTINGS);add(Menu.NORMAL_CHROME)
    }

    /**
     * One session per ACTION_DOWN; direction locks only after touch slop.
     * Moving beyond touch slop permanently disqualifies a tap. Diagonal,
     * reversed, multi-pointer/cancelled or too-short drags do nothing.
     */
    class SwipeSession(
        private val surface:Surface,private val destination:Destination,
        private val rtl:Boolean,private val swipesEnabled:Boolean,slop:Float
    ){
        private enum class Axis { X,Y }
        private val slop=slop.takeIf{it.isFinite()&&it>0f}?.coerceIn(4f,24f)?:8f
        private var axis:Axis?=null
        private var direction=0
        private var moved=false
        private var rejected=false
        private var finished=false
        val tapEligible:Boolean get()=!moved&&!rejected&&!finished
        fun cancel(){rejected=true}
        fun move(dx:Float,dy:Float){
            if(rejected||finished)return
            if(!dx.isFinite()||!dy.isFinite()){cancel();return}
            val x=abs(dx);val y=abs(dy)
            if(maxOf(x,y)<slop)return
            moved=true
            if(!swipesEnabled){cancel();return}
            val next=when{
                x>y*DOMINANCE->Axis.X
                y>x*DOMINANCE->Axis.Y
                else->null
            }
            if(next==null){
                // Small ambiguous movements may settle onto an axis; a
                // deliberate diagonal never converts into another gesture.
                if(maxOf(x,y)>=slop*2f)cancel()
                return
            }
            val sign=if((if(next==Axis.X)dx else dy)>0f)1 else -1
            if(axis==null){axis=next;direction=sign}
            else if(axis!=next||direction!=sign)cancel()
        }
        /** Preview is advisory only. Crossing the threshold never commits an action. */
        fun preview(dx:Float,dy:Float):Preview? {
            if(finished||rejected||!moved||!dx.isFinite()||!dy.isFinite())return null
            val x=abs(dx);val y=abs(dy)
            val action=when(axis){
                Axis.X->{
                    if(surface==Surface.SHEET||x<=y*DOMINANCE||direction!=(if(dx>0f)1 else -1))return null
                    val logical=if(rtl)-dx else dx
                    when{
                        destination==Destination.CHAT&&logical<0f->Action.AGENT
                        destination==Destination.AGENT&&logical>0f->Action.CHAT
                        else->return null
                    }
                }
                Axis.Y->{
                    if(y<=x*DOMINANCE||direction!=(if(dy>0f)1 else -1))return null
                    when{
                        surface==Surface.HEADER&&dy>0f->Action.HISTORY
                        surface==Surface.DOCK&&dy<0f->Action.FILES
                        surface==Surface.SHEET&&dy>0f->Action.DISMISS
                        else->return null
                    }
                }
                null->return null
            }
            return Preview(action,maxOf(x,y)>=SWIPE_DP)
        }
        fun finish(dx:Float,dy:Float,inside:Boolean):Action?{
            if(finished)return null
            move(dx,dy)
            val action=if(tapEligible&&inside)Action.MENU else preview(dx,dy)?.takeIf{it.ready}?.action
            finished=true
            return action
        }
    }
}
