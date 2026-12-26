package dev.lumen.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.sin

/** Pure native receipt renderer. No network, scheduling, HTML or model text.
 * The caller alone requests a one-shot entrance for a newly persisted success. */
internal class SparkAlarmReceiptCard(
    context:Context, receipt:SparkAlarmReceipt, darkMode:Boolean,
    reducedMotion:Boolean, english:Boolean, animateOnCreate:Boolean=false
):LinearLayout(context){
    private val d=resources.displayMetrics.density
    private fun dp(v:Int)=(v*d+.5f).toInt()
    private val palette=SparkVisualStyle.palette(context,darkMode)
    private fun text(value:String,size:Float,bold:Boolean=false,color:Int=palette.ink,matrix:Boolean=false)=(if(matrix)SparkSignalDigits(context) else TextView(context)).apply{
        text=value;textSize=size;setTextColor(color);includeFontPadding=false
        typeface=if(bold)SparkTypography.ui(context,700) else SparkTypography.reading(context)
        setLineSpacing(dp(2).toFloat(),1.04f)
    }
    init{
        orientation=VERTICAL
        setPadding(dp(12),dp(10),dp(12),dp(10))
        background=GradientDrawable().apply {
            setColor(if(darkMode)palette.surface else 0xFFF9FAFB.toInt())
            cornerRadius=dp(18).toFloat();setStroke(dp(1),palette.line)
        }
        val row=LinearLayout(context).apply{orientation=HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        val dial=Dial(context,receipt,darkMode,reducedMotion,animateOnCreate)
        row.addView(dial,LayoutParams(dp(48),dp(48)))
        val info=LinearLayout(context).apply {orientation=VERTICAL;setPadding(dp(10),0,0,0)}
        info.addView(text(if(english)"Alarm registered" else "Будильник назначен",13f,true),LayoutParams(-1,-2))
        info.addView(text(receipt.timeText(),32f,true,matrix=true).apply{gravity=Gravity.START or Gravity.CENTER_VERTICAL},LayoutParams(-1,-2).apply{topMargin=dp(3)})
        info.addView(text(receipt.schedule(english),14f,false,palette.ink),LayoutParams(-1,-2).apply{topMargin=dp(2)})
        row.addView(info,LayoutParams(0,-2,1f));addView(row,LayoutParams(-1,-2))
        // Explicit historical semantics: future receipts must not imply a still-active alarm.
        addView(text(if(english)"Next at registration · "+receipt.nextText(true) else "Следующий при назначении · "+receipt.nextText(false),13f,false,palette.ink),
            LayoutParams(-1,-2).apply{topMargin=dp(8)})
        addView(text(if(english)"Phone time" else "Время телефона",12f,false,palette.muted),
            LayoutParams(-1,-2).apply{topMargin=dp(2)})
    }

    private class Dial(context:Context,receipt:SparkAlarmReceipt,dark:Boolean,
                       private val reduced:Boolean,animate:Boolean):View(context){
        private val colors=SparkVisualStyle.palette(context,dark)
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeCap=Paint.Cap.ROUND}
        private val hour=(receipt.hour%12+receipt.minute/60f)*30f
        private val minute=receipt.minute*6f
        private var entering=animate
        private var fraction=1f
        private var animator:ValueAnimator?=null
        init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
        override fun onAttachedToWindow(){
            super.onAttachedToWindow()
            if(!entering)return
            entering=false
            if(reduced||!ValueAnimator.areAnimatorsEnabled())return
            fraction=0f
            animator=ValueAnimator.ofFloat(0f,1f).apply {
                duration=320L;interpolator=DecelerateInterpolator()
                addUpdateListener{fraction=it.animatedValue as Float;invalidate()}
                start()
            }
        }
        override fun onDetachedFromWindow(){
            animator?.removeAllUpdateListeners();animator?.cancel();animator=null
            fraction=1f;super.onDetachedFromWindow()
        }
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas)
            val r=minOf(width,height)*.5f
            if(r<=0)return
            val cx=width/2f;val cy=height/2f
            paint.style=Paint.Style.FILL;paint.color=colors.soft
            canvas.drawCircle(cx,cy,r*.90f,paint)
            paint.style=Paint.Style.STROKE;paint.strokeWidth=r*.038f;paint.color=colors.line
            canvas.drawCircle(cx,cy,r*.91f,paint)
            paint.color=colors.accent;paint.strokeWidth=r*.052f
            canvas.drawArc(cx-r*.91f,cy-r*.91f,cx+r*.91f,cy+r*.91f,-90f,360f*fraction,false,paint)
            fun hand(angle:Float,inner:Float,length:Float){
                val rad=Math.toRadians((angle-90f).toDouble())
                val x=cos(rad).toFloat();val y=sin(rad).toFloat()
                canvas.drawLine(cx+x*inner,cy+y*inner,cx+x*length,cy+y*length,paint)
            }
            // Actual clock indices, compact like a watch complication.
            paint.color=colors.muted;paint.strokeWidth=r*.035f
            for(a in 0..11)hand(a*30f,if(a%3==0)r*.65f else r*.73f,r*.78f)
            paint.color=colors.ink;paint.strokeWidth=r*.088f;hand(hour,0f,r*.40f)
            paint.strokeWidth=r*.056f;hand(minute,0f,r*.61f)
            paint.style=Paint.Style.FILL;canvas.drawCircle(cx,cy,r*.072f,paint)
            // A small verified check appears in the final, stationary ring.
            if(fraction<.75f)return
            val kx=cx+r*.64f;val ky=cy+r*.63f;val kr=r*.25f
            paint.color=colors.accent;canvas.drawCircle(kx,ky,kr,paint)
            paint.style=Paint.Style.STROKE;paint.strokeWidth=r*.055f;paint.color=colors.accentInk
            val mark=Path().apply{moveTo(kx-kr*.43f,ky);lineTo(kx-kr*.10f,ky+kr*.32f);lineTo(kx+kr*.45f,ky-kr*.31f)}
            canvas.drawPath(mark,paint)
        }
    }
}
