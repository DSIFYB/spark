package dev.lumen.chat

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.widget.ImageButton

/** Same line glyphs as the chat; native button roles, focus, ripple and 48dp target. */
internal class SparkLineButton(context:Context,private val glyph:String,name:String,ink:Int,action:()->Unit):ImageButton(context){
    private val d=resources.displayMetrics.density
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=ink}
    init{
        minimumHeight=(48*d+.5f).toInt();minimumWidth=minimumHeight
        contentDescription=name;setPadding(0,0,0,0);isFocusable=true
        background=RippleDrawable(ColorStateList.valueOf(Color.argb(40,Color.red(ink),Color.green(ink),Color.blue(ink))),null,
            GradientDrawable().apply{setColor(Color.WHITE);cornerRadius=24*d})
        setOnClickListener{action()}
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val state=canvas.save()
        canvas.translate(width/2f,height/2f)
        val mirror=layoutDirection==View.LAYOUT_DIRECTION_RTL&&(glyph=="back"||glyph=="next"||glyph=="previous")
        canvas.scale(if(mirror)-d else d,d)
        SparkIconGlyphs.draw(canvas,glyph,pen)
        canvas.restoreToCount(state)
    }
}
