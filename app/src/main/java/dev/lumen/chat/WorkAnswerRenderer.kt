package dev.lumen.chat

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.MetricAffectingSpan
import android.text.style.LineHeightSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/** Final Work replies use native text only. Source, tools and artifacts are
 * independent: no source block is executed or treated as an actual result. */
internal object WorkAnswerRenderer {
    private fun face(base:Typeface,weight:Int=400,italic:Boolean=false):Typeface =
        if(Build.VERSION.SDK_INT>=28)Typeface.create(base,weight,italic)
        else if(weight==400&&!italic)base else Typeface.create(base,
            (if(weight>=600)Typeface.BOLD else Typeface.NORMAL) or (if(italic)Typeface.ITALIC else 0))
    private class FaceSpan(private val face:Typeface):MetricAffectingSpan(){
        override fun updateMeasureState(paint:TextPaint){paint.typeface=face;paint.isFakeBoldText=false}
        override fun updateDrawState(paint:TextPaint){paint.typeface=face;paint.isFakeBoldText=false}
    }

    /** A blank paragraph row is spacing, not a full extra text line. */
    private class ParagraphGap(private val heightPx:Int):LineHeightSpan{
        override fun chooseHeight(text:CharSequence,start:Int,end:Int,spanstartv:Int,v:Int,fm:Paint.FontMetricsInt){
            if(fm.descent-fm.ascent>heightPx){fm.ascent=-heightPx;fm.descent=0;fm.top=fm.ascent;fm.bottom=0}
        }
    }

    fun add(context:Context,parent:LinearLayout,answer:String,dark:Boolean,fontSize:Float,book:Boolean,
            regular:Typeface,ink:Int,muted:Int,soft:Int,copy:(String)->Unit){
        val density=context.resources.displayMetrics.density
        fun dp(value:Int)=(value*density+.5f).toInt()
        // The caller already supplies the selected native reading face.
        // Recreating it as 400 loses the actual variable weight on Android.
        val normal=regular
        val mono=SparkTypography.mono(context)
        val flags=Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        var shown=false
        fun push(view:View,space:Int=6){
            parent.addView(view,LinearLayout.LayoutParams(-1,-2).apply{if(shown)topMargin=dp(space)})
            shown=true
        }
        fun label(value:CharSequence,size:Float,color:Int,font:Typeface=normal):TextView=TextView(context).apply{
            text=value;textSize=size;setTextColor(color);typeface=font;includeFontPadding=false
            setLineSpacing(dp(2).toFloat(),1.06f)
        }

        fun code(language:String,source:String){
            val panel=LinearLayout(context).apply{
                orientation=LinearLayout.VERTICAL
                background=GradientDrawable().apply{setColor(soft);cornerRadius=dp(12).toFloat()}
                setPadding(dp(10),0,dp(8),dp(8))
            }
            val row=LinearLayout(context).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            val title=language.take(40).ifBlank{SparkLocale.t(context,"Код","Code")}
            row.addView(label(title,12f,muted).apply{
                gravity=Gravity.CENTER_VERTICAL;minHeight=dp(48);maxLines=1
                ellipsize=android.text.TextUtils.TruncateAt.END
            },LinearLayout.LayoutParams(0,-2,1f))
            val copyLabel=SparkLocale.t(context,"Копировать","Copy")
            row.addView(label(copyLabel,13f,muted,SparkTypography.ui(context,SparkDesignTokens.Type.CONTROL_WEIGHT)).apply{
                gravity=Gravity.CENTER;minHeight=dp(48);minWidth=dp(48);setPadding(dp(8),dp(4),dp(8),dp(4))
                contentDescription=SparkLocale.t(context,"Копировать код","Copy code")
                isFocusable=true;isClickable=true
                background=RippleDrawable(ColorStateList.valueOf(if(dark)0x26ffffff else 0x16000000),
                    null,GradientDrawable().apply{setColor(Color.WHITE);cornerRadius=dp(9).toFloat()})
                setOnClickListener{copy(source)}
            },LinearLayout.LayoutParams(-2,-2))
            panel.addView(row,LinearLayout.LayoutParams(-1,-2))
            val scroll=HorizontalScrollView(context).apply{
                isFillViewport=true;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
                contentDescription=SparkLocale.t(context,"Код, горизонтальная прокрутка","Code, horizontal scrolling")
            }
            // Do not truncate or transform code. What gets copied is precisely
            // the text between the opening/closing source delimiters.
            val excerpt=SourceExcerpt.fold(source)
            val sourceView=label(excerpt?:source,(fontSize-2f).coerceAtLeast(12f),ink,mono).apply{
                setTextIsSelectable(true);setHorizontallyScrolling(true)
            }
            scroll.addView(sourceView,android.widget.FrameLayout.LayoutParams(-2,-2))
            panel.addView(scroll,LinearLayout.LayoutParams(-1,-2))
            if(excerpt!=null){
                val expand=SparkLocale.t(context,"Показать весь код","Show full code")
                var full=false
                panel.addView(android.widget.Button(context).apply{
                    isAllCaps=false;text=expand;textSize=14f;minHeight=dp(48);setTextColor(ink)
                    background=RippleDrawable(ColorStateList.valueOf(if(dark)0x26ffffff else 0x16000000),null,GradientDrawable().apply{setColor(Color.WHITE);cornerRadius=dp(12).toFloat()})
                    setOnClickListener{full=!full;sourceView.text=if(full)source else excerpt;text=if(full)SparkLocale.t(context,"Свернуть код","Collapse code") else expand}
                },LinearLayout.LayoutParams(-1,-2))
            }
            push(panel)
        }

        fun prose(raw:String){
            if(raw.isBlank())return
            fun plain(value:String){
                val lines=WorkAnswerMarkup.lines(value)
                if(lines.isEmpty())return
                val hasMath=lines.any{line->line.runs.any{it.math}}
                fun build(width:Int):CharSequence=SpannableStringBuilder().apply{
                    for((lineIndex,line) in lines.withIndex()){
                        if(lineIndex>0){
                            val boundary=length;append('\n')
                            if(lines[lineIndex-1].runs.isEmpty())setSpan(ParagraphGap(dp(8).coerceAtLeast(1)),boundary,length,flags)
                        }
                        val lineStart=length
                        for(run in line.runs){
                            val from=length
                            if(run.math)append(NativeMath.format(run.text,width,soft)) else append(run.text)
                            if(length<=from)continue
                            val base=if(run.code)mono else normal
                            // Apply explicit weight even when mixed text contains
                            // monospace/math. Only paired emphasis or hierarchy
                            // can increase weight, never the entire reply.
                            if(run.code||run.bold||run.italic||line.heading>0){
                                val strong=run.bold||line.heading>0
                                val weight=if(strong)SparkDesignTokens.Type.ANSWER_HEADING_WEIGHT else if(run.code)400 else if(book)350 else SparkDesignTokens.Type.READING_WEIGHT
                                val styled=when{
                                    !book&&!run.code&&!run.italic&&strong->SparkTypography.reading(context,weight)
                                    !strong&&!run.italic->base
                                    else->face(base,weight,run.italic)
                                }
                                setSpan(FaceSpan(styled),from,length,flags)
                            }
                            if(run.code)setSpan(BackgroundColorSpan(soft),from,length,flags)
                        }
                        if(line.heading>0&&length>lineStart)
                            setSpan(RelativeSizeSpan(if(line.heading==1)1.16f else 1.08f),lineStart,length,flags)
                    }
                }
                val view=if(hasMath)object:TextView(context){
                    private var fitWidth=(context.resources.displayMetrics.widthPixels-dp(32)).coerceAtLeast(1)
                    init {text=build(fitWidth)}
                    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
                        if(View.MeasureSpec.getMode(widthMeasureSpec)!=View.MeasureSpec.UNSPECIFIED){
                            val width=(View.MeasureSpec.getSize(widthMeasureSpec)-totalPaddingLeft-totalPaddingRight-2).coerceAtLeast(1)
                            if(width!=fitWidth){fitWidth=width;text=build(fitWidth)}
                        }
                        super.onMeasure(widthMeasureSpec,heightMeasureSpec)
                    }
                } else TextView(context).apply{text=build((context.resources.displayMetrics.widthPixels-dp(32)).coerceAtLeast(1))}
                view.apply{
                    textSize=fontSize;setTextColor(ink);typeface=normal;paint.isFakeBoldText=false
                    includeFontPadding=false;SparkTypography.applyAnswerRhythm(this);setTextIsSelectable(true)
                }
                push(view)
            }

            // Preserve multiline display expressions as one native expression
            // instead of treating math rows as separate markdown lines.
            for(part in WorkAnswerMarkup.displayBlocks(raw))when(part){
                is WorkAnswerMarkup.DisplayBlock.Text->plain(part.raw)
                is WorkAnswerMarkup.DisplayBlock.Formula->{
                    val fit=MathRender.fallbackView(context,part.raw,dark,fontSize,book).apply{
                        typeface=normal;paint.isFakeBoldText=false;includeFontPadding=false;setTextColor(ink)
                        setLineSpacing(dp(2).toFloat(),1.06f)
                    }
                    push(fit,4)
                }
            }
        }

        for(block in WorkAnswerMarkup.blocks(answer)){
            when(block){
                is WorkAnswerMarkup.Block.Code->code(block.language,block.source)
                is WorkAnswerMarkup.Block.Prose->{
                    val parts=MarkdownTables.split(block.raw)
                    // The shared table projection is bounded. If it would omit
                    // data, expose the full source as selectable text rather
                    // than losing any rows or cell contents in Work.
                    if(parts.any{it is MarkdownTableSegment.Table&&(it.table.omittedRows>0||it.table.clippedCells)}){
                        code("Markdown",block.raw)
                    }else parts.forEach{part->when(part){
                        is MarkdownTableSegment.Text->prose(part.text)
                        is MarkdownTableSegment.Table->push(MarkdownTableView.make(context,part.table,dark,normal,fontSize))
                    }}
                }
            }
        }
    }
}
