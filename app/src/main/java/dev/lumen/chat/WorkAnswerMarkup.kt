package dev.lumen.chat

/** Display-only Work Markdown, without a WebView. Keep the saved reply unchanged.
 * Fenced source (including its original newline bytes) is isolated before any
 * markdown, table, or math processing. */
internal object WorkAnswerMarkup {
    sealed interface Block {
        data class Prose(val raw:String):Block
        data class Code(val language:String,val source:String):Block
    }
    private data class Line(val start:Int,val end:Int,val next:Int)
    private data class Fence(val marker:Char,val length:Int,val info:String)
    private val regularFence=Regex("^[ ]{0,3}(`{3,}|~{3,})(.*)$")
    // Some models produce exactly two backticks with a language on its own
    // line. Repair only a paired, unambiguous block, not ordinary inline code.
    private val shortFence=Regex("^[ ]{0,3}``[ ]*([A-Za-z0-9_+#.-]{1,32})[ \t]*$")
    private val shortClose=Regex("^[ ]{0,3}``[ \t]*$")
    private fun fence(line:String):Fence?{
        val hit=regularFence.matchEntire(line)?:return null
        val run=hit.groupValues[1]
        val info=hit.groupValues[2].trim()
        return if(run[0]=='`'&&info.contains('`'))null else Fence(run[0],run.length,info)
    }

    fun blocks(raw:String):List<Block>{
        val lines=ArrayList<Line>()
        var pos=0
        while(pos<raw.length){
            val next=raw.indexOf('\n',pos).let{if(it<0)raw.length else it+1}
            val end=if(raw.getOrNull(next-1)=='\n')next-1 else next
            lines.add(Line(pos,if(end>pos&&raw[end-1]=='\r')end-1 else end,next))
            pos=next
        }
        fun line(i:Int)=lines[i].let{raw.substring(it.start,it.end)}
        val pairs=IntArray(lines.size){-1}
        var nextShort=-1
        for(i in lines.indices.reversed()){
            // Never repair ambiguous double fences across a standard fence.
            if(fence(line(i))!=null)nextShort=-1
            pairs[i]=nextShort
            if(shortClose.matches(line(i)))nextShort=i
        }
        val blocks=ArrayList<Block>()
        var cursor=0
        var i=0
        while(i<lines.size){
            val value=line(i)
            val opening=fence(value)
            val short=if(opening==null&&pairs[i]>i)shortFence.matchEntire(value)else null
            if(opening==null&&short==null){i++;continue}
            // A regular fenced block can extend until end of answer. The
            // model-style two-tick variant must have an exact closing line.
            val closing=if(short!=null)pairs[i] else {
                var j=i+1
                while(j<lines.size){
                    val candidate=fence(line(j))
                    if(candidate!=null&&candidate.marker==opening!!.marker&&
                        candidate.length>=opening.length&&candidate.info.isEmpty())break
                    j++
                }
                j
            }
            if(cursor<lines[i].start)blocks.add(Block.Prose(raw.substring(cursor,lines[i].start)))
            val sourceEnd=if(closing<lines.size)lines[closing].start else raw.length
            val language=(short?.groupValues?.get(1)?:opening!!.info.substringBefore(' ').substringBefore('\t'))
            blocks.add(Block.Code(language,raw.substring(lines[i].next,sourceEnd)))
            cursor=if(closing<lines.size)lines[closing].next else raw.length
            i=closing+1
        }
        if(cursor<raw.length)blocks.add(Block.Prose(raw.substring(cursor)))
        return blocks
    }

    /** Display math may span lines. Recognize it using the established TeX
     * parser but ignore anything within matched inline code. The underlying
     * parser accepts single-backtick spans, whereas Work also accepts wider
     * delimiter runs; a dollar sign inside those runs is source, not TeX. */
    sealed interface DisplayBlock {
        data class Text(val raw:String):DisplayBlock
        data class Formula(val raw:String):DisplayBlock
    }
    fun displayBlocks(raw:String):List<DisplayBlock>{
        val codeRanges=ArrayList<IntRange>()
        var lineStart=0
        while(lineStart<raw.length){
            val lineEnd=raw.indexOf('\n',lineStart).let{if(it<0)raw.length else it}
            val line=raw.substring(lineStart,lineEnd)
            val runs=ArrayList<Pair<Int,Int>>();var i=0
            while(i<line.length){
                if(line[i]!='`'){i++;continue}
                val start=i;while(i<line.length&&line[i]=='`')i++
                runs.add(start to i-start)
            }
            val next=HashMap<Int,Int>();val closes=HashMap<Int,Int>()
            for((start,n) in runs.asReversed()){next[n]?.let{closes[start]=it};next[n]=start}
            var end=-1
            for((start,n) in runs){
                if(start<end)continue
                var escapedAt=start-1;while(escapedAt>=0&&line[escapedAt]=='\\')escapedAt--
                if((start-1-escapedAt)%2!=0)continue
                val close=closes[start]?:continue
                end=close+n;codeRanges.add((lineStart+start) until (lineStart+end))
            }
            lineStart=lineEnd+1
        }
        val result=ArrayList<DisplayBlock>();var offset=0;var cursor=0;var rangeIndex=0
        for(part in MathMarkup.parts(raw)){
            val end=offset+part.raw.length
            while(rangeIndex<codeRanges.size&&codeRanges[rangeIndex].last<offset)rangeIndex++
            val inCode=rangeIndex<codeRanges.size&&codeRanges[rangeIndex].first<end
            if(part.tex!=null&&part.display&&!inCode){
                if(cursor<offset)result.add(DisplayBlock.Text(raw.substring(cursor,offset)))
                result.add(DisplayBlock.Formula(part.raw));cursor=end
            }
            offset=end
        }
        if(cursor<raw.length)result.add(DisplayBlock.Text(raw.substring(cursor)))
        return result
    }

    data class Run(val text:String,val bold:Boolean=false,val italic:Boolean=false,val code:Boolean=false,val math:Boolean=false)
    data class ProseLine(val runs:List<Run>,val heading:Int=0)
    private data class Token(val text:String,val mark:String?=null,val open:Boolean=false,val close:Boolean=false,
                             val code:Boolean=false,val math:Boolean=false)
    private val heading=Regex("^[ ]{0,3}(#{1,6})[ \t]+(.*)$")
    private val marker=Regex("^([ \t]{0,8})[-+*][ \t]+(.*)$")
    private val quote=Regex("^[ ]{0,3}>[ \t]?(.*)$")
    private val link=Regex("""\[([^\[\]`*\r\n]{1,256})]\((https://[^\s()]{1,2048})\)""",RegexOption.IGNORE_CASE)
    private fun safeLink(url:String)=runCatching{
        val parsed=java.net.URI(url)
        parsed.scheme.equals("https",ignoreCase=true)&&!parsed.host.isNullOrBlank()&&parsed.rawUserInfo==null
    }.getOrDefault(false)

    // All matched inline math is protected before emphasis processing. We
    // deliberately handle inline-code delimiter runs ourselves so **a `b` c**
    // stays a single emphasis range; unmatched delimiters remain literal.
    private fun inline(raw:String):List<Run>{
        val math=HashMap<Int,String>()
        var offset=0
        for(part in MathMarkup.parts(raw)){
            if(part.tex!=null)math[offset]=part.raw
            offset+=part.raw.length
        }
        val codeRuns=ArrayList<Pair<Int,Int>>()
        var i=0
        while(i<raw.length){
            if(raw[i]!='`'){i++;continue}
            val start=i
            while(i<raw.length&&raw[i]=='`')i++
            codeRuns.add(start to i-start)
        }
        val close=HashMap<Int,Int>();val next=HashMap<Int,Int>()
        for((start,n) in codeRuns.asReversed()){next[n]?.let{close[start]=it};next[n]=start}
        fun escaped(at:Int):Boolean{var j=at-1;while(j>=0&&raw[j]=='\\')j--;return (at-1-j)%2!=0}
        val tokens=ArrayList<Token>()
        val plain=StringBuilder()
        fun flush(){if(plain.isNotEmpty()){tokens.add(Token(plain.toString()));plain.setLength(0)}}
        i=0
        while(i<raw.length){
            val ch=raw[i]
            val formula=math[i]
            if(formula!=null){flush();tokens.add(Token(formula,math=true));i+=formula.length;continue}
            if(ch=='`'&&!escaped(i)){
                var end=i+1
                while(end<raw.length&&raw[end]=='`')end++
                val closing=close[i]
                if(closing!=null&&closing>=end){
                    flush();tokens.add(Token(raw.substring(end,closing),code=true))
                    i=closing+(end-i);continue
                }
                plain.append(raw,i,end);i=end;continue
            }
            if(ch=='['&&!escaped(i)){
                val match=link.matchAt(raw,i)
                if(match!=null&&safeLink(match.groupValues[2])){
                    // Readable label and exact URL, inert/selectable text only.
                    plain.append(match.groupValues[1]).append(" (").append(match.groupValues[2]).append(')')
                    i=match.range.last+1;continue
                }
            }
            if(ch=='\\'&&raw.getOrNull(i+1) in listOf('*','_','`','\\')){
                plain.append(raw[i+1]);i+=2;continue
            }
            if((ch=='*'||ch=='_')&&!escaped(i)){
                var end=i+1
                while(end<raw.length&&raw[end]==ch)end++
                val n=end-i
                val before=raw.getOrNull(i-1);val after=raw.getOrNull(end)
                // Underscores within identifiers are not emphasis. Runs of
                // four or more stay literal unless recognized as a block rule.
                val wordUnderscore=ch=='_'&&before?.isLetterOrDigit()==true&&after?.isLetterOrDigit()==true
                if(n in 1..3&&!wordUnderscore){
                    flush();val symbol=raw.substring(i,end)
                    tokens.add(Token(symbol,mark=symbol,open=after!=null&&!after.isWhitespace(),close=before!=null&&!before.isWhitespace()))
                    i=end;continue
                }
                plain.append(raw,i,end);i=end;continue
            }
            plain.append(ch);i++
        }
        flush()
        val stack=ArrayList<Int>()
        val paired=HashMap<Int,Boolean>()
        for((index,token) in tokens.withIndex()){
            if(token.mark==null)continue
            val top=stack.lastOrNull()
            if(token.close&&top!=null&&tokens[top].mark==token.mark){
                stack.removeAt(stack.lastIndex);paired[top]=true;paired[index]=false
            }else if(token.open&&stack.size<128)stack.add(index)
        }
        val result=ArrayList<Run>()
        var weight=0;var slant=0
        for((index,token) in tokens.withIndex()){
            val pairing=paired[index]
            if(pairing!=null){
                val delta=if(pairing)1 else -1
                if(token.text.length>=2)weight+=delta
                if(token.text.length%2==1)slant+=delta
            }else result.add(Run(token.text,weight>0,slant>0,token.code,token.math))
        }
        return result
    }

    /** Normalize only presentation whitespace and list/heading markers. Code
     * is already a separate block. Complete display math is extracted before
     * this method by the renderer; inline math is kept as raw TeX tokens. */
    fun lines(raw:String):List<ProseLine>{
        val result=ArrayList<ProseLine>()
        var pendingBlank=false
        for(value in raw.replace("\r\n","\n").split('\n')){
            if(value.isBlank()||MathMarkup.isDivider(value)){
                if(result.isNotEmpty())pendingBlank=true
                continue
            }
            if(pendingBlank&&result.isNotEmpty())result.add(ProseLine(emptyList()))
            pendingBlank=false
            val header=heading.matchEntire(value)
            val bullet=if(header==null)marker.matchEntire(value)else null
            val quoted=if(header==null&&bullet==null)quote.matchEntire(value)else null
            val text=when{
                header!=null->header.groupValues[2]
                bullet!=null->bullet.groupValues[1]+"• "+bullet.groupValues[2]
                quoted!=null->"│ "+quoted.groupValues[1]
                else->value
            }
            result.add(ProseLine(inline(text),header?.groupValues?.get(1)?.length?:0))
        }
        return result
    }
}
