package dev.lumen.chat

import java.io.File
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

/** Read-back is intentionally separate from writing and does not rebuild or
 * compare ZIP bytes. Word verification streams the saved parts, then matches
 * the document's ordered semantic tokens against the export plan. */
internal object DocumentExportVerification {
    private const val WORD="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val MATH="http://schemas.openxmlformats.org/officeDocument/2006/math"
    private const val RELS="http://schemas.openxmlformats.org/package/2006/relationships"
    private const val TYPES="http://schemas.openxmlformats.org/package/2006/content-types"
    private const val MAIN="word/document.xml"
    private const val ZIP_PART_LIMIT=32L*1024*1024
    private val roots=mapOf(
        "[Content_Types].xml" to (TYPES to "Types"),
        "_rels/.rels" to (RELS to "Relationships"),
        "word/_rels/document.xml.rels" to (RELS to "Relationships"),
        MAIN to (WORD to "document"),
        "word/styles.xml" to (WORD to "styles"),
        "word/numbering.xml" to (WORD to "numbering"),
        "word/footer1.xml" to (WORD to "ftr")
    )

    fun verify(file:File,format:ArtifactFormat,expected:DocumentStructure.Parsed?,expectedPdfPages:Int?=null){
        when(format){
            ArtifactFormat.DOCX->word(file,checkNotNull(expected))
            ArtifactFormat.PDF->PdfReadback.verify(file,expectedPdfPages)
            else->Unit
        }
    }

    private fun word(file:File,doc:DocumentStructure.Parsed){
        val expected=tokens(doc).iterator()
        fun checkActive(){
            check(!Thread.currentThread().isInterrupted){"Проверка экспорта остановлена"}
        }
        fun match(actual:Token){
            require(expected.hasNext()&&expected.next()==actual){"Содержимое записанного Word не соответствует подготовленному тексту"}
        }
        ZipFile(file).use{zip->
            val entries=zip.entries().asSequence().toList()
            require(entries.size==roots.size&&entries.map{it.name}.toSet()==roots.keys){"В файле Word отсутствуют обязательные части или обнаружены лишние"}
            val factory=SAXParserFactory.newInstance().apply{
                isNamespaceAware=true
                runCatching{setFeature("http://xml.org/sax/features/external-general-entities",false)}
                runCatching{setFeature("http://xml.org/sax/features/external-parameter-entities",false)}
                runCatching{setFeature("http://apache.org/xml/features/disallow-doctype-decl",true)}
            }
            for(entry in entries){
                checkActive()
                require(!entry.isDirectory&&entry.size in 1..ZIP_PART_LIMIT){"Некорректный объём XML документа"}
                val root=checkNotNull(roots[entry.name]);val main=entry.name==MAIN
                val reader=factory.newSAXParser().xmlReader
                reader.entityResolver=EntityResolver{_,_->throw SAXException("Внешние XML-описания запрещены")}
                val layout=if(doc.layout.v2)LayoutReadback(entry.name,doc) else null
                var seenRoot=false
                var events=0
                var text:StringBuilder?=null
                reader.contentHandler=object:DefaultHandler(){
                    override fun startElement(uri:String?,name:String?,qName:String?,attrs:Attributes){
                        if(++events%256==0)checkActive()
                        if(!seenRoot){require(uri==root.first&&name==root.second);seenRoot=true}
                        layout?.start(uri,name,attrs)
                        if(!main)return
                        require(text==null){"Недопустимый вложенный элемент в тексте Word"}
                        when{
                            uri==WORD&&name in wordContainers->match(Token(name!!))
                            uri==WORD&&name in wordAttributes->match(Token(name!!,attrs.getValue(WORD,"val").orEmpty()))
                            uri==WORD&&name=="br"->match(Token("br",attrs.getValue(WORD,"type").orEmpty()))
                            uri==WORD&&name=="tab"->match(Token("tab"))
                            uri==MATH&&name in mathContainers->match(Token("m:$name"))
                            (uri==WORD||uri==MATH)&&name=="t"->text=StringBuilder()
                        }
                    }
                    override fun characters(chars:CharArray,start:Int,length:Int){
                        layout?.chars(chars,start,length)
                        val current=text?:return
                        checkActive()
                        require(current.length+length<=WorkDocumentText.MAX_DOCUMENT_CHARS){"Слишком длинный текстовый элемент Word"}
                        current.append(chars,start,length)
                    }
                    override fun endElement(uri:String?,name:String?,qName:String?){
                        layout?.end(uri,name)
                        if(!main)return
                        when{
                            uri==WORD&&name in wordContainers->match(Token("/$name"))
                            uri==MATH&&name in mathContainers->match(Token("/m:$name"))
                            (uri==WORD||uri==MATH)&&name=="t"->{
                                match(Token(if(uri==WORD)"text" else "mathText",checkNotNull(text).toString()));text=null
                            }
                        }
                    }
                }
                zip.getInputStream(entry).use{bytes->
                    val crc=CRC32()
                    reader.parse(InputSource(CheckedInputStream(bytes,crc)))
                    layout?.finish()
                    require(seenRoot&&crc.value==entry.crc){"Нарушена целостность части Word"}
                }
            }
        }
        checkActive()
        require(!expected.hasNext()){"Файл Word потерял часть подготовленного текста"}
    }

    /** Cross-check v2 against independently decoded XML attributes at their
     * actual scopes. Pagination still requires a real layout engine. */
    private class LayoutReadback(private val part:String,doc:DocumentStructure.Parsed){
        private val l=doc.layout
        private val path=ArrayList<String>()
        private val seen=HashSet<String>()
        private val blocks=doc.blocks.iterator()
        private var block:DocumentStructure.Block?=null
        private var jc:String?=null
        private var first:String?=null
        private var style:String?=null
        private var widths:IntArray?=null
        private var gridIndex=0
        private var gridSeen=false
        private var widthSeen=false
        private var cellIndex=0
        private var cellWidthSeen=false
        private var field=false
        private val code=StringBuilder()
        private val rel="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        private fun expect(ok:Boolean)=require(ok){"Записанное оформление Word не соответствует выбранным параметрам."}
        private fun once(key:String){expect(seen.add(key))}
        fun start(uri:String?,name:String?,a:Attributes){
            expect(path.size<96)
            val parent=path.lastOrNull()
            val n=if(uri==WORD)name.orEmpty() else ""
            fun w(k:String)=a.getValue(WORD,k)
            fun attr(k:String,v:Any)=expect(w(k)==v.toString())
            when(part){
                MAIN->when{
                    parent=="body" && (n=="p"||n=="tbl")->{
                        expect(blocks.hasNext());block=blocks.next();jc=null;first=null
                        expect((n=="tbl")== (block is DocumentStructure.Block.Table))
                        (block as? DocumentStructure.Block.Table)?.let {
                            widths=DocumentStructure.tableGeometry(it,l.width-l.left-l.right).widths
                            gridIndex=0;gridSeen=false;widthSeen=false
                        }
                    }
                    parent=="body" && n=="sectPr"->once("sect")
                    parent=="sectPr" && n=="pgSz"->{once(n);attr("w",l.width);attr("h",l.height)}
                    parent=="sectPr" && n=="pgMar"->{once(n);attr("top",l.top);attr("bottom",l.bottom);attr("left",l.left);attr("right",l.right)}
                    parent=="sectPr" && n=="titlePg"->{once(n);expect(l.hideFirst&&w("val") in listOf(null,"1","true","on"))}
                    parent=="sectPr" && n=="footerReference"->{expect(l.numbered);once(n);attr("type","default");expect(a.getValue(rel,"id")=="rIdFooter")}
                    parent=="tblPr"&&n=="tblW"->{expect(widths!=null&&!widthSeen);widthSeen=true;attr("w",l.width-l.left-l.right);attr("type","dxa")}
                    parent=="tbl"&&n=="tblGrid"->{expect(widths!=null&&!gridSeen);gridSeen=true}
                    parent=="tblGrid"&&n=="gridCol"->{val cols=checkNotNull(widths);expect(gridIndex<cols.size);attr("w",cols[gridIndex++])}
                    parent=="tbl"&&n=="tr"->{cellIndex=0}
                    parent=="tr"&&n=="tc"->{expect(cellIndex<checkNotNull(widths).size);cellWidthSeen=false}
                    parent=="tcPr"&&n=="tcW"->{expect(!cellWidthSeen);cellWidthSeen=true;attr("type","dxa");attr("w",checkNotNull(widths)[cellIndex])}
                    parent=="pPr"&&block is DocumentStructure.Block.Paragraph&&n=="jc"->{expect(jc==null);jc=w("val")}
                    parent=="pPr"&&block is DocumentStructure.Block.Paragraph&&n=="ind"->{expect(first==null);first=w("firstLine")}
                }
                "word/styles.xml"->when{
                    n=="style"->style=w("styleId")
                    n=="rFonts" && path.getOrNull(path.size-2)=="rPrDefault"->{once("face");for(k in listOf("ascii","hAnsi","eastAsia","cs"))attr(k,l.font)}
                    n=="sz" && path.getOrNull(path.size-2)=="rPrDefault"->{once("size");attr("val",(l.pointSize?:11)*2)}
                    n=="spacing" && style=="Normal" && parent=="pPr"->{once("line");attr("line",l.line);attr("lineRule","auto")}
                    n=="sz" && style=="Heading1"&&parent=="rPr"->{once("h1");attr("val",(l.headingPt?:l.pointSize?:16)*2)}
                    n=="jc"&&style=="Footer"&&parent=="pPr"->{once("alignment");attr("val",l.footer)}
                }
                "word/footer1.xml"->when{
                    n=="pStyle"&&parent=="pPr"->{once("footerStyle");attr("val","Footer")}
                    n=="instrText"&&parent=="r"->{once("instr");field=true}
                    n=="fldChar"&&parent=="r"->once("field:"+w("fldCharType"))
                }
                "word/_rels/document.xml.rels"->if(uri==RELS && name=="Relationship" && a.getValue("Id")=="rIdFooter"){
                    once("footerRel");expect(a.getValue("Type")==rel+"/footer" && a.getValue("Target")=="footer1.xml" && a.getValue("TargetMode")==null)
                }
            }
            path.add(n)
        }
        fun chars(ch:CharArray,at:Int,len:Int){if(field){expect(code.length+len<=32);code.append(ch,at,len)}}
        fun end(uri:String?,name:String?){
            path.removeAt(path.lastIndex)
            if(uri!=WORD)return
            if(part==MAIN && widths!=null){
                when{
                    name=="tc"&&path.lastOrNull()=="tr"->{expect(cellWidthSeen);cellIndex++}
                    name=="tr"&&path.lastOrNull()=="tbl"->expect(cellIndex==widths!!.size)
                    name=="tbl"&&path.lastOrNull()=="body"->{expect(widthSeen&&gridSeen&&gridIndex==widths!!.size);widths=null}
                }
            }
            if(part==MAIN && (name=="p"||name=="tbl") && path.lastOrNull()=="body"){
                (block as? DocumentStructure.Block.Paragraph)?.let{p->
                    val body=p.style=="Normal"&&p.listId==0&&!p.displayMath&&p.spans.any{it.math!=null||it.text.isNotBlank()}
                    expect(first==(if(body&&l.indent>0)l.indent.toString() else null))
                    expect(jc==when{p.style=="Title"&&l.titleCentered->"center";body&&l.bodyJustified->"both";else->null})
                }
                block=null
            }
            if(part=="word/styles.xml"&&name=="style")style=null
            if(part=="word/footer1.xml"&&name=="instrText"){field=false;expect(code.toString().trim()=="PAGE")}
        }
        fun finish(){
            val required=when(part){
                MAIN->{expect(!blocks.hasNext());setOf("sect","pgSz","pgMar")+(if(l.numbered)setOf("footerReference") else emptySet())+if(l.hideFirst)setOf("titlePg")else emptySet()}
                "word/styles.xml"->setOf("face","size","line","h1","alignment")
                "word/footer1.xml"->setOf("footerStyle","instr","field:begin","field:separate","field:end")
                "word/_rels/document.xml.rels"->setOf("footerRel")
                else->emptySet()
            }
            expect(path.isEmpty()&&seen==required)
        }
    }

    private data class Token(val kind:String,val value:String="")
    private val wordContainers=setOf("body","p","tbl","tr","tc")
    private val wordAttributes=setOf("pStyle","numId")
    private val mathContainers=setOf("oMath","f","num","den","rad","e","sSubSup","sSub","sSup","sub","sup","d","m","mr")

    private fun tokens(doc:DocumentStructure.Parsed)=sequence{
        yield(Token("body"))
        for(block in doc.blocks)when(block){
            is DocumentStructure.Block.Paragraph->yieldAll(paragraph(block.spans,block.style,block.listId))
            is DocumentStructure.Block.Table->{
                yield(Token("tbl"))
                for((row,cells) in block.rows.withIndex()){
                    yield(Token("tr"))
                    for(cell in cells){
                        yield(Token("tc"));yieldAll(paragraph(cell,if(row==0)"TableHeaderText" else "TableText"));yield(Token("/tc"))
                    }
                    yield(Token("/tr"))
                }
                yield(Token("/tbl"))
            }
            DocumentStructure.Block.PageBreak->{yield(Token("p"));yield(Token("br","page"));yield(Token("/p"))}
        }
        yield(Token("/body"))
    }
    private fun paragraph(spans:List<DocumentStructure.Span>,style:String,listId:Int=0)=sequence{
        yield(Token("p"));yield(Token("pStyle",style))
        if(listId>0)yield(Token("numId",listId.toString()))
        for(span in spans){
            val math=span.math
            if(math!=null){yield(Token("m:oMath"));yieldAll(mathTokens(math));yield(Token("/m:oMath"))}
            else for((index,part) in span.text.split('\t').withIndex()){
                if(index>0)yield(Token("tab"))
                yield(Token("text",part))
            }
        }
        yield(Token("/p"))
    }
    private fun mathTokens(node:DocumentStructure.MathNode):Sequence<Token> = sequence {
        fun branch(tag:String,child:DocumentStructure.MathNode)=sequenceOf(Token("m:$tag"))+mathTokens(child)+Token("/m:$tag")
        when(node){
            is DocumentStructure.MathNode.Atom->yield(Token("mathText",node.value))
            is DocumentStructure.MathNode.Seq->for(child in node.parts)yieldAll(mathTokens(child))
            is DocumentStructure.MathNode.Frac->{yield(Token("m:f"));yieldAll(branch("num",node.numerator));yieldAll(branch("den",node.denominator));yield(Token("/m:f"))}
            is DocumentStructure.MathNode.Root->{yield(Token("m:rad"));yieldAll(branch("e",node.radicand));yield(Token("/m:rad"))}
            is DocumentStructure.MathNode.Scripts->{
                val tag=if(node.sub!=null&&node.sup!=null)"sSubSup" else if(node.sub!=null)"sSub" else "sSup"
                yield(Token("m:$tag"));yieldAll(branch("e",node.base))
                node.sub?.let{yieldAll(branch("sub",it))};node.sup?.let{yieldAll(branch("sup",it))}
                yield(Token("/m:$tag"))
            }
            is DocumentStructure.MathNode.Matrix->{
                val decorated=node.left.isNotEmpty()||node.right.isNotEmpty()
                if(decorated){yield(Token("m:d"));yield(Token("m:e"))}
                yield(Token("m:m"))
                for(row in node.rows){yield(Token("m:mr"));for(cell in row)yieldAll(branch("e",cell));yield(Token("/m:mr"))}
                yield(Token("/m:m"))
                if(decorated){yield(Token("/m:e"));yield(Token("/m:d"))}
            }
        }
    }

}
