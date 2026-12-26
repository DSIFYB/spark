package dev.lumen.chat

import android.content.Context
import android.graphics.Rect
import android.icu.text.BreakIterator
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.TextView
import java.util.Locale

/** UI-only preference. It is not in ChatSettings, provider payloads, or history. */
internal object ReplyRevealPreferences {
    private const val PREFS="spark_reply_reveal_beta"
    private const val ENABLED="enabled"
    private const val SPEED="speed"
    private fun prefs(context:Context)=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
    fun enabled(context:Context)=runCatching{prefs(context).getBoolean(ENABLED,false)}.getOrDefault(false)
    fun speed(context:Context)=ReplyRevealSpeed.fromId(runCatching{prefs(context).getString(SPEED,null)}.getOrNull())
    fun setEnabled(context:Context,value:Boolean){prefs(context).edit().putBoolean(ENABLED,value).apply()}
    fun setSpeed(context:Context,value:ReplyRevealSpeed){prefs(context).edit().putString(SPEED,value.id).apply()}
    fun motionAllowed(context:Context):Boolean=
        android.animation.ValueAnimator.areAnimatorsEnabled()&&
            (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.isTouchExplorationEnabled!=true
}

internal fun newAndroidReplyReveal():SmoothReplyReveal {
    val breaks=BreakIterator.getCharacterInstance(Locale.ROOT)
    var current:String?=null
    return SmoothReplyReveal { text,at->
        if(current!==text){breaks.setText(text);current=text}
        if(breaks.isBoundary(at))at else breaks.following(at).takeIf{it!=BreakIterator.DONE}?:text.length
    }
}

/** Optional presentation of a FINAL, already saved, styled text paragraph.
 * Network and draft reconciliation have finished before this method runs.
 * A detached/hidden view immediately abandons its local animation. */
internal fun animateSavedReplyParagraph(view:TextView,body:CharSequence,reveal:SmoothReplyReveal,speed:ReplyRevealSpeed,
                                        allowed:()->Boolean,follow:(()->Unit)?=null){
    val full=body.toString()
    if(!full.startsWith(reveal.shownText())||!allowed())return
    // Reuse the live reveal and its absolute deadline, even when a final
    // snapshot arrived immediately after a large streaming chunk.
    val initial=reveal.project(full,SystemClock.uptimeMillis(),speed)
    if(initial>=full.length)return
    val rect=Rect()
    var last=initial
    var finished=false
    val frames=object:Runnable, View.OnAttachStateChangeListener{
        private fun finish(){
            if(finished)return
            finished=true
            view.removeCallbacks(this)
            view.removeOnAttachStateChangeListener(this)
            view.text=body
            view.setTextIsSelectable(true)
        }
        override fun run(){
            if(!view.isAttachedToWindow||!view.isShown||!view.getLocalVisibleRect(rect)||!allowed()){
                finish();return
            }
            // Snapshot scroll affinity before mutating this TextView's size.
            // MainActivity schedules only a guarded follow-to-end.
            val through=reveal.project(full,SystemClock.uptimeMillis(),speed)
            if(through!=last){
                follow?.invoke()
                if(through>=full.length){finish();return}
                view.text=body.subSequence(0,through);last=through
            }
            view.postDelayed(this,48L)
        }
        override fun onViewAttachedToWindow(v:View)=Unit
        override fun onViewDetachedFromWindow(v:View)=finish()
    }
    view.setTextIsSelectable(false)
    view.text=body.subSequence(0,initial)
    view.addOnAttachStateChangeListener(frames)
    view.postDelayed(frames,48L)
}
