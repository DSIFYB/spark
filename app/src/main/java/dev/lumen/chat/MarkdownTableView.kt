package dev.lumen.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.BackgroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.util.TypedValue
import kotlin.math.ceil

/** Native adaptive tables, no WebView/HTML, no formula/source loss when adapting
 * to the measured width. Dense comparison matrices retain a genuine scroll grid. */
internal object MarkdownTableView {
    fun make(context:Context,table:MarkdownTable,darkMode:Boolean,typeface:Typeface,fontSp:Float):View {
        val density=context.resources.displayMetrics.density
        val textFace=typeface
        fun dp(n:Int)=(n*density+.5f).toInt()
        val ink=if(darkMode)0xfff2f3f5.toInt() else 0xff20242a.toInt()
        val muted=if(darkMode)0xffb0b4bc.toInt() else 0xff56606a.toInt()
        val head=if(darkMode)0xff26292f.toInt() else 0xffedf0f3.toInt()
        val surface=if(darkMode)0xff191c20.toInt() else 0xfffafbfc.toInt()
        val alternate=if(darkMode)0xff1e2125.toInt() else 0xfff3f5f7.toInt()
        val border=if(darkMode)0xff363a40.toInt() else 0xffdce0e5.toInt()
        val plotInk=if(darkMode)0xffcbd3dd.toInt() else 0xff3d5067.toInt()
        val isEnglish=SparkLocale.isEnglish(context)
        val series=SparkDateSeries.from(table)
        val colCount=table.header.size.coerceIn(1,16)
        val effective=fontSp.coerceIn(12f,64f)
        val actualTextDp=TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,effective,context.resources.displayMetrics)/density
        val baseWidth=dp(ceil(maxOf(108f,actualTextDp*6f+14f)).toInt())
        fun cell(raw:String,align:MarkdownTableAlign,isHeader:Boolean,record:Boolean=false,label:Boolean=false):TextView{
            val size=if(label)(effective-1.5f).coerceAtLeast(11f) else effective
            val hasMath=runCatching{MathRender.hasMath(raw)}.getOrDefault(false)
            val mathView=if(hasMath)runCatching{MathRender.fallbackView(context,raw,darkMode,size)}.getOrNull() else null
            return (mathView?:TextView(context)).apply{
                setTextColor(if(label)muted else ink);textSize=size
                this.typeface=if(isHeader||label){
                    if(android.os.Build.VERSION.SDK_INT>=28)Typeface.create(textFace,650,false)
                    else Typeface.create(textFace,Typeface.BOLD)
                }else textFace
                if(!isHeader)fontFeatureSettings="tnum"
                gravity=Gravity.TOP or if(record)Gravity.LEFT else when(align){
                    MarkdownTableAlign.CENTER->Gravity.CENTER_HORIZONTAL
                    MarkdownTableAlign.RIGHT->Gravity.RIGHT
                    else->Gravity.LEFT
                }
                if(record){
                    setPadding(0,if(label)dp(2) else 0,0,if(label)dp(1) else dp(4))
                    minHeight=0
                }else{setPadding(dp(9),dp(7),dp(9),dp(7));minHeight=dp(35)}
                setLineSpacing(dp(1).toFloat(),1.08f)
                setTextIsSelectable(true)
                if(mathView==null)text=inline(raw,head)
                if(isHeader&&!record&&android.os.Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
            }
        }
        fun build(outer:LinearLayout,mode:MarkdownTableLayout,pairRecords:Boolean,drawSeries:Boolean){
            val content=LinearLayout(context).apply{
                orientation=LinearLayout.VERTICAL
                background=GradientDrawable().apply{setColor(surface);cornerRadius=dp(16).toFloat();setStroke(dp(1).coerceAtLeast(1),border)}
                clipToOutline=true;setPadding(dp(1),dp(1),dp(1),dp(1))
            }
            val scrollGrid=mode==MarkdownTableLayout.SCROLL_GRID
            fun addRule(){
                if(content.childCount>0)content.addView(View(context).apply{setBackgroundColor(border)},LinearLayout.LayoutParams(-1,dp(1).coerceAtLeast(1)))
            }
            fun addGridRow(row:List<String>,isHeader:Boolean,rowIndex:Int){
            val line=LinearLayout(context).apply{
                orientation=LinearLayout.HORIZONTAL;gravity=Gravity.TOP
                setBackgroundColor(if(isHeader)head else if(rowIndex%2==0)surface else alternate)
            }
            for(i in 0 until colCount){
                if(i>0&&scrollGrid)line.addView(View(context).apply{
                    setBackgroundColor(border);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },LinearLayout.LayoutParams(dp(1).coerceAtLeast(1),LinearLayout.LayoutParams.MATCH_PARENT))
                val align=table.align.getOrElse(i){MarkdownTableAlign.LEFT}
                val raw=row.getOrElse(i){""}
                val value=cell(raw,align,isHeader)
                val p=if(scrollGrid)LinearLayout.LayoutParams(baseWidth,LinearLayout.LayoutParams.WRAP_CONTENT) else {
                    // For a two-column definition table give the explanation more room.
                    val weight=if(colCount==2){if(i==0)0.39f else 0.61f}else 1f
                    LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,weight)
                }
                line.addView(value,p)
            }
            addRule()
            content.addView(line,LinearLayout.LayoutParams(-1,-2))
            }
            if(drawSeries&&series!=null){
                // A compact plot above the original table; values and labels
                // remain selectable and unchanged in their actual cells.
                val plot=LinearLayout(context).apply{
                    orientation=LinearLayout.VERTICAL
                    setPadding(dp(10),dp(8),dp(10),dp(6))
                    setBackgroundColor(alternate)
                }
                fun caption(value:String)=TextView(context).apply{
                    text=value;textSize=12f;setTextColor(muted);includeFontPadding=false
                    this.typeface=textFace
                }
                plot.addView(caption(if(isEnglish)"Trend by date" else "Динамика по датам"),LinearLayout.LayoutParams(-1,-2))
                plot.addView(DateDots(context,series.points,plotInk,border),LinearLayout.LayoutParams(-1,dp(39)).apply{topMargin=dp(3)})
                val dates=LinearLayout(context).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.TOP}
                dates.addView(caption(series.firstDate),LinearLayout.LayoutParams(0,-2,1f))
                dates.addView(caption(series.lastDate).apply{gravity=Gravity.END},LinearLayout.LayoutParams(0,-2,1f))
                plot.addView(dates,LinearLayout.LayoutParams(-1,-2))
                content.addView(plot,LinearLayout.LayoutParams(-1,-2))
            }
            if(mode==MarkdownTableLayout.RECORDS){
                // Every original header and value is retained in order; record
                // labels use quieter typography, never hide the numeric/text data.
                val rows=table.rows.ifEmpty{listOf(emptyList())}
                rows.forEachIndexed{rowIndex,row->
                    val record=LinearLayout(context).apply{
                        orientation=LinearLayout.VERTICAL
                        setPadding(dp(10),dp(6),dp(10),dp(4))
                        setBackgroundColor(if(rowIndex%2==0)surface else alternate)
                    }
                    for(i in 0 until colCount){
                        val title=table.header.getOrElse(i){""}.ifBlank{if(isEnglish)"Column ${i+1}" else "Столбец ${i+1}"}
                        val name=cell(title,MarkdownTableAlign.LEFT,true,record=true,label=true)
                        val value=if(row.isNotEmpty())cell(row.getOrElse(i){""},MarkdownTableAlign.LEFT,false,record=true)else null
                        if(value!=null&&pairRecords){
                            val pair=LinearLayout(context).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.TOP}
                            pair.addView(name,LinearLayout.LayoutParams(0,-2,.38f).apply{rightMargin=dp(8)})
                            pair.addView(value,LinearLayout.LayoutParams(0,-2,.62f));record.addView(pair,LinearLayout.LayoutParams(-1,-2))
                        }else{
                            record.addView(name,LinearLayout.LayoutParams(-1,-2))
                            if(value!=null)record.addView(value,LinearLayout.LayoutParams(-1,-2))
                        }
                    }
                    addRule();content.addView(record,LinearLayout.LayoutParams(-1,-2))
                }
            }else{
                addGridRow(table.header,true,0)
                table.rows.forEachIndexed{i,row->addGridRow(row,false,i)}
            }
            if(scrollGrid){
                val scroll=HorizontalScrollView(context).apply{
                    isFillViewport=true;isHorizontalScrollBarEnabled=true;isScrollbarFadingEnabled=false;clipToPadding=false
                }
                scroll.addView(content,FrameLayout.LayoutParams(baseWidth*colCount+dp(colCount+1),-2))
                outer.addView(scroll,LinearLayout.LayoutParams(-1,-2))
            }else outer.addView(content,LinearLayout.LayoutParams(-1,-2))
            if(table.omittedRows>0||table.clippedCells){
                val note=listOfNotNull(
                    if(table.omittedRows>0)if(isEnglish)"${table.omittedRows} more rows in the original message" else "Ещё ${table.omittedRows} строк в исходном сообщении" else null,
                    if(table.clippedCells)if(isEnglish)"Long cells shortened" else "Длинные ячейки сокращены" else null
                ).joinToString(" · ")
                outer.addView(TextView(context).apply{setTextColor(muted);textSize=12f;text=note;setPadding(dp(2),dp(7),dp(2),0)},LinearLayout.LayoutParams(-1,-2))
            }
        }
        return object:LinearLayout(context){
            private var layoutMode:Triple<MarkdownTableLayout,Boolean,Boolean>?=null
            init{orientation=VERTICAL}
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
                val width=if(View.MeasureSpec.getMode(widthMeasureSpec)==View.MeasureSpec.UNSPECIFIED)
                    context.resources.displayMetrics.widthPixels else View.MeasureSpec.getSize(widthMeasureSpec)
                val usable=(width-paddingLeft-paddingRight-dp(colCount+1)).coerceAtLeast(1)/density
                val desired=MarkdownTableLayoutPolicy.choose(table,usable,actualTextDp)
                val pairRecords=desired==MarkdownTableLayout.RECORDS&&MarkdownTableLayoutPolicy.pairRecords(usable,actualTextDp)
                val drawSeries=series!=null&&SparkDateSeries.plotFits(usable,actualTextDp)
                val key=Triple(desired,pairRecords,drawSeries)
                if(key!=layoutMode){
                    layoutMode=key
                    removeAllViews()
                    build(this,desired,pairRecords,drawSeries)
                }
                super.onMeasure(widthMeasureSpec,heightMeasureSpec)
            }
        }
    }
    /** Present the verified dates and values without interpolated data markers.
     * Canvas never spins or triggers network, and TalkBack uses the actual cells. */
    private class DateDots(context:Context,private val points:List<SparkDateSeries.Point>,
                           private val ink:Int,private val guide:Int):View(context){
        private val d=resources.displayMetrics.density
        private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeCap=Paint.Cap.ROUND}
        init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas)
            val left=3f*d;val right=width-left;val top=5f*d;val bottom=height-top
            if(right<=left||bottom<=top)return
            val spanX=right-left;val spanY=bottom-top
            pen.style=Paint.Style.FILL;pen.color=guide
            val dots=(spanX/(8*d)).toInt().coerceIn(2,56)
            for(j in 0..2)for(i in 0..dots){
                canvas.drawCircle(left+spanX*i/dots,top+spanY*j/2, d*.72f,pen)
            }
            var previous:SparkDateSeries.Point?=null
            pen.color=ink;pen.strokeWidth=d*1.35f
            for(point in points){
                val x=left+spanX*point.x;val y=bottom-spanY*point.y
                previous?.let{canvas.drawLine(left+spanX*it.x,bottom-spanY*it.y,x,y,pen)}
                previous=point
            }
            for(point in points)canvas.drawCircle(left+spanX*point.x,bottom-spanY*point.y,2.1f*d,pen)
        }
    }

    /** Inline emphasis and code only. Math source remains literal rather than invented. */
    private fun inline(raw:String,codeBackground:Int):CharSequence {
        val out=SpannableStringBuilder()
        val token=Regex("""\*\*([^*]+)\*\*|\*([^*]+)\*""")
        for(part in MathMarkup.parts(raw)){
            if(part.code){
                val start=out.length
                out.append(part.codeText ?: part.raw)
                if(out.length>start){
                    out.setSpan(TypefaceSpan("monospace"),start,out.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(BackgroundColorSpan(codeBackground),start,out.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                continue
            }
            if(part.tex!=null){out.append(part.raw);continue}
            var end=0
            for(m in token.findAll(part.raw)){
                out.append(part.raw.substring(end,m.range.first));val start=out.length
                out.append(m.groups[1]?.value?:m.groups[2]?.value.orEmpty())
                if(out.length>start)
                    out.setSpan(StyleSpan(if(m.groups[1]!=null)Typeface.BOLD else Typeface.ITALIC),start,out.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                end=m.range.last+1
            }
            out.append(part.raw.substring(end))
        }
        return out
    }
}
