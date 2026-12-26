package dev.lumen.chat

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.ScrollView
import android.widget.LinearLayout

/** Observes touches without consuming gestures of code, widgets, or editors. */
internal class SparkConversationScroll(context:Context):ScrollView(context){
    private val follow=ChatFollowGate()
    val touchEpoch:Long get()=follow.epoch
    override fun dispatchTouchEvent(event:MotionEvent):Boolean{
        val touch=when(event.actionMasked){
            MotionEvent.ACTION_DOWN->ChatFollowGate.Touch.DOWN
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->ChatFollowGate.Touch.END
            else->ChatFollowGate.Touch.MOVE
        }
        follow.touch(touch,SystemClock.uptimeMillis())
        return super.dispatchTouchEvent(event)
    }
    fun canFollow(epoch:Long,priorY:Int)=follow.canFollow(epoch,priorY,scrollY,SystemClock.uptimeMillis())
}

/**
 * View-only scroll ownership. It cannot change a chat, draft, or server
 * request. Exact current chat/view plus touch epoch authorize a deferred
 * scroll after layout. Both pending callbacks have explicit cancellation.
 */
internal class SparkConversationViewport(
    private val currentView:()->ScrollView?,
    private val currentContent:()->LinearLayout?,
    private val currentChatId:()->String?,
    private val inChat:()->Boolean,
    private val endThreshold:()->Int,
    private val motionOn:()->Boolean,
    private val recentTrailToggle:()->Long?,
    private val jumpChanged:()->Unit
){
    private val messageReadStarts=linkedMapOf<String,View>()
    private data class PendingReadRestore(val view:ScrollView,val anchor:SparkNavigation.ScrollAnchor,val touchEpoch:Long?)
    private var queuedReadRestore:PendingReadRestore?=null
    private var queuedAutomaticFollow:Pair<ScrollView,Any>?=null
    private var cancelReadLayout:(()->Unit)?=null
    private var cancelFollowLayout:(()->Unit)?=null

    fun clearMessageStarts(){messageReadStarts.clear()}
    fun recordMessageStart(id:String,view:View){messageReadStarts[id]=view}
    private fun pendingReadAnchor(view:ScrollView):SparkNavigation.ScrollAnchor?=
        queuedReadRestore?.takeIf{it.view===view&&it.touchEpoch==(view as? SparkConversationScroll)?.touchEpoch}?.anchor
    fun readAnchor(view:ScrollView):SparkNavigation.ScrollAnchor{
        pendingReadAnchor(view)?.let{return it}
        val y=view.scrollY
        val following=atBottom()
        val boundary=messageReadStarts.entries.lastOrNull{(_,child)->child.parent===currentContent()&&child.top<=y}
        return SparkNavigation.ScrollAnchor(itemId=boundary?.key,
            offsetPx=boundary?.let{y-it.value.top}?:0,absoluteY=y,followingEnd=following)
    }
    fun atBottom():Boolean=currentView()?.let{
        pendingReadAnchor(it)?.followingEnd ?:(!it.canScrollVertically(1)||
            ((it.getChildAt(0)?.height?:0)-it.height-it.scrollY)<endThreshold())
    }?:true
    fun cancelFollow(){
        queuedAutomaticFollow=null
        cancelFollowLayout?.invoke();cancelFollowLayout=null
    }
    private fun cancelRead(){
        queuedReadRestore=null
        cancelReadLayout?.invoke();cancelReadLayout=null
    }
    fun clear(){cancelFollow();cancelRead();clearMessageStarts()}

    /** A post alone may run before layout, when ScrollView clamps to the
     * previous height. Wait for actual measured child layout, then remove the
     * listener. Detach/cancellation also releases the listener immediately. */
    private fun afterThreadLayout(view:ScrollView,abandon:()->Unit={},ready:()->Unit):()->Unit{
        val originalObserver=view.viewTreeObserver
        val listener=object:ViewTreeObserver.OnPreDrawListener,View.OnAttachStateChangeListener{
            private var finished=false
            fun dispose():Boolean{
                if(finished)return false
                finished=true
                if(originalObserver.isAlive)originalObserver.removeOnPreDrawListener(this)
                val current=view.viewTreeObserver
                if(current!==originalObserver&&current.isAlive)current.removeOnPreDrawListener(this)
                view.removeOnAttachStateChangeListener(this)
                return true
            }
            override fun onPreDraw():Boolean{
                if(finished||!view.isAttachedToWindow)return true
                val child=view.getChildAt(0)
                if(!view.isLaidOut||view.height<=0||child==null||!child.isLaidOut||view.isLayoutRequested||child.isLayoutRequested)return true
                if(dispose())ready();return true
            }
            override fun onViewAttachedToWindow(v:View)=Unit
            override fun onViewDetachedFromWindow(v:View){if(dispose())abandon()}
        }
        view.addOnAttachStateChangeListener(listener)
        originalObserver.addOnPreDrawListener(listener)
        view.postInvalidateOnAnimation()
        return {if(listener.dispose())abandon()}
    }
    fun restoreReadAnchor(view:ScrollView,chatId:String,anchor:SparkNavigation.ScrollAnchor){
        cancelRead();cancelFollow()
        val request=PendingReadRestore(view,anchor,(view as? SparkConversationScroll)?.touchEpoch)
        queuedReadRestore=request
        cancelReadLayout=afterThreadLayout(view,abandon={
            if(queuedReadRestore===request){queuedReadRestore=null;cancelReadLayout=null}
        }){
            if(queuedReadRestore!==request)return@afterThreadLayout
            queuedReadRestore=null;cancelReadLayout=null
            if(inChat()&&currentView()===view&&currentChatId()==chatId&&
                (view as? SparkConversationScroll)?.touchEpoch==request.touchEpoch){
                val child=anchor.itemId?.let{messageReadStarts[it]}?.takeIf{it.parent===currentContent()&&it.isLaidOut}
                val restored=child?.let{it.top+anchor.offsetPx}?:anchor.absoluteY
                view.scrollTo(0,restored.coerceAtLeast(0));jumpChanged()
            }
        }
    }
    fun scrollEnd(smooth:Boolean=false,automatic:Boolean=false){
        val view=currentView()?:return
        val target=currentChatId()?:return
        val tracked=view as? SparkConversationScroll
        val epoch=tracked?.touchEpoch?:0L
        val priorY=view.scrollY
        val ticket=Any()
        if(automatic){
            val stepTap=recentTrailToggle()
            if(stepTap!=null&&SystemClock.uptimeMillis()-stepTap in 0L..350L)return
            if(queuedReadRestore?.view===view||queuedAutomaticFollow?.first===view)return
        }else cancelRead()
        cancelFollow()
        queuedAutomaticFollow=view to ticket
        cancelFollowLayout=afterThreadLayout(view,abandon={
            if(queuedAutomaticFollow?.second===ticket){queuedAutomaticFollow=null;cancelFollowLayout=null}
        }){
            if(queuedAutomaticFollow?.second!==ticket)return@afterThreadLayout
            queuedAutomaticFollow=null;cancelFollowLayout=null
            if(!inChat()||currentView()!==view||currentChatId()!=target||!view.isAttachedToWindow)return@afterThreadLayout
            if((tracked!=null&&tracked.touchEpoch!=epoch)||(automatic&&tracked?.canFollow(epoch,priorY)==false)){jumpChanged();return@afterThreadLayout}
            val y=((view.getChildAt(0)?.height?:0)-view.height).coerceAtLeast(0)
            if(smooth&&motionOn())view.smoothScrollTo(0,y)else view.scrollTo(0,y)
            jumpChanged()
        }
    }
}
