package dev.lumen.chat

import android.graphics.Color
import android.graphics.drawable.GradientDrawable

/** Static glass tint. No screen captures, offscreen blur or per-frame sampling. */
internal object GlassSurface {
    fun tint(surface:Int,accent:Int,dark:Boolean):IntArray{
        fun alpha(color:Int,a:Int)=(color and 0xffffff) or (a shl 24)
        return intArrayOf(
            alpha(SettingsChrome.mix(surface,Color.WHITE,if(dark).09f else .5f),245),
            alpha(surface,if(dark)212 else 196),
            alpha(SettingsChrome.mix(surface,accent,if(dark).09f else .065f),221)
        )
    }
    fun panel(surface:Int,accent:Int,dark:Boolean,radius:Int,width:Int)=
        GradientDrawable(GradientDrawable.Orientation.TL_BR,tint(surface,accent,dark)).apply{
            cornerRadius=radius.toFloat()
            setStroke(width,if(dark)0x28ffffff else 0xcaffffff.toInt())
        }
}
