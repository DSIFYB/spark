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
                var seenRoot=false
                var events=0
                var text:StringBuilder?=null
                reader.contentHandler=object:DefaultHandler(){
                    override fun startElement(uri:String?,name:String?,qName:String?,attrs:Attributes){
                        if(++events%256==0)checkActive()
                        if(!seenRoot){require(uri==root.first&&name==root.second);seenRoot=true}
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
                        val current=text?:return
                        checkActive()
                        require(current.length+length<=WorkDocumentText.MAX_DOCUMENT_CHARS){"Слишком длинный текстовый элемент Word"}
                        current.append(chars,start,length)
                    }
                    override fun endElement(uri:String?,name:String?,qName:String?){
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
                    require(seenRoot&&crc.value==entry.crc){"Нарушена целостность части Word"}
                }
            }
        }
        checkActive()
        require(!expected.hasNext()){"Файл Word потерял часть подготовленного текста"}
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
