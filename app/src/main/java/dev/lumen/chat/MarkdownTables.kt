package dev.lumen.chat

internal enum class MarkdownTableAlign { LEFT,CENTER,RIGHT }
internal data class MarkdownTable(val header:List<String>,val align:List<MarkdownTableAlign>,val rows:List<List<String>>,val omittedRows:Int=0,val clippedCells:Boolean=false)
/** Layout is chosen from the measured chat width and actual scaled text size,
 * not device model or portrait assumptions. Dense numerical grids retain a real
 * horizontally scrollable comparison; text-heavy narrow tables become labeled
 * records with a readable width for every value. */
internal enum class MarkdownTableLayout { GRID, RECORDS, SCROLL_GRID }
internal object MarkdownTableLayoutPolicy {
    /** Two readable columns of labelled records when there is enough actual
     * space; otherwise the label/value stack preserves large text and all cells. */
    fun pairRecords(widthDp:Float,textDp:Float):Boolean =
        widthDp.isFinite()&&textDp.isFinite()&&textDp>0f&&(widthDp-28f)*.38f>=maxOf(88f,textDp*5.4f)
    fun choose(table:MarkdownTable,widthDp:Float,textDp:Float):MarkdownTableLayout{
        val cols=table.header.size.coerceAtLeast(1)
        if(cols==1)return MarkdownTableLayout.GRID
        val minimum=maxOf(90f,textDp*5.7f+18f)
        val smallestWidth=if(cols==2)widthDp*.39f else widthDp/cols
        if(smallestWidth>=minimum)return MarkdownTableLayout.GRID
        // A wide, genuinely compact numeric grid benefits from aligned columns
        // for comparison. No arbitrary character/font shrinking in either mode.
        val sample=table.rows.take(12).flatten().filter{it.isNotBlank()}
        val dense=cols>=5&&table.rows.size>=3&&sample.isNotEmpty()&&
            table.header.all{it.length<=28}&&sample.all{it.length<=28}&&
            sample.count{it.any(Char::isDigit)}*4>=sample.size*3
        return if(dense)MarkdownTableLayout.SCROLL_GRID else MarkdownTableLayout.RECORDS
    }
}
internal sealed interface MarkdownTableSegment {
    data class Text(val text:String):MarkdownTableSegment
    data class Table(val table:MarkdownTable):MarkdownTableSegment
}

/** Bounded GFM-style table parser. Prefix/suffix prose and fenced code remain text. */
internal object MarkdownTables {
    private const val MAX_COLS=16
    private const val MAX_ROWS=100
    private const val MAX_CELL=2_000
    private const val MAX_SCAN_LINE=64_000
    private data class Cells(val values:List<String>,val pipes:Int,val overflow:Boolean)
    private data class Fence(val marker:Char,val size:Int)
    private val fencePattern=Regex("^[ ]{0,3}(`{3,}|~{3,})(.*)$")
    private val delimiter=Regex("^:?-+:?$")

    private fun fence(line:String):Fence?{
        val m=fencePattern.matchEntire(line.trimEnd('\r'))?:return null
        val run=m.groupValues[1];val info=m.groupValues[2]
        if(run[0]=='`'&&info.contains('`'))return null
        return Fence(run[0],run.length)
    }
    private fun closes(line:String,f:Fence):Boolean{
        val m=fencePattern.matchEntire(line.trimEnd('\r'))?:return false
        val run=m.groupValues[1]
        return run[0]==f.marker&&run.length>=f.size&&m.groupValues[2].isBlank()
    }
    private fun cells(line:String):Cells?{
        // Most lines in a streamed reply are not table rows. Avoid allocating
        // backtick/math bookkeeping or scanning their characters a second time.
        if(line.length>MAX_SCAN_LINE||'|' !in line)return null
        val s=line.trim();val out=ArrayList<String>();val cell=StringBuilder()
        // Match the exact complete formula delimiters used by the final renderer.
        // A literal absolute-value bar or \| inside a complete TeX token is not
        // a GFM column separator. Incomplete formula text remains ordinary source.
        val mathEnd=HashMap<Int,Int>()
        if(('$' in s||'\\' in s)&&s.length<=MAX_SCAN_LINE){
            var offset=0
            for(part in MathMarkup.parts(s)){
                if(part.tex!=null)mathEnd[offset]=offset+part.raw.length
                offset+=part.raw.length
            }
        }
        // Precompute backtick runs with an equal closing run. No nested/rescanning loops.
        val runs=ArrayList<Pair<Int,Int>>()
        var i=0
        while(i<s.length){
            if(s[i]!='`'){i++;continue}
            val from=i;while(i<s.length&&s[i]=='`')i++
            runs.add(from to i-from)
        }
        val close=HashMap<Int,Int>();val next=HashMap<Int,Int>()
        for((start,size) in runs.asReversed()){next[size]?.let{close[start]=it};next[size]=start}
        var literalEnd=-1;i=0;var pipes=0;var lastPipe=-1;var firstPipe=-1;var overflow=false
        fun push(){
            if(out.size<=MAX_COLS+1)out.add(cell.toString().trim())else overflow=true
            cell.setLength(0)
        }
        while(i<s.length){
            val c=s[i]
            val formulaEnd=if(literalEnd<0)mathEnd[i] else null
            if(formulaEnd!=null){cell.append(s,i,formulaEnd);i=formulaEnd;continue}
            if(c=='\\'&&i+1<s.length&&s[i+1]=='|'){if(literalEnd>=0)cell.append('\\');cell.append('|');i+=2;continue}
            if(c=='\\'&&i+1<s.length&&s[i+1]=='\\'){cell.append("\\\\");i+=2;continue}
            if(c=='`'){
                val from=i;while(i<s.length&&s[i]=='`')i++
                if(literalEnd==from)literalEnd=-1
                else if(literalEnd<0)literalEnd=close[from]?:-1
                cell.append(s,from,i);continue
            }
            if(c=='|'&&literalEnd<0){
                if(firstPipe<0)firstPipe=i
                pipes++;lastPipe=i;push();i++;continue
            }
            cell.append(c);i++
        }
        push()
        if(pipes==0)return null
        if(firstPipe==0&&out.isNotEmpty())out.removeAt(0)
        if(lastPipe==s.lastIndex&&out.isNotEmpty())out.removeAt(out.lastIndex)
        return Cells(out,pipes,overflow)
    }
    fun split(raw:String):List<MarkdownTableSegment>{
        if(raw.isBlank()||'|' !in raw)return listOf(MarkdownTableSegment.Text(raw))
        // Keep original CRLF bytes in prose/code between table segments; cells trim their delimiters.
        val lines=raw.split('\n')
        val segments=ArrayList<MarkdownTableSegment>();val text=ArrayList<String>()
        fun flush(){if(text.isNotEmpty()){segments.add(MarkdownTableSegment.Text(text.joinToString("\n")));text.clear()}}
        var f:Fence?=null;var i=0
        while(i<lines.size){
            val line=lines[i]
            if(f!=null){text.add(line);if(closes(line,f))f=null;i++;continue}
            val opening=fence(line)
            if(opening!=null){f=opening;text.add(line);i++;continue}
            // A GFM header and delimiter must be consecutive and have matching arity.
            val head=if(i+1<lines.size)cells(line)else null
            val sep=if(head!=null)cells(lines[i+1])else null
            val header=head?.values
            if(header==null||head.overflow||sep==null||sep.overflow||header.size !in 1..MAX_COLS||
                sep.values.size!=header.size||!sep.values.all(delimiter::matches)){
                text.add(line);i++;continue
            }
            val align=sep.values.map{
                when{it.startsWith(':')&&it.endsWith(':')->MarkdownTableAlign.CENTER;it.endsWith(':')->MarkdownTableAlign.RIGHT;else->MarkdownTableAlign.LEFT}
            }
            var clipped=false
            fun clippedCell(s:String):String{
                if(s.length<=MAX_CELL)return s
                clipped=true;var t=s.take(MAX_CELL);if(t.lastOrNull()?.isHighSurrogate()==true)t=t.dropLast(1)
                return t+"…"
            }
            val displayHead=header.map(::clippedCell)
            var cursor=i+2;val rows=ArrayList<List<String>>();var omitted=0
            while(cursor<lines.size){
                val rowLine=lines[cursor]
                if(rowLine.isBlank()||fence(rowLine)!=null)break
                val parsed=cells(rowLine)?:break
                // Preserve malformed overflowing rows as ordinary text rather
                // than silently dropping the cells beyond the parser's bound.
                if(parsed.overflow)break
                // Don't swallow a directly adjacent new table header.
                if(cursor+1<lines.size){
                    val candidate=cells(lines[cursor+1])
                    if(candidate!=null&&candidate.values.size==parsed.values.size&&candidate.values.all(delimiter::matches))break
                }
                if(rows.size<MAX_ROWS)rows.add(List(header.size){column->
                    // GFM permits inconsistent row arity. Keep surplus source
                    // visible in the final column instead of discarding it.
                    clippedCell(if(column==header.lastIndex&&parsed.values.size>header.size)
                        parsed.values.drop(column).joinToString(" | ") else parsed.values.getOrElse(column){""})
                })
                else omitted++
                cursor++
            }
            flush();segments.add(MarkdownTableSegment.Table(MarkdownTable(displayHead,align,rows,omitted,clipped)))
            i=cursor
        }
        flush()
        return if(segments.none{it is MarkdownTableSegment.Table})listOf(MarkdownTableSegment.Text(raw))else segments
    }

    /** Streaming projection only; final source stays unchanged. Hide partial GFM scaffolding. */
    fun preview(raw:String):String{
        if('|' !in raw||raw.trimStart().startsWith('<'))return raw
        val parts=split(raw)
        val out=StringBuilder()
        for((idx,part) in parts.withIndex()){
            if(idx>0&&out.isNotEmpty()&&out.last()!='\n')out.append('\n')
            when(part){
                is MarkdownTableSegment.Table->{
                    val table=part.table
                    out.append("Таблица · ").append(table.header.joinToString(" · "){it.take(80)}).append('\n')
                    table.rows.take(3).forEach{row->out.append(row.joinToString(" · "){it.take(100)}).append('\n')}
                    val remaining=table.rows.size+table.omittedRows-3
                    if(remaining>0)out.append("… ещё ").append(remaining).append(" строк").append('\n')
                }
                is MarkdownTableSegment.Text->{
                    // A header or half-written separator is not recognized as a table yet.
                    // Suppress only credible trailing table scaffolding. A bare
                    // pipe in prose/math (|x|, P(A | B), A | B) is not evidence
                    // of a table until its delimiter begins to arrive.
                    val lines=part.text.split('\n');var f:Fence?=null;val outside=BooleanArray(lines.size)
                    for(i in lines.indices){
                        if(f!=null){if(closes(lines[i],f))f=null;continue}
                        val open=fence(lines[i]);if(open!=null){f=open;continue}
                        outside[i]=true
                    }
                    var end=lines.lastIndex
                    while(end>=0&&lines[end].isBlank())end--
                    var cut=-1
                    if(end>=0&&outside[end]){
                        val line=lines[end].trimStart()
                        val parsed=cells(line)
                        if(line.startsWith('|')&&(
                            (parsed?.values?.size?:0)>=2||
                            line=="|"||
                            line.getOrNull(1)?.isWhitespace()==true&&!line.trimEnd().endsWith('|')))cut=end
                        // A delimiter may arrive separately from a pipe-led or no-leading-pipe header.
                        if(end>0&&outside[end-1]&&line.isNotEmpty()&&line.all{it in "|:- \t"}){
                            val prev=lines[end-1].trim()
                            val header=cells(prev)
                            if(header!=null&&(header.values.size>=2||prev.startsWith("| ")&&prev.endsWith('|')))cut=end-1
                        }
                    }
                    if(idx==parts.lastIndex&&cut>=0){
                        out.append(lines.take(cut).joinToString("\n"))
                        if(cut>0)out.append('\n');out.append("Таблица…")
                    }else out.append(part.text)
                }
            }
        }
        return out.toString()
    }
}
