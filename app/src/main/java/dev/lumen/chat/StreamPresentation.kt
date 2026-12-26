package dev.lumen.chat

/** Transient rendering only: never save this projection in place of the raw response. */
internal object StreamPresentation {
    enum class Style { BOLD, ITALIC, CODE, HEADING, MATH }
    data class Span(val start:Int,val end:Int,val style:Style,val level:Int=0)
    data class Rendered(val text:String,val spans:List<Span>)
    private data class Open(val marker:Char,val width:Int,val style:Style,val start:Int)
    private const val MAX_PREVIEW=160_000
    private const val MAX_SPANS=8_000
    private const val MAX_OPEN=128
    private const val MAX_MATH_SCAN=4_096
    private val superDigits="⁰¹²³⁴⁵⁶⁷⁸⁹"
    private val subDigits="₀₁₂₃₄₅₆₇₈₉"
    private val commands=mapOf("alpha" to "α","beta" to "β","gamma" to "γ","delta" to "δ","theta" to "θ","lambda" to "λ","mu" to "μ","pi" to "π","sigma" to "σ","phi" to "φ","omega" to "ω","Delta" to "Δ","Sigma" to "Σ","int" to "∫","sum" to "∑","prod" to "∏","infty" to "∞","times" to "×","cdot" to "·","div" to "÷","pm" to "±","le" to "≤","leq" to "≤","ge" to "≥","geq" to "≥","neq" to "≠","ne" to "≠","approx" to "≈","Longleftrightarrow" to "⟺","Leftrightarrow" to "⇔","Rightarrow" to "⇒","to" to "→","rightarrow" to "→","left" to "","right" to "","," to " ",";" to " ",":" to " ","!" to "","quad" to " ","qquad" to " ")
    private val command=Regex("""\\([A-Za-z]+|[,;:!])""")
    private val fraction=Regex("""\\(?:dfrac|tfrac|frac)\{([^{}\\]{1,28})\}\{([^{}\\]{1,28})\}""")
    private val squareRoot=Regex("""\\sqrt\{([^{}\\]{1,28})\}""")
    private val power=Regex("""\^(?:\{([0-9+\-]+)\}|([0-9+\-]))""")
    private val subscript=Regex("""_(?:\{([0-9+\-]+)\}|([0-9+\-]))""")
    private val divider=Regex("""[ \t]{0,3}(?:-{3,}|\*{3,}|_{3,})[ \t]*""")

    /** Small truthful text preview; the established KaTeX/native renderer takes over on completion. */
    private fun mathPreview(value:String):String {
        if(value.length>240)return "Формула…"
        var math=value.trim().replace(fraction){"(${it.groupValues[1]})/(${it.groupValues[2]})"}
            .replace(squareRoot){"√(${it.groupValues[1]})"}
        var unknown=false
        math=math.replace(command){m->commands[m.groupValues[1]]?:run{unknown=true;""}}
        fun digits(s:String,table:String,plus:Char,minus:Char)=buildString{
            for(c in s)append(when(c){in '0'..'9'->table[c-'0'];'+'->plus;'-'->minus;else->c})
        }
        math=math.replace(power){digits(it.groupValues[1].ifEmpty{it.groupValues[2]},superDigits,'⁺','⁻')}
            .replace(subscript){digits(it.groupValues[1].ifEmpty{it.groupValues[2]},subDigits,'₊','₋')}
        if(unknown||math.any{it=='\\'||it=='{'||it=='}'}||math.isBlank())return "Формула…"
        return math
    }

    fun parse(raw:String,widgetExpected:Boolean=false,sourceOnly:Boolean=false,citationLabels:Map<String,String> = emptyMap(),unavailableCitation:String="источник недоступен",tableProjection:((String)->String)?=null,chartExpected:Boolean=false):Rendered {
        val clipped=raw.length>MAX_PREVIEW
        var s=raw.take(MAX_PREVIEW).replace("\r\n","\n")
        if(s.lastOrNull()?.isHighSurrogate()==true)s=s.dropLast(1)
        // Old models sometimes send a complete bare HTML document instead of a fence.
        // On an interactive turn, withhold from the first identifiable prefix. A regular
        // bare HTML source answer remains literal code, not an interactive preview.
        if((!widgetExpected||sourceOnly)&&WidgetProtocol.looksLikeBareHtml(s,true)){
            val display=if(clipped)s+"\n…" else s
            return Rendered(display,if(s.isNotEmpty())listOf(Span(0,s.length,Style.CODE)) else emptyList())
        }
        if(widgetExpected&&!sourceOnly){
            // Bare documents always start with '<'. Share their scan between
            // the standalone preview and the mixed prose/widget projection.
            val bare=if('<' in s)WidgetProtocol.responseBlocks(s,true).filter{it.raw} else emptyList()
            if(bare.size==1&&s.substring(0,bare[0].start).isBlank()&&s.substring(bare[0].end).isBlank())
                return Rendered(WidgetProtocol.CREATING,listOf(Span(0,WidgetProtocol.CREATING.length,Style.ITALIC)))
            s=WidgetProtocol.projectRawForStreaming(s,bare)
        }
        // Reserved source markers outside code/math/table remain compact even
        // when there is no verified current source binding. No link is minted.
        if(!sourceOnly)s=CitationPresentation.markdown(s,citationLabels,widgetExpected,streaming=true,
            unavailable=unavailableCitation,projectUnknown=true).text
        if(tableProjection!=null)s=tableProjection(s)
        val out=StringBuilder(s.length)
        val spans=ArrayList<Span>()
        val open=ArrayList<Open>()
        var fence:Char?=null;var fenceSize=0;var widgetFence=false
        var ticks=0;var inlineStart=0
        var heading=0;var headingStart=0
        var i=0
        fun add(start:Int,end:Int,style:Style,level:Int=0){
            if(end<=start)return
            val last=spans.lastOrNull()
            if(last!=null&&last.style==style&&last.level==level&&last.end==start){
                spans[spans.lastIndex]=last.copy(end=end)
            }else if(spans.size<MAX_SPANS)spans.add(Span(start,end,style,level))
        }
        fun finishHeading(){if(heading>0){add(headingStart,out.length,Style.HEADING,heading);heading=0}}
        fun finishEmphasis(){for(mark in open)add(mark.start,out.length,mark.style);open.clear()}
        fun runAt(at:Int,c:Char):Int {var end=at;while(end<s.length&&s[end]==c)end++;return end-at}
        var cachedLineEnd=-1
        fun lineEnd(at:Int):Int {
            if(at>cachedLineEnd)cachedLineEnd=s.indexOf('\n',at).let{if(it<0)s.length else it}
            return cachedLineEnd
        }
        fun findWithin(c:Char,at:Int,limit:Int):Int {
            for(pos in at until minOf(limit,s.length))if(s[pos]==c)return pos
            return -1
        }
        fun escaped(at:Int):Boolean{var p=at-1;var n=0;while(p>=0&&s[p]=='\\'){n++;p--};return n%2==1}
        fun mathEnd(at:Int,closing:String,limit:Int):Int {
            val scanEnd=minOf(limit,s.length,at+MAX_MATH_SCAN+closing.length)
            for(end in at until scanEnd){
                if(end+closing.length>scanEnd||!s.startsWith(closing,end))continue
                val valid=!escaped(end)&&(closing!="$"||(end>at&&!s[end-1].isWhitespace()&&s.getOrNull(end+1)?.isDigit()!=true))
                if(valid)return end
            };return -1
        }
        fun appendMath(value:String?,display:Boolean){
            if(display&&out.isNotEmpty()&&out.last()!='\n')out.append('\n')
            val start=out.length;out.append(if(value==null)"Формула…" else mathPreview(value));add(start,out.length,Style.MATH)
            if(display)out.append('\n')
        }
        fun appendWidgetStatus(chart:Boolean=false){
            if(out.isNotEmpty()&&out.last()!='\n')out.append('\n')
            val start=out.length
            out.append(if(chart)"Строю график…" else WidgetProtocol.CREATING)
            add(start,out.length,Style.ITALIC)
            out.append('\n')
        }
        while(i<s.length){
            // Fences and paragraph markers only at the beginning of a source line.
            if((i==0||s[i-1]=='\n')&&ticks==0){
                val end=lineEnd(i); val hasNl=end<s.length
                var p=i;while(p<end&&p-i<3&&s[p]==' ')p++
                val marker=s.getOrNull(p)
                val run=if(marker=='`'||marker=='~')runAt(p,marker) else 0
                val activeFence=fence
                if(activeFence!=null){
                    if(marker==activeFence&&run>=fenceSize&&s.substring(p+run,end).isBlank()){
                        fence=null;fenceSize=0;widgetFence=false;i=if(hasNl)end+1 else end;continue
                    }
                    if(!hasNl&&marker==activeFence&&run in 1 until fenceSize&&p+run==end)break
                    val next=if(hasNl)end+1 else end
                    if(!widgetFence){
                        val from=out.length;out.append(s,i,next);add(from,out.length,Style.CODE)
                    }
                    i=next;continue
                }
                if(run>=3){
                    val header=s.substring(p+run,end)
                    // Match the final protocol's Markdown rule: a backtick in a
                    // backtick fence's info string is not a valid opener.
                    if(marker!='`'||'`' !in header){
                        finishHeading();finishEmphasis()
                        fence=marker;fenceSize=run
                        val next=if(hasNl)end+1 else end
                        val nativeChart=chartExpected&&!sourceOnly&&OptionalNativeChart.isFence(header)
                        widgetFence=nativeChart||WidgetProtocol.isWidgetOpening(header,s,next,widgetExpected,true,sourceOnly)
                        if(widgetFence)appendWidgetStatus(nativeChart)
                        i=next;continue
                    }
                }
                if(!hasNl&&run in 1..2&&p+run==end)break
                if(divider.matches(s.substring(i,end))){finishHeading();finishEmphasis();if(out.isNotEmpty()&&out.last()!='\n')out.append('\n');i=if(hasNl)end+1 else end;continue}
                if(marker=='#'){
                    val count=runAt(p,'#');val after=p+count
                    if(count in 1..6&&(after==end||s[after].isWhitespace())){
                        finishHeading();heading=count;headingStart=out.length;i=after
                        while(i<end&&s[i].isWhitespace())i++
                        if(i==end){if(!hasNl)break;i=end+1;finishHeading()};continue
                    }
                }
                if(marker=='-'||marker=='+'||marker=='*'){
                    val after=p+1
                    if(after==end||s[after]==' '||s[after]=='\t'){
                        var textStart=after;while(textStart<end&&s[textStart].isWhitespace())textStart++
                        if(textStart==end){if(!hasNl)break;i=end+1;continue}
                        out.append("• ");i=textStart;continue
                    }
                }
                if(marker=='>'&&(p+1==end||s[p+1].isWhitespace())){
                    var textStart=p+1;while(textStart<end&&s[textStart].isWhitespace())textStart++
                    if(textStart==end){if(!hasNl)break;i=end+1;continue}
                    out.append("│ ");i=textStart;continue
                }
            }
            val c=s[i]
            // Inline code is literal, even if its body is still arriving.
            if(ticks>0){
                if(c=='`'){
                    val n=runAt(i,'`')
                    if(n==ticks){add(inlineStart,out.length,Style.CODE);ticks=0;i+=n;continue}
                    if(i+n==s.length&&n<ticks)break
                    out.append(s,i,i+n);i+=n;continue
                }
                out.append(c);i++;continue
            }
            if(c=='`'){ticks=runAt(i,'`');inlineStart=out.length;i+=ticks;continue}
            // Explicit TeX delimiters are hidden, and complex/incomplete TeX gets one preview marker.
            if(c=='\\'&&i+1<s.length&&(s[i+1]=='('||s[i+1]=='[')){
                val display=s[i+1]=='[';val close=if(display)"\\]" else "\\)"
                val limit=if(display)s.length else lineEnd(i)
                val end=mathEnd(i+2,close,limit)
                appendMath(if(end<0)null else s.substring(i+2,end),display)
                i=if(end<0)limit else end+2;continue
            }
            if(c=='$'){
                val n=runAt(i,'$');val display=n==2;val next=s.getOrNull(i+n)
                if(n>2||next?.isWhitespace()==true){out.append(s,i,i+n);i+=n;continue}
                if(next==null)break
                if(!display&&next.isDigit()){
                    var currencyEnd=i+1
                    while(currencyEnd<s.length&&(s[currencyEnd].isDigit()||s[currencyEnd]=='.'||s[currencyEnd]==','))currencyEnd++
                    val following=s.getOrNull(currencyEnd)
                    if(following==null||following.isWhitespace()){out.append('$');i++;continue}
                }
                val close=if(display)"$$" else "$";val limit=if(display)s.length else lineEnd(i)
                val end=mathEnd(i+n,close,limit)
                if(!display&&end<0&&next.isDigit()){out.append('$');i++;continue}
                appendMath(if(end<0)null else s.substring(i+n,end),display)
                i=if(end<0)limit else end+n;continue
            }
            if(c=='\\'){
                val n=s.getOrNull(i+1)
                if(n==null)break
                if(n in "\\`*_#[]()~>+-!."){out.append(n);i+=2;continue}
                out.append(c);i++;continue
            }
            if(c=='*'||c=='_'){
                var n=runAt(i,c);val total=n;val prev=s.getOrNull(i-1);val next=s.getOrNull(i+n)
                val literal=(c=='*'&&n==1&&prev?.isWhitespace()==true&&next?.isWhitespace()==true)||
                    (c=='_'&&prev?.isLetterOrDigit()==true&&next?.isLetterOrDigit()==true)||
                    (c=='*'&&n==1&&prev?.isDigit()==true&&next?.isDigit()==true)
                if(literal){out.append(s,i,i+n);i+=n;continue}
                if(prev!=null&&!prev.isWhitespace()){
                    while(n>0){val index=open.indexOfLast{it.marker==c};if(index<0||open[index].width>n)break
                        val mark=open.removeAt(index);add(mark.start,out.length,mark.style);n-=mark.width}
                }
                if(next!=null&&!next.isWhitespace()){
                    // A partial opener is harmless: style its visible text provisionally.
                    if(n>=2&&open.size<MAX_OPEN){open.add(Open(c,2,Style.BOLD,out.length));n-=2}
                    if(n%2==1&&open.size<MAX_OPEN)open.add(Open(c,1,Style.ITALIC,out.length))
                }
                // Any unmatched trailing delimiter is withheld until more text arrives.
                i+=total;continue
            }
            // Complete Markdown links show their label; don't expose a half-written URL.
            if(c=='['){
                val end=findWithin(']',i+1,i+514)
                if(end in (i+1)..minOf(i+513,s.length-1)&&s.getOrNull(end+1)=='('){
                    val label=s.substring(i+1,end)
                    val rendered=parse(label);val start=out.length;out.append(rendered.text)
                    for(mark in rendered.spans)add(start+mark.start,start+mark.end,mark.style,mark.level)
                    val limit=lineEnd(end+2);val urlEnd=findWithin(')',end+2,minOf(limit,end+2+4096))
                    i=if(urlEnd in (end+2)..limit)urlEnd+1 else limit;continue
                }
            }
            if(c=='\n'){
                finishHeading()
                if(s.getOrNull(i-1)=='\n')finishEmphasis()
            }
            out.append(c);i++
        }
        finishHeading();finishEmphasis()
        if(ticks>0)add(inlineStart,out.length,Style.CODE)
        if(clipped&&!widgetFence)out.append("\n…")
        return Rendered(out.toString(),spans)
    }
}
