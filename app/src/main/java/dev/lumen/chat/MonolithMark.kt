package dev.lumen.chat

import android.content.Context
import android.graphics.*
import android.view.View

/** A single cached path per facet. Geometry follows the launcher silhouette. */
internal class MonolithMark(context:Context,ink:Int,accent:Int):View(context){
    private val face=Paint(Paint.ANTI_ALIAS_FLAG)
    private val panes=Array(3){i->
        val x=4f+i*16f
        val top=floatArrayOf(14f,8f,18f)[i]
        Path().apply{
            moveTo(x,49f);lineTo(x,top);lineTo(x+12f,top-6f)
            lineTo(x+12f,43f);close()
        }
    }
    private val colors=intArrayOf(ink,accent,SettingsChrome.mix(ink,accent,.45f))
    init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
    override fun onDraw(canvas:Canvas){
        val scale=minOf(width,height)/52f
        canvas.save()
        canvas.translate((width-scale*52)/2,(height-scale*52)/2)
        canvas.scale(scale,scale)
        for(i in panes.indices){face.color=colors[i];canvas.drawPath(panes[i],face)}
        canvas.restore()
    }
}
