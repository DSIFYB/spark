package dev.lumen.chat

import kotlin.math.abs

/** Direction-only swipe policy. A horizontal drag must beat the vertical axis
 * decisively; normal conversation, code, document and widget gestures remain
 * native. The OS may reserve the physical outermost edge for Back. */
internal object DrawerSwipe {
    enum class Action { OPEN_FILES, OPEN_START, CLOSE_START, CLOSE_FILES }
    fun candidate(side:Action?,x:Float,width:Int,edge:Float,chat:Boolean,rtl:Boolean=false):Action? {
        side?.let{return it}
        if(!chat||width<=0||x<0f||x>width)return null
        if(x>=(width-edge).coerceAtLeast(0f))return Action.OPEN_FILES
        if(x<=edge.coerceAtMost(width.toFloat()))return Action.OPEN_START.takeUnless{rtl}
        return null
    }
    fun accepts(action:Action,dx:Float,dy:Float,threshold:Float,rtl:Boolean):Boolean{
        if(!dx.isFinite()||!dy.isFinite()||abs(dx)<threshold||abs(dx)<=abs(dy)*1.6f)return false
        return when(action){
            Action.OPEN_FILES -> dx<0f
            Action.OPEN_START -> if(rtl)dx<0f else dx>0f
            Action.CLOSE_FILES -> dx>0f
            Action.CLOSE_START -> if(rtl)dx>0f else dx<0f
        }
    }
}
