package dev.lumen.chat

import java.util.Locale

/** Pure presentation protocol. HTML is still rendered only by InlineWidgets'
 * isolated sandbox. Ordinary source requests always keep source; noncanonical
 * markers and bare documents require the user's actual interactive intent. */
internal object WidgetProtocol {
    const val HEADER = "lumen-widget"
    const val CREATING = "Создаю интерактив…"
    const val INCOMPLETE = "Интерактив не завершён"
    private const val MAX_FENCES = 30
    private const val MAX_DOCUMENT = 180_000
    private enum class HtmlStart { NONE, PARTIAL, DOCUMENT }
    data class Fence(val header:String,val code:String,val start:Int,val end:Int,val closed:Boolean,val raw:Boolean=false)

    private val canonical=setOf(HEADER)
    private val htmlAliases=setOf("html","html5","html+css","html+js","html+css+js","html-css","html-js",
        "html/css","html/js","svg","image/svg+xml","html-widget","interactive-html","widget","interactive","lumen_widget","lumenwidget","spark-widget")
    private val rawText=setOf("script","style","textarea","title","xmp","iframe","noembed","noframes")
    private fun token(header:String):String=header.trim().takeWhile{!it.isWhitespace()}
        .trim('{','}').removePrefix(".").lowercase(Locale.ROOT)

    private fun htmlStart(value:CharSequence,offset:Int=0):HtmlStart{
        var start=offset
        while(start<value.length&&(value[start].isWhitespace()||value[start]=='\uFEFF'))start++
        if(start>=value.length)return HtmlStart.NONE
        var head=value.subSequence(start,minOf(start+32,value.length)).toString().lowercase(Locale.ROOT)
        if("<?xml".startsWith(head))return HtmlStart.PARTIAL
        if(head.startsWith("<?xml")&&head.getOrNull(5)?.isWhitespace()==true){
            val limit=minOf(value.length,start+256)
            val declaration=value.subSequence(start,limit).toString()
            val close=declaration.indexOf("?>")
            if(close<0)return if(limit==value.length)HtmlStart.PARTIAL else HtmlStart.NONE
            start+=close+2
            while(start<value.length&&value[start].isWhitespace())start++
            if(start==value.length)return HtmlStart.PARTIAL
            head=value.subSequence(start,minOf(start+32,value.length)).toString().lowercase(Locale.ROOT)
            if("<svg".startsWith(head))return HtmlStart.PARTIAL
            return if(head.startsWith("<svg")&&head.getOrNull(4)?.let{it=='>'||it=='/'||it.isWhitespace()}==true)HtmlStart.DOCUMENT else HtmlStart.NONE
        }
        for(mark in listOf("<!doctype html","<html","<svg")){
            if(mark.startsWith(head))return HtmlStart.PARTIAL
            if(head.startsWith(mark)&&head.getOrNull(mark.length)?.let{it=='>'||it=='/'||it.isWhitespace()}==true)return HtmlStart.DOCUMENT
        }
        return HtmlStart.NONE
    }

    /** Header alone identifies the canonical marker or an expected HTML alias.
     * A mislabeled or unlabeled HTML document requires actual interactive intent.
     * A user's explicit code/no-interactive request wins over any marker. */
    fun isWidgetFence(header:String,code:String,expected:Boolean,sourceOnly:Boolean=false):Boolean =
        isWidgetOpening(header,code,0,expected,false,sourceOnly)

    fun isWidgetOpening(header:String,source:CharSequence,bodyOffset:Int,expected:Boolean,partial:Boolean,sourceOnly:Boolean=false):Boolean{
        if(sourceOnly)return false
        val name=token(header)
        if(name in canonical)return true
        if(!expected)return false
        if(name in htmlAliases)return true
        val start=htmlStart(source,bodyOffset)
        // Do not mistake a nested Markdown example or ordinary Python/JS for HTML;
        // the opening content itself must be a document, even with a wrong label.
        return start==HtmlStart.DOCUMENT||partial&&start==HtmlStart.PARTIAL
    }

    /** Only a bounded, real document closing tag; do not match strings/comments
     * inside script/style/raw-text elements. Browser HTML permits implied
     * document wrappers in a fenced fragment, not in an unfenced raw reply. */
    private fun documentEnd(text:String,start:Int):Int?{
        val endLimit=minOf(text.length,start+MAX_DOCUMENT+1)
        val scan=text.substring(start,endLimit)
        fun endsTag(pos:Int):Boolean=scan.getOrNull(pos)?.let{it=='>'||it=='/'||it.isWhitespace()}==true
        fun tagEnd(from:Int):Int{
            var quote='\u0000'
            for(i in from until scan.length){
                val c=scan[i]
                if(quote!='\u0000'){if(c==quote)quote='\u0000';continue}
                if(c=='\''||c=='"'){quote=c;continue}
                if(c=='>')return i+1
            }
            return -1
        }
        val svgRoot=withoutXmlDeclaration(scan).startsWith("<svg",ignoreCase=true)
        var svgDepth=0
        var i=0;var raw:String?=null
        while(i<scan.length){
            val active=raw
            if(active!=null){
                var pos=scan.indexOf("</"+active,i,ignoreCase=true)
                while(pos>=0&&!endsTag(pos+active.length+2))pos=scan.indexOf("</"+active,pos+2,ignoreCase=true)
                if(pos<0)return null
                i=pos;raw=null
            }
            val pos=scan.indexOf('<',i)
            if(pos<0)return null
            if(scan.startsWith("<!--",pos)){
                val close=scan.indexOf("-->",pos+4)
                if(close<0)return null
                i=close+3;continue
            }
            if(scan.startsWith("<![CDATA[",pos)){
                val close=scan.indexOf("]]>",pos+9)
                if(close<0)return null
                i=close+3;continue
            }
            val closing=scan.getOrNull(pos+1)=='/'
            val from=pos+if(closing)2 else 1
            val first=scan.getOrNull(from)?:return null
            if(first=='!'||first=='?'){
                val end=tagEnd(from)
                if(end<0)return null
                i=end;continue
            }
            if(!first.isLetter()){i=pos+1;continue}
            var till=from
            while(till<scan.length&&(scan[till].isLetterOrDigit()||scan[till] in "-:_"))till++
            if(!endsTag(till)){i=pos+1;continue}
            val name=scan.substring(from,till).lowercase(Locale.ROOT)
            val end=tagEnd(till)
            if(end<0)return null
            if(svgRoot&&name=="svg"){
                if(!closing){
                    val selfClosing=scan.substring(till,end-1).trimEnd().endsWith('/')
                    if(svgDepth==0&&selfClosing)return (start+end).takeIf{end<=MAX_DOCUMENT}
                    if(!selfClosing)svgDepth++
                }else{
                    svgDepth--
                    if(svgDepth==0)return (start+end).takeIf{end<=MAX_DOCUMENT}
                    if(svgDepth<0)return null
                }
            }
            if(!svgRoot&&closing&&name=="html")return (start+end).takeIf{end<=MAX_DOCUMENT}
            if(!closing&&name in rawText&&!scan.substring(till,end-1).trimEnd().endsWith('/'))raw=name
            if(!closing&&name=="plaintext")return null
            i=end
        }
        return null
    }

    fun looksLikeBareHtml(text:String,partial:Boolean=false):Boolean{
        val value=htmlStart(text)
        return value==HtmlStart.DOCUMENT||partial&&value==HtmlStart.PARTIAL
    }
    fun isPartialRawWidget(text:String,expected:Boolean):Boolean=expected&&looksLikeBareHtml(text,true)
    fun isRawWidget(text:String,expected:Boolean):Boolean{
        if(!expected||htmlStart(text)!=HtmlStart.DOCUMENT)return false
        val start=text.indexOfFirst{!it.isWhitespace()&&it!='\uFEFF'}
        if(start<0)return false
        val end=documentEnd(text,start)?:return false
        return text.substring(end).isBlank()
    }

    /** Valid fenced fragments may use implied html/body tags. A document with
     * an explicit opening <html> must actually close; an arbitrary string or
     * raw JavaScript is not a renderable widget. Sandbox/size checks still apply. */
    fun renderableHtml(code:String):Boolean{
        if(code.isBlank()||code.length>MAX_DOCUMENT)return false
        val first=code.indexOfFirst{!it.isWhitespace()&&it!='\uFEFF'}
        if(first<0)return false
        val start=withoutXmlDeclaration(code.substring(first).trimStart())
        val open=Regex("(?is)^<([a-z][a-z0-9:-]*)(?=[\\s/>])").find(start)
        val doctype=Regex("(?is)^<!doctype\\s+html(?=[\\s>])[^>]*>").find(start)
        if(open==null&&doctype==null)return false
        val docOpening=open?.groupValues?.get(1)?.equals("html",true)==true||
            doctype?.let{Regex("(?is)^\\s*(?:<!--.*?-->\\s*)*<html(?=[\\s>])").containsMatchIn(start.substring(it.range.last+1))}==true
        val svgOpening=open?.groupValues?.get(1)?.equals("svg",true)==true
        return if(docOpening||svgOpening)documentEnd(code,first)?.let{code.substring(it).isBlank()}==true
            else '>' in start // a complete fenced fragment with HTML markup
    }

    /** Scan ordinary Markdown fences plus raw documents that begin on their own
     * line, outside all fences. Prose before/after remains outside the widget.
     * Never enter a nested code example or mount a partially received document. */
    private fun scan(text:String,rawDocuments:Boolean):List<Fence>{
        val result=ArrayList<Fence>()
        var line=0;var opened=-1;var contentStart=0;var quote=' ';var size=0;var header=""
        while(line<text.length&&result.size<MAX_FENCES){
            val lineEnd=text.indexOf('\n',line).let{if(it<0)text.length else it}
            val contentEnd=if(lineEnd>line&&text[lineEnd-1]=='\r')lineEnd-1 else lineEnd
            var pos=line
            while(pos<contentEnd&&pos-line<3&&text[pos]==' ')pos++
            val mark=text.getOrNull(pos)
            var run=0
            if(mark=='`'||mark=='~')while(pos+run<contentEnd&&text[pos+run]==mark)run++
            if(opened>=0){
                if(mark==quote&&run>=size&&text.substring(pos+run,contentEnd).isBlank()){
                    result.add(Fence(header,text.substring(contentStart,line).trimEnd(),opened,lineEnd,true))
                    opened=-1
                }
            }else if(run>=3){
                val info=text.substring(pos+run,contentEnd).trim()
                if(mark!='`'||'`' !in info){
                    opened=line
                    contentStart=(lineEnd+1).coerceAtMost(text.length)
                    quote=mark!!;size=run;header=info
                }
            }else if(rawDocuments&&(mark=='<'||mark=='\uFEFF')){
                val kind=htmlStart(text,pos)
                if(kind==HtmlStart.DOCUMENT||kind==HtmlStart.PARTIAL&&lineEnd==text.length){
                    val realStart=if(mark=='\uFEFF')pos+1 else pos
                    val closedAt=if(kind==HtmlStart.DOCUMENT)documentEnd(text,realStart)else null
                    val finish=closedAt?:text.length
                    val clipped=minOf(finish,realStart+MAX_DOCUMENT+1)
                    result.add(Fence("html",text.substring(realStart,clipped),pos,finish,closedAt!=null,raw=true))
                    if(closedAt==null)break
                    val after=text.indexOf('\n',finish)
                    if(after<0)break
                    line=after+1;continue
                }
            }
            if(lineEnd==text.length)break
            line=lineEnd+1
        }
        if(opened>=0&&result.size<MAX_FENCES)
            result.add(Fence(header,text.substring(contentStart).trimEnd(),opened,text.length,false))
        return result
    }

    fun fences(text:String):List<Fence> = scan(text,false)
    fun responseBlocks(text:String,expected:Boolean,sourceOnly:Boolean=false):List<Fence> =
        scan(text,expected||sourceOnly)

    /** Only replace discovered bare documents, never regular Markdown fences or
     * a literal <html> mention in a sentence. Synthetic empty widget fences give
     * transient Markdown exactly the same non-executing placeholder path. */
    fun projectRawForStreaming(text:String,raw:List<Fence>):String{
        if(raw.isEmpty())return text
        return buildString{
            var offset=0
            for(block in raw){
                append(text.substring(offset,block.start))
                if(isNotEmpty()&&last()!='\n')append('\n')
                append("```lumen-widget\n\n```\n")
                offset=block.end
            }
            append(text.substring(offset))
        }
    }

    private fun withoutXmlDeclaration(s:String):String{
        // Only a bounded XML declaration; external DOCTYPE and other instructions
        // are never stripped or accepted by the standalone static SVG export.
        val m=Regex("(?is)^<\\?xml(?=\\s)[^<>]{1,250}\\?>\\s*").find(s)?:return s
        return s.substring(m.range.last+1)
    }
    data class ExportFile(val extension:String,val mime:String,val content:String)
    /** A naked SVG is offered only for local, static drawing markup. Active or
     * malformed SVG exports use the existing sandboxed HTML shell instead.
     * HTML callers must wrap content using InlineWidgetMarkup.page. */
    fun exportFile(code:String):ExportFile?{
        if(!renderableHtml(code))return null
        val raw=withoutXmlDeclaration(code.trim())
        if(raw.startsWith("<svg",true)&&raw.getOrNull(4)?.let{it=='>'||it=='/'||it.isWhitespace()}==true){
            val normalized=staticSvg(raw)
            if(normalized!=null)return ExportFile("svg","image/svg+xml",normalized)
        }
        return ExportFile("html","text/html",code)
    }
    private fun staticSvg(source:String):String?=runCatching{
        // Fail closed on XML parser support, declarations, entities and active/external markup.
        require(!Regex("(?is)<!\\s*(?:DOCTYPE|ENTITY)|<\\?").containsMatchIn(source))
        val rootOpen=Regex("(?is)^<svg(?=[\\s/>])").find(source)?:error("SVG root")
        val tagEnd=source.indexOf('>').takeIf{it>0}?:error("SVG opening")
        val open=source.substring(0,tagEnd)
        val normalized=if(Regex("(?i)\\bxmlns\\s*=").containsMatchIn(open))source
            else source.substring(0,rootOpen.range.last+1)+" xmlns=\"http://www.w3.org/2000/svg\""+source.substring(rootOpen.range.last+1)
        val factory=javax.xml.parsers.DocumentBuilderFactory.newInstance().apply{
            isNamespaceAware=true
            // Android's XML factory may not implement the Xerces features.
            // Lexical DTD/PI rejection plus a refusing entity resolver are also mandatory.
            runCatching{setFeature("http://apache.org/xml/features/disallow-doctype-decl",true)}
            runCatching{setFeature("http://xml.org/sax/features/external-general-entities",false)}
            runCatching{setFeature("http://xml.org/sax/features/external-parameter-entities",false)}
        }
        val doc=factory.newDocumentBuilder().apply{
            setEntityResolver{_,_->throw org.xml.sax.SAXException("No external entity")}
            setErrorHandler(object:org.xml.sax.helpers.DefaultHandler(){
                override fun error(e:org.xml.sax.SAXParseException){throw e}
                override fun fatalError(e:org.xml.sax.SAXParseException){throw e}
            })
        }.parse(java.io.ByteArrayInputStream(normalized.toByteArray(Charsets.UTF_8)))
        val root=doc.documentElement
        require(root.localName=="svg"&&root.namespaceURI=="http://www.w3.org/2000/svg")
        val banned=setOf("script","foreignobject","iframe","object","embed","a","image","feimage","audio","video",
            "animate","animatemotion","animatetransform","set","discard","mpath")
        val all=root.getElementsByTagName("*")
        require(all.length<=12_000)
        fun checkElement(e:org.w3c.dom.Element){
            require(e.namespaceURI=="http://www.w3.org/2000/svg"&&e.localName.lowercase(Locale.ROOT) !in banned)
            fun css(value:String):Boolean{
                // Only local paint-server references; reject CSS escapes/imports.
                if('\\' in value||'@' in value||"/*" in value||"//" in value||
                    Regex("(?i)expression\\s*\\(|(?:javascript|vbscript|file|content|data)\\s*:|(?:image-set|src)\\s*\\(").containsMatchIn(value))return false
                val urls=Regex("(?i)url\\s*\\(\\s*(['\"]?)([^)'\"]*)\\1\\s*\\)").findAll(value).toList()
                if(Regex("(?i)url\\s*\\(").findAll(value).count()!=urls.size)return false
                return urls.all{it.groupValues[2].trim().matches(Regex("#[A-Za-z0-9_.:-]+"))}
            }
            for(i in 0 until e.attributes.length){
                val a=e.attributes.item(i);val name=(a.localName?:a.nodeName).lowercase(Locale.ROOT)
                if(a.namespaceURI=="http://www.w3.org/2000/xmlns/")continue
                require(!name.startsWith("on")&&name!="src"&&name!="base"&&name!="srcset")
                if(name=="href")require(a.nodeValue.matches(Regex("#[A-Za-z0-9_.:-]+")))
                require(css(a.nodeValue))
            }
            if(e.localName.equals("style",true))require(css(e.textContent))
        }
        checkElement(root)
        for(i in 0 until all.length)checkElement(all.item(i) as org.w3c.dom.Element)
        normalized
    }.getOrNull()
    fun containsCompleteWidget(text:String,expected:Boolean,sourceOnly:Boolean=false):Boolean=
        !sourceOnly&&responseBlocks(text,expected).any{it.closed&&renderableHtml(it.code)&&isWidgetFence(it.header,it.code,expected)}
}

/** Only app-bound, explicit IDs can label claims. Numeric brackets, indices,
 * code, formulas, table cells and Markdown links remain literal. */
internal object CitationPresentation {
    private const val PREFIX="[[src:"
    private val marker=Regex("""\[\[src:([a-f0-9]{16})\]\]""")
    private val hex=Regex("[a-f0-9]{0,16}")
    private val fence=Regex("""^ {0,3}(`{3,}+|~{3,}+)([^\r\n]*)$""")
    /** UTF-16 offsets into the projected text, end exclusive. IDs resolve
     * only against the app-bound, validated WebSource map for this answer. */
    data class Link(val start:Int,val end:Int,val id:String)
    data class Projection(val text:String,val used: Set<String> = emptySet(),val links:List<Link> = emptyList())

    fun markdown(raw:String,labels:Map<String,String>,expected:Boolean,streaming:Boolean=false,
                 unavailable:String="источник недоступен",projectUnknown:Boolean=false):Projection{
        if((labels.isEmpty()&&!projectUnknown)||"[[" !in raw||!expected&&WidgetProtocol.looksLikeBareHtml(raw,true))return Projection(raw)
        val used=linkedSetOf<String>()
        val links=ArrayList<Link>()
        val blocks=WidgetProtocol.responseBlocks(raw,expected)
        val body=buildString(raw.length){
            fun add(part:Projection){
                val base=length
                append(part.text);used.addAll(part.used)
                links.addAll(part.links.map{it.copy(start=it.start+base,end=it.end+base)})
            }
            var at=0
            for(b in blocks){
                add(prose(raw.substring(at,b.start),labels,false,unavailable,projectUnknown))
                append(raw,b.start,b.end);at=b.end
            }
            add(prose(raw.substring(at),labels,streaming,unavailable,projectUnknown))
        }
        return Projection(body,used,links)
    }

    fun prose(raw:String,labels:Map<String,String>,streaming:Boolean=false,
              unavailable:String="источник недоступен",projectUnknown:Boolean=false):Projection{
        if((labels.isEmpty()&&!projectUnknown)||"[[" !in raw)return Projection(raw)
        val used=linkedSetOf<String>()
        val links=ArrayList<Link>()
        val out=StringBuilder(raw.length)
        var at=0
        var lineEnd=-1
        var table=false
        var lineHasLink=false
        var lineLastDollar=-1
        var bracketBudget=raw.length.toLong()*6+2048
        var block: String?=null
        fun run(i:Int,c:Char):Int{
            var end=i
            while(end<raw.length&&raw[end]==c)end++
            return end-i
        }
        fun escaped(i:Int):Boolean{
            var p=i-1
            while(p>=0&&raw[p]=='\\')p--
            return (i-1-p)%2!=0
        }
        fun literalUrlAt(i:Int):Boolean{
            var before=i-1
            val floor=maxOf(0,i-2048)
            while(before>=floor&&!raw[before].isWhitespace()&&raw[before]!='<'&&raw[before]!='(')before--
            return raw.startsWith("http://",before+1,true)||raw.startsWith("https://",before+1,true)
        }
        fun partial(i:Int):Boolean{
            if((!streaming&&!projectUnknown)||raw.length-i>PREFIX.length+17)return false
            val tail=raw.substring(i)
            if(tail.length<=PREFIX.length)return PREFIX.startsWith(tail)&&
                (if(streaming)tail.startsWith("[[") else tail.startsWith("[[src"))
            if(!tail.startsWith(PREFIX))return false
            val rest=tail.substring(PREFIX.length)
            return hex.matches(rest)||rest.length==17&&rest.last()==']'&&hex.matches(rest.dropLast(1))
        }
        while(at<raw.length){
            if(at>lineEnd){
                val start=raw.lastIndexOf('\n',at-1)+1
                val end=raw.indexOf('\n',at).let{if(it<0)raw.length else it}
                lineEnd=end
                val line=raw.substring(start,end).trimEnd('\r')
                table='|' in line||line.startsWith("    ")||line.startsWith('\t')
                lineHasLink="](" in line
                lineLastDollar=line.lastIndexOf('$').let{if(it<0)-1 else start+it}
                val opening=fence.matchEntire(line)
                val old=block
                if(old!=null||opening!=null){
                    val candidate=opening?.groupValues?.get(1)
                    val info=opening?.groupValues?.get(2).orEmpty()
                    if(old!=null){
                        if(candidate!=null&&candidate[0]==old[0]&&candidate.length>=old.length&&info.isBlank())block=null
                    }else if(candidate!=null&&(candidate[0]!='`'||'`' !in info))block=candidate
                    if(old!=null||block!=null){
                        val next=(end+1).coerceAtMost(raw.length);out.append(raw,at,next);at=next;continue
                    }
                }
            }
            val c=raw[at]

            // Suppress no text from an unfinished inline code span.
            if(c=='`'&&!escaped(at)){
                val n=run(at,c)
                var end=raw.indexOf(c,at+n)
                while(end in 0 until lineEnd){
                    val close=run(end,c)
                    if(close==n){end+=close;break}
                    end=raw.indexOf(c,end+close)
                }
                val next=if(end in (at+n)..lineEnd)end else lineEnd
                out.append(raw,at,next);at=next;continue
            }
            val opening=when{
                raw.startsWith("\\(",at)&&!escaped(at)->"\\(" to "\\)"
                raw.startsWith("\\[",at)&&!escaped(at)->"\\[" to "\\]"
                c=='$'&&!escaped(at)&&raw.getOrNull(at+1)?.isWhitespace()!=true->
                    if(raw.startsWith("$$",at))"$$" to "$$" else "$" to "$"
                else->null
            }
            if(opening!=null){
                val (first,last)=opening
                val limit=if(first=="$")lineEnd else raw.length
                var end=if(first=="$"&&lineLastDollar<=at)-1 else raw.indexOf(last,at+first.length)
                while(end in 0 until limit&&escaped(end))end=raw.indexOf(last,end+last.length)
                if(end>=0&&end+last.length<=limit){
                    val next=end+last.length;out.append(raw,at,next);at=next;continue
                }
                if(first!="$"){
                    out.append(raw,at,limit);at=limit;continue
                }
            }
            if(!table&&c=='['&&!escaped(at)){
                // Keep literal Markdown labels/destinations (including nested
                // brackets around a source-looking string) out of projection.
                val cap=minOf(lineEnd,at+4096)
                var depth=1
                var i=at+1
                if(lineHasLink&&!raw.startsWith(PREFIX,at)){
                    while(i<cap&&depth>0&&bracketBudget-- >0){
                        if(raw[i]=='['&&!escaped(i))depth++ else if(raw[i]==']'&&!escaped(i))depth--
                        i++
                    }
                    if(depth==0&&raw.getOrNull(i)=='('){
                        var parens=1;i++
                        while(i<cap&&parens>0&&bracketBudget-- >0){
                            if(raw[i]=='('&&!escaped(i))parens++ else if(raw[i]==')'&&!escaped(i))parens--
                            i++
                        }
                        val next=if(parens==0)i else lineEnd
                        out.append(raw,at,next);at=next;continue
                    }
                    if(bracketBudget<=0){
                        out.append(raw,at,raw.length);break
                    }
                }
                val hit=marker.matchAt(raw,at)
                if(hit!=null){
                    val end=hit.range.last+1
                    val prev=raw.getOrNull(at-1)
                    val following=raw.getOrNull(end)
                    if(!literalUrlAt(at)&&prev!='['&&following!=']'&&following!='('){
                        val id=hit.groupValues[1]
                        val label=labels[id]
                        val start=out.length
                        out.append('‹').append(label?:unavailable).append('›')
                        if(label!=null){
                            used.add(id)
                            links.add(Link(start,out.length,id))
                        }
                        at=end;continue
                    }
                } else if(partial(at)&&raw.getOrNull(at-1)!='['&&!literalUrlAt(at)){
                    // A persisted interrupted source token is not user prose.
                    // During streaming withhold it; in final UI signal that no
                    // source was established, without a clickable anchor.
                    if(!streaming)out.append('‹').append(unavailable).append('›')
                    break
                }
            }
            out.append(c);at++
        }
        return Projection(out.toString(),used,links)
    }
}
