package dev.lumen.chat

import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Built-in document skill. No visible chat item, provider tool, additional
 * request, or user-data store. These are the existing scoped wire rules:
 * source reading is selected by the document-tool gate, formatting by the
 * actual DOCX/PDF target, and Work verification by its composition step.
 * Keep the generic file envelope and the explicit user's format authoritative.
 */
internal object SparkDocumentSkill {
    const val READ_SCOPE="Documents stay local: use source = exact current catalog alias"
    fun readDescription(native:Boolean)="document_read: "+(if(native)"" else "source, start, end (1-based integers); ")+
        "read one range of original units. Distinguish PDF pages, logical chunks, clipped/scanned units and partial coverage"
    const val FORMATTING="Follow the user's supplied template and formatting requirements where supported. For academic/technical documents default to a clean, restrained scientific style: clear title and hierarchy, unbold body prose, simple tables with named columns/units, concise cells and consistent precision, readable equations, and numbered tables or figures only when useful. Preserve all requested sections; never invent observations or citations, pad pages, or add ornamental styling."
    const val CHECK_WORK=" For DOCX/PDF follow the target format guidance. Do not wrap document text in a code fence. Before returning, check all requested sections, examples, calculations, and readable equations; remove placeholder or duplicated sections. Fill genuine gaps now, not a separate routine API review. Never claim exact rendered page count."
}
internal object DocumentStyleGuidance {
    const val PROMPT = SparkDocumentSkill.FORMATTING
}
/** v1 remains byte-for-byte compatible; v2 is a closed, bounded layout
 * vocabulary. The provider cannot provide OOXML, font paths, or URLs. */
internal data class DocxLayout(
    val titleCentered:Boolean=false,val bodyJustified:Boolean=false,val firstLine125:Boolean=false,
    val v2:Boolean=false,val font:String="Arial",val pointSize:Int?=null,val headingPt:Int?=null,val line:Int=288,
    val width:Int=11906,val height:Int=16838,val left:Int=1134,val right:Int=1134,
    val top:Int=1134,val bottom:Int=1134,val footer:String="right",val hideFirst:Boolean=false,
    val indent:Int=if(firstLine125)709 else 0,val numbered:Boolean=true
)
internal object DocxLayoutDirective {
    private const val PREFIX="[SPARK_DOCX_STYLE"
    const val PROMPT="DOCX only: when exact layout is requested put this optional metadata on the FIRST line, selecting only requested key=value pairs: [SPARK_DOCX_STYLE v=2 paper=A4 font=TNR pt=14 heading_pt=16 line=1.5 margins_mm=30,15,20,20 first_mm=12.5 body=justify title=center footer=center cover=hide]. Margins order left,right,top,bottom (10..40 mm). Paper A4/Letter; font TNR/Arial/Calibri; pt 8..24, heading_pt 8..32 (H1); line 1/1.15/1.5/2; first_mm 0/5/10/12.5/15; footer left/center/right. Add numbers=off to suppress all page numbers. cover=hide leaves the first physical page unnumbered, then 2,3... Use standalone [PAGE_BREAK] at actual section boundaries, including after a separate cover. No metadata in PDF or continuations. Never promise rendered page counts. Older form also accepted: [SPARK_DOCX_STYLE title=center body=justify first_line=1.25cm]."
    private val syntax=Regex("""^\[SPARK_DOCX_STYLE( title=center)?( body=justify)?( first_line=1\.25cm)?]$""")
    data class Decoded(val layout:DocxLayout,val body:String,val bodyOffset:Int)
    private fun reservedLine(value:String):Boolean{
        val line=value.trimStart()
        return line.startsWith(PREFIX)&&line.getOrNull(PREFIX.length).let{it==null||it==']'||it.isWhitespace()}
    }
    private fun hasReserved(source:String)=source.contains(PREFIX)&&source.lineSequence().any(::reservedLine)
    fun decode(source:String):Decoded{
        if(!hasReserved(source)){
            val (_,body)=PageStyle.split(source)
            return Decoded(DocxLayout(),body,source.length-body.length)
        }
        val end=source.indexOfAny(charArrayOf('\r','\n'))
        require(end>0){"Параметры DOCX требуют непустого текста документа."}
        require(end<=240){"Слишком длинная строка оформления DOCX."}
        val head=source.substring(0,end)
        val layout=if(head.startsWith("[SPARK_DOCX_STYLE v=2 ")) decodeV2(head) else {
            val match=syntax.matchEntire(head)?:throw IllegalArgumentException("Некорректные параметры оформления DOCX.")
            DocxLayout(match.groupValues[1].isNotEmpty(),match.groupValues[2].isNotEmpty(),match.groupValues[3].isNotEmpty()).also {
                require(it.titleCentered||it.bodyJustified||it.firstLine125){"Не указаны параметры оформления DOCX."}
            }
        }
        val offset=end+if(source[end]=='\r'&&source.getOrNull(end+1)=='\n')2 else 1
        val body=source.substring(offset)
        require(body.isNotBlank()&&!hasReserved(body)){"Некорректное расположение параметров оформления DOCX."}
        WorkDocumentText.sections(body)
        return Decoded(layout,body,offset)
    }
    private fun decodeV2(header:String):DocxLayout {
        fun invalid():Nothing=throw IllegalArgumentException("Некорректные параметры оформления DOCX.")
        if(!header.endsWith(']'))invalid()
        val seen=HashSet<String>()
        var l=DocxLayout(v2=true)
        fun number(value:String,min:Int,max:Int):Int = value.toIntOrNull()?.takeIf{it in min..max && it.toString()==value}?:invalid()
        // 1 mm = 1440/25.4 twips; nearest integer, no locale-dependent conversion.
        fun mm(n:Int)=(n*14400+127)/254
        for(pair in header.removePrefix("[SPARK_DOCX_STYLE v=2 ").dropLast(1).split(' ')){
            val k=pair.substringBefore('=');val v=pair.substringAfter('=',"")
            if(!seen.add(k)||v.isEmpty())invalid()
            l=when(k){
                "paper"->when(v){"A4"->l;"Letter"->l.copy(width=12240,height=15840);else->invalid()}
                "font"->l.copy(font=when(v){"TNR"->"Times New Roman";"Arial","Calibri"->v;else->invalid()})
                "pt"->l.copy(pointSize=number(v,8,24))
                "heading_pt"->l.copy(headingPt=number(v,8,32))
                "line"->l.copy(line=when(v){"1"->240;"1.15"->276;"1.5"->360;"2"->480;else->invalid()})
                "margins_mm"->{val m=v.split(',').map{mm(number(it,10,40))};if(m.size!=4)invalid()
                    l.copy(left=m[0],right=m[1],top=m[2],bottom=m[3])}
                "first_mm"->l.copy(indent=when(v){"0"->0;"5"->283;"10"->567;"12.5"->709;"15"->850;else->invalid()})
                "title"->if(v=="center")l.copy(titleCentered=true) else invalid()
                "body"->if(v=="justify")l.copy(bodyJustified=true) else invalid()
                "footer"->if(v in setOf("left","center","right"))l.copy(footer=v) else invalid()
                "numbers"->if(v=="off")l.copy(numbered=false) else invalid()
                "cover"->if(v=="hide")l.copy(hideFirst=true) else invalid()
                else->invalid()
            }
        }
        return l
    }
    fun validFor(format:ArtifactFormat,source:String):Boolean=
        when(format){
            ArtifactFormat.DOCX->runCatching{decode(source);PageStyle.split(source).first==null}.getOrDefault(false)
            ArtifactFormat.PDF->!hasReserved(source)&&runCatching{PageStyle.split(source);true}.getOrDefault(false)
            else->!hasReserved(source)
        }
}
/** Bounded local document interpretation; never executes Markdown, TeX or HTML. */
internal object DocumentStructure {
    const val GUIDANCE = "Use structured Markdown: # document title, ## section, ### subsection; regular unbold body paragraphs, **bold** only important short phrases, - bullets, 1. numbered items; pipe tables with a header and separator row. Use \\( ... \\) or \\[ ... \\] for explicit math (fractions, powers, roots, matrices); use ordinary LaTeX backslashes in literal Markdown; escape them only when the response protocol requires JSON. A standalone [PAGE_BREAK] is only for a meaningful section break, never padding. No raw Word/PDF markup. " + DocumentStyleGuidance.PROMPT
    /** A literal, one-to-one displayed UTF-16 interval. Removed markers, transformed
     * escapes and rendered formulas intentionally have no mapped displayed offsets. */
    data class SourceSlice(val visibleStart:Int,val sourceStart:Int,val length:Int)
    data class Span(val text: String, val bold: Boolean = false, val math: MathNode? = null,
        val sourceSlices:List<SourceSlice> = emptyList())
    sealed interface Block {
        data class Paragraph(val spans: List<Span>, val style: String = "Normal", val listId: Int = 0,
            val ordinal: Int? = null, val displayMath: Boolean = false) : Block
        data class Table(val rows: List<List<List<Span>>>, val alignments: List<TableAlignment> = emptyList()) : Block
        object PageBreak : Block
    }
    /** Original UTF-16 offsets; no normalization or text-search based anchoring. */
    data class SourceRange(val start:Int,val end:Int)
    data class Parsed(val blocks: List<Block>, val orderedStarts: Map<Int,Int>, val ranges:List<SourceRange> = emptyList(),val layout:DocxLayout=DocxLayout())

    enum class TableAlignment { AUTO, LEFT, CENTER, RIGHT }
    data class TableGeometry(val widths: IntArray,val header:List<TableAlignment>,val body:List<TableAlignment>)
    private val numberCell=Regex("""[+\-−]?(?:\d+(?:[.,]\d+)?|[.,]\d+)(?:[eE][+\-−]?\d+)?\s*%?""")
    /** Shared deterministic layout: enough space per column, more for long text,
     * exact total width, and numerical alignment without mutating document data. */
    fun tableGeometry(table:Block.Table,available:Int,minColumnWidth:Int=1):TableGeometry{
        val columns=table.rows.first().size
        require(columns in 2..12&&available>0&&minColumnWidth>0)
        val total=maxOf(available,minColumnWidth*columns)
        val base=maxOf(minColumnWidth,total/columns*(if(columns>=6)65 else 44)/100)
        val demand=IntArray(columns){4};val numeric=BooleanArray(columns){true};val seen=BooleanArray(columns)
        for((row,cells) in table.rows.withIndex()){
            check(!Thread.currentThread().isInterrupted){"Экспорт остановлен"}
            cells.forEachIndexed{column,spans->
                val value=spans.joinToString(""){it.math?.let(::mathText)?:it.text}.trim()
                demand[column]=maxOf(demand[column],value.length.coerceAtMost(96))
                if(row>0&&value.isNotEmpty()){
                    seen[column]=true
                    numeric[column]=numeric[column]&&numberCell.matches(value)
                }
            }
        }
        val weights=DoubleArray(columns){kotlin.math.sqrt(demand[it].toDouble())}
        val weightSum=weights.sum();val remaining=total-base*columns
        var cumulative=0.0;var allocated=0
        val widths=IntArray(columns){i->
            cumulative+=weights[i]
            val next=if(i==columns-1)remaining else (remaining*cumulative/weightSum).toInt().coerceIn(allocated,remaining)
            (base+next-allocated).also{allocated=next}
        }
        val header=List(columns){table.alignments.getOrNull(it)?.takeUnless{a->a==TableAlignment.AUTO}?:TableAlignment.LEFT}
        val body=List(columns){i->table.alignments.getOrNull(i)?.takeUnless{a->a==TableAlignment.AUTO}
            ?:if(seen[i]&&numeric[i])TableAlignment.RIGHT else TableAlignment.LEFT}
        return TableGeometry(widths,header,body)
    }
    private val heading = Regex("^ {0,3}(#{1,6})[ \\t]+(.+)$")
    private val bullet = Regex("^ {0,3}[-+*][ \\t]+(.+)$")
    private val number = Regex("^ {0,3}((?:[1-9][0-9]{0,5}|0))[.)][ \\t]+(.+)$")
    private val separator = Regex("^:?-{3,}:?$")
    private val fence = Regex("^ {0,3}(`{3,}|~{3,}).*$")

    fun parse(source:String):Parsed=parse(source,false)
    /** Keep the persisted source immutable. DOCX preview offsets still refer to
     * that full source, while the metadata is not part of rendered body text. */
    fun parseDocx(source:String,withSourceSlices:Boolean=false):Parsed{
        val decoded=DocxLayoutDirective.decode(source)
        val parsed=parse(decoded.body,withSourceSlices)
        val offset=decoded.bodyOffset
        if(offset==0)return parsed
        fun shifted(spans:List<Span>)=spans.map{span->
            if(span.sourceSlices.isEmpty())span else span.copy(sourceSlices=span.sourceSlices.map{it.copy(sourceStart=it.sourceStart+offset)})
        }
        val blocks=parsed.blocks.map{block->when(block){
            is Block.Paragraph->block.copy(spans=shifted(block.spans))
            is Block.Table->block.copy(rows=block.rows.map{row->row.map(::shifted)})
            Block.PageBreak->block
        }}
        return parsed.copy(blocks=blocks,layout=decoded.layout,ranges=parsed.ranges.map{SourceRange(it.start+offset,it.end+offset)})
    }
    /** Source coordinates are needed only by the editable visual preview. Export
     * retains the same blocks/styles without allocating per-span projections. */
    fun parse(source:String,withSourceSlices:Boolean):Parsed{
        WorkDocumentText.sections(source)
        val lines=ArrayList<String>()
        val lineRanges=ArrayList<SourceRange>()
        var rawAt=0
        while(rawAt<source.length){
            val start=rawAt
            while(rawAt<source.length&&source[rawAt]!='\r'&&source[rawAt]!='\n')rawAt++
            lines.add(source.substring(start,rawAt));lineRanges.add(SourceRange(start,rawAt))
            if(rawAt<source.length){val c=source[rawAt++];if(c=='\r'&&source.getOrNull(rawAt)=='\n')rawAt++}
        }
        if(lines.isEmpty()||source.lastOrNull() in listOf('\n','\r')){
            lines.add("");lineRanges.add(SourceRange(source.length,source.length))
        }
        val blocks = ArrayList<Block>()
        val ranges=ArrayList<SourceRange>()
        fun add(block:Block,from:Int,to:Int=from){
            blocks.add(block);ranges.add(SourceRange(lineRanges[from].start,lineRanges[to].end))
        }
        fun literal(at:Int):Span{
            val value=lines[at]
            return Span(value,sourceSlices=if(!withSourceSlices||value.isEmpty())emptyList()else listOf(SourceSlice(0,lineRanges[at].start,value.length)))
        }
        fun styled(value:String,at:Int)=inline(value,at,withSourceSlices)
        // Linear suffix scan bounds unmatched-fence handling.
        val maxBacktick=IntArray(lines.size+1)
        val maxTilde=IntArray(lines.size+1)
        for(at in lines.indices.reversed()){
            val t=lines[at].trim()
            maxBacktick[at]=maxOf(maxBacktick[at+1],if(t.length>=3&&t.all{it=='`'})t.length else 0)
            maxTilde[at]=maxOf(maxTilde[at+1],if(t.length>=3&&t.all{it=='~'})t.length else 0)
        }
        val ordered = linkedMapOf<Int,Int>()
        var i = 0;var nextId = 2;var listId = 0;var ordinal: Int? = null
        var sawContent = false;var hasTitle = false;var openFence: String? = null
        while (i < lines.size) {
            check(!Thread.currentThread().isInterrupted){"Экспорт остановлен"}
            val line = lines[i]
            val trimmed = line.trim()
            val activeFence = openFence
            if (activeFence != null) {
                if (trimmed.all { it == activeFence[0] } && trimmed.length >= activeFence.length) openFence = null
                else add(Block.Paragraph(listOf(literal(i)), "Code"),i)
                i++; continue
            }
            val opening = fence.matchEntire(line)
            if (opening != null) {
                val marker = opening.groupValues[1]
                val laterMax=if(marker[0]=='`')maxBacktick[i+1] else maxTilde[i+1]
                if (laterMax>=marker.length) {
                    openFence = marker; sawContent = true; listId = 0; ordinal = null; i++; continue
                }
            }
            if (trimmed == WorkDocumentText.PAGE_BREAK) {
                add(Block.PageBreak,i); listId = 0; ordinal = null; i++; continue
            }
            val h = heading.matchEntire(line)
            if (h != null && h.groupValues[2].isNotBlank()) {
                val rank = h.groupValues[1].length
                val style = if (!sawContent && rank == 1) {
                    hasTitle = true; "Title"
                } else "Heading" + (rank - if(hasTitle)1 else 0).coerceIn(1,6)
                val part=h.groups[2]!!
                add(Block.Paragraph(styled(part.value,lineRanges[i].start+part.range.first),style),i)
                sawContent = true; listId = 0; ordinal = null; i++; continue
            }
            val header = cells(line,lineRanges[i].start,withSourceSlices)
            val rule = if(header==null)null else lines.getOrNull(i+1)?.let{cells(it,lineRanges[i+1].start,false)}
            if (header != null && rule != null && header.size == rule.size && rule.all { separator.matches(it.text) }) {
                val tableStart=i
                val rows = ArrayList<List<List<Span>>>()
                rows.add(header.map { inline(it.text,mapped=withSourceSlices,sourceAt=it::sourceAt) }); i += 2
                while (i < lines.size) {
                    val row = cells(lines[i],lineRanges[i].start,withSourceSlices) ?: break
                    if (row.size != header.size) break
                    rows.add(row.map { inline(it.text,mapped=withSourceSlices,sourceAt=it::sourceAt) }); i++
                }
                val alignments=rule.map{cell->when{
                    cell.text.startsWith(":")&&cell.text.endsWith(":")->TableAlignment.CENTER
                    cell.text.endsWith(":")->TableAlignment.RIGHT
                    cell.text.startsWith(":")->TableAlignment.LEFT
                    else->TableAlignment.AUTO
                }}
                add(Block.Table(rows,alignments),tableStart,i-1); sawContent = true; listId = 0; ordinal = null; continue
            }
            val b = bullet.matchEntire(line)
            val n = number.matchEntire(line)
            if (b != null) {
                val part=b.groups[1]!!
                add(Block.Paragraph(styled(part.value,lineRanges[i].start+part.range.first), "ListParagraph", 1),i)
                listId=0; ordinal=null; sawContent=true; i++; continue
            }
            if(n!=null){
                val value=n.groupValues[1].toInt()
                if(listId==0||value!=ordinal?.plus(1)){
                    listId=nextId++; ordered[listId]=value
                }
                ordinal=value
                val part=n.groups[2]!!
                add(Block.Paragraph(styled(part.value,lineRanges[i].start+part.range.first),"ListParagraph",listId,value),i)
                sawContent=true;i++;continue
            }
            listId = 0; ordinal = null
            val mathOpening = when {
                trimmed.startsWith("$$") -> "$$" to "$$"
                trimmed.startsWith("\\[") -> "\\[" to "\\]"
                else -> null
            }
            if(mathOpening!=null){
                val (begin,end)=mathOpening
                var last=i
                val candidate=StringBuilder(trimmed)
                fun closed()=candidate.length>=begin.length+end.length&&candidate.endsWith(end)
                while(!closed()&&last+1<lines.size&&candidate.length<2048){
                    val lineAfter=lines[last+1]
                    if(lineAfter.length>2048-candidate.length-1)break
                    last++;candidate.append('\n').append(lineAfter)
                }
                if(candidate.length<=2048&&closed()){
                    val raw=candidate.toString()
                    val inner=raw.substring(begin.length,raw.length-end.length)
                    val node=math(inner)
                    if(node!=null){
                        add(Block.Paragraph(listOf(Span(raw,math=node)),"Equation",displayMath=true),i,last)
                    }else for(at in i..last) add(Block.Paragraph(listOf(literal(at))),at)
                    sawContent=true;i=last+1;continue
                }
            }
            add(Block.Paragraph(styled(line,lineRanges[i].start)),i)
            if(line.isNotBlank())sawContent=true
            i++
        }
        // Keep meaningful paragraph separation, not empty padding pages.
        val compact=ArrayList<Block>()
        val anchored=ArrayList<SourceRange>()
        fun blank(block:Block?)=block is Block.Paragraph&&block.style=="Normal"&&block.spans.all{it.text.isBlank()}
        for((index,block) in blocks.withIndex()){
            if(blank(block)&&(compact.isEmpty()||compact.last()==Block.PageBreak||blank(compact.last())))continue
            if(block==Block.PageBreak&&blank(compact.lastOrNull())){compact.removeAt(compact.lastIndex);anchored.removeAt(anchored.lastIndex)}
            compact.add(block);anchored.add(ranges[index])
        }
        while(blank(compact.lastOrNull())){compact.removeAt(compact.lastIndex);anchored.removeAt(anchored.lastIndex)}
        var realContent=false
        for(block in compact)when(block){
            Block.PageBreak->{require(realContent){"Некорректный разрыв: нужен непустой раздел документа."};realContent=false}
            is Block.Paragraph->if(block.spans.any{it.text.isNotBlank()})realContent=true
            is Block.Table->realContent=true
        }
        require(realContent){"В документе нет содержимого после разрыва."}
        return Parsed(compact,ordered,anchored)
    }

    private data class Cell(val text:String,val sourceStart:Int,val positions:IntArray?){
        fun sourceAt(index:Int)=positions?.get(index)?:sourceStart+index
    }

    private fun cells(line:String,sourceStart:Int,mapped:Boolean):List<Cell>?{
        if('|' !in line||line.length<3)return null
        val head=line.indexOfFirst{!it.isWhitespace()}
        if(head<0)return null
        val s=line.substring(head,line.indexOfLast{!it.isWhitespace()}+1)
        if('|' !in s||s.length<3)return null
        val out=ArrayList<Cell>();val b=StringBuilder()
        val offsets=if(mapped&&"\\|" in s)IntArray(s.length)else null
        var i=0;var code=false;var inMath=false;var explicitMath:Char?=null
        if(s.startsWith("|"))i++
        var cellStart=i;var escaped=false
        fun append(c:Char,at:Int){if(offsets!=null)offsets[b.length]=if(at<0)-1 else sourceStart+head+at;b.append(c)}
        fun finish(){
            val first=b.indexOfFirst{!it.isWhitespace()}.coerceAtLeast(0)
            val last=b.indexOfLast{!it.isWhitespace()}+1
            out.add(Cell(b.substring(first,last),sourceStart+head+cellStart+first,if(escaped)offsets?.copyOfRange(first,last)else null))
            b.setLength(0);cellStart=i;escaped=false
        }
        var lastSeparator=false
        while(i<s.length){
            val at=i;val c=s[i++]
            lastSeparator=false
            if(c=='\\'&&s.getOrNull(i)=='|'){append('|',-1);escaped=true;i++;continue}
            if(!code&&c=='\\'&&s.getOrNull(i) in listOf('(',')','[',']')){
                val delimiter=s[i++]
                when{
                    delimiter=='('&&explicitMath==null->explicitMath=')'
                    delimiter=='['&&explicitMath==null->explicitMath=']'
                    delimiter==explicitMath->explicitMath=null
                }
                append(c,at);append(delimiter,at+1);continue
            }
            if(c=='`')code=!code
            if(c=='$'&&!code&&explicitMath==null&&(i<2||s[i-2]!='\\'))inMath=!inMath
            if(c=='|'&&!code&&!inMath&&explicitMath==null){
                finish();lastSeparator=true
                if(out.size>12)return null
            }else append(c,at)
        }
        if(!lastSeparator)finish()
        return out.takeIf{it.size in 2..12&&!code&&!inMath&&explicitMath==null}
    }

    private fun inline(text:String, sourceStart:Int=0,mapped:Boolean,inheritedBold:Boolean=false,allowBold:Boolean=true,
        sourceAt:(Int)->Int={sourceStart+it}):List<Span>{
        if(text.isEmpty())return listOf(Span(""))
        val out=ArrayList<Span>();val plain=StringBuilder()
        val slices=if(mapped)ArrayList<SourceSlice>()else null
        var visible=0;var raw=0;var length=0
        fun closeSlice(){if(length>0){slices?.add(SourceSlice(visible,raw,length));length=0}}
        fun append(c:Char,at:Int){
            if(mapped){
                val source=if(at<0)-1 else sourceAt(at)
                if(source<0)closeSlice()
                else if(length>0&&source==raw+length&&plain.length==visible+length)length++
                else{closeSlice();visible=plain.length;raw=source;length=1}
            }
            plain.append(c)
        }
        fun appendLiteral(from:Int,to:Int){
            if(mapped)for(at in from until to)append(text[at],at)
            else plain.append(text,from,to)
        }
        fun flush(){
            if(plain.isEmpty())return
            closeSlice();out.add(Span(plain.toString(),inheritedBold,sourceSlices=slices?.toList()?:emptyList()))
            slices?.clear();plain.setLength(0)
        }
        var closings:InlineClosingIndex?=null
        fun closing(marker:String,from:Int)=
            (closings?:InlineClosingIndex(text).also{closings=it}).atOrAfter(marker,from)
        var index=0
        var cancellationCheck=0
        while(index<text.length){
            if(index>=cancellationCheck){
                check(!Thread.currentThread().isInterrupted){"Экспорт остановлен"}
                cancellationCheck=index+2048
            }
            if(text[index]=='\\'&&text.getOrNull(index+1) in listOf('*','$','`')){
                append(text[index+1],-1);index+=2;continue
            }
            if(text[index]=='`'){
                val stop=closing("`",index+1)
                if(stop>index+1){appendLiteral(index+1,stop);index=stop+1;continue}
            }
            if(allowBold&&text.startsWith("**",index)){
                val stop=closing("**",index+2)
                if(stop>index+2){
                    val contentStart=index+2
                    flush();out.addAll(inline(text.substring(contentStart,stop),mapped=mapped,inheritedBold=true,allowBold=false,
                        sourceAt={sourceAt(contentStart+it)}));index=stop+2;continue
                }
            }
            val delimiters=when{
                text.startsWith("\\(",index)->"\\(" to "\\)"
                text.startsWith("\\[",index)->"\\[" to "\\]"
                text.startsWith("$$",index)->"$$" to "$$"
                text[index]=='$'->"$" to "$"
                else->null
            }
            if(delimiters!=null){
                val (start,end)=delimiters
                val stop=closing(end,index+start.length)
                if(stop>index+start.length){
                    val inner=text.substring(index+start.length,stop)
                    val currency=start=="$"&&inner.firstOrNull()?.isDigit()==true&&text.getOrNull(stop+1)?.isDigit()==true
                    if(!currency){
                        val original=text.substring(index,stop+end.length)
                        val node=math(inner)
                        if(node!=null){flush();out.add(Span(original,inheritedBold,node))}
                        else appendLiteral(index,stop+end.length)
                        index=stop+end.length;continue
                    }
                }
            }
            append(text[index],index);index++
        }
        flush();return out
    }

    /** Opening offsets advance monotonically within each inline parse. Remember
     * the first eligible closer (including no match) so repeated incomplete
     * delimiters cannot rescan the entire remaining paragraph. */
    private class InlineClosingIndex(private val text:String){
        private val next=HashMap<String,Int>()
        fun atOrAfter(delimiter:String,from:Int):Int{
            val cached=next[delimiter]
            if(cached!=null&&(cached<0||cached>=from))return cached
            return text.indexOf(delimiter,from).also{next[delimiter]=it}
        }
    }

    /** Tiny allowlisted TeX grammar, not a general TeX interpreter. */
    sealed interface MathNode {
        data class Atom(val value:String):MathNode
        data class Seq(val parts:List<MathNode>):MathNode
        data class Frac(val numerator:MathNode,val denominator:MathNode):MathNode
        data class Root(val radicand:MathNode):MathNode
        data class Scripts(val base:MathNode,val sub:MathNode?,val sup:MathNode?):MathNode
        data class Matrix(val rows:List<List<MathNode>>,val left:String,val right:String):MathNode
    }
    private val symbols=mapOf(
        "alpha" to "α","beta" to "β","gamma" to "γ","delta" to "δ","epsilon" to "ε","theta" to "θ",
        "lambda" to "λ","mu" to "μ","pi" to "π","rho" to "ρ","sigma" to "σ","tau" to "τ","phi" to "φ",
        "psi" to "ψ","omega" to "ω","Gamma" to "Γ","Delta" to "Δ","Theta" to "Θ","Lambda" to "Λ",
        "Pi" to "Π","Sigma" to "Σ","Phi" to "Φ","Omega" to "Ω","infty" to "∞","int" to "∫",
        "iint" to "∬","oint" to "∮","sum" to "∑","prod" to "∏","partial" to "∂","nabla" to "∇",
        "times" to "×","cdot" to "·","pm" to "±","mp" to "∓","le" to "≤","leq" to "≤",
        "ge" to "≥","geq" to "≥","neq" to "≠","approx" to "≈","to" to "→","rightarrow" to "→",
        "in" to "∈","notin" to "∉","forall" to "∀","exists" to "∃","ldots" to "…","dots" to "…",
        "sin" to "sin","cos" to "cos","tan" to "tan","log" to "log","ln" to "ln","lim" to "lim"
    )
    private val matrixDelimiters=mapOf("matrix" to ("" to ""),"pmatrix" to ("(" to ")"),
        "bmatrix" to ("[" to "]"),"vmatrix" to ("|" to "|"),"Vmatrix" to ("‖" to "‖"),"Bmatrix" to ("{" to "}"))
    fun math(source:String):MathNode?{
        if(source.isBlank()||source.length>1024)return null
        return runCatching {
            val p=MathParser(source);val node=p.sequence(0)
            require(p.done()&&nonempty(node));node
        }.getOrNull()
    }
    private fun nonempty(node:MathNode):Boolean=
        if(node is MathNode.Seq)node.parts.isNotEmpty() else node !is MathNode.Atom||node.value.isNotBlank()
    private class MathParser(private val source:String){
        var at=0;private var nodes=0
        fun done()=at==source.length
        private fun peek()=source.getOrNull(at)
        private fun take():Char { require(at<source.length);return source[at++] }
        private fun skipSpace(){while(peek()?.isWhitespace()==true)at++}
        private fun count(depth:Int){require(depth<=12&&++nodes<=384)}
        fun sequence(depth:Int):MathNode{
            count(depth);val parts=ArrayList<MathNode>()
            while(!done()&&peek()!='}'){
                if(peek()?.isWhitespace()==true){at++;continue}
                var base=atom(depth+1)
                var sub:MathNode?=null;var sup:MathNode?=null
                while(true){
                    skipSpace()
                    when(peek()){
                        '_'->{require(sub==null);at++;skipSpace();sub=atom(depth+1)}
                        '^'->{require(sup==null);at++;skipSpace();sup=atom(depth+1)}
                        else->break
                    }
                }
                if(sub!=null||sup!=null)base=MathNode.Scripts(base,sub,sup)
                parts.add(base)
            }
            return MathNode.Seq(parts)
        }
        private fun group(depth:Int):MathNode{
            skipSpace();require(take()=='{')
            val node=sequence(depth+1);require(take()=='}'&&nonempty(node));return node
        }
        private fun atom(depth:Int):MathNode{
            count(depth)
            return when(val c=take()){
                '{'->{at--;group(depth)}
                '\\'->{
                    val first=peek()
                    if(first==','||first==';'||first==':'||first==' '){at++;return MathNode.Atom(" ")}
                    if(first in listOf('{','}','%','_','#','$','&','|'))return MathNode.Atom(take().toString())
                    val start=at
                    while(peek()?.let{it in 'a'..'z'||it in 'A'..'Z'}==true)at++
                    require(at>start)
                    val command=source.substring(start,at)
                    when(command){
                        "frac","dfrac","tfrac"->MathNode.Frac(group(depth),group(depth))
                        "sqrt"->MathNode.Root(group(depth))
                        "begin"->matrix(depth)
                        else->MathNode.Atom(requireNotNull(symbols[command]))
                    }
                }
                '}', '_','^','&','%','$','#','~'->error("Unsupported math token")
                else->{
                    require(!c.isISOControl())
                    if(c.isHighSurrogate()){require(peek()?.isLowSurrogate()==true);MathNode.Atom(c.toString()+take())}
                    else {require(!c.isLowSurrogate());MathNode.Atom(c.toString())}
                }
            }
        }
        private fun matrix(depth:Int):MathNode{
            require(depth<=5&&take()=='{')
            val end=source.indexOf('}',at);require(end>at)
            val env=source.substring(at,end);at=end+1
            val d=requireNotNull(matrixDelimiters[env])
            val closing="\\end{$env}"
            val stop=source.indexOf(closing,at);require(stop>=at)
            val raw=source.substring(at,stop);at=stop+closing.length
            require(!raw.contains("\\begin")&&!raw.contains("\\end"))
            val rows=raw.split("\\\\").map{row->
                row.split('&').map{cell->
                    val cp=MathParser(cell);val node=cp.sequence(depth+1)
                    require(cp.done()&&nonempty(node));node
                }
            }
            require(rows.size in 1..10&&rows.first().size in 1..10&&rows.all{it.size==rows.first().size})
            return MathNode.Matrix(rows,d.first,d.second)
        }
    }

    fun mathText(node:MathNode):String=when(node){
        is MathNode.Atom->node.value
        is MathNode.Seq->node.parts.joinToString(""){mathText(it)}
        is MathNode.Frac->"("+mathText(node.numerator)+")/("+mathText(node.denominator)+")"
        is MathNode.Root->"√("+mathText(node.radicand)+")"
        is MathNode.Scripts->mathText(node.base)+(node.sub?.let{"_("+mathText(it)+")"}?:"")+
            (node.sup?.let{"^("+mathText(it)+")"}?:"")
        is MathNode.Matrix->node.rows.joinToString("; ",node.left,node.right){row->row.joinToString(", ","[","]"){mathText(it)}}
    }
    fun text(spans:List<Span>):String=spans.joinToString(""){it.math?.let(::mathText)?:it.text}
    fun xml(s:String):String=buildString{
        s.forEach { c->when(c){
            '<'->append("&lt;");'>'->append("&gt;");'&'->append("&amp;");'"'->append("&quot;");'\''->append("&apos;")
            else->append(c)
        }}
    }
}

/** Real self-contained transitional WordprocessingML; no macros/remote relationships. */
internal object StructuredDocx {
    private const val XML="""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>"""
    private const val W="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val M="http://schemas.openxmlformats.org/officeDocument/2006/math"
    private const val R="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PR="http://schemas.openxmlformats.org/package/2006/relationships"
    private const val CT="application/vnd.openxmlformats-officedocument.wordprocessingml."
    private val x=DocumentStructure::xml
    fun write(doc:DocumentStructure.Parsed,target:OutputStream)=write(doc,target,doc.layout)
    fun write(doc:DocumentStructure.Parsed,target:OutputStream,layout:DocxLayout){
        // A ZipOutputStream owns a native Deflater. Close it deterministically
        // on success or failure without closing the caller's destination.
        val destination=object:OutputStream(){
            override fun write(b:Int)=target.write(b)
            override fun write(b:ByteArray,off:Int,len:Int)=target.write(b,off,len)
            override fun flush()=target.flush()
        }
        ZipOutputStream(destination).use{zip->
            fun entry(path:String,xml:String){
                zip.putNextEntry(ZipEntry(path).apply{time=0L})
                zip.write((XML+xml).toByteArray(Charsets.UTF_8));zip.closeEntry()
            }
            entry("[Content_Types].xml","""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="${CT}document.main+xml"/><Override PartName="/word/styles.xml" ContentType="${CT}styles+xml"/><Override PartName="/word/numbering.xml" ContentType="${CT}numbering+xml"/><Override PartName="/word/footer1.xml" ContentType="${CT}footer+xml"/></Types>""")
            entry("_rels/.rels","""<Relationships xmlns="$PR"><Relationship Id="rId1" Type="$R/officeDocument" Target="word/document.xml"/></Relationships>""")
            entry("word/_rels/document.xml.rels","""<Relationships xmlns="$PR"><Relationship Id="rIdStyles" Type="$R/styles" Target="styles.xml"/><Relationship Id="rIdNumbering" Type="$R/numbering" Target="numbering.xml"/><Relationship Id="rIdFooter" Type="$R/footer" Target="footer1.xml"/></Relationships>""")
            entry("word/styles.xml",styles(layout))
            entry("word/numbering.xml",numbering(doc.orderedStarts))
            entry("word/footer1.xml","""<w:ftr xmlns:w="$W"><w:p><w:pPr><w:pStyle w:val="Footer"/></w:pPr><w:r><w:fldChar w:fldCharType="begin"/></w:r><w:r><w:instrText xml:space="preserve"> PAGE </w:instrText></w:r><w:r><w:fldChar w:fldCharType="separate"/></w:r><w:r><w:t>1</w:t></w:r><w:r><w:fldChar w:fldCharType="end"/></w:r></w:p></w:ftr>""")
            // Write the expanded document directly into ZIP. Keeping an XML
            // StringBuilder, its String and a second UTF-8 byte array together
            // scales with Word markup, not with the compressed DOCX output.
            zip.putNextEntry(ZipEntry("word/document.xml").apply{time=0L})
            val writer=OutputStreamWriter(zip,Charsets.UTF_8).buffered()
            writer.append(XML)
            with(writer){
                append("""<w:document xmlns:w="$W" xmlns:m="$M" xmlns:r="$R"><w:body>""")
                for((index,block) in doc.blocks.withIndex()){
                    checkWriteActive()
                    when(block){
                        is DocumentStructure.Block.Paragraph->{
                            // Markdown's single retained blank paragraph is part of
                            // the heading-to-body keep-with-next chain. Without this,
                            // Word/LibreOffice may keep a heading with that empty
                            // paragraph at the bottom of a page and move its body away.
                            // Do not change text, preview/source positions, normal
                            // paragraph separation, tables, or explicit page breaks.
                            val previous=doc.blocks.getOrNull(index-1) as? DocumentStructure.Block.Paragraph
                            val next=doc.blocks.getOrNull(index+1)
                            val keepBlankWithBody=block.style=="Normal"&&block.listId==0&&!block.displayMath&&
                                block.spans.all{it.math==null&&it.text.isBlank()}&&
                                previous?.style?.let{it=="Title"||it.startsWith("Heading")}==true&&
                                (next is DocumentStructure.Block.Table||(next as? DocumentStructure.Block.Paragraph)?.spans?.any{it.math!=null||it.text.isNotBlank()}==true)
                            paragraph(this,block,keepNext=keepBlankWithBody,layout=layout)
                        }
                        is DocumentStructure.Block.Table->table(this,block,layout.width-layout.left-layout.right)
                        DocumentStructure.Block.PageBreak->append("""<w:p><w:pPr><w:spacing w:before="0" w:after="0"/></w:pPr><w:r><w:br w:type="page"/></w:r></w:p>""")
                    }
                }
                append("<w:sectPr>")
                if(layout.numbered)append("""<w:footerReference w:type="default" r:id="rIdFooter"/>""")
                append("""<w:pgSz w:w="${layout.width}" w:h="${layout.height}"/><w:pgMar w:top="${layout.top}" w:right="${layout.right}" w:bottom="${layout.bottom}" w:left="${layout.left}" w:header="567" w:footer="567" w:gutter="0"/>${if(layout.hideFirst)"<w:titlePg/>" else ""}</w:sectPr></w:body></w:document>""")
            }
            // Do not close this writer: the archive, not an individual ZIP
            // entry, owns the stream. All serialized text is validated UTF-8.
            writer.flush()
            checkWriteActive()
            zip.closeEntry()
            zip.finish();zip.flush()
            checkWriteActive()
        }
    }

    private fun checkWriteActive(){
        check(!Thread.currentThread().isInterrupted){"Экспорт остановлен"}
    }

    private fun styles(layout:DocxLayout):String=buildString{
        val half=layout.pointSize?.times(2)
        val sizeNormal=half?:22
        append("""<w:styles xmlns:w="$W"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="${layout.font}" w:hAnsi="${layout.font}" w:eastAsia="${layout.font}" w:cs="${layout.font}"/><w:color w:val="202020"/><w:sz w:val="$sizeNormal"/><w:szCs w:val="$sizeNormal"/><w:lang w:val="ru-RU"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:widowControl/><w:spacing w:after="120" w:line="${layout.line}" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>""")
        append("""<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:qFormat/><w:pPr><w:widowControl/><w:spacing w:after="120" w:line="${layout.line}" w:lineRule="auto"/></w:pPr></w:style>""")
        fun style(id:String,name:String,size:Int,before:Int,after:Int,extra:String="",bold:Boolean=false,align:String=""){
            append("""<w:style w:type="paragraph" w:styleId="$id"><w:name w:val="$name"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr>$extra<w:spacing w:before="$before" w:after="$after" w:line="${layout.line}" w:lineRule="auto"/>$align</w:pPr><w:rPr>""")
            if(bold)append("<w:b/><w:bCs/>")
            append("""<w:sz w:val="${half?:size}"/><w:szCs w:val="${half?:size}"/></w:rPr></w:style>""")
        }
        style("Title","Title",42,0,240,"<w:keepNext/><w:keepLines/>",true)
        for(i in 1..6){
            val size=(if(i==1)layout.headingPt?.times(2) else null)?:half?:when(i){1->32;2->28;3->24;else->22}
            append("""<w:style w:type="paragraph" w:styleId="Heading$i"><w:name w:val="heading $i"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:keepLines/><w:spacing w:before="240" w:after="100" w:line="${layout.line}" w:lineRule="auto"/><w:outlineLvl w:val="${i-1}"/></w:pPr><w:rPr><w:b/><w:bCs/><w:sz w:val="$size"/><w:szCs w:val="$size"/></w:rPr></w:style>""")
        }
        style("ListParagraph","List Paragraph",22,0,80)
        style("TableText","Table Text",21,0,40)
        style("TableHeaderText","Table Header Text",21,0,40,bold=true)
        style("Equation","Equation",22,100,100,align="""<w:jc w:val="center"/>""")
        style("Footer","Footer",18,0,0,align="""<w:jc w:val="${layout.footer}"/>""")
        append("""<w:style w:type="paragraph" w:styleId="Code"><w:name w:val="Code"/><w:basedOn w:val="Normal"/><w:pPr><w:spacing w:after="0" w:line="264" w:lineRule="auto"/></w:pPr><w:rPr><w:rFonts w:ascii="Consolas" w:hAnsi="Consolas"/><w:sz w:val="${half?:20}"/></w:rPr></w:style>""")
        append("</w:styles>")
    }
    private fun numbering(starts:Map<Int,Int>):String=buildString{
        append("""<w:numbering xmlns:w="$W">""")
        fun abstract(id:Int,fmt:String,mark:String){
            append("""<w:abstractNum w:abstractNumId="$id"><w:multiLevelType w:val="singleLevel"/><w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="$fmt"/><w:lvlText w:val="$mark"/><w:lvlJc w:val="left"/><w:pPr><w:tabs><w:tab w:val="num" w:pos="540"/></w:tabs><w:ind w:left="540" w:hanging="300"/></w:pPr></w:lvl></w:abstractNum>""")
        }
        abstract(0,"bullet","•");abstract(1,"decimal","%1.")
        append("""<w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num>""")
        starts.forEach{(id,start)->append("""<w:num w:numId="$id"><w:abstractNumId w:val="1"/><w:lvlOverride w:ilvl="0"><w:startOverride w:val="$start"/></w:lvlOverride></w:num>""")}
        append("</w:numbering>")
    }
    private fun paragraph(out:Appendable,p:DocumentStructure.Block.Paragraph,keepNext:Boolean=false,alignment:DocumentStructure.TableAlignment?=null,layout:DocxLayout=DocxLayout()){
        out.append("""<w:p><w:pPr><w:pStyle w:val="${p.style}"/>""")
        if(keepNext)out.append("<w:keepNext/>")
        if(p.listId>0)out.append("""<w:numPr><w:ilvl w:val="0"/><w:numId w:val="${p.listId}"/></w:numPr>""")
        // Retain original blank separator as a real paragraph for semantic
        // readback, but do not add a full empty body line on top of spacing.
        if(p.style=="Normal"&&p.listId==0&&!p.displayMath&&p.spans.all{it.math==null&&it.text.isBlank()})
            out.append("""<w:spacing w:before="0" w:after="0" w:line="80" w:lineRule="exact"/>""")
        val body=p.style=="Normal"&&p.listId==0&&!p.displayMath&&p.spans.any{it.math!=null||it.text.isNotBlank()}
        if(body&&layout.indent>0)out.append("""<w:ind w:firstLine="${layout.indent}"/>""")
        val align=when{
            alignment!=null&&alignment!=DocumentStructure.TableAlignment.AUTO->alignment.name.lowercase(java.util.Locale.ROOT)
            p.style=="Title"&&layout.titleCentered->"center"
            body&&layout.bodyJustified->"both"
            else->null
        }
        align?.let{out.append("""<w:jc w:val="$it"/>""")}
        out.append("</w:pPr>")
        for(s in p.spans){
            val m=s.math
            if(m!=null){
                if(p.displayMath)out.append("""<m:oMathPara><m:oMathParaPr><m:jc m:val="center"/></m:oMathParaPr>""")
                out.append("<m:oMath>");math(out,m);out.append("</m:oMath>")
                if(p.displayMath)out.append("</m:oMathPara>")
            }else{
                out.append("<w:r>")
                if(s.bold)out.append("<w:rPr><w:b/><w:bCs/></w:rPr>")
                s.text.split('\t').forEachIndexed{idx,text->
                    if(idx>0)out.append("<w:tab/>")
                    out.append("""<w:t xml:space="preserve">""").append(x(text)).append("</w:t>")
                }
                out.append("</w:r>")
            }
        }
        out.append("</w:p>")
    }
    private fun table(out:Appendable,t:DocumentStructure.Block.Table,available:Int){
        val geometry=DocumentStructure.tableGeometry(t,available)
        val padding=if(geometry.widths.size>=7)55 else 110
        out.append("""<w:tbl><w:tblPr><w:tblW w:w="$available" w:type="dxa"/><w:tblBorders>""")
        for(edge in listOf("top","left","bottom","right","insideH","insideV")){
            val horizontal=edge in listOf("top","bottom","insideH")
            out.append("""<w:$edge w:val="single" w:sz="${if(horizontal)4 else 2}" w:color="${if(horizontal)"BCC1C5" else "D9DDE0"}"/>""")
        }
        out.append("""</w:tblBorders><w:tblLayout w:type="fixed"/><w:tblCellMar><w:top w:w="70" w:type="dxa"/><w:left w:w="$padding" w:type="dxa"/><w:bottom w:w="70" w:type="dxa"/><w:right w:w="$padding" w:type="dxa"/></w:tblCellMar></w:tblPr><w:tblGrid>""")
        geometry.widths.forEach{width->out.append("""<w:gridCol w:w="$width"/>""")}
        out.append("</w:tblGrid>")
        t.rows.forEachIndexed{index,row->
            checkWriteActive()
            out.append("<w:tr>")
            if(index==0)out.append("<w:trPr><w:tblHeader/></w:trPr>")
            row.forEachIndexed { column,cell->
                val width=geometry.widths[column]
                out.append("""<w:tc><w:tcPr><w:tcW w:w="$width" w:type="dxa"/>""")
                if(index==0)out.append("""<w:shd w:val="clear" w:color="auto" w:fill="F1F2F3"/>""")
                out.append("""<w:vAlign w:val="top"/></w:tcPr>""")
                paragraph(out,DocumentStructure.Block.Paragraph(cell,if(index==0)"TableHeaderText" else "TableText"),
                    keepNext=index==0&&t.rows.size>1,alignment=(if(index==0)geometry.header else geometry.body)[column])
                out.append("</w:tc>")
            }
            out.append("</w:tr>")
        }
        out.append("</w:tbl>")
    }
    private fun math(out:Appendable,n:DocumentStructure.MathNode){
        fun child(tag:String,node:DocumentStructure.MathNode){out.append("<m:$tag>");math(out,node);out.append("</m:$tag>")}
        when(n){
            is DocumentStructure.MathNode.Atom->out.append("""<m:r><m:t xml:space="preserve">${x(n.value)}</m:t></m:r>""")
            is DocumentStructure.MathNode.Seq->n.parts.forEach{math(out,it)}
            is DocumentStructure.MathNode.Frac->{out.append("<m:f>");child("num",n.numerator);child("den",n.denominator);out.append("</m:f>")}
            is DocumentStructure.MathNode.Root->{out.append("""<m:rad><m:radPr><m:degHide m:val="1"/></m:radPr><m:deg/>""");child("e",n.radicand);out.append("</m:rad>")}
            is DocumentStructure.MathNode.Scripts->{
                val tag=if(n.sub!=null&&n.sup!=null)"sSubSup" else if(n.sub!=null)"sSub" else "sSup"
                out.append("<m:$tag>");child("e",n.base);n.sub?.let{child("sub",it)};n.sup?.let{child("sup",it)};out.append("</m:$tag>")
            }
            is DocumentStructure.MathNode.Matrix->{
                val delim=n.left.isNotEmpty()||n.right.isNotEmpty()
                if(delim)out.append("""<m:d><m:dPr><m:begChr m:val="${x(n.left)}"/><m:endChr m:val="${x(n.right)}"/></m:dPr><m:e>""")
                out.append("""<m:m><m:mPr><m:mcs><m:mc><m:mcPr><m:count m:val="${n.rows.first().size}"/><m:mcJc m:val="center"/></m:mcPr></m:mc></m:mcs></m:mPr>""")
                n.rows.forEach{row->out.append("<m:mr>");row.forEach{child("e",it)};out.append("</m:mr>")}
                out.append("</m:m>");if(delim)out.append("</m:e></m:d>")
            }
        }
    }
}
