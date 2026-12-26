package dev.lumen.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** Pure presentation policy; no inferred timer state or scheduling. */
internal object SparkTimerCardPresentation {
    data class Dial(val secondsAngle:Float,val fractionLeft:Float)
    const val SWEEP_INTERVAL_MS=40L
    fun eligible(attached:Boolean,shown:Boolean,windowVisible:Boolean,inViewport:Boolean)=
        attached&&shown&&windowVisible&&inViewport
    fun secondsRemaining(ms:Long):Long=if(ms<=0)0 else 1+(ms-1)/1000
    fun timeText(ms:Long):String {
        val s=secondsRemaining(ms)
        val hours=s/3600
        return if(hours>0)String.format(Locale.ROOT,"%d:%02d:%02d",hours,s/60%60,s%60)
            else String.format(Locale.ROOT,"%02d:%02d",s/60,s%60)
    }
    fun fraction(remaining:Long,duration:Long):Float =
        if(duration<=0)0f else (remaining.coerceIn(0,duration).toDouble()/duration).toFloat()
    fun nextDelay(now:Long,last:Long):Long =
        if(last<0)0L else (1000L-(now-last).coerceAtLeast(0L)).coerceAtLeast(0L)
    /** Poll once at a known deadline in addition to the 1 Hz observation. A
     * stale old RUNNING observation at/after the deadline cannot busy-loop. */
    fun nextReadDelay(now:Long,last:Long,verifiedDeadline:Long?):Long {
        val regular=nextDelay(now,last)
        return if(verifiedDeadline!=null&&verifiedDeadline>=0&&last<verifiedDeadline)
            minOf(regular,if(now>=verifiedDeadline)0L else verifiedDeadline-now) else regular
    }
    /** Verified matching occurrence + monotonic time only. No movement while
     * hidden/stopped and no extrapolation past the recorded deadline. */
    fun dial(verifiedRunning:Boolean,started:Long,deadline:Long,now:Long,sweep:Boolean):Dial? {
        if(!verifiedRunning||started<0||deadline<=started||now<started||now>=deadline)return null
        val elapsed=now-started
        val shown=if(sweep)elapsed else elapsed/1000L*1000L
        return Dial(((shown%60_000L)/60_000.0*360).toFloat(),fraction(deadline-now,deadline-started))
    }
    fun nextSweepDelay(eligible:Boolean,animate:Boolean,dial:Dial?,now:Long,deadline:Long):Long? =
        if(eligible&&animate&&dial!=null&&now>=0&&deadline>now)minOf(SWEEP_INTERVAL_MS,deadline-now) else null
}

/** A read-only native countdown, backed by the local engine's monotonic clock.
 * A historical receipt alone never means a timer remains running.
 * No tick calls, UI callbacks or restore operation can register an alarm. */
internal class SparkTimerReceiptCard(
    context:Context, private val receipt:SparkTimerReceipt,darkMode:Boolean,
    private val reducedMotion:Boolean,private val english:Boolean,
    private val motionPermitted:()->Boolean={true}
):LinearLayout(context){
    private val d=resources.displayMetrics.density
    private fun dp(value:Int)=(value*d+.5f).toInt()
    private val device=if(darkMode)0xFF17191C.toInt() else 0xFFF7F8F9.toInt()
    private val dialFace=if(darkMode)0xFF23262B.toInt() else 0xFFEAEDF0.toInt()
    private val deviceInk=if(darkMode)0xFFF6F7F8.toInt() else 0xFF1E2228.toInt()
    private val deviceMuted=if(darkMode)0xFFACB0B8.toInt() else 0xFF545B65.toInt()
    private val deviceLine=if(darkMode)0xFF383D45.toInt() else 0xFFD8DDE2.toInt()
    private val deviceSignal=if(darkMode)0xFFFF826B.toInt() else 0xFFB3382B.toInt()
    private fun tr(ru:String,en:String)=if(english)en else ru
    private fun label(size:Float,weight:Int,color:Int=deviceInk,matrix:Boolean=false)=
        (if(matrix)SparkSignalDigits(context) else TextView(context)).apply{
        textSize=size;setTextColor(color);includeFontPadding=false
        typeface=if(matrix)SparkTypography.mono(context) else SparkTypography.ui(context,weight)
        setLineSpacing(dp(2).toFloat(),1.04f)
        // Do not announce every changing second automatically in TalkBack.
        accessibilityLiveRegion=ACCESSIBILITY_LIVE_REGION_NONE
    }
    private val title=label(14f,650)
    private val time=label(38f,700,matrix=true)
    private val durationCaption=label(12f,480,deviceMuted).apply{
        text=tr("Длительность · ","Duration · ")+SparkTimerCardPresentation.timeText(receipt.durationMs)
    }
    private val detail=label(12f,480,deviceMuted)
    private val dial=TimerDial(context,dialFace,deviceLine,deviceMuted,deviceInk,deviceSignal)
    private val face=LinearLayout(context).apply{orientation=HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private val count=LinearLayout(context).apply{orientation=VERTICAL;gravity=Gravity.CENTER_VERTICAL}
    private var stacked:Boolean?=null
    private val localRect=Rect()
    private var attached=false
    private var aggregating=false
    private var watching:ViewTreeObserver?=null
    private var posted=false
    private var animationPosted=false
    private var lastPoll=-1L
    private var running:Boolean?=null
    private var unavailableAttempts=0
    private var lastEligible=false
    private var needsFreshDial=true
    private val ui=Handler(Looper.getMainLooper())
    private var reading=false
    private var attachmentEpoch=0
    private val ticker=Runnable{posted=false;if(eligible())poll()}
    private val animationTick=Runnable{animationPosted=false;reconcileDial()}
    private val scrollListener=ViewTreeObserver.OnScrollChangedListener{reconcile()}
    private val layoutListener=ViewTreeObserver.OnGlobalLayoutListener{reconcile()}

    init{
        orientation=VERTICAL
        setPadding(dp(15),dp(13),dp(15),dp(12))
        background=GradientDrawable().apply{
            setColor(device)
            cornerRadius=dp(21).toFloat();setStroke(dp(1),deviceLine)
        }
        if(android.os.Build.VERSION.SDK_INT>=28)title.isAccessibilityHeading=true
        addView(title,LayoutParams(-1,-2))
        time.gravity=Gravity.START or Gravity.CENTER_VERTICAL
        time.visibility=GONE
        time.minHeight=dp(43)
        count.addView(time,LayoutParams(-1,-2))
        count.addView(durationCaption,LayoutParams(-1,-2).apply{topMargin=dp(2)})
        face.addView(dial,LayoutParams(dp(65),dp(65)))
        face.addView(count,LayoutParams(0,-2,1f).apply{marginStart=dp(13)})
        face.visibility=GONE
        addView(face,LayoutParams(-1,-2).apply{topMargin=dp(8)})
        addView(detail,LayoutParams(-1,-2).apply{topMargin=dp(7)})
        // Do not display a fictional countdown while awaiting verified status.
        title.text=tr("Таймер","Timer")
        detail.text=tr("Проверка состояния","Checking status")
    }

    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
        val given=if(MeasureSpec.getMode(widthMeasureSpec)==MeasureSpec.UNSPECIFIED)resources.displayMetrics.widthPixels
            else MeasureSpec.getSize(widthMeasureSpec)
        val available=(given-paddingLeft-paddingRight).coerceAtLeast(0)
        // Digit measure comes from the user's actual font scale rather than a
        // fixed phone width. Stacked layout keeps a long hours value readable.
        val sample=SparkTimerCardPresentation.timeText(receipt.durationMs)
        val shouldStack=available<dp(84)+time.paint.measureText(sample)
        if(shouldStack!=stacked){
            stacked=shouldStack
            face.orientation=if(shouldStack)VERTICAL else HORIZONTAL
            face.gravity=if(shouldStack)Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
            count.layoutParams=if(shouldStack) LayoutParams(-1,-2).apply{topMargin=dp(7)}
                else LayoutParams(0,-2,1f).apply{marginStart=dp(13)}
            time.gravity=if(shouldStack)Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL
            durationCaption.gravity=if(shouldStack)Gravity.CENTER else Gravity.START
        }
        super.onMeasure(widthMeasureSpec,heightMeasureSpec)
    }

    private fun eligible():Boolean {
        if(!attached)return false
        return SparkTimerCardPresentation.eligible(attached,aggregating&&isShown,windowVisibility==VISIBLE,
            getLocalVisibleRect(localRect)&&localRect.width()>0&&localRect.height()>0)
    }
    override fun onAttachedToWindow(){
        super.onAttachedToWindow()
        attached=true;aggregating=isShown
        running=null;unavailableAttempts=0;lastEligible=false;needsFreshDial=true
        lastPoll=-1
        face.visibility=GONE;time.visibility=GONE;dial.update(null)
        val observer=viewTreeObserver
        if(observer.isAlive){observer.addOnScrollChangedListener(scrollListener);observer.addOnGlobalLayoutListener(layoutListener);watching=observer}
        reconcile()
    }
    override fun onVisibilityAggregated(isVisible:Boolean){super.onVisibilityAggregated(isVisible);aggregating=isVisible;reconcile()}
    override fun onWindowVisibilityChanged(visibility:Int){super.onWindowVisibilityChanged(visibility);reconcile()}
    override fun onWindowFocusChanged(hasWindowFocus:Boolean){super.onWindowFocusChanged(hasWindowFocus);reconcile()}
    override fun onDetachedFromWindow(){
        attached=false;attachmentEpoch++;reading=false;cancelTick();cancelAnimationTick()
        watching?.takeIf{it.isAlive}?.let{it.removeOnScrollChangedListener(scrollListener);it.removeOnGlobalLayoutListener(layoutListener)}
        watching=null;super.onDetachedFromWindow()
    }
    private fun cancelTick(){if(posted){removeCallbacks(ticker);posted=false}}
    private fun cancelAnimationTick(){if(animationPosted){removeCallbacks(animationTick);animationPosted=false}}
    private fun readDelay(now:Long)=SparkTimerCardPresentation.nextReadDelay(now,lastPoll,
        receipt.deadlineElapsed.takeIf{running==true})
    private fun reconcile(){
        val visible=eligible()
        if(!visible){lastEligible=false;needsFreshDial=true;cancelTick();cancelAnimationTick();return}
        if(!lastEligible&&running==null)unavailableAttempts=0
        lastEligible=true
        reconcileDial()
        if(posted||reading||running==false||unavailableAttempts>=3)return
        posted=true
        // One task whenever possible; a known deadline gets one immediate
        // verification, without an unbounded series of Android lookups.
        postDelayed(ticker,readDelay(SystemClock.elapsedRealtime()))
    }
    /** Only this render channel moves between observations: no Android timer
     * lookup, schedule, view reconstruction, or answer request on a frame. */
    private fun reconcileDial(){
        val visible=eligible()
        if(!visible||running!=true){cancelAnimationTick();if(running!=true)dial.update(null);return}
        val now=SystemClock.elapsedRealtime()
        if(needsFreshDial){
            // Returning from a scroll briefly leaves the last verified frame
            // resting in place, never resumes movement until the record is read.
            cancelAnimationTick();if(now>=receipt.deadlineElapsed)dial.update(null);return
        }
        val animate=!reducedMotion&&hasWindowFocus()&&motionPermitted()&&ValueAnimator.areAnimatorsEnabled()
        val sample=SparkTimerCardPresentation.dial(true,receipt.startedElapsed,receipt.deadlineElapsed,now,animate)
        dial.update(sample)
        val delay=SparkTimerCardPresentation.nextSweepDelay(visible,animate,sample,now,receipt.deadlineElapsed)
        if(delay==null)cancelAnimationTick()
        else if(!animationPosted){animationPosted=true;postDelayed(animationTick,delay)}
    }
    private fun poll(){
        if(!eligible()||reading)return
        val now=SystemClock.elapsedRealtime()
        if(readDelay(now)>0){reconcile();return}
        lastPoll=now
        reading=true
        val epoch=attachmentEpoch
        val context=context.applicationContext
        // A visible countdown must not wait on a ledger commit or platform
        // permission lookup on Android's main looper.
        SparkTimerOperations.execute {
            val observed=runCatching{SparkTimers.status(context,receipt)}.getOrNull()
            ui.post {
                if(epoch!=attachmentEpoch)return@post
                reading=false
                if(eligible())applyObservation(observed)
            }
        }
    }
    private fun applyObservation(observed:SparkTimers.Status?){
        running=observed?.state?.let{it==SparkTimers.State.RUNNING}
        needsFreshDial=running!=true
        unavailableAttempts=if(observed==null)unavailableAttempts+1 else 0
        val state=observed?.state
        val nextTitle=when(state){
            SparkTimers.State.RUNNING->tr("Таймер идёт","Timer running")
            SparkTimers.State.FINISHED->tr("Таймер завершён","Timer finished")
            SparkTimers.State.CANCELLED->tr("Таймер отменён","Timer cancelled")
            SparkTimers.State.INTERRUPTED->tr("Таймер прерван","Timer interrupted")
            null->tr("Таймер","Timer")
        }
        if(title.text.toString()!=nextTitle)title.text=nextTitle
        val remaining=observed?.remainingMs?.coerceIn(0L,receipt.durationMs)
            ?.coerceAtMost((receipt.deadlineElapsed-SystemClock.elapsedRealtime()).coerceAtLeast(0L))?:0L
        val isRunning=state==SparkTimers.State.RUNNING
        time.visibility=if(isRunning)VISIBLE else GONE
        face.visibility=if(isRunning)VISIBLE else GONE
        if(isRunning){val nextTime=SparkTimerCardPresentation.timeText(remaining);if(time.text.toString()!=nextTime)time.text=nextTime}
        val nextDetail=when(state){
            SparkTimers.State.RUNNING->when{
                remaining<=0L->tr("Проверяю завершение","Checking completion")
                !observed!!.notificationEnabled->tr("Уведомления отключены","Notifications disabled")
                observed.registeredExact&&!observed.exact->tr("Точный доступ изменился; сигнал не гарантирован","Exact access changed; the alert is not guaranteed")
                !observed.exact->tr("Сигнал может запаздывать","Alert may be delayed")
                else->""
            }
            SparkTimers.State.FINISHED,SparkTimers.State.CANCELLED->""
            SparkTimers.State.INTERRUPTED->tr("Не удалось продолжить отсчёт","Countdown could not resume")
            null->tr("Состояние недоступно · ","Status unavailable · ")+SparkTimerCardPresentation.timeText(receipt.durationMs)
        }
        if(detail.text.toString()!=nextDetail)detail.text=nextDetail
        detail.visibility=if(detail.text.isBlank())GONE else VISIBLE
        if(running!=true){cancelAnimationTick();dial.update(null)}
        if(running!=false)reconcile()
    }

    /** The outer 60 dots indicate remaining fraction; the inner hand sweeps
     * through the elapsed seconds. Both are projections of the same timer. */
    private class TimerDial(context:Context,private val face:Int,private val line:Int,
                            private val muted:Int,private val ink:Int,private val signal:Int):View(context){
        private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeCap=Paint.Cap.ROUND}
        private val sx=FloatArray(60){sin(it*Math.PI/30.0).toFloat()}
        private val sy=FloatArray(60){-cos(it*Math.PI/30.0).toFloat()}
        private var value:SparkTimerCardPresentation.Dial?=null
        init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
        fun update(next:SparkTimerCardPresentation.Dial?){if(next!=value){value=next;invalidate()}}
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas)
            val state=value?:return
            val r=minOf(width,height)*.5f
            if(r<=0f)return
            val x=width*.5f;val y=height*.5f
            pen.style=Paint.Style.FILL;pen.color=face
            canvas.drawCircle(x,y,r*.97f,pen)
            pen.style=Paint.Style.STROKE;pen.color=line;pen.strokeWidth=r*.038f
            canvas.drawCircle(x,y,r*.95f,pen)
            pen.style=Paint.Style.FILL
            val cells=state.fractionLeft*60f
            for(i in 0 until 60){
                // Slightly larger five-second positions; dots shrink rather than
                // jumping when the remaining ratio crosses a fractional cell.
                val base=if(i%5==0)r*.043f else r*.023f
                val dx=x+sx[i]*r*.79f;val dy=y+sy[i]*r*.79f
                pen.color=muted;pen.alpha=92;canvas.drawCircle(dx,dy,base,pen)
                val fill=(cells-i).coerceIn(0f,1f)
                if(fill>0f){pen.color=ink;pen.alpha=212;canvas.drawCircle(dx,dy,base*kotlin.math.sqrt(fill),pen)}
            }
            val rad=state.secondsAngle*Math.PI/180.0
            val dx=sin(rad).toFloat();val dy=-cos(rad).toFloat()
            pen.style=Paint.Style.STROKE;pen.color=signal;pen.strokeWidth=r*.056f
            canvas.drawLine(x-dx*r*.12f,y-dy*r*.12f,x+dx*r*.65f,y+dy*r*.65f,pen)
            pen.style=Paint.Style.FILL;canvas.drawCircle(x,y,r*.071f,pen)
        }
    }
}
