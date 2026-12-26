#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${SPARK_ARCH_UI_JAR:-../spark_refactor_audit/out/work/app.jar}")"
S=app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-arch-ui-check.XXXXXX")"; trap 'rm -rf "$OUT"' EXIT
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$APP"
compile(){ java -XX:ActiveProcessorCount=2 -XX:-UsePerfData -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" "$@"; }
run(){ java -cp "$OUT/check.jar:$CP" "dev.lumen.chat.$1Kt"; }
if [[ "${1:-}" == "--baseline" ]]; then
    compile qa/arch_ui_alarm_baseline.kt -d "$OUT/check.jar"
    if run Arch_ui_alarm_baseline >"$OUT/baseline.log" 2>&1 || ! grep -F 'BASELINE reproduces loss' "$OUT/baseline.log"; then
        cat "$OUT/baseline.log";exit 1
    fi
    exit 0
fi

cat >"$OUT/context.kt" <<'KOTLIN'
package android.content
class Context
KOTLIN
cat >"$OUT/clock.kt" <<'KOTLIN'
package android.os
object SystemClock{var now=1000L;@JvmStatic fun uptimeMillis()=now}
KOTLIN
cat >"$OUT/interpolator.kt" <<'KOTLIN'
package android.animation
interface TimeInterpolator
KOTLIN
cat >"$OUT/path.kt" <<'KOTLIN'
package android.view.animation
class PathInterpolator(a:Float,b:Float,c:Float,d:Float):android.animation.TimeInterpolator
KOTLIN
cat >"$OUT/view.kt" <<'KOTLIN'
package android.view
import android.animation.TimeInterpolator
import android.content.Context
interface ViewParent
class MotionEvent(val actionMasked:Int){
    companion object{const val ACTION_DOWN=0;const val ACTION_UP=1;const val ACTION_CANCEL=3}
}
class ViewTreeObserver{
    interface OnPreDrawListener{fun onPreDraw():Boolean}
    private val callbacks=mutableListOf<OnPreDrawListener>()
    val isAlive=true
    fun addOnPreDrawListener(listener:OnPreDrawListener){callbacks.add(listener)}
    fun removeOnPreDrawListener(listener:OnPreDrawListener){callbacks.remove(listener)}
    fun count()=callbacks.size
    fun draw(){callbacks.toList().forEach{it.onPreDraw()}}
}
open class View(val context:Context){
    interface OnAttachStateChangeListener{
        fun onViewAttachedToWindow(v:View)
        fun onViewDetachedFromWindow(v:View)
    }
    companion object{const val IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS=4}
    var parent:ViewParent?=null
    var height=0
    var top=0
    var scrollY=0
    var isAttachedToWindow=true
    var isLaidOut=true
    var isLayoutRequested=false
    var isClickable=false
    var alpha=1f
    var translationX=0f
    var importantForAccessibility=0
    val viewTreeObserver=ViewTreeObserver()
    private val attachListeners=mutableListOf<OnAttachStateChangeListener>()
    private val posted=mutableListOf<Runnable>()
    private val animator=ViewPropertyAnimator(this)
    fun addOnAttachStateChangeListener(l:OnAttachStateChangeListener){attachListeners.add(l)}
    fun removeOnAttachStateChangeListener(l:OnAttachStateChangeListener){attachListeners.remove(l)}
    fun listenerCount()=attachListeners.size
    fun detach(){isAttachedToWindow=false;attachListeners.toList().forEach{it.onViewDetachedFromWindow(this)}}
    fun attach(){isAttachedToWindow=true;attachListeners.toList().forEach{it.onViewAttachedToWindow(this)}}
    fun postInvalidateOnAnimation(){}
    open fun dispatchTouchEvent(e:MotionEvent)=false
    open fun canScrollVertically(direction:Int)=false
    open fun scrollTo(x:Int,y:Int){scrollY=y}
    fun post(r:Runnable):Boolean{posted.add(r);return true}
    fun removeCallbacks(r:Runnable):Boolean=posted.remove(r)
    fun runPosted(){val old=posted.toList();posted.clear();old.forEach{it.run()}}
    fun animate()=animator
}
open class ViewGroup(c:Context):View(c),ViewParent{
    open class LayoutParams(val width:Int,val height:Int)
    private val children=mutableListOf<View>()
    val childCount get()=children.size
    fun getChildAt(i:Int)=children.getOrNull(i)
    fun indexOfChild(v:View)=children.indexOf(v)
    fun addView(v:View)=addView(v,children.size,LayoutParams(-1,-1))
    fun addView(v:View,index:Int,params:LayoutParams){check(v.parent==null);children.add(index,v);v.parent=this;v.attach()}
    fun removeView(v:View){if(children.remove(v)){v.parent=null;v.detach()}}
}
class ViewPropertyAnimator(private val v:View){
    private var a:Float?=null;private var x:Float?=null;private var end:Runnable?=null
    fun alpha(a:Float)=apply{this.a=a}
    fun translationX(x:Float)=apply{this.x=x}
    fun setDuration(ms:Long)=this
    fun setInterpolator(i:TimeInterpolator)=this
    fun withEndAction(r:Runnable)=apply{end=r}
    fun start(){}
    fun cancel(){a=null;x=null;end=null}
    fun complete(){a?.let{v.alpha=it};x?.let{v.translationX=it};val callback=end;cancel();callback?.run()}
}
KOTLIN
cat >"$OUT/widgets.kt" <<'KOTLIN'
package android.widget
import android.content.Context
import android.view.ViewGroup
open class LinearLayout(c:Context):ViewGroup(c)
open class FrameLayout(c:Context):ViewGroup(c){
    class LayoutParams(w:Int,h:Int):ViewGroup.LayoutParams(w,h)
}
open class ScrollView(c:Context):FrameLayout(c){
    var smoothCalls=0
    override fun canScrollVertically(direction:Int)=direction==1&&scrollY<(getChildAt(0)?.height?:0)-height
    override fun scrollTo(x:Int,y:Int){scrollY=y.coerceIn(0,((getChildAt(0)?.height?:0)-height).coerceAtLeast(0))}
    fun smoothScrollTo(x:Int,y:Int){smoothCalls++;scrollTo(x,y)}
}
KOTLIN
OVERLAY=("$S"/{AlarmLedger,WorkHostPolicy,SparkConversationViewport,SparkModeBodyMount}.kt)
if [[ "${1:-}" == "--jar" ]];then OVERLAY=();fi
compile qa/arch_ui_{alarm,work_route,viewport}.kt "$OUT"/*.kt "${OVERLAY[@]}" -d "$OUT/check.jar"
run Arch_ui_alarm
run Arch_ui_work_route
run Arch_ui_viewport
python3 - <<'PY2'
from pathlib import Path
p=Path('app/src/main/java/dev/lumen/chat')
m=(p/'MainActivity.kt').read_text();w=(p/'WorkActivity.kt').read_text();a=(p/'SparkAlarms.kt').read_text()
assert 'conversationViewport.scrollEnd(smooth,automatic)' in m and 'conversationViewport.clear()' in m
assert 'modeBodyMount.mount(host,incoming,appBody,drawer==null)' in m
assert 'WorkHostPolicy.InitialLoad.RETRY_TARGET' in w and 'loadMissingTarget(checkNotNull(retry))' in w
assert 'if(revision!=targetLookup.revision)return@main' in w and 'if(ticket!=null&&!targetLookup.finish(ticket))return@main' in w
assert 'if(awaitingLocalTarget&&page=="detail")return' in w and 'targetFailure?.let' in w
assert 'if(expiry){SparkAlarms.expireUndelivered(context,id,at);return@Thread}' in a
assert 'preserveQueuedDelivery=intent.action==Intent.ACTION_BOOT_COMPLETED' in a
print('PASS source integration: explicit cold Work retry, target failure and observer fencing; viewport/native root delegated; silent expiry cannot start playback')
PY2
