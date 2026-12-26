package dev.lumen.chat

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ReplacementSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.util.DisplayMetrics
import android.util.TypedValue
import kotlin.math.ceil

/** Screen-layout pages, not an estimate of exported Word/PDF page count.
 * Native measured text, bounded source, original source anchors. No WebView. */
internal object DocumentPreview {
    data class Plan(val pages:List<Page>,val paperWidth:Int,val contentWidth:Int,val contentHeight:Int)
    data class Page(val pieces:List<Piece>)
    data class Text(val display:CharSequence,val sourceSlices:List<DocumentStructure.SourceSlice>){
        fun slice(start:Int,end:Int)=Text(display.subSequence(start,end),DocumentAnchor.slice(sourceSlices,start,end))
    }
    sealed interface Piece {
        val anchor:DocumentStructure.SourceRange
        val firstOfBlock:Boolean
        data class Paragraph(
            override val anchor:DocumentStructure.SourceRange, val text:Text,
            val size:Float,val heading:Boolean,val center:Boolean,val code:Boolean,
            val leftIndent:Int,val top:Int,val bottom:Int,override val firstOfBlock:Boolean
        ):Piece
        data class TableRow(override val anchor:DocumentStructure.SourceRange,val cells:List<Text>,
            val widths:List<Int>,val alignments:List<DocumentStructure.TableAlignment>,val header:Boolean,override val firstOfBlock:Boolean):Piece
    }
    fun columns(width:Int,count:Int,min:Int):List<Int>{
        require(count in 2..12)
        val total=maxOf(width,min*count)
        return List(count){total/count+if(it<total%count)1 else 0}
    }
    fun fontSize(style:String)=when(style){"Title"->22f;"Heading1"->17f;"Heading2"->15.5f;"Heading3"->14.5f;"Code"->12f;else->13.5f}
    fun heading(style:String)=style=="Title"||style.startsWith("Heading")
    fun plan(doc:DocumentStructure.Parsed,paperWidth:Int,contentWidth:Int,contentHeight:Int,
             metrics:DisplayMetrics,face:Typeface,dark:Boolean):Plan{
        require(doc.ranges.size==doc.blocks.size)
        val width=contentWidth.coerceAtLeast(1);val height=contentHeight.coerceAtLeast(1)
        fun dp(n:Int)=ceil(n*metrics.density).toInt().coerceAtLeast(1)
        val pages=ArrayList<Page>();val current=ArrayList<Piece>();var used=0
        fun next(){
            if(current.isNotEmpty()){pages.add(Page(current.toList()));current.clear()}
            used=0
        }
        fun paint(size:Float,heading:Boolean,code:Boolean=false)=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{
            textSize=TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,size,metrics)
            this.typeface=if(code)Typeface.MONOSPACE else if(heading)Typeface.create(face,Typeface.BOLD) else Typeface.create(face,Typeface.NORMAL)
            color=if(dark)0xffeeeeec.toInt() else Color.BLACK
        }
        fun layout(value:CharSequence,size:Float,bold:Boolean,code:Boolean,w:Int,center:Boolean=false):StaticLayout =
            StaticLayout.Builder.obtain(value,0,value.length,paint(size,bold,code),w.coerceAtLeast(1))
                .setIncludePad(false).setAlignment(if(center)Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(dp(2).toFloat(),1.08f).setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).build()
        fun spanText(spans:List<DocumentStructure.Span>,w:Int,prefix:String=""):Text{
            val body=SpannableStringBuilder(prefix)
            val sources=ArrayList<DocumentStructure.SourceSlice>()
            for(s in spans){
                val start=body.length
                val m=s.math
                if(m==null){
                    body.append(s.text)
                    for(slice in s.sourceSlices)sources.add(slice.copy(visibleStart=start+slice.visibleStart))
                }
                else {
                    val matrix=(m as? DocumentStructure.MathNode.Matrix)?:((m as? DocumentStructure.MathNode.Seq)?.parts?.singleOrNull() as? DocumentStructure.MathNode.Matrix)
                    if(matrix!=null){
                        // Render every matrix row as a bounded readable native
                        // line; formulas remain exact editable OMML in Word.
                        val values=matrix.rows.map{row->row.map(DocumentStructure::mathText)}
                        val cellWidths=values.first().indices.map{i->values.maxOf{it[i].length}.coerceAtMost(32)}
                        body.append(values.joinToString("\n"){row->
                            row.mapIndexed{i,v->v.padStart(cellWidths[i])}.joinToString("   ",matrix.left.ifEmpty{"["}+"  ","  "+matrix.right.ifEmpty{"]"})
                        })
                        if(body.length>start)body.setSpan(TypefaceSpan("monospace"),start,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }else{
                        val rendered=runCatching{NativeMath.format(s.text,w,if(dark)0xff282828.toInt() else 0xffeeeeee.toInt())}.getOrNull()
                        val native=rendered as? android.text.Spanned
                        if(native!=null&&native.getSpans(0,native.length,ReplacementSpan::class.java).isNotEmpty()){
                            var end=native.length
                            while(end>0&&native[end-1]=='\n')end--
                            body.append(native.subSequence(0,end))
                        }else body.append(DocumentStructure.mathText(m))
                    }
                }
                if(s.bold&&body.length>start)body.setSpan(StyleSpan(Typeface.BOLD),start,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            return Text(body,sources)
        }
        for((index,block) in doc.blocks.withIndex()){
            check(!Thread.currentThread().isInterrupted){"Preview cancelled"}
            val anchor=doc.ranges[index]
            when(block){
                DocumentStructure.Block.PageBreak->next()
                is DocumentStructure.Block.Paragraph->{
                    if(block.style=="Normal"&&block.spans.all{it.text.isBlank()}){
                        if(current.isNotEmpty())used=(used+dp(4)).coerceAtMost(height)
                        continue
                    }
                    val h=heading(block.style);val code=block.style=="Code";val size=fontSize(block.style)
                    val indent=if(block.listId>0)dp(12) else 0
                    val prefix=if(block.listId>0)block.ordinal?.let{"$it. "}?: "• " else ""
                    val value=spanText(block.spans,width-indent,prefix)
                    val measured=layout(value.display,size,h,code,width-indent,block.displayMath)
                    if(measured.lineCount==0)continue
                    val top=if(h)dp(8) else 0
                    val bottom=if(code)0 else if(h)dp(6) else dp(5)
                    val firstLineHeight=measured.getLineBottom(0)
                    val keep=if(h)minOf(measured.height+top+bottom+dp(22),height) else firstLineHeight+top
                    if(current.isNotEmpty()&&used+keep>height)next()
                    var first=0
                    while(first<measured.lineCount){
                        val before=if(first==0&&current.isNotEmpty())top else 0
                        val available=height-used-before
                        val offset=measured.getLineTop(first)
                        var end=first
                        while(end<measured.lineCount&&measured.getLineBottom(end)-offset+(if(end==measured.lineCount-1)bottom else 0)<=available)end++
                        if(end==first&&current.isNotEmpty()){next();continue}
                        if(end==first)end++ // an oversized formula remains scrollable, never clipped/lost
                        val startText=measured.getLineStart(first);val endText=measured.getLineEnd(end-1)
                        val after=if(end==measured.lineCount)bottom else 0
                        current.add(Piece.Paragraph(anchor,value.slice(startText,endText),size,h,block.displayMath,code,
                            indent,before,after,first==0))
                        used+=measured.getLineBottom(end-1)-offset+before+after
                        first=end
                        if(first<measured.lineCount)next()
                    }
                }
                is DocumentStructure.Block.Table->{
                    val geometry=DocumentStructure.tableGeometry(block,width,dp(96))
                    val widths=geometry.widths.toList()
                    val padding=dp(6)
                    fun row(row:List<List<DocumentStructure.Span>>,header:Boolean,first:Boolean):Pair<Piece.TableRow,Int>{
                        val cellValues=row.mapIndexed{i,spans->spanText(spans,widths[i]-padding*2)}
                        val measure=cellValues.mapIndexed{i,value->layout(value.display,12.5f,header,false,widths[i]-padding*2).height}
                        return Piece.TableRow(anchor,cellValues,widths,if(header)geometry.header else geometry.body,header,first) to (measure.maxOrNull()?:dp(16))+padding*2+dp(1)
                    }
                    val head=row(block.rows.first(),true,true)
                    for((idx,cells) in block.rows.withIndex()){
                        val line=if(idx==0)head else row(cells,false,false)
                        if(current.isNotEmpty()&&used+line.second>height){
                            next()
                            if(idx!=0&&head.second<height/3){
                                current.add(head.first.copy(firstOfBlock=false));used+=head.second
                            }
                        }
                        current.add(line.first);used+=line.second
                        // A single taller-than-paper row stays fully scrollable.
                        if(used>=height)next()
                    }
                    if(current.isNotEmpty())used=(used+dp(5)).coerceAtMost(height)
                }
            }
        }
        next()
        return Plan(pages,paperWidth,width,height)
    }
}
