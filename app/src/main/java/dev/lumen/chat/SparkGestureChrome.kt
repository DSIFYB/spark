package dev.lumen.chat

import android.content.Context
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Non-interactive descendants paint the title/hint. Only the single native
 * focusable/clickable pad participates in touch navigation and accessibility. */
internal class SparkGesturePad(
    context:Context,
    private val surface:SparkGestureNavigation.Surface,
    private val destination:SparkGestureNavigation.Destination,
    private val onAction:(SparkGestureNavigation.Action)->Boolean,
    onMenu:()->Unit
):FrameLayout(context){
    private val density=context.resources.displayMetrics.density
    private val accessibility=context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    private var startX=0f
    private var startY=0f
    private var gesture:SparkGestureNavigation.SwipeSession?=null
    var onPreview:((SparkGestureNavigation.Preview?)->Unit)?=null
    private var shown:SparkGestureNavigation.Preview?=null
    private fun show(next:SparkGestureNavigation.Preview?){
        if(shown!=next){shown=next;onPreview?.invoke(next)}
    }
    var swipesEnabled=false
        set(value){if(field!=value)cancelForGeometry();field=value}
    fun cancelForGeometry(){gesture?.cancel();isPressed=false;show(null)}
    init{
        minimumHeight=(SparkGestureNavigation.TAP_DP*density+.5f).toInt()
        descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS
        isFocusable=true;isClickable=true
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
        setOnClickListener{onMenu()}
    }
    private fun reset(){gesture=null;isPressed=false;show(null)}
    override fun onTouchEvent(event:MotionEvent):Boolean{
        // A TalkBack double-tap/keyboard activation is the normal native
        // click. Do not steal touch-exploration gestures from accessibility.
        if(accessibility?.isTouchExplorationEnabled==true){if(gesture!=null)reset();return super.onTouchEvent(event)}
        if(!isEnabled){reset();return false}
        when(event.actionMasked){
            MotionEvent.ACTION_DOWN->{
                reset();startX=event.x;startY=event.y
                gesture=SparkGestureNavigation.SwipeSession(surface,destination,
                    layoutDirection==View.LAYOUT_DIRECTION_RTL,swipesEnabled,
                    ViewConfiguration.get(context).scaledTouchSlop/density)
                if(event.pointerCount!=1)gesture?.cancel()
                isPressed=gesture?.tapEligible==true
            }
            MotionEvent.ACTION_MOVE->{
                if(event.pointerCount!=1)gesture?.cancel()
                else {
                    val dx=(event.x-startX)/density;val dy=(event.y-startY)/density
                    gesture?.move(dx,dy)
                    show(gesture?.preview(dx,dy))
                }
                if(gesture?.tapEligible!=true)isPressed=false
            }
            MotionEvent.ACTION_POINTER_DOWN,MotionEvent.ACTION_POINTER_UP->{
                gesture?.cancel();isPressed=false;show(null)
            }
            MotionEvent.ACTION_UP->{
                if(event.pointerCount!=1)gesture?.cancel()
                val action=gesture?.finish((event.x-startX)/density,(event.y-startY)/density,
                    event.x>=0f&&event.x<width&&event.y>=0f&&event.y<height)
                reset()
                if(action==SparkGestureNavigation.Action.MENU)performClick()
                else if(action!=null&&isAttachedToWindow){
                    val hapticTarget=rootView
                    if(onAction(action))hapticTarget.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
            MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_OUTSIDE->reset()
        }
        return true
    }
    override fun performClick():Boolean=super.performClick()
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        if(w!=oldw||h!=oldh)cancelForGeometry()
        super.onSizeChanged(w,h,oldw,oldh)
    }
    override fun onVisibilityChanged(changedView:View,visibility:Int){
        if(visibility!=View.VISIBLE)reset()
        super.onVisibilityChanged(changedView,visibility)
    }
    override fun onDetachedFromWindow(){reset();super.onDetachedFromWindow()}
    override fun onInitializeAccessibilityNodeInfo(info:AccessibilityNodeInfo){
        super.onInitializeAccessibilityNodeInfo(info)
        info.className="android.widget.Button"
        // The pad's labelled click opens all real actions, including a way
        // back to ordinary buttons; gestures are never mandatory.
    }
}

/** Real measured width, independent of screenWidthDp/fontScale. On a
 * particularly narrow multi-window lane, taps still work and swipes disable
 * instead of gaining an unsafe system-edge start. */
internal class SparkGestureLane(context:Context,private val pad:SparkGesturePad):LinearLayout(context){
    private val dp=context.resources.displayMetrics.density
    private fun px(value:Int)=(value*dp+.5f).toInt()
    private var observedSystemEdge=0
    private var previousWidth=0
    private var previousInset=0
    @Suppress("DEPRECATION")
    private fun systemEdge(insets:WindowInsets?):Int=
        if(Build.VERSION.SDK_INT>=29&&insets!=null)maxOf(insets.systemGestureInsets.left,insets.systemGestureInsets.right)else 0
    init{
        orientation=VERTICAL;gravity=Gravity.CENTER
        addView(pad,LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.WRAP_CONTENT))
    }
    override fun onApplyWindowInsets(insets:WindowInsets):WindowInsets{
        val edge=systemEdge(insets)
        if(edge!=observedSystemEdge){
            observedSystemEdge=edge;pad.swipesEnabled=false;pad.cancelForGeometry();requestLayout()
        }
        // Never set gesture-exclusion rectangles or consume system insets.
        return super.onApplyWindowInsets(insets)
    }
    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
        val width=if(View.MeasureSpec.getMode(widthMeasureSpec)==View.MeasureSpec.UNSPECIFIED)
            context.resources.displayMetrics.widthPixels else View.MeasureSpec.getSize(widthMeasureSpec)
        val edge=maxOf(px(SparkGestureNavigation.EDGE_DP),observedSystemEdge,systemEdge(rootWindowInsets))
        val lane=SparkGestureNavigation.lane(width,edge,px(SparkGestureNavigation.TAP_DP))
        if(paddingStart!=lane.inset||paddingEnd!=lane.inset)
            setPaddingRelative(lane.inset,paddingTop,lane.inset,paddingBottom)
        super.onMeasure(widthMeasureSpec,heightMeasureSpec)
        if(previousWidth!=measuredWidth||previousInset!=lane.inset)pad.cancelForGeometry()
        previousWidth=measuredWidth;previousInset=lane.inset
        val measured=SparkGestureNavigation.lane(measuredWidth,edge,px(SparkGestureNavigation.TAP_DP))
        pad.swipesEnabled=lane.safeForSwipes&&measured.safeForSwipes&&measured.inset==lane.inset
    }
}
