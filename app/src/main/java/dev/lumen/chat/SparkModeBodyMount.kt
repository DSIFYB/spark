package dev.lumen.chat

import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout

/** Owns only the two real conversation roots and their short transition.
 * The host still owns navigation, request state and accessibility of drawers. */
internal class SparkModeBodyMount(private val motionOn:()->Boolean,private val dp:(Int)->Int){
    var direction=0
    private var serial=0L
    private class Motion(val outgoing:View,val incoming:View,val clickable:Boolean,val importance:Int){
        var detach:View.OnAttachStateChangeListener?=null
        var firstFrame:Runnable?=null
    }
    private var transition:Motion?=null

    fun finish(){
        val motion=transition?:return
        transition=null;serial++
        motion.detach?.let(motion.incoming::removeOnAttachStateChangeListener)
        motion.firstFrame?.let(motion.incoming::removeCallbacks)
        motion.detach=null;motion.firstFrame=null
        motion.outgoing.animate().cancel();motion.incoming.animate().cancel()
        (motion.outgoing.parent as? ViewGroup)?.removeView(motion.outgoing)
        motion.outgoing.alpha=1f;motion.outgoing.translationX=0f
        motion.outgoing.importantForAccessibility=motion.importance
        motion.incoming.alpha=1f;motion.incoming.translationX=0f;motion.incoming.isClickable=motion.clickable
    }

    fun mount(host:FrameLayout,incoming:View,previous:View?,canAnimate:Boolean){
        val old=previous?.takeIf{it.parent===host}
        if(old===incoming){direction=0;return}
        finish()
        val requestedDirection=direction;direction=0
        (incoming.parent as? ViewGroup)?.removeView(incoming)
        val duration=SparkModeMotion.duration(requestedDirection,motionOn(),old!=null&&host.isAttachedToWindow&&canAnimate)
        if(duration<=0L||old==null){
            old?.let{host.removeView(it)}
            host.addView(incoming,0,FrameLayout.LayoutParams(-1,-1));return
        }
        val wasClickable=incoming.isClickable;val importance=old.importantForAccessibility
        old.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        incoming.isClickable=true;incoming.alpha=0f;incoming.translationX=dp(4).toFloat()*requestedDirection
        host.addView(incoming,(host.indexOfChild(old)+1).coerceIn(0,host.childCount),FrameLayout.LayoutParams(-1,-1))
        val motion=Motion(old,incoming,wasClickable,importance);transition=motion
        val token=++serial
        motion.detach=object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View)=Unit
            override fun onViewDetachedFromWindow(v:View){if(transition===motion)finish()}
        }.also(incoming::addOnAttachStateChangeListener)
        val firstFrame=Runnable{
            if(serial!=token||transition!==motion)return@Runnable
            motion.firstFrame=null
            // A detach before the first frame must not retain old roots or
            // leave the incoming root transparent on the next attachment.
            if(!incoming.isAttachedToWindow||!motionOn()){finish();return@Runnable}
            val easing=PathInterpolator(.22f,.75f,.2f,1f)
            old.animate().alpha(.2f).setDuration(duration).setInterpolator(easing).start()
            incoming.animate().alpha(1f).translationX(0f).setDuration(duration).setInterpolator(easing).withEndAction{
                if(serial==token&&transition===motion)finish()
            }.start()
        }
        motion.firstFrame=firstFrame
        if(!incoming.post(firstFrame))finish()
    }
}
