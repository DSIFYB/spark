package dev.lumen.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ClickableSpan
import android.text.style.ReplacementSpan
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** The original projected text stays in the TextView for copy, selection and
 * accessibility; only its native appearance is replaced. Layout treats one
 * app-validated citation as one short chip, not a long phrase in body type. */
internal class CitationChipSpan(private val face:Typeface,private val ink:Int,
                                private val fill:Int,private val maxWidth:Int,
                                private val density:Float):ReplacementSpan(){
    private fun chipPaint(source:Paint)=Paint(source).apply{
        typeface=face;textSize=source.textSize*.77f;isFakeBoldText=false
        style=Paint.Style.FILL;isUnderlineText=false;color=ink
    }
    private fun display(text:CharSequence,start:Int,end:Int,draw:Paint):String{
        val value=text.subSequence(start,end).toString().removePrefix("‹").removeSuffix("›")
        return TextUtils.ellipsize(value,TextPaint(draw),(maxWidth-density*12).coerceAtLeast(1f),TextUtils.TruncateAt.END).toString()
    }
    override fun getSize(paint:Paint,text:CharSequence,start:Int,end:Int,fm:Paint.FontMetricsInt?):Int{
        val draw=chipPaint(paint)
        if(fm!=null){
            val original=paint.fontMetricsInt
            fm.ascent=original.ascent;fm.descent=original.descent;fm.top=original.top;fm.bottom=original.bottom
        }
        return ceil(draw.measureText(display(text,start,end,draw))+density*12).toInt().coerceAtMost(maxWidth)
    }
    override fun draw(canvas:Canvas,text:CharSequence,start:Int,end:Int,x:Float,top:Int,y:Int,bottom:Int,paint:Paint){
        val draw=chipPaint(paint);val displayed=display(text,start,end,draw)
        val width=getSize(paint,text,start,end,null)
        val fm=draw.fontMetrics
        val upper=max(top.toFloat(),y+fm.ascent-density)
        val lower=min(bottom.toFloat(),y+fm.descent+density)
        draw.color=fill
        canvas.drawRoundRect(x+density,upper,x+width-density,lower,4*density,4*density,draw)
        draw.color=ink;canvas.drawText(displayed,x+density*6,y.toFloat(),draw)
    }
}

internal class CitationLinkSpan(val source:WebSource,private val action:()->Unit):ClickableSpan(){
    override fun onClick(widget:View)=action()
    override fun updateDrawState(ds:TextPaint){ds.isUnderlineText=false}
}

/** LinkMovementMethod replaces the standard native selectable-text movement
 * method. Don't install it. Recognize only a short stationary tap INSIDE the
 * actual laid-out trusted span; all drag, scroll, long-press selection, action
 * mode, and keyboard behaviors go through normal TextView. The source-list
 * action also remains a full 48dp accessible target below the answer. */
internal class CitationSelectableTextView(context:Context):TextView(context){
    private var pressed:CitationLinkSpan?=null
    private var downX=0f
    private var downY=0f
    private var downAt=0L
    private val slop=ViewConfiguration.get(context).scaledTouchSlop
    private fun linkAt(event:MotionEvent):CitationLinkSpan?{
        val value=text as? Spanned ?:return null
        val geometry=layout?:return null
        val x=event.x-totalPaddingLeft+scrollX
        val y=event.y-totalPaddingTop+scrollY
        if(y<0||y>=geometry.height)return null
        val line=geometry.getLineForVertical(y.toInt())
        val first=geometry.getLineStart(line);val last=geometry.getLineEnd(line)
        for(span in value.getSpans(first,last,CitationLinkSpan::class.java)){
            val a=value.getSpanStart(span);val b=value.getSpanEnd(span)
            if(a<first||b>last||b<=a)continue
            val left=geometry.getPrimaryHorizontal(a)
            val right=if(geometry.getLineForOffset(b)==line)geometry.getPrimaryHorizontal(b)
                else if(geometry.isRtlCharAt(a))geometry.getLineLeft(line) else geometry.getLineRight(line)
            if(x>=min(left,right)&&x<=max(left,right))return span
        }
        return null
    }
    override fun onTouchEvent(event:MotionEvent):Boolean{
        when(event.actionMasked){
            MotionEvent.ACTION_DOWN->{
                downX=event.x;downY=event.y;downAt=event.eventTime
                pressed=if(selectionStart==selectionEnd)linkAt(event) else null
            }
            MotionEvent.ACTION_MOVE->if(abs(event.x-downX)>slop||abs(event.y-downY)>slop)pressed=null
            MotionEvent.ACTION_POINTER_DOWN,MotionEvent.ACTION_CANCEL->pressed=null
            MotionEvent.ACTION_UP->{
                val link=pressed;pressed=null
                if(link!=null&&event.eventTime-downAt<ViewConfiguration.getLongPressTimeout()&&link===linkAt(event)){
                    val cancel=MotionEvent.obtain(event)
                    cancel.action=MotionEvent.ACTION_CANCEL
                    super.onTouchEvent(cancel);cancel.recycle()
                    link.onClick(this);return true
                }
            }
        }
        return super.onTouchEvent(event)
    }
}
