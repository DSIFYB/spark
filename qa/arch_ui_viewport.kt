package dev.lumen.chat

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** Drive the actual viewport/mount methods against controllable pre-draw,
 * detach and animator callbacks. No framework rendering is simulated. */
fun main(){
    val c=Context()
    val scroll=SparkConversationScroll(c).apply{height=200}
    val story=LinearLayout(c).apply{height=1500;isLaidOut=false}
    val marker=View(c).apply{top=400}
    story.addView(marker);scroll.addView(story)
    var shown:ScrollView?=scroll;var chat="chat-a";var inChat=true;var motion=true
    var changed=0;var trail:Long?=null
    val viewport=SparkConversationViewport({shown},{story},{chat},{inChat},{56},{motion},{trail},{changed++})
    viewport.recordMessageStart("m",marker)
    scroll.scrollTo(0,100)
    val anchor=SparkNavigation.ScrollAnchor("m",12,88,false)
    viewport.restoreReadAnchor(scroll,"chat-a",anchor)
    viewport.scrollEnd(automatic=true)
    check(scroll.viewTreeObserver.count()==1&&viewport.readAnchor(scroll)==anchor)
    scroll.viewTreeObserver.draw()
    check(scroll.scrollY==100&&scroll.viewTreeObserver.count()==1)
    story.isLaidOut=true;scroll.viewTreeObserver.draw()
    check(scroll.scrollY==412&&changed==1&&scroll.viewTreeObserver.count()==0)
    check(viewport.readAnchor(scroll).itemId=="m"&&viewport.readAnchor(scroll).offsetPx==12)

    viewport.restoreReadAnchor(scroll,"chat-a",anchor.copy(offsetPx=64))
    viewport.scrollEnd()
    check(scroll.viewTreeObserver.count()==1)
    scroll.viewTreeObserver.draw()
    check(scroll.scrollY==1300&&changed==2)
    scroll.scrollTo(0,100)
    viewport.scrollEnd(automatic=true);viewport.scrollEnd(automatic=true)
    check(scroll.viewTreeObserver.count()==1)
    scroll.dispatchTouchEvent(MotionEvent(MotionEvent.ACTION_DOWN))
    scroll.scrollTo(0,70)
    scroll.dispatchTouchEvent(MotionEvent(MotionEvent.ACTION_UP))
    scroll.viewTreeObserver.draw()
    check(scroll.scrollY==70)
    SystemClock.now+=500
    trail=SystemClock.now
    viewport.scrollEnd(automatic=true)
    check(scroll.viewTreeObserver.count()==0)
    trail=null
    viewport.restoreReadAnchor(scroll,"chat-a",anchor)
    chat="chat-b";scroll.viewTreeObserver.draw()
    check(scroll.scrollY==70)
    chat="chat-a";viewport.restoreReadAnchor(scroll,"chat-a",anchor)
    scroll.detach()
    check(scroll.viewTreeObserver.count()==0&&scroll.listenerCount()==0)
    scroll.attach();viewport.restoreReadAnchor(scroll,"chat-a",anchor)
    viewport.clear()
    check(scroll.viewTreeObserver.count()==0&&scroll.listenerCount()==0)
    motion=false;viewport.scrollEnd(smooth=true);scroll.viewTreeObserver.draw()
    check(scroll.scrollY==1300&&scroll.smoothCalls==0)
    println("PASS actual viewport waits for child layout and semantic offset, coalesces follow, obeys touch/route/reduced motion, releases stale callbacks on detach/clear")

    val host=FrameLayout(c)
    val one=View(c);val two=View(c);val three=View(c)
    one.importantForAccessibility=7;host.addView(one)
    motion=true
    val mount=SparkModeBodyMount({motion},{it})
    mount.direction=1;mount.mount(host,two,one,true)
    check(host.childCount==2&&two.alpha==0f&&one.importantForAccessibility==View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
    two.runPosted();two.animate().complete()
    check(host.childCount==1&&host.getChildAt(0)===two&&one.importantForAccessibility==7&&two.alpha==1f&&!two.isClickable)
    mount.direction=-1;mount.mount(host,three,two,true)
    check(host.childCount==2)
    three.detach();three.runPosted()
    check(host.childCount==1&&three.alpha==1f&&!three.isClickable)
    three.attach();motion=false
    mount.direction=1;mount.mount(host,one,three,true)
    check(host.childCount==1&&host.getChildAt(0)===one&&one.alpha==1f)
    println("PASS actual mode-body controller restores native root/accessibility after animation, detach and reduced-motion route changes")
}
