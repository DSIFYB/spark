package dev.lumen.chat

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.text.TextPaint
import android.text.style.MetricAffectingSpan

/** Bundled, offline typography. Personal reading-font selection remains independent. */
internal object SparkTypography {
    private val cache=HashMap<String,Typeface>()
    @Synchronized private fun font(context:Context,path:String,weight:Int?,fallback:Typeface):Typeface {
        val key="$path:$weight"
        return cache.getOrPut(key) {
            runCatching {
                if(weight==null) Typeface.createFromAsset(context.assets,path)
                else Typeface.Builder(context.assets,path).setWeight(weight)
                    .setFontVariationSettings("'wght' $weight").build() ?: fallback
            }.getOrDefault(fallback)
        }
    }
    private fun systemSans(weight:Int):Typeface =
        if(Build.VERSION.SDK_INT>=28)Typeface.create(Typeface.DEFAULT,weight,false)
        else if(weight>=600)Typeface.DEFAULT_BOLD else Typeface.DEFAULT

    fun ui(context:Context,weight:Int=SparkDesignTokens.Type.REGULAR)=
        font(context,SparkDesignTokens.Type.UI_FONT,weight,systemSans(weight))
    fun title(context:Context)=ui(context,SparkDesignTokens.Type.TITLE_WEIGHT)
    fun heading(context:Context,classic:Typeface):Typeface =
        font(context,SparkDesignTokens.Type.UI_FONT,SparkDesignTokens.Type.HEADING,classic)
    fun reading(context:Context,weight:Int=SparkDesignTokens.Type.REGULAR)=
        font(context,SparkDesignTokens.Type.SANS_READING_FONT,weight,systemSans(weight))
    /** Book remains opt-in. The lighter optical reading face is not a bold
     * display face; Android's system font size/weight accessibility still applies. */
    fun book(context:Context)=font(context,SparkDesignTokens.Type.READING_FONT,350,Typeface.create("serif",Typeface.NORMAL))
    /** The target is a baseline distance in em, NOT a multiplier on the
     * natural font metrics. Source Serif's 1.37-em ascent/descent made the
     * old 1.42x spacing almost two em; Golos also gained needless leading.
     * Never clamp the measured natural metrics when larger glyphs need room. */
    fun applyAnswerRhythm(view:android.widget.TextView) {
        view.paint.isFakeBoldText=false
        val extra=ChatMessagePresentation.answerLeadingPx(view.textSize,view.paint.fontSpacing)
        view.setLineSpacing(extra,1f)
    }
    fun headingSpan(context:Context):MetricAffectingSpan {
        val face=ui(context,SparkDesignTokens.Type.ANSWER_HEADING_WEIGHT)
        return object:MetricAffectingSpan(){
            override fun updateDrawState(tp:TextPaint){tp.typeface=face;tp.isFakeBoldText=false}
            override fun updateMeasureState(tp:TextPaint){tp.typeface=face;tp.isFakeBoldText=false}
        }
    }
    fun mono(context:Context)=font(context,SparkDesignTokens.Type.MONO_FONT,null,Typeface.MONOSPACE)
    /** Works from API 26; switching the family doesn't expose unrendered Markdown. */
    fun monoSpan(context:Context):MetricAffectingSpan {
        val type=mono(context)
        return object:MetricAffectingSpan(){
            override fun updateDrawState(tp:TextPaint){tp.typeface=type}
            override fun updateMeasureState(tp:TextPaint){tp.typeface=type}
        }
    }
}
