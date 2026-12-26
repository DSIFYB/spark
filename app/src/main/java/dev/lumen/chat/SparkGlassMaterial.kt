package dev.lumen.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.View
import kotlin.math.roundToInt

/** Native, opaque optical material for chrome only. Not a backdrop blur:
 * message text never passes behind translucent controls. A quiet reflection
 * and edge replace nested shadows; user accent stays on selected controls. */
internal object SparkGlassMaterial {
    data class Tones(val top:Int,val middle:Int,val bottom:Int,val edge:Int)
    fun mix(base:Int,other:Int,amount:Float):Int{
        val a=amount.coerceIn(0f,1f)
        fun channel(shift:Int)=(((base ushr shift) and 255)*(1-a)+
            ((other ushr shift) and 255)*a).roundToInt().coerceIn(0,255)
        return (0xff shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
    fun tones(dark:Boolean,compact:Boolean=false):Tones{
        val p=SparkDesignTokens.palette(dark)
        val white=0xFFFFFFFF.toInt()
        return if(dark){
            Tones(mix(p.surface,white,if(compact).065f else .045f),
                p.surface,mix(p.surface,p.bg,.45f),mix(p.line,white,.045f))
        }else{
            Tones(white,mix(p.surface,p.bg,.16f),mix(p.surface,p.soft,.35f),mix(p.line,p.muted,.05f))
        }
    }
    /** The approved v3 surfaces are flat, even for legacy appearance preferences.
     * Keep tones() for backwards-compatible instrument calculations; no extra
     * gradient or glossy reflection is applied to the application chrome. */
    @Suppress("UNUSED_PARAMETER")
    fun surface(context:Context,dark:Boolean,radius:Int=20,compact:Boolean=false):GradientDrawable{
        val density=context.resources.displayMetrics.density
        val p=SparkVisualStyle.palette(context,dark)
        return GradientDrawable().apply{
            setColor(p.surface);cornerRadius=radius*density
            setStroke(density.roundToInt().coerceAtLeast(1),p.line)
        }
    }
}

/** Instrument detail is proportional to the actual numeric value. No fake
 * waveforms, polling or intermediate values from a decorative animation. */
internal object SparkInstrumentScale {
    fun cellFraction(fraction:Float,index:Int,count:Int):Float{
        if(!fraction.isFinite()||count<=0||index !in 0 until count)return 0f
        return (fraction.coerceIn(0f,1f)*count-index).coerceIn(0f,1f)
    }
}

internal class SparkContextMeter(
    context:Context, private val activeInk:Int,private val inactiveInk:Int
):View(context){
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG)
    var progress:Int=0
        set(value){val next=value.coerceIn(0,1000);if(field!=next){field=next;invalidate()}}
    init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val n=10
        val step=width.toFloat()/n
        val radius=minOf(height*.36f,step*.31f)
        if(radius<=0)return
        val cy=height*.5f
        for(i in 0 until n){
            val x=(i+.5f)*step
            pen.color=inactiveInk
            canvas.drawCircle(x,cy,radius,pen)
            val fraction=SparkInstrumentScale.cellFraction(progress/1000f,i,n)
            if(fraction<=0f)continue
            val save=canvas.save()
            canvas.clipRect(x-radius,cy-radius,x-radius+2*radius*fraction,cy+radius)
            pen.color=activeInk
            canvas.drawCircle(x,cy,radius,pen)
            canvas.restoreToCount(save)
        }
    }
}
