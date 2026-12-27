package dev.lumen.chat

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.min
import kotlin.math.roundToInt

/** Pure motion timings and transitions; no network, timers or view dependencies here. */
internal object MascotMotion {
    const val PERIOD_MS=2200L
    const val MAX_SCALE=1.08f
    const val MAX_SQUASH=.075f
    const val BODY_RESERVE=1.17f
    const val LIFT_DP=8.2f
    const val SHIFT_DP=4.7f
    const val MAX_TILT_DEGREES=9f
    const val TILT_RESERVE=1.17f
    // Vector has generous transparent outer margin. Fit the actual visible ink,
    // not the full 108dp viewport, so a 46dp header is recognisable.
    const val INK_LEFT=19f
    const val INK_RIGHT=94f
    const val INK_TOP=16f
    const val INK_BOTTOM=94f
    const val VIEWPORT=108f
    const val TOUCH_SETTLE_MS=620L

    data class DragOffset(val x:Float=0f,val y:Float=0f)
    data class MotionBounds(val horizontal:Float,val vertical:Float)

    /** The hero has a little more room for playful drag. Small headers retain
     * the 2.1.2 ink fit; nav/profile icons never acquire interactive movement. */
    fun bounds(width:Float,height:Float,density:Float,playful:Boolean):MotionBounds {
        val spacious=playful&&min(width,height)>=72f*density
        return MotionBounds(
            min((if(spacious)13f else SHIFT_DP)*density,width*(if(spacious).12f else .075f)),
            min((if(spacious)13f else LIFT_DP)*density,height*(if(spacious).12f else .10f))
        )
    }

    private fun unit(value:Float)=if(value.isFinite())value.coerceIn(-1f,1f) else 0f

    /** Resist the finger a little, but follow it within the measured bounds. */
    fun dragOffset(dx:Float,dy:Float,bounds:MotionBounds):DragOffset = DragOffset(
        unit(if(bounds.horizontal>0f)dx*.68f/bounds.horizontal else 0f),
        unit(if(bounds.vertical>0f)dy*.68f/bounds.vertical else 0f)
    )

    /** Normalized release velocity; a fast fling never escapes the viewport. */
    fun dragVelocity(pxPerSecondX:Float,pxPerSecondY:Float,bounds:MotionBounds):DragOffset = DragOffset(
        unit(if(bounds.horizontal>0f)pxPerSecondX/(8f*bounds.horizontal)else 0f),
        unit(if(bounds.vertical>0f)pxPerSecondY/(8f*bounds.vertical)else 0f)
    )

    /** Bounded damped return, preserving the release position exactly. No physics
     * engine, independent timer, loop, or screen-level movement. One short spring
     * crosses center, lightly overshoots, and ends at precisely zero. */
    fun settle(offset:DragOffset,velocity:DragOffset,phase:Float):DragOffset{
        if(!phase.isFinite()||phase>=1f)return DragOffset()
        val t=phase.coerceIn(0f,1f)
        if(t==0f)return DragOffset(unit(offset.x),unit(offset.y))
        val damping=(1f-t)*(1f-t)*(1f-t)
        val angle=2.6*PI*t
        val spring=cos(angle).toFloat()
        val carry=sin(angle).toFloat()*.72f
        return DragOffset(unit(damping*(unit(offset.x)*spring+unit(velocity.x)*carry)),
            unit(damping*(unit(offset.y)*spring+unit(velocity.y)*carry)))
    }

    /** Rotation and squash are bounded by the same fit envelope as active poses. */
    fun dragPose(offset:DragOffset):Pose{
        val x=unit(offset.x);val y=unit(offset.y)
        return Pose(scale=1f+.04f*abs(y),leftBlink=.19f*abs(y),rightBlink=.19f*abs(y),
            eyeBiasY=.65f*y,tiltDegrees=8.5f*x,squash=.064f*y)
    }

    fun touchEligible(enabled:Boolean,animated:Boolean,state:SparkMascotView.State,current:Clip?):Boolean=
        enabled&&animated&&!active(state)&&current !in setOf(Clip.COMPLETE,Clip.ERROR,Clip.SETTLE)

    /** Fractional visible-width/height fit, with fixed allowance for the full
     * motion envelope. Keeping this invariant across poses prevents layout jumps. */
    fun fitInk(width:Float,height:Float,lateralCap:Float,verticalCap:Float):Float {
        if(width<=0f||height<=0f)return 0f
        val safeW=(width-2f*lateralCap-2f).coerceAtLeast(0f)
        val safeH=(height-2f*verticalCap-2f).coerceAtLeast(0f)
        return min(safeW/((INK_RIGHT-INK_LEFT)*BODY_RESERVE*TILT_RESERVE),
            safeH/((INK_BOTTOM-INK_TOP)*BODY_RESERVE*TILT_RESERVE))
    }

    /** Three subtle activity dots on the body. This encodes activity only
     * (no token count, invented percentage or model reasoning). No extra timer. */
    fun activityDotAlpha(index:Int,phase:Float,animated:Boolean):Int {
        if(!animated||!phase.isFinite())return 116
        val local=(phase-index*.22f+1f)%1f
        return (76f+110f*beat(local)).roundToInt().coerceIn(76,186)
    }
    const val MIN_IDLE_DELAY_MS=4000L
    const val MAX_IDLE_DELAY_MS=6500L
    const val TERMINAL_LAYOUT_GRACE_MS=1200L
    const val ACK_LAYOUT_GRACE_MS=600L
    const val ATTENTION_COOLDOWN_MS=1800L

    enum class Clip(val durationMs:Long,val repeats:Boolean=false){
        IDLE_BLINK(620), INPUT_GLANCE(440), SEND_ACK(420),
        FOCUS_IN(450), PREPARE_LOOP(2700,true), WORK_LOOP(PERIOD_MS,true),
        SETTLE(440), COMPLETE(760), ERROR(520)
    }
    data class Pose(val scale:Float=1f,val liftDp:Float=0f,val leftBlink:Float=0f,val rightBlink:Float=0f,
                    val eyeBiasY:Float=0f,val tiltDegrees:Float=0f,val shiftDp:Float=0f,val squash:Float=0f)
    val STILL=Pose()

    fun active(state:SparkMascotView.State)=state==SparkMascotView.State.PREPARING||state==SparkMascotView.State.WORKING
    fun loop(state:SparkMascotView.State):Clip=if(state==SparkMascotView.State.PREPARING)Clip.PREPARE_LOOP else Clip.WORK_LOOP
    fun eligible(attached:Boolean,visible:Boolean,reduced:Boolean,systemEnabled:Boolean)=
        attached&&visible&&!reduced&&systemEnabled

    /** These states are explicitly verified terminal events from the caller, not
     * a guess based on an idle header or a historical assistant message. */
    fun terminal(state:SparkMascotView.State):Clip?=when(state){
        SparkMascotView.State.COMPLETED->Clip.COMPLETE
        SparkMascotView.State.ERROR->Clip.ERROR
        else->null
    }

    /** Do not celebrate a historical/initial READY or ordinary cancellation. */
    fun transition(previous:SparkMascotView.State,next:SparkMascotView.State,visible:Boolean):Clip?{
        if(!visible||previous==next)return null
        return when{
            active(next)&&!active(previous)->Clip.FOCUS_IN
            active(previous)&&terminal(next)!=null->terminal(next)
            active(previous)&&next==SparkMascotView.State.READY->Clip.SETTLE
            else->null
        }
    }

    /** Reactions never change operational state. A terminal pose has priority, focus
     * only at rest, and a send ACK only during an actually active request. */
    fun reaction(action:SparkMascotView.UserAction,state:SparkMascotView.State,current:Clip?,
                 attentionReady:Boolean,verifiedNewMessage:Boolean):Clip?{
        if(current in setOf(Clip.COMPLETE,Clip.ERROR,Clip.SETTLE))return null
        return when(action){
            SparkMascotView.UserAction.INPUT_FOCUS,SparkMascotView.UserAction.COMPOSING_STARTED ->
                if(!active(state)&&attentionReady&&current!=Clip.INPUT_GLANCE)Clip.INPUT_GLANCE else null
            SparkMascotView.UserAction.MESSAGE_ACCEPTED ->
                if(active(state)&&verifiedNewMessage)Clip.SEND_ACK else null
        }
    }

    /** Stagger the short idle blinks between visible mascot instances, without randomness. */
    fun idleDelay(seed:Int,serial:Int):Long=MIN_IDLE_DELAY_MS+
        Math.floorMod(seed.toLong()*31L+serial.toLong()*1379L,MAX_IDLE_DELAY_MS-MIN_IDLE_DELAY_MS+1)

    fun beat(phase:Float):Float {
        if(!phase.isFinite())return 0f
        return ((1.0-cos(2.0*PI*phase.coerceIn(0f,1f)))*.5).toFloat().coerceIn(0f,1f)
    }
    private fun smooth(t:Float):Float=t.coerceIn(0f,1f).let{it*it*(3f-2f*it)}
    private fun blink(t:Float):Float=when{
        t<=0f||t>=1f->0f
        t<.40f->smooth(t/.40f)
        t<=.54f->1f
        else->smooth((1f-t)/.46f)
    }
    fun pose(clip:Clip?,phase:Float,cycle:Int=0):Pose{
        if(clip==null||!phase.isFinite())return STILL
        val t=phase.coerceIn(0f,1f)
        if(t==0f||t==1f)return STILL
        val wave=beat(t)
        return when(clip){
            Clip.IDLE_BLINK -> Pose(1f+.025f*wave,1.7f*wave,blink(t),blink(t),tiltDegrees=3.0f*wave,shiftDp=.8f*wave,squash=.018f*wave)
            // A small downward glance toward the composer, not gaze tracking or
            // reading text. Bias only closes the top of the original eye cutouts.
            Clip.INPUT_GLANCE -> {
                val focus=when{t<.34f->smooth(t/.34f);t<.66f->1f;else->smooth((1f-t)/.34f)}
                Pose(1f+.035f*focus,-1.2f*focus,.45f*focus,.38f*focus,.94f*focus,6.6f*focus,2.4f*focus,.038f*focus)
            }
            // User message durably accepted: a small nod/upward glance, distinctly
            // shorter and smaller than confirmed task completion.
            Clip.SEND_ACK -> {
                val up=if(t<=.68f)beat(t/.68f) else 0f
                val settle=if(t>=.68f)beat((t-.68f)/.32f) else 0f
                Pose(1f+.045f*up-.009f*settle,5.3f*up-.8f*settle,.32f*up,.32f*up,-.72f*up,-7.8f*up+2f*settle,-3.3f*up+1.6f*settle,-.038f*up+.038f*settle)
            }
            Clip.FOCUS_IN -> Pose(1f+.045f*wave,3.7f*wave,.48f*wave,.48f*wave,tiltDegrees=-5.0f*wave,shiftDp=-2.2f*wave,squash=-.033f*wave)
            Clip.PREPARE_LOOP,Clip.WORK_LOOP -> {
                val working=clip==Clip.WORK_LOOP
                // One short natural blink in every second breathing cycle, otherwise
                // the eyes narrow only a little while the actual operation runs.
                val focus=(if(working).13f else .10f)*wave
                val close=if(cycle%2==1)blink((t-.67f)/.12f) else 0f
                val eye=focus+(1f-focus)*close
                // Whole-body anticipation, lift, and return: lateral sway reverses
                // inside each cycle; no screen jump or structural layout changes.
                val sway=kotlin.math.sin(2.0*PI*t).toFloat()
                val prepareLean=wave // anticipatory crouch and lean stay on one side
                val bodySway=if(working)sway else prepareLean
                Pose(
                    1f+(if(working).075f else -.019f)*wave,
                    (if(working)7.9f else -1.2f)*wave,
                    eye,eye,
                    eyeBiasY=if(working)0f else .5f*wave,
                    tiltDegrees=(if(working)8.5f else 7.5f)*bodySway,
                    shiftDp=(if(working)4.6f else 4.5f)*bodySway,
                    squash=(if(working).071f else .062f)*bodySway
                )
            }
            // Generic READY (including stopped/cancelled) is neutral, never success.
            Clip.SETTLE -> Pose(1f-.012f*wave,-.75f*wave,.27f*wave,.27f*wave,tiltDegrees=2.2f*wave,squash=.025f*wave)
            Clip.COMPLETE -> {
                val hop=if(t<=.68f)beat(t/.68f) else 0f
                val settle=if(t>=.68f)beat((t-.68f)/.32f) else 0f
                Pose(1f+.078f*hop-.012f*settle,8.2f*hop-.9f*settle,.67f*hop,.67f*hop,tiltDegrees=-9.0f*hop+2.8f*settle,shiftDp=-4.5f*hop+1.2f*settle,squash=-.073f*hop+.055f*settle)
            }
            // Restrained dip and briefly softened eyes. No flashing or alarm animation.
            Clip.ERROR -> {
                // Dip followed by a restrained head/body shake, not a hop.
                val shake=sin(4.0*PI*t).toFloat()*wave
                Pose(1f-.018f*wave,-1.3f*wave,.40f*wave,.40f*wave,
                    tiltDegrees=(7.1f*wave+1.6f*shake).coerceIn(-MAX_TILT_DEGREES,MAX_TILT_DEGREES),
                    shiftDp=3.2f*wave+1.1f*shake,squash=.062f*wave)
            }
        }
    }
}

/** Pure per-view event gate. Consume only after all visibility/state checks have
 * passed (or a fresh verified-commit acknowledgement has been queued). */
internal class MascotReactionGate {
    private var lastAttentionAt:Long?=null
    private val accepted=ArrayDeque<Long>()
    fun attentionReady(now:Long):Boolean=lastAttentionAt?.let{now>=it&&now-it>=MascotMotion.ATTENTION_COOLDOWN_MS}?:true
    fun newAcknowledgement(eventId:Long?):Boolean=eventId!=null&&eventId !in accepted
    fun claimAttention(now:Long):Boolean{
        if(!attentionReady(now))return false
        lastAttentionAt=now;return true
    }
    fun claimAcknowledgement(eventId:Long?):Boolean{
        if(!newAcknowledgement(eventId))return false
        accepted.addLast(eventId!!)
        if(accepted.size>16)accepted.removeFirst()
        return true
    }
}

/**
 * Draws the approved v3 side-facing mascot: softly rounded tips and subtle inset shading.
 * The recognisable silhouette and two eye holes are retained; all motion is a
 * small, coordinated transform of the whole body.
 * Eye-lid overlays fill only the two existing transparent cutouts with matching ink.
 *
 * PREPARING/WORKING must reflect real activity. READY means neutral/rest (including
 * cancellations); COMPLETED and ERROR are optional explicit, verified terminal events.
 * Only explicit verified terminal events can play success/error. A newly constructed
 * header may receive such an event before its first layout, with a short one-use grace.
 * Resting mascots have a brief blink/tilt after 4–6.5 seconds; no idle frame loop.
 * react(INPUT_FOCUS/COMPOSING_STARTED) uses a user interaction, never text or gaze
 * data. react(MESSAGE_ACCEPTED,jobId) is reserved for a durably committed user turn.
 * Reactions are short local visuals; they never replace actual preparation/work state.
 */
internal class SparkMascotView(context:Context,
    variant:SparkMascotVariant=SparkMascotPreferences.current(context),
    fullBody:Boolean=false):View(context) {
    enum class State { IDLE, PREPARING, WORKING, READY, COMPLETED, ERROR }
    enum class UserAction { INPUT_FOCUS, COMPOSING_STARTED, MESSAGE_ACCEPTED }

    private val density=resources.displayMetrics.density
    private val dayMascot:Drawable?=run{
        val id=resources.getIdentifier("spark_mascot","drawable",context.packageName)
        if(id==0)null else runCatching{context.getDrawable(id)?.mutate()}.getOrNull()
    }
    private val nightMascot:Drawable?=run{
        val id=resources.getIdentifier("spark_mascot_dark","drawable",context.packageName)
        if(id==0)null else runCatching{context.getDrawable(id)?.mutate()}.getOrNull()
    }
    private val mascot:Drawable? get()=if(darkMode)nightMascot?:dayMascot else dayMascot
    private class AlternateRender(val bitmap:android.graphics.Bitmap,fullBody:Boolean){
        val source=SparkAlternateMascotLayout.source(fullBody)
        val rect=Rect(source.left,source.top,source.right,source.bottom)
        val destination=RectF()
        val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }
    private val alternate=if(variant==SparkMascotVariant.ANIME_C)
        SparkAlternateMascotArtwork.load(context)?.let{AlternateRender(it,fullBody)} else null
    val isAlternateArtwork:Boolean get()=alternate!=null
    private val hasArtwork:Boolean get()=isAlternateArtwork||mascot!=null
    // These are exactly the two holes in spark_mascot.xml (viewport 108 x 108).
    // Only the eyelid overlay uses these paths; the silhouette is still the VectorDrawable.
    private val leftEye=Path().apply{
        moveTo(54.2f,56.9f)
        cubicTo(53.8f,52.9f,56.9f,50.7f,60.7f,51.8f)
        cubicTo(65.3f,53f,68.1f,59.7f,66.7f,65.6f)
        cubicTo(65.9f,69.6f,62.9f,71.2f,59.4f,69.4f)
        cubicTo(55.8f,67.3f,54.4f,61.8f,54.2f,56.9f);close()
    }
    private val rightEye=Path().apply{
        moveTo(77.3f,55f)
        cubicTo(78.3f,51.8f,80.4f,51.4f,82.4f,53f)
        cubicTo(85.1f,55.2f,86.1f,61.3f,84.9f,65f)
        cubicTo(83.8f,68.3f,81.6f,68.7f,79.6f,66.8f)
        cubicTo(77.4f,64.7f,76.4f,58.4f,77.3f,55f);close()
    }
    private val leftBounds=RectF().also{leftEye.computeBounds(it,true)}
    private val rightBounds=RectF().also{rightEye.computeBounds(it,true)}
    private val eyeInk=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.rgb(34,36,39)}
    private var state=State.IDLE
    private var reducedMotion=false
    private var darkMode=false
    private var decorative=true
    // Opt in only on the Agent identity/hero. Navigation and profile icons
    // remain entirely decorative and do not intercept their parent actions.
    private var playfulTouchEnabled=false
    private var touchPointerId=-1
    private var touchDownX=0f
    private var touchDownY=0f
    private var touchMoved=false
    private val touchSlop=ViewConfiguration.get(context).scaledTouchSlop
    private var touchTracker:VelocityTracker?=null
    private var touchOffset=MascotMotion.DragOffset()
    private var touchSpring:ValueAnimator?=null
    private fun touching()=touchPointerId!=-1||touchSpring!=null
    private var attached=false
    private var hasLaidOut=false
    private var aggregatedVisible=false
    private var pendingTerminal:MascotMotion.Clip?=null
    private var pendingTerminalUntil=0L
    private var pendingAck=false
    private var pendingAckUntil=0L
    private val reactionGate=MascotReactionGate()
    private var phase=0f
    private var cycle=0
    private var clip:MascotMotion.Clip?=null
    private var animator:ValueAnimator?=null
    private var observedTree:ViewTreeObserver?=null
    private val visibleRect=Rect()
    private val idleSeed=System.identityHashCode(this)
    private var idleSerial=0
    private var idleScheduled=false
    private val idleTask=Runnable {
        idleScheduled=false
        if(shouldAnimate()&&!MascotMotion.active(state)&&idleSizeAllowed()&&animator==null)
            startAnimation(MascotMotion.Clip.IDLE_BLINK)
    }
    private val scrollListener=ViewTreeObserver.OnScrollChangedListener{reconcileAnimation()}
    private val layoutListener=ViewTreeObserver.OnGlobalLayoutListener{reconcileAnimation()}

    init{
        isClickable=false;isFocusable=false
        accessibilityLiveRegion=ACCESSIBILITY_LIVE_REGION_NONE
        updateAccessibility();setWillNotDraw(false)
    }

    /** Idempotent: a streamed token or UI refresh must not restart any animation. */
    fun setState(value:State){
        if(state==value)return
        stopTouch()
        val previous=state
        val entry=MascotMotion.transition(previous,value,shouldAnimate())
        val preserveAck=MascotMotion.active(previous)&&MascotMotion.active(value)&&
            (pendingAck||clip==MascotMotion.Clip.SEND_ACK&&animator!=null)
        state=value
        clearPendingTerminal()
        if(!MascotMotion.active(value))clearPendingAck()
        // The real operation may advance PREPARING -> WORKING while the brief send
        // acknowledgement plays. Keep the actual new state and finish the one-shot;
        // it then resumes the appropriate activity loop.
        if(!preserveAck){cancelIdle();stopAnimation()}
        updateAccessibility();reconcileAnimation(entry);invalidate()
    }

    /** Trigger only a meaningful user interaction in the current visible Agent.
     * No text, keyboard content, camera, gaze, API or semantic input is consumed.
     * MESSAGE_ACCEPTED requires the stable id of the actually committed turn. */
    fun react(action:UserAction,eventId:Long?=null):Boolean{
        val now=SystemClock.uptimeMillis()
        val attentionReady=reactionGate.attentionReady(now)
        val verifiedNew=reactionGate.newAcknowledgement(eventId)
        if(pendingTerminal!=null||touching())return false
        val reaction=MascotMotion.reaction(action,state,clip,attentionReady,verifiedNew)?:return false
        if(reaction==MascotMotion.Clip.INPUT_GLANCE){
            // Input focus and first composing event share one cooldown; hidden or
            // offscreen focus never queues a delayed animation.
            if(!shouldAnimate())return false
            if(!reactionGate.claimAttention(now))return false
            startAnimation(reaction)
            return true
        }
        if(shouldAnimate()){
            if(!reactionGate.claimAcknowledgement(eventId))return false
            clearPendingAck()
            startAnimation(reaction)
            return true
        }
        if(!hasLaidOut&&!reducedMotion&&ValueAnimator.areAnimatorsEnabled()&&
            (!attached||windowVisibility==VISIBLE)){
            // Header may be freshly rebuilt on commit. Consume this verified id
            // once on its first visible layout, never on a later reopen/scroll.
            if(!reactionGate.claimAcknowledgement(eventId))return false
            pendingAck=true;pendingAckUntil=now+MascotMotion.ACK_LAYOUT_GRACE_MS
            return true
        }
        return false
    }

    /** Consume one verified completion/error event from the currently observed Agent
     * request. Unlike a historical state assignment, this explicitly authorizes a
     * one-shot clip on a freshly rebuilt header. Duplicate same-state calls do nothing. */
    fun playVerifiedTerminal(value:State){
        val terminal=MascotMotion.terminal(value)?:return
        if(state==value)return
        val visible=shouldAnimate()
        stopTouch()
        state=value
        clearPendingTerminal();clearPendingAck();cancelIdle();stopAnimation()
        if(!visible&&!hasLaidOut&&!reducedMotion&&ValueAnimator.areAnimatorsEnabled()){
            // Permit ONLY this just-created header's first visible layout, never a
            // delayed celebration on a laid-out or detached historical view.
            pendingTerminal=terminal
            pendingTerminalUntil=SystemClock.uptimeMillis()+MascotMotion.TERMINAL_LAYOUT_GRACE_MS
        }
        updateAccessibility();reconcileAnimation(if(visible)terminal else null);invalidate()
    }

    fun setReducedMotion(value:Boolean){
        if(reducedMotion==value)return
        reducedMotion=value
        if(value){clearPendingTerminal();clearPendingAck();stopTouch()}
        reconcileAnimation();invalidate()
    }

    fun setDarkMode(value:Boolean){
        if(darkMode==value)return
        darkMode=value
        eyeInk.color=if(value)Color.rgb(240,241,242) else Color.rgb(34,36,39)
        // Each theme has the same path and an appropriate secondary tone.
        // Fall back to tinting only if the night vector is unavailable.
        if(value&&nightMascot==null)dayMascot?.setTint(eyeInk.color) else dayMascot?.setTintList(null)
        invalidate()
    }

    /** Optional local visual interaction; never changes agent state or sends
     * a request. Reduced motion disables the decorative gesture entirely. */
    fun setPlayfulTouchEnabled(value:Boolean){
        if(playfulTouchEnabled==value)return
        playfulTouchEnabled=value
        if(!value)stopTouch()
        reconcileAnimation();invalidate()
    }

    private fun motionBounds():MascotMotion.MotionBounds{
        val w=(width-paddingLeft-paddingRight).toFloat();val h=(height-paddingTop-paddingBottom).toFloat()
        return if(isAlternateArtwork)SparkAlternateMascotLayout.bounds(w,h,density)
            else MascotMotion.bounds(w,h,density,playfulTouchEnabled)
    }

    private fun releasePointer(){
        val hadPointer=touchPointerId!=-1
        touchPointerId=-1
        touchTracker?.recycle();touchTracker=null
        if(hadPointer)parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun stopTouch(){
        val redraw=touching()||touchOffset!=MascotMotion.DragOffset()
        releasePointer()
        val spring=touchSpring
        touchSpring=null
        spring?.removeAllUpdateListeners();spring?.removeAllListeners();spring?.cancel()
        touchOffset=MascotMotion.DragOffset()
        if(redraw)invalidate()
    }

    private fun startTouchSpring(velocity:MascotMotion.DragOffset){
        if(!MascotMotion.touchEligible(playfulTouchEnabled,shouldAnimate(),state,clip)){
            stopTouch();reconcileAnimation();return
        }
        val release=touchOffset
        releasePointer()
        val spring=ValueAnimator.ofFloat(0f,1f).apply {
            duration=MascotMotion.TOUCH_SETTLE_MS
            interpolator=LinearInterpolator()
            addUpdateListener{
                if(!shouldAnimate()){reconcileAnimation()}
                else{touchOffset=MascotMotion.settle(release,velocity,it.animatedValue as Float);invalidate()}
            }
            addListener(object:AnimatorListenerAdapter(){
                override fun onAnimationEnd(animation:Animator){
                    if(touchSpring!==animation)return
                    touchSpring=null;touchOffset=MascotMotion.DragOffset()
                    invalidate();reconcileAnimation()
                }
            })
        }
        touchSpring=spring
        spring.start()
    }

    override fun onTouchEvent(event:MotionEvent):Boolean{
        if(event.actionMasked==MotionEvent.ACTION_DOWN){
            if(!MascotMotion.touchEligible(playfulTouchEnabled,shouldAnimate(),state,clip)||
                event.pointerCount!=1)return false
            // A second drag can catch the settling body at its current position.
            val caught=touchOffset
            stopTouch();stopAnimation();cancelIdle()
            touchOffset=caught
            touchPointerId=event.getPointerId(0)
            val bounds=motionBounds()
            touchDownX=event.x-caught.x*bounds.horizontal/.68f
            touchDownY=event.y-caught.y*bounds.vertical/.68f
            touchMoved=false
            touchTracker=VelocityTracker.obtain().also{it.addMovement(event)}
            parent?.requestDisallowInterceptTouchEvent(true)
            invalidate()
            return true
        }
        if(touchPointerId==-1)return false
        if(!MascotMotion.touchEligible(playfulTouchEnabled,shouldAnimate(),state,clip)){
            stopTouch();reconcileAnimation();return false
        }
        when(event.actionMasked){
            MotionEvent.ACTION_MOVE->{
                val index=event.findPointerIndex(touchPointerId)
                if(index<0){stopTouch();reconcileAnimation();return true}
                touchTracker?.addMovement(event)
                val dx=event.getX(index)-touchDownX
                val dy=event.getY(index)-touchDownY
                if(abs(dx)>touchSlop||abs(dy)>touchSlop)touchMoved=true
                touchOffset=MascotMotion.dragOffset(dx,dy,motionBounds());invalidate()
            }
            MotionEvent.ACTION_UP->{
                touchTracker?.addMovement(event)
                touchTracker?.computeCurrentVelocity(1000)
                val tracked=MascotMotion.dragVelocity(touchTracker?.getXVelocity(touchPointerId)?:0f,
                    touchTracker?.getYVelocity(touchPointerId)?:0f,motionBounds())
                // A gentle tap makes the character hop and return, without a click
                // action or operation-success semantics. A drag uses real velocity.
                if(!touchMoved)performClick()
                startTouchSpring(if(touchMoved)tracked else MascotMotion.DragOffset(0f,-1f))
            }
            MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN,MotionEvent.ACTION_POINTER_UP->{
                // Cancel on competing gestures rather than trapping the scroll.
                stopTouch();reconcileAnimation()
            }
        }
        return true
    }

    override fun performClick():Boolean{
        super.performClick()
        // This is a purely decorative reaction, not an actual control.
        return true
    }

    fun setDecorative(value:Boolean){
        if(decorative==value)return
        decorative=value;updateAccessibility()
    }

    private fun updateAccessibility(){
        importantForAccessibility=if(decorative)IMPORTANT_FOR_ACCESSIBILITY_NO else IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription=if(decorative)null else when(state){
            State.IDLE -> "Monolith"
            State.PREPARING -> "Spark готовит задачу"
            State.WORKING -> "Spark выполняет задачу"
            State.READY -> "Spark готов"
            State.COMPLETED -> "Spark завершил задачу"
            State.ERROR -> "Spark: задача завершилась ошибкой"
        }
        // Adjacent task status remains authoritative. Never announce animation frames.
    }

    private fun visibleNow():Boolean=attached&&aggregatedVisible&&windowVisibility==VISIBLE&&isShown&&
        width>0&&height>0&&getLocalVisibleRect(visibleRect)&&!visibleRect.isEmpty
    private fun idleSizeAllowed():Boolean=min(width-paddingLeft-paddingRight,height-paddingTop-paddingBottom)>=40f*density
    private fun shouldAnimate():Boolean=hasArtwork&&
        MascotMotion.eligible(attached,visibleNow(),reducedMotion,ValueAnimator.areAnimatorsEnabled())

    private fun watchViewport(){
        val current=viewTreeObserver
        if(observedTree===current&&current.isAlive)return
        unwatchViewport()
        if(current.isAlive){
            current.addOnScrollChangedListener(scrollListener)
            current.addOnGlobalLayoutListener(layoutListener)
            observedTree=current
        }
    }
    private fun unwatchViewport(){
        observedTree?.takeIf{it.isAlive}?.let{
            it.removeOnScrollChangedListener(scrollListener);it.removeOnGlobalLayoutListener(layoutListener)
        }
        observedTree=null
    }

    private fun scheduleIdle(){
        if(idleScheduled||animator!=null||touching()||MascotMotion.active(state)||!idleSizeAllowed()||!shouldAnimate())return
        // At most one delayed callback per resting visible mascot. No idle animator
        // or repeated invalidation between the brief idle clips.
        idleScheduled=postDelayed(idleTask,MascotMotion.idleDelay(idleSeed,idleSerial++))
    }
    private fun cancelIdle(){
        if(idleScheduled)removeCallbacks(idleTask)
        idleScheduled=false
    }

    private fun clearPendingTerminal(){
        pendingTerminal=null;pendingTerminalUntil=0L
    }

    private fun clearPendingAck(){
        pendingAck=false;pendingAckUntil=0L
    }

    private fun reconcileAnimation(entry:MascotMotion.Clip?=null){
        val watch=hasArtwork&&attached&&aggregatedVisible&&windowVisibility==VISIBLE&&!reducedMotion&&
            ValueAnimator.areAnimatorsEnabled()&&(MascotMotion.active(state)||idleSizeAllowed())
        if(watch)watchViewport()else unwatchViewport()
        // Scrolling can clip a View without changing its aggregated visibility.
        // Keep a viewport listener only when an animation may actually be visible.
        val now=SystemClock.uptimeMillis()
        if(pendingTerminal!=null&&(now>pendingTerminalUntil||reducedMotion||
                !ValueAnimator.areAnimatorsEnabled()||attached&&windowVisibility!=VISIBLE))clearPendingTerminal()
        if(pendingAck&&(now>pendingAckUntil||!MascotMotion.active(state)||reducedMotion||
                !ValueAnimator.areAnimatorsEnabled()||attached&&windowVisibility!=VISIBLE))clearPendingAck()
        if(!shouldAnimate()){cancelIdle();stopAnimation();stopTouch();return}
        val first=entry?:pendingTerminal?:if(pendingAck)MascotMotion.Clip.SEND_ACK else null
        clearPendingTerminal() // consume exactly once, even on repeated layout callbacks
        clearPendingAck()
        if(first!=null){
            stopTouch();cancelIdle();stopAnimation();startAnimation(first);return
        }
        if(touching())return
        if(MascotMotion.active(state)){
            cancelIdle()
            val desired=MascotMotion.loop(state)
            if(animator!=null&&(clip==desired||clip==MascotMotion.Clip.FOCUS_IN||clip==MascotMotion.Clip.SEND_ACK))return
            stopAnimation();startAnimation(desired)
        }else{
            // A one-shot idle blink or actual terminal/settle event is allowed to
            // finish; no continuously repeating animation is permitted at rest.
            if(animator!=null){
                if(clip?.repeats==true||clip==MascotMotion.Clip.FOCUS_IN||clip==MascotMotion.Clip.SEND_ACK)stopAnimation()
                else return
            }
            scheduleIdle()
        }
    }

    private fun startAnimation(value:MascotMotion.Clip){
        if(!shouldAnimate())return
        cancelIdle();stopAnimation()
        clip=value;phase=0f;cycle=0
        val next=ValueAnimator.ofFloat(0f,1f).apply{
            duration=value.durationMs
            repeatCount=if(value.repeats)ValueAnimator.INFINITE else 0
            repeatMode=ValueAnimator.RESTART
            interpolator=LinearInterpolator()
            addUpdateListener{
                if(!shouldAnimate())reconcileAnimation()
                else{phase=it.animatedValue as Float;invalidate()}
            }
            addListener(object:AnimatorListenerAdapter(){
                override fun onAnimationRepeat(animation:Animator){if(animator===animation)cycle++}
                override fun onAnimationEnd(animation:Animator){
                    if(animator!==animation)return
                    animator=null;clip=null;phase=0f;cycle=0
                    invalidate();reconcileAnimation()
                }
            })
        }
        animator=next;next.start()
    }
    private fun stopAnimation(){
        val current=animator
        val needsRedraw=clip!=null&&phase!=0f
        animator=null;clip=null;phase=0f;cycle=0
        current?.removeAllUpdateListeners();current?.removeAllListeners();current?.cancel()
        if(needsRedraw)invalidate()
    }

    override fun onAttachedToWindow(){
        super.onAttachedToWindow();attached=true
        aggregatedVisible=isShown&&windowVisibility==VISIBLE;reconcileAnimation()
    }
    override fun onDetachedFromWindow(){
        attached=false;aggregatedVisible=false
        stopTouch();clearPendingTerminal();clearPendingAck();cancelIdle();unwatchViewport();stopAnimation();super.onDetachedFromWindow()
    }
    override fun onVisibilityAggregated(isVisible:Boolean){
        super.onVisibilityAggregated(isVisible);aggregatedVisible=isVisible
        if(!isVisible&&hasLaidOut){clearPendingTerminal();clearPendingAck()}
        reconcileAnimation()
    }
    override fun onWindowVisibilityChanged(visibility:Int){
        super.onWindowVisibilityChanged(visibility)
        if(visibility!=VISIBLE){clearPendingTerminal();clearPendingAck()}
        reconcileAnimation()
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        super.onSizeChanged(w,h,oldw,oldh)
        if(w>0&&h>0)hasLaidOut=true
        reconcileAnimation()
    }
    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
        val default=(48f*density).roundToInt()
        setMeasuredDimension(resolveSize(default+paddingLeft+paddingRight,widthMeasureSpec),
            resolveSize(default+paddingTop+paddingBottom,heightMeasureSpec))
    }

    /** Fill only the original eye shape above/below a shrinking aperture. This leaves
     * transparent cutouts (not painted white eyes), so any dark/light background works. */
    private fun eyelid(canvas:Canvas,eye:Path,bounds:RectF,amount:Float,biasY:Float){
        val closure=amount.coerceIn(0f,1f)
        if(closure<=.002f)return
        if(closure>=.998f){canvas.drawPath(eye,eyeInk);return}
        val apertureBias=(.58f+.30f*biasY.coerceIn(-1f,1f)).coerceIn(.18f,.86f)
        val mid=bounds.top+bounds.height()*apertureBias
        val topEdge=bounds.top+(mid-bounds.top)*closure
        val bottomEdge=bounds.bottom-(bounds.bottom-mid)*closure
        var saved=canvas.save()
        canvas.clipRect(bounds.left-1f,bounds.top-1f,bounds.right+1f,topEdge)
        canvas.drawPath(eye,eyeInk);canvas.restoreToCount(saved)
        saved=canvas.save()
        canvas.clipRect(bounds.left-1f,bottomEdge,bounds.right+1f,bounds.bottom+1f)
        canvas.drawPath(eye,eyeInk);canvas.restoreToCount(saved)
    }

    /** Reuse the same clip, visibility, motion and pointer lifecycle as Classic.
     * Only the alternate raster's drawing differs: rigid translation, uniform
     * scale and slight rotation, preserving the approved artwork's anatomy. */
    private fun drawAlternate(canvas:Canvas,art:AlternateRender){
        val w=(width-paddingLeft-paddingRight).toFloat();val h=(height-paddingTop-paddingBottom).toFloat()
        if(w<=0f||h<=0f)return
        val stillIcon=reducedMotion||!ValueAnimator.areAnimatorsEnabled()||
            (!MascotMotion.active(state)&&!idleSizeAllowed()&&!playfulTouchEnabled&&animator==null)
        val bounds=motionBounds()
        val frame=SparkAlternateMascotLayout.fit(art.source,w,h,bounds,stillIcon)
        if(frame.width<=0f||frame.height<=0f)return
        val touchVisual=touching()
        val pose=if(touchVisual)MascotMotion.dragPose(touchOffset)
            else if(animator!=null)MascotMotion.pose(clip,phase,cycle) else MascotMotion.STILL
        val t=SparkAlternateMascotLayout.transform(pose,touchOffset.takeIf{touchVisual},density,bounds,stillIcon)
        val cx=paddingLeft+w*.5f;val cy=paddingTop+h*.5f
        art.destination.set(cx-frame.width*.5f,cy-frame.height*.5f,cx+frame.width*.5f,cy+frame.height*.5f)
        val saved=canvas.save()
        canvas.translate(t.shift,-t.lift)
        canvas.scale(t.scale,t.scale,cx,cy)
        canvas.rotate(t.tilt,cx,cy)
        canvas.drawBitmap(art.bitmap,art.rect,art.destination,art.paint)
        canvas.restoreToCount(saved)
    }

    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        alternate?.let{drawAlternate(canvas,it);return}
        val image=mascot?:return
        val availableW=(width-paddingLeft-paddingRight).toFloat()
        val availableH=(height-paddingTop-paddingBottom).toFloat()
        if(availableW<=0f||availableH<=0f)return

        // One reserved size, even at rest. Animation cannot cause a layout jump or clip.
        val stillIcon=reducedMotion||!ValueAnimator.areAnimatorsEnabled()||
            (!MascotMotion.active(state)&&!idleSizeAllowed()&&!playfulTouchEnabled&&animator==null)
        val bounds=motionBounds()
        val liftCap=if(stillIcon)0f else bounds.vertical
        val shiftCap=if(stillIcon)0f else bounds.horizontal
        val fit=if(stillIcon)min((availableW-2f)/(MascotMotion.INK_RIGHT-MascotMotion.INK_LEFT),
            (availableH-2f)/(MascotMotion.INK_BOTTOM-MascotMotion.INK_TOP))
            else MascotMotion.fitInk(availableW,availableH,shiftCap,liftCap)
        if(fit<=0f)return
        val drawnW=(MascotMotion.VIEWPORT*fit).roundToInt().coerceAtLeast(1)
        val drawnH=drawnW
        val cx=paddingLeft+availableW*.5f
        val cy=paddingTop+availableH*.5f
        val left=(cx-drawnW*(MascotMotion.INK_LEFT+MascotMotion.INK_RIGHT)/2f/MascotMotion.VIEWPORT).roundToInt()
        val top=(cy-drawnH*(MascotMotion.INK_TOP+MascotMotion.INK_BOTTOM)/2f/MascotMotion.VIEWPORT).roundToInt()
        image.setBounds(left,top,left+drawnW,top+drawnH)
        val touchVisual=touching()
        val pose=if(touchVisual)MascotMotion.dragPose(touchOffset)
            else if(animator!=null)MascotMotion.pose(clip,phase,cycle) else MascotMotion.STILL
        val move=if(touchVisual)-touchOffset.y*liftCap else (pose.liftDp*density).coerceIn(-liftCap,liftCap)
        val saved=canvas.save()
        val shift=if(touchVisual)touchOffset.x*shiftCap else (pose.shiftDp*density).coerceIn(-shiftCap,shiftCap)
        val squash=pose.squash.coerceIn(-MascotMotion.MAX_SQUASH,MascotMotion.MAX_SQUASH)
        canvas.translate(shift,-move)
        canvas.scale(pose.scale*(1f+squash),pose.scale*(1f-squash),cx,cy)
        canvas.rotate(pose.tiltDegrees,cx,cy)
        image.draw(canvas)
        canvas.translate(left.toFloat(),top.toFloat());canvas.scale(drawnW/108f,drawnH/108f)
        // Ink and the brand ember remain the exact approved vector. Runtime
        // motion is visible through the whole-body pose, not extra fake telemetry.
        if(pose.leftBlink>.002f||pose.rightBlink>.002f){
            eyelid(canvas,leftEye,leftBounds,pose.leftBlink,pose.eyeBiasY)
            eyelid(canvas,rightEye,rightBounds,pose.rightBlink,pose.eyeBiasY)
        }
        canvas.restoreToCount(saved)
    }
}
