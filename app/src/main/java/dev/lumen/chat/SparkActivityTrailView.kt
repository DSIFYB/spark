package dev.lumen.chat

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.sin

/** One compact native row and a bounded, on-demand action chain for Chat,
 * Agent, and Work. No per-token relayout, timers that outlive the view,
 * simulated steps, or provider text in the progress UI. */
internal class SparkActivityTrailView(
    context:Context,
    private val ink:Int,
    private val muted:Int,
    private val line:Int,
    private val dark:Boolean,
    private val motionAllowed:()->Boolean,
    private val onExpand:(Boolean)->Unit={}
):LinearLayout(context) {
    private val english=SparkLocale.isEnglish(context)
    private fun tr(ru:String,en:String)=if(english)en else ru
    private fun dp(value:Int)=(value*resources.displayMetrics.density+.5f).toInt()
    private fun lp(w:Int,h:Int,weight:Float=0f)=LayoutParams(w,h,weight)
    private fun row()=LinearLayout(context).apply{orientation=HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun round(color:Int)=GradientDrawable().apply{setColor(color);cornerRadius=dp(12).toFloat()}
    private fun ripple()=RippleDrawable(
        ColorStateList.valueOf(if(dark)0x20FFFFFF else 0x16000000),null,round(Color.WHITE))
    private fun type(weight:Int)=SparkTypography.ui(context,weight)
    private fun label(size:Float,weight:Int,color:Int)=TextView(context).apply{
        textSize=size;typeface=type(weight);setTextColor(color);includeFontPadding=false
        maxLines=2;ellipsize=TextUtils.TruncateAt.END;setLineSpacing(dp(2).toFloat(),1f)
    }
    private var expanded=false
    private var expandable=false
    private var current=SparkActivityTrail.preparing
    private var busy=false
    private var elapsed=""
    private var steps:List<SparkActivityTrail.Step> = emptyList()
    private var detailAction:(()->Unit)?=null
    private var detailActionAvailable=false
    private var renderedSteps:List<SparkActivityTrail.Step>?=null
    private var renderedAction=false
    private var timelineActive:TrailIcon?=null
    private val header=row().apply {
        minimumHeight=dp(48);setPadding(dp(0),dp(5),dp(3),dp(5))
        accessibilityDelegate=object:AccessibilityDelegate(){
            override fun onInitializeAccessibilityNodeInfo(host:View,info:AccessibilityNodeInfo){
                super.onInitializeAccessibilityNodeInfo(host,info)
                if(!expandable)return
                info.className=Button::class.java.name
                val action=if(expanded)AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE
                    else AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND
                info.addAction(action)
            }
            override fun performAccessibilityAction(host:View,action:Int,args:android.os.Bundle?):Boolean{
                if(expandable&&(action==AccessibilityNodeInfo.ACTION_EXPAND&&!expanded||
                        action==AccessibilityNodeInfo.ACTION_COLLAPSE&&expanded))return host.performClick()
                return super.performAccessibilityAction(host,action,args)
            }
        }
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_YES
    }
    private val headerIcon=TrailIcon(context,ink,muted,line,motionAllowed)
    private val title=label(14f,SparkDesignTokens.Type.PROGRESS_WEIGHT,muted).apply{
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val clock=label(12.5f,550,muted).apply{
        fontFeatureSettings="tnum";maxLines=1;visibility=GONE;setPadding(dp(7),0,dp(2),0)
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    // A native glyph instead of a stroked Unicode arrow that has a different
    // alignment in different fonts/locales.
    private val chevron=object:View(context){
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            color=muted;style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND
        }
        init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
        override fun onDraw(canvas:Canvas){
            val d=resources.displayMetrics.density
            val x=width/2f;val y=height/2f;paint.strokeWidth=1.5f*d
            val a=if(expanded)-1f else 1f
            canvas.drawLine(x-3.5f*d,y-1.6f*d*a,x,y+1.6f*d*a,paint)
            canvas.drawLine(x,y+1.6f*d*a,x+3.5f*d,y-1.6f*d*a,paint)
        }
    }.apply{visibility=GONE}
    private val detail=LinearLayout(context).apply{
        orientation=VERTICAL;visibility=GONE;setPadding(0,0,dp(4),dp(5))
    }

    init {
        orientation=VERTICAL
        header.addView(headerIcon,lp(dp(30),dp(34)))
        header.addView(title,lp(0,-2,1f))
        header.addView(clock,lp(-2,-2))
        header.addView(chevron,lp(dp(24),dp(28)))
        addView(header,lp(-1,-2));addView(detail,lp(-1,-2))
        header.setOnClickListener {
            if(expandable) {
                val next=!expanded
                onExpand(next)
                update(current,busy,steps,next,elapsed,detailAction)
            }
        }
    }

    /** Returns true only for visual changes. Changing a timer tick never
     * reconstructs the chain or restores the previous scroll position. */
    fun update(
        current:SparkActivityTrail.Step,
        busy:Boolean,
        steps:List<SparkActivityTrail.Step>,
        expanded:Boolean,
        elapsed:String="",
        detailAction:(()->Unit)?=null
    ):Boolean {
        val hasAction=detailAction!=null
        val canExpand=steps.isNotEmpty()||hasAction
        val show=canExpand&&expanded
        val changed=this.current!=current||this.busy!=busy||this.steps!=steps||this.expanded!=show||
            this.elapsed!=elapsed||this.expandable!=canExpand||this.detailActionAvailable!=hasAction
        this.detailAction=detailAction
        if(!changed&&title.text.isNotEmpty())return false
        val changedTitle=title.text.isNotEmpty()&&(this.current!=current||this.busy!=busy)
        val changedExpand=this.expanded!=show||this.expandable!=canExpand
        this.current=current;this.busy=busy;this.steps=steps;this.expanded=show;this.elapsed=elapsed
        this.expandable=canExpand;this.detailActionAvailable=hasAction
        val name=current.label(english)
        if(title.text.toString()!=name)title.text=name
        title.setTextColor(if(busy)ink else muted)
        if(changedTitle&&busy&&canAnimateTrail()&&isShown){
            title.animate().cancel();title.alpha=.75f
            title.animate().alpha(1f).setDuration(150L).start()
        }else if(changedTitle){title.animate().cancel();title.alpha=1f}
        if(clock.text.toString()!=elapsed)clock.text=elapsed
        clock.visibility=if(elapsed.isEmpty())GONE else VISIBLE
        if(changedExpand||header.contentDescription==null){
            header.isClickable=canExpand
            header.isFocusable=canExpand
            header.background=if(canExpand)ripple() else null
            chevron.visibility=if(canExpand)VISIBLE else GONE
            chevron.invalidate()
            if(Build.VERSION.SDK_INT>=30)
                header.stateDescription=if(!canExpand)null else if(show)tr("Развёрнуто","Expanded") else tr("Свёрнуто","Collapsed")
        }
        val displayDescription=buildString{
            append(name)
            if(elapsed.isNotEmpty())append(tr(". Прошло ",". Elapsed ")).append(elapsed)
            if(canExpand){
                if(steps.isNotEmpty())append(tr(". Этапов: ",". Steps: ")).append(steps.size)
                append(if(show)tr(". Свернуть действия.",". Collapse actions.") else tr(". Развернуть действия.",". Expand actions."))
            }
        }
        if(header.contentDescription?.toString()!=displayDescription)header.contentDescription=displayDescription
        val running=busy&&current.mark!=SparkActivityTrail.Mark.DONE&&current.mark!=SparkActivityTrail.Mark.FAILED
        headerIcon.bind(current.kind,current.mark,busy,running&&(!show||steps.none{it.mark==SparkActivityTrail.Mark.ACTIVE}))
        detail.visibility=if(show)VISIBLE else GONE
        if(show&&(renderedSteps!=steps||renderedAction!=hasAction)){
            renderDetail()
            renderedSteps=steps;renderedAction=hasAction
        }
        return true
    }

    private fun canAnimateTrail()=motionAllowed()&&ValueAnimator.areAnimatorsEnabled()&&isAttachedToWindow&&
        windowVisibility==VISIBLE

    fun refreshMotion(){
        headerIcon.invalidate();timelineActive?.invalidate()
    }

    private fun renderDetail(){
        detail.removeAllViews()
        timelineActive=null
        val window=SparkActivityTrail.window(steps)
        if(window.hidden>0)detail.addView(label(12.5f,550,muted).apply{
            text=tr("Ранее в цепочке: ${window.hidden}","Earlier steps: ${window.hidden}")
            setPadding(dp(30),dp(4),0,dp(3))
        },lp(-1,-2))
        window.steps.forEachIndexed { index,step->
            val entry=row().apply{minimumHeight=dp(34)}
            val active=busy&&step.mark==SparkActivityTrail.Mark.ACTIVE
            val icon=TrailIcon(context,ink,muted,line,motionAllowed,index>0,index<window.steps.lastIndex).apply{
                bind(step.kind,step.mark,active,active)
            }
            if(active)timelineActive=icon
            entry.addView(icon,lp(dp(30),-1))
            entry.addView(label(14f,if(active)SparkDesignTokens.Type.PROGRESS_WEIGHT else 550,if(active)ink else muted).apply{
                text=step.label(english);setPadding(0,dp(4),0,dp(4))
            },lp(0,-2,1f))
            val at=step.at;val first=window.firstAt
            if(at!=null&&first!=null&&at>=first){
                val time=SparkActivityTrail.elapsed((at-first)/1000L,english)
                entry.addView(label(12f,500,muted).apply{
                    fontFeatureSettings="tnum";maxLines=1;text=time
                    setPadding(dp(5),0,0,0)
                    importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
                },lp(-2,-2))
            }
            detail.addView(entry,lp(-1,-2))
        }
        if(detailActionAvailable)detail.addView(label(12.5f,600,ink).apply{
            text=tr("Открыть подробный журнал","Open full action log")
            minimumHeight=dp(48);gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(30),dp(2),dp(6),dp(2))
            background=ripple();isFocusable=true
            setOnClickListener{detailAction?.invoke()}
        },lp(-1,-2))
    }

    private class TrailIcon(
        context:Context,private val ink:Int,private val muted:Int,private val line:Int,
        private val motionAllowed:()->Boolean,private val from:Boolean=false,private val to:Boolean=false
    ):View(context){
        private var kind=SparkActivityTrail.Kind.WAIT
        private var mark=SparkActivityTrail.Mark.OBSERVED
        private var prominent=false
        private var moving=false
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND
            style=Paint.Style.STROKE;strokeWidth=1.65f
        }
        private val path=Path()
        private val visibleRect=Rect()
        private val box=RectF()
        init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
        fun bind(kind:SparkActivityTrail.Kind,mark:SparkActivityTrail.Mark,prominent:Boolean,moving:Boolean){
            if(this.kind==kind&&this.mark==mark&&this.prominent==prominent&&this.moving==moving)return
            this.kind=kind;this.mark=mark;this.prominent=prominent;this.moving=moving;invalidate()
        }

        override fun onDraw(c:Canvas){
            super.onDraw(c)
            val d=resources.displayMetrics.density
            val x=width/2f;val y=height/2f
            paint.color=line;paint.strokeWidth=d;paint.style=Paint.Style.STROKE
            if(from&&y>9*d)c.drawLine(x,0f,x,y-9*d,paint)
            if(to&&height>y+9*d)c.drawLine(x,y+9*d,x,height.toFloat(),paint)
            val animate=moving&&motionAllowed()&&ValueAnimator.areAnimatorsEnabled()&&isAttachedToWindow&&
                windowVisibility==VISIBLE&&isShown&&getLocalVisibleRect(visibleRect)
            val p=if(animate)(SystemClock.uptimeMillis()%1250L)/1250f else 0f
            val wave=sin(p*2f*PI).toFloat()
            val lift=sin(p*PI).toFloat()
            c.save()
            c.translate(x,y)
            val scale=d*.79f
            c.scale(scale,scale);c.translate(-12f,-12f)
            paint.color=if(prominent)ink else muted;paint.strokeWidth=1.8f
            fun seg(a:Float,b:Float,e:Float,f:Float)=c.drawLine(a,b,e,f,paint)
            fun poly(vararg coords:Float){
                path.reset();path.moveTo(coords[0],coords[1])
                for(i in 2 until coords.size step 2)path.lineTo(coords[i],coords[i+1])
                c.drawPath(path,paint)
            }
            fun rr(l:Float,t:Float,r:Float,b:Float,radius:Float){
                box.set(l,t,r,b);c.drawRoundRect(box,radius,radius,paint)
            }
            fun circ(a:Float,b:Float,rad:Float)=c.drawCircle(a,b,rad,paint)
            fun dot(a:Float,b:Float,r:Float){paint.style=Paint.Style.FILL;circ(a,b,r);paint.style=Paint.Style.STROKE}
            when {
                mark==SparkActivityTrail.Mark.FAILED||kind==SparkActivityTrail.Kind.ERROR->{
                    circ(12f,12f,7.1f);seg(12f,8.4f,12f,12.3f);dot(12f,15.2f,.9f)
                }
                else->when(kind){
                    SparkActivityTrail.Kind.SEARCH->{
                        c.translate(1.05f*wave,-.8f*lift)
                        circ(10f,10f,4.7f);seg(13.4f,13.4f,18.3f,18.3f)
                    }
                    SparkActivityTrail.Kind.READ->{
                        poly(12f,7f,9f,5.5f,4.6f,6f,4.6f,17.1f,9f,16.3f,12f,18f,15f,16.3f,19.4f,17.1f,19.4f,6f,15f,5.5f,12f,7f,12f,18f)
                        seg(7f,9.3f+lift,9f,9.3f+lift);seg(15f,9.3f+lift,17f,9.3f+lift)
                    }
                    SparkActivityTrail.Kind.THINK->{
                        poly(12f,4f,13.7f,10.3f,20f,12f,13.7f,13.7f,12f,20f,10.3f,13.7f,4f,12f,10.3f,10.3f,12f,4f)
                        if(animate){dot(18.8f,5.5f,.5f+lift*.55f);dot(5.2f,18.5f,.5f+lift*.55f)}
                    }
                    SparkActivityTrail.Kind.WRITE->{
                        seg(4.5f,19f,18.7f,19f)
                        c.translate(.8f*wave,-.7f*lift)
                        poly(6.6f,15.4f,7.6f,12.6f,15.7f,4.5f,18.7f,7.6f,10.6f,15.7f,6.6f,16.7f,6.6f,15.4f)
                        seg(13.9f,6.3f,16.9f,9.4f)
                    }
                    SparkActivityTrail.Kind.FILE->{
                        poly(7f,4.4f,13.8f,4.4f,17.8f,8.5f,17.8f,19.4f,6f,19.4f,6f,5.4f,7f,4.4f)
                        poly(13.8f,4.4f,13.8f,8.5f,17.8f,8.5f)
                        seg(9f,12.2f,14.4f,12.2f);seg(9f,15.5f,13.5f+1.5f*lift,15.5f)
                    }
                    SparkActivityTrail.Kind.CODE->{
                        rr(3.9f,5.6f,20.1f,18.4f,2f)
                        poly(7f,9f,10.2f,12f,7f,15f)
                        if(!animate||p<.65f)seg(13f,15f,17f,15f)
                    }
                    SparkActivityTrail.Kind.CHECK->{
                        circ(12f,12f,7.4f)
                        if(mark==SparkActivityTrail.Mark.DONE)poly(8.5f,12.3f,11.1f,14.7f,15.5f,9.8f)
                        else {c.rotate(p*360f,12f,12f);seg(12f,8f,12f,12f);seg(12f,12f,15f,12f)}
                    }
                    SparkActivityTrail.Kind.CALCULATE->{
                        rr(5.6f,4.5f,18.4f,19.5f,2f);seg(8.7f,8.3f,15.3f,8.3f)
                        val r=.85f+.2f*lift
                        dot(9f,12.5f,r);dot(15f,12.5f,.85f);dot(9f,16f,.85f);dot(15f,16f,r)
                    }
                    SparkActivityTrail.Kind.PLACE->{
                        path.reset();path.moveTo(12f,19.2f);path.cubicTo(8f,15f,6.3f,12.8f,6.3f,10.4f)
                        path.cubicTo(6.3f,2.7f,17.7f,2.7f,17.7f,10.4f);path.cubicTo(17.7f,12.8f,16f,15f,12f,19.2f)
                        c.drawPath(path,paint);circ(12f,10.4f,1.8f+.2f*lift)
                    }
                    SparkActivityTrail.Kind.CLOCK->{
                        circ(12f,12f,7.4f);poly(12f,8f,12f,12f,15f+.6f*wave,13.5f)
                    }
                    SparkActivityTrail.Kind.TEAM->{
                        circ(8.9f,8.5f,2.6f);circ(16.6f,9.2f-.7f*lift,2.2f)
                        box.set(4.4f,12f,13.4f,20f);c.drawArc(box,180f,180f,false,paint)
                        box.set(13.2f,12.2f,20.2f,19.8f);c.drawArc(box,235f,125f,false,paint)
                    }
                    SparkActivityTrail.Kind.STOP->rr(7f,7f,17f,17f,2.2f)
                    SparkActivityTrail.Kind.WAIT->{
                        for(i in 0..2){
                            val offset=if(animate)sin((p*2f-i*.40f)*PI).toFloat() else 0f
                            dot(7f+i*5f,12f-offset*1.35f,1.02f)
                        }
                    }
                    SparkActivityTrail.Kind.ERROR->Unit
                }
            }
            c.restore()
            if(animate)postInvalidateOnAnimation()
        }
    }
}
