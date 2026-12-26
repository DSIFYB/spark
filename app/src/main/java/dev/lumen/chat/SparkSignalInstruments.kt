package dev.lumen.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.TextView

/** The drawable is only a treatment of the TextView's real value. Android
 * still exposes that unmodified value to accessibility, and scales its font
 * with the system. An unsupported or very narrow value draws normal text. */
internal class SparkSignalDigits(context:Context):TextView(context){
    private val dot=Paint(Paint.ANTI_ALIAS_FLAG)
    private var last:String?=null
    private var matrix:SparkSignalMatrix.Matrix?=null

    override fun onDraw(canvas:Canvas){
        val value=text.toString()
        if(last!=value){
            last=value
            matrix=SparkSignalMatrix.layout(value)
        }
        val grid=matrix ?: return super.onDraw(canvas)
        val top=compoundPaddingTop.toFloat()
        val left=compoundPaddingLeft.toFloat()
        val w=width-left-compoundPaddingRight
        val h=height-top-compoundPaddingBottom
        val step=SparkSignalMatrix.pitch(grid.columns,w,h,textSize*.93f,2.1f*resources.displayMetrics.density)
            ?:return super.onDraw(canvas)
        val size=step*grid.columns
        val absolute=Gravity.getAbsoluteGravity(gravity,layoutDirection) and Gravity.HORIZONTAL_GRAVITY_MASK
        val x0=left+when(absolute){
            Gravity.CENTER_HORIZONTAL->(w-size)*.5f
            Gravity.RIGHT->w-size
            else->0f
        }
        val y0=top+(h-step*SparkSignalMatrix.ROWS)*.5f
        dot.color=currentTextColor
        val sourceAlpha=android.graphics.Color.alpha(currentTextColor)
        for(y in 0 until SparkSignalMatrix.ROWS)for(x in 0 until grid.columns){
            if(!grid.occupiedColumn(x))continue
            dot.alpha=if(grid.lit(x,y))sourceAlpha else (sourceAlpha*.13f).toInt()
            canvas.drawCircle(x0+(x+.5f)*step,y0+(y+.5f)*step,step*.31f,dot)
        }
    }
}

/** A measured dot scale made from a real ratio. No frame interpolation and
 * no accessibility announcements: the adjacent labels carry the same data. */
internal class SparkSignalDotScale(
    context:Context,private val active:Int,private val inactive:Int,
    private val rows:Int,private val segments:Boolean=false,private val edge:Int?=null
):View(context){
    private val dot=Paint(Paint.ANTI_ALIAS_FLAG)
    private val density=resources.displayMetrics.density
    private var amount=0f
    init{
        require(rows==1||rows==2)
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    fun update(fraction:Float){
        val next=if(fraction.isFinite())fraction.coerceIn(0f,1f) else 0f
        if(next!=amount){amount=next;invalidate()}
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        if(segments){
            // Fixed cells and a single end marker, entirely derived from the
            // measured real timer ratio. Fractions never imply a new data point.
            val count=30
            val gap=2f*density
            val cell=width.toFloat()/count
            val cellWidth=(cell-gap).coerceAtLeast(cell*.45f)
            if(cell<=0f||height<=0)return
            val edgeIndex=kotlin.math.ceil(amount*count).toInt()-1
            for(i in 0 until count){
                val left=i*cell+(cell-cellWidth)/2f
                val right=left+cellWidth
                val top=0f;val bottom=height.toFloat()
                dot.color=inactive;canvas.drawRoundRect(left,top,right,bottom,density,density,dot)
                val fill=SparkInstrumentScale.cellFraction(amount,i,count)
                if(fill<=0f)continue
                dot.color=if(i==edgeIndex)edge?:active else active
                val saved=canvas.save();canvas.clipRect(left,top,left+cellWidth*fill,bottom)
                canvas.drawRoundRect(left,top,right,bottom,density,density,dot);canvas.restoreToCount(saved)
            }
            return
        }
        val cols=(width/(6f*density)).toInt().coerceIn(1,20)
        val cellH=height.toFloat()/rows
        val step=minOf(width.toFloat()/cols,cellH,7f*density)
        if(step<=0f)return
        val r=step*.34f
        val x0=(width-step*cols)*.5f
        val y0=(height-step*rows)*.5f
        for(y in 0 until rows)for(x in 0 until cols){
            val cx=x0+(x+.5f)*step
            val cy=y0+(y+.5f)*step
            val fill=SparkInstrumentScale.cellFraction(amount,y*cols+x,cols*rows)
            dot.color=inactive
            canvas.drawCircle(cx,cy,r,dot)
            if(fill<=0f)continue
            val save=canvas.save()
            canvas.clipRect(cx-r,cy-r,cx-r+2*r*fill,cy+r)
            dot.color=active
            canvas.drawCircle(cx,cy,r,dot)
            canvas.restoreToCount(save)
        }
    }
}
