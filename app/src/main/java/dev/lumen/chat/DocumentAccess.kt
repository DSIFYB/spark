package dev.lumen.chat

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.IOException
import java.io.Writer
import java.security.MessageDigest
import java.util.Locale

internal enum class DocumentUnitKind { PDF_PAGE, DOCX_PARAGRAPH, ODT_PARAGRAPH, TEXT_CHUNK }
internal data class DocumentAccessInfo(val kind:DocumentUnitKind,val totalUnits:Int,val scopeNote:String)
internal data class DocumentSlice(val unit:Int,val text:String,val truncated:Boolean)
internal data class DocumentHit(val unit:Int,val snippet:String)
internal data class DocumentReadResult(val info:DocumentAccessInfo,val slices:List<DocumentSlice>,val nextStart:Int?,val truncated:Boolean,val incompleteUnits:List<Int> = emptyList())
internal data class DocumentSearchResult(val info:DocumentAccessInfo,val hits:List<DocumentHit>,val nextStart:Int?,val scannedThrough:Int,val truncated:Boolean,val incompleteUnits:List<Int> = emptyList())
/** A requested interval may exceed EOF, but its start and ordering must be valid.
 * Keep range errors separate from source integrity/parser failures. */
internal class DocumentRangeException(message:String):IllegalArgumentException(message)

/** On-demand reads use only an attachment already scoped by the caller, never
 * a path or a model-supplied identity. The attachment's exact retained bytes
 * are checked before parsing, and only bounded selected text leaves the reader.
 * No persistent full-text index, temporary export or model/network call. */
internal class DocumentAccess(context:Context,private val originalLoader:((ChatAttachment)->ByteArray)?=null,
                              private val cancellationCheck:()->Unit={}){
    private val context=context.applicationContext
    private val importer=AttachmentImporter(this.context)
    /** One immutable parsed text source per reader/authorized tool run.
     * A cache hit is never a substitute for reloading and hashing the
     * original. PDF objects retain native/temp resources and never enter it.
     * Access is serialized by AttachmentReadBudget's permit. */
    private data class TextCacheKey(val id:String,val path:String,val hash:String,val bytes:Long,val kind:DocumentUnitKind)
    private data class CachedText(val key:TextCacheKey,val source:TextSource)
    private var cachedText:CachedText?=null

    fun describe(attachment:ChatAttachment):DocumentAccessInfo=withSource(attachment){it.info}
    fun read(attachment:ChatAttachment,start:Int,end:Int):DocumentReadResult{
        if(start<1||end<start)throw DocumentRangeException("Некорректный диапазон чтения: начало должно быть не меньше 1, конец — не меньше начала.")
        return withSource(attachment){source->
            val info=source.info
            if(start>info.totalUnits)throw DocumentRangeException("Начало чтения вне документа: допустимый диапазон 1–${info.totalUnits}.")
            // A broad request may include EOF. Never scan or report units beyond
            // this exact retained original, and do not invent an EOF continuation.
            val effectiveEnd=minOf(end,info.totalUnits)
            val slices=ArrayList<DocumentSlice>();val incomplete=ArrayList<Int>();var total=0
            val readUnits=if(info.kind==DocumentUnitKind.PDF_PAGE)MAX_READ_PDF_UNITS else MAX_READ_LOGICAL_UNITS
            val through=minOf(effectiveEnd,start+readUnits-1)
            source.scan(start,through){unit->
                cancellationCheck()
                // If this would overrun the response budget, don't consume it: the
                // next call starts at that same actual page/segment.
                if(slices.isNotEmpty()&&total+unit.text.length>MAX_READ_CHARS)return@scan false
                val clipped=unit.incomplete||unit.text.length>MAX_READ_CHARS-total
                val text=unit.text.safePrefix(MAX_READ_CHARS-total)
                if(clipped)incomplete.add(unit.number)
                slices.add(DocumentSlice(unit.number,text,clipped));total+=text.length
                total<MAX_READ_CHARS
            }
            val next=(slices.lastOrNull()?.unit?.plus(1)?:start).takeIf{it<=effectiveEnd}
            DocumentReadResult(info,slices,next,next!=null||incomplete.isNotEmpty(),incomplete)
        }
    }

    /** Local literal, case-insensitive search: whitespace is collapsed so a
     * phrase split across line wraps in a PDF is discoverable. One bounded
     * excerpt per matching unit; continuation scans the next actual unit. */
    fun search(attachment:ChatAttachment,query:String,start:Int=1):DocumentSearchResult {
        require(query.length in 1..MAX_QUERY){"Поисковый запрос слишком длинный или пустой"}
        val needle=normalized(query)
        require(needle.isNotBlank()&&needle.length<=MAX_QUERY&&query.none{it=='\u0000'}){"Поисковый запрос слишком длинный или пустой"}
        val candidates=numberVariants(needle)
        return withSource(attachment){source->
            val info=source.info
            if(start !in 1..info.totalUnits)throw DocumentRangeException("Начало поиска вне документа: допустимый диапазон 1–${info.totalUnits}.")
            val hits=ArrayList<DocumentHit>();val incomplete=ArrayList<Int>();var last=start-1;var scannedChars=0
            val started=System.nanoTime()
            val scanUnits=if(info.kind==DocumentUnitKind.PDF_PAGE)MAX_SCAN_PDF_UNITS else MAX_SCAN_LOGICAL_UNITS
            source.scan(start,minOf(info.totalUnits,start+scanUnits-1)){unit->
                cancellationCheck()
                val body=normalized(unit.text)
                // Adjacent chunks in the same logical text preserve phrases
                // spanning a chunk boundary, but never invent joins between
                // unrelated paragraphs/pages.
                val expanded=if(unit.searchSuffix.isEmpty())body else normalized(unit.text+unit.searchSuffix)
                val match=candidates.firstNotNullOfOrNull{candidate->
                    val at=findLiteral(expanded,candidate,unit.leadingDigitJoined)
                    if(at>=0&&at<body.length)at to candidate.length else null
                }
                if(match!=null){
                    val (found,length)=match
                    val from=boundary(expanded,(found-100).coerceAtLeast(0));val to=boundary(expanded,(found+length+180).coerceAtMost(expanded.length))
                    val excerpt=(if(from>0)"…" else "")+expanded.substring(from,to)+(if(to<expanded.length)"…" else "")
                    hits.add(DocumentHit(unit.number,excerpt))
                }
                if(unit.incomplete)incomplete.add(unit.number)
                last=unit.number;scannedChars+=unit.text.length
                hits.size<MAX_HITS&&scannedChars<MAX_SCAN_CHARS&&(System.nanoTime()-started)<MAX_SCAN_NS
            }
            val next=(last+1).takeIf{it<=info.totalUnits}
            DocumentSearchResult(info,hits,next,last,next!=null||incomplete.isNotEmpty(),incomplete)
        }
    }

    private fun <T> withSource(attachment:ChatAttachment,operation:(Source)->T):T=AttachmentReadBudget.withPermit(cancellationCheck){
        var completed=false
        try {
            cancellationCheck()
            check(supports(attachment)){"Полный исходник этого формата недоступен. Добавьте исходный файл заново."}
            val kind=checkNotNull(kindOf(attachment))
            val key=TextCacheKey(attachment.id,attachment.originalPath,attachment.originalSha256,attachment.sizeBytes,kind)
            if(cachedText?.key!=key)cachedText=null
            // Both branches verify the exact original bytes, including on a
            // cache hit; never return a prior result after deletion or tamper.
            val bytes=if(originalLoader==null)importer.loadOriginal(attachment) else originalLoader.invoke(attachment).also{
                require(it.size.toLong()==attachment.sizeBytes&&it.size in 1..MAX_ORIGINAL&&sha256(it)==attachment.originalSha256){"Исходный файл повреждён"}
            }
            check(bytes.size.toLong()==attachment.sizeBytes&&bytes.size in 1..MAX_ORIGINAL)
            cancellationCheck()
            val source=cachedText?.source?:when(kind){
                DocumentUnitKind.PDF_PAGE->openPdf(bytes)
                DocumentUnitKind.DOCX_PARAGRAPH->openDocx(bytes)
                DocumentUnitKind.ODT_PARAGRAPH->openOdt(bytes)
                DocumentUnitKind.TEXT_CHUNK->openText(bytes)
            }
            source.use{opened->
                cancellationCheck()
                val value=operation(opened)
                cancellationCheck()
                if(cachedText==null&&opened is TextSource&&opened.cacheable())
                    cachedText=CachedText(key,opened)
                completed=true
                value
            }
        }finally{
            if(!completed)cachedText=null
        }
    }

    private interface Source:Closeable{
        val info:DocumentAccessInfo
        fun scan(start:Int,end:Int,consume:(UnitText)->Boolean)
        override fun close(){}
    }
    private data class UnitText(val number:Int,val text:String,val incomplete:Boolean=false,val searchSuffix:String="",
                                val leadingDigitJoined:Boolean=false)
    private data class Segment(val text:String,val connectsToNext:Boolean=false)
    private class TextSource(kind:DocumentUnitKind,private val segments:List<Segment>,note:String):Source{
        override val info=DocumentAccessInfo(kind,segments.size,note)
        // Strings have at most two bytes per UTF-16 code unit. Bound the
        // retained payload and number of objects separately. TextSource is
        // immutable after construction and its close is a no-op.
        fun cacheable():Boolean=segments.size<=MAX_CACHE_SEGMENTS&&segments.sumOf{it.text.length.toLong()}<=MAX_CACHE_CHARS
        override fun scan(start:Int,end:Int,consume:(UnitText)->Boolean){
            for(unit in start..end){
                check(!Thread.currentThread().isInterrupted){"Чтение документа остановлено"}
                val segment=segments[unit-1]
                val suffix=if(segment.connectsToNext)segments.getOrNull(unit)?.text.orEmpty()else ""
                // A logical split is not a numeric boundary, including when
                // the requested search starts here. Check just adjacency in
                // this exact parsed source; do not emit predecessor content.
                val previous=segments.getOrNull(unit-2)
                val leadingDigitJoined=previous?.connectsToNext==true&&
                    previous.text.isNotEmpty()&&segment.text.isNotEmpty()&&
                    Character.isDigit(Character.codePointBefore(previous.text,previous.text.length))&&
                    Character.isDigit(Character.codePointAt(segment.text,0))
                if(!consume(UnitText(unit,segment.text,searchSuffix=suffix,leadingDigitJoined=leadingDigitJoined)))break
            }
        }
    }
    private fun splitText(text:String,out:MutableList<Segment>){
        if(text.isEmpty())return
        var start=0
        while(start<text.length){
            cancellationCheck();check(!Thread.currentThread().isInterrupted){"Чтение документа остановлено"}
            var end=boundary(text,minOf(start+CHUNK_SIZE,text.length))
            if(end<text.length){
                val newline=text.lastIndexOf('\n',end-1)
                if(newline>=start+CHUNK_SIZE/2)end=newline+1
            }
            require(end>start)
            out.add(Segment(text.substring(start,end),end<text.length));require(out.size<=MAX_UNITS){"Слишком много текстовых фрагментов"}
            start=end
        }
    }
    private fun openText(bytes:ByteArray):Source{
        val text=decodeText(bytes);require(text.none{it=='\u0000'||it<' '&&it !in "\t\r\n"}){"Файл не является обычным текстом"}
        val segments=ArrayList<Segment>();splitText(text,segments);require(segments.isNotEmpty()){ "В исходнике нет текста" }
        return TextSource(DocumentUnitKind.TEXT_CHUNK,segments,"Текстовые фрагменты до $CHUNK_SIZE символов, не номера страниц. Поиск по буквальному тексту без учёта регистра; допускается вариант с номером №.")
    }
    private fun openDocx(bytes:ByteArray):Source{
        val parts=importer.unzip(bytes){it=="word/document.xml"||DOCX_EXTRA.matches(it)}
        val main=parts.remove("word/document.xml")?:error("Не найден основной текст DOCX")
        val out=ArrayList<Segment>()
        fun part(xml:ByteArray){
            val text=StringBuilder();var depth=0
            var events=0
            importer.parse(xml){p,event->
                if(events++%2048==0)cancellationCheck()
                val tag=if(event==XmlPullParser.START_TAG||event==XmlPullParser.END_TAG)p.name else ""
                val ns=if(tag.isNotEmpty())p.namespace.orEmpty() else ""
                val word=ns in WORD_NS
                when{
                    event==XmlPullParser.START_TAG&&word&&tag=="p"->{if(depth==0)text.setLength(0);depth++}
                    depth>0&&event==XmlPullParser.START_TAG&&tag=="t"&&(word||ns in MATH_NS)->text.append(p.nextText())
                    depth>0&&event==XmlPullParser.START_TAG&&word&&tag=="tab"->text.append('\t')
                    depth>0&&event==XmlPullParser.START_TAG&&word&&tag in setOf("br","cr")->text.append('\n')
                    event==XmlPullParser.END_TAG&&word&&tag=="p"&&depth>0->{
                        depth--;if(depth==0&&text.isNotBlank())splitText(text.toString(),out)
                    }
                }
            }
        }
        part(main);for(name in parts.keys.sorted()){part(checkNotNull(parts[name]))}
        require(out.isNotEmpty()){ "В DOCX нет извлекаемого текста" }
        return TextSource(DocumentUnitKind.DOCX_PARAGRAPH,out,"Логические абзацы и фрагменты длинных абзацев (включая таблицы, затем колонтитулы и примечания), не физические страницы Word.")
    }
    private fun openOdt(bytes:ByteArray):Source{
        val xml=importer.unzip(bytes){it=="content.xml"}["content.xml"]?:error("Не найден основной текст ODT")
        val out=ArrayList<Segment>();val text=StringBuilder();var depth=0
        var events=0
        importer.parse(xml){p,event->
            if(events++%2048==0)cancellationCheck()
            val tagged=(event==XmlPullParser.START_TAG||event==XmlPullParser.END_TAG)&&p.namespace==ODT_NS
            when{
                tagged&&event==XmlPullParser.START_TAG&&p.name in setOf("p","h")->{if(depth==0)text.setLength(0);depth++}
                tagged&&event==XmlPullParser.END_TAG&&p.name in setOf("p","h")&&depth>0->{depth--;if(depth==0&&text.isNotBlank())splitText(text.toString(),out)}
                tagged&&event==XmlPullParser.START_TAG&&depth>0&&p.name=="tab"->text.append('\t')
                tagged&&event==XmlPullParser.START_TAG&&depth>0&&p.name=="line-break"->text.append('\n')
                tagged&&event==XmlPullParser.START_TAG&&depth>0&&p.name=="s"->text.append(" ".repeat(p.getAttributeValue(ODT_NS,"c")?.toIntOrNull()?.coerceIn(1,200)?:1))
                event==XmlPullParser.TEXT&&depth>0->text.append(p.text)
            }
        }
        require(out.isNotEmpty()){ "В ODT нет извлекаемого текста" }
        return TextSource(DocumentUnitKind.ODT_PARAGRAPH,out,"Логические абзацы и фрагменты длинных абзацев, не физические страницы ODT.")
    }
    private fun openPdf(bytes:ByteArray):Source{
        require(bytes.size>=5&&String(bytes,0,5,Charsets.US_ASCII)=="%PDF-"){"Файл не является PDF"}
        PDFBoxResourceLoader.init(context)
        val config=MemoryUsageSetting.setupMixed(8L*1024*1024,64L*1024*1024).setTempDir(context.cacheDir)
        val pdf=PDDocument.load(ByteArrayInputStream(bytes),config)
        try{
            require(!pdf.isEncrypted){"Зашифрованный PDF не поддерживается"}
            val count=pdf.numberOfPages
            require(count in 1..MAX_PDF_UNITS){"Слишком много страниц PDF"}
            return PdfSource(pdf,count,cancellationCheck)
        }catch(e:Exception){pdf.close();throw e}
    }
    /** PDFBox opens the verified bytes once per request and walks the requested
     * physical range in one text-stripper pass. Blank/no-content pages still
     * advance the cursor and are explicitly marked incomplete (no OCR). */
    private class PdfSource(private val pdf:PDDocument,count:Int,private val cancellationCheck:()->Unit):Source{
        override val info=DocumentAccessInfo(DocumentUnitKind.PDF_PAGE,count,"Физические страницы PDF, от 1. Только извлекаемый текст: изображения, сканы и повреждённые шрифты без OCR; отсутствие текста не означает пустую страницу.")
        override fun close(){pdf.close()}
        override fun scan(start:Int,end:Int,consume:(UnitText)->Boolean){
            var emitted=start-1;var active=0;var collector=PageCollector();var positions=0
            fun emit(unit:UnitText){emitted=unit.number;if(!consume(unit))throw StopScan()}
            fun gap(before:Int){while(emitted+1<before)emit(UnitText(emitted+1,"",true))}
            val writer=object:Writer(){
                override fun write(cbuf:CharArray,off:Int,len:Int){if(active!=0)collector.append(cbuf,off,len)}
                override fun flush(){}
                override fun close(){}
            }
            val stripper=object:PDFTextStripper(){
                override fun startPage(page:PDPage){
                    cancellationCheck();check(!Thread.currentThread().isInterrupted){"Чтение PDF остановлено"}
                    val number=currentPageNo;gap(number);active=number;collector=PageCollector();positions=0
                    super.startPage(page)
                }
                override fun processTextPosition(text:TextPosition){
                    positions++
                    if(positions%2048==0){cancellationCheck();check(!Thread.currentThread().isInterrupted){"Чтение PDF остановлено"}}
                    if(positions<=MAX_POSITIONS)super.processTextPosition(text) else collector.clipped=true
                }
                override fun endPage(page:PDPage){
                    super.endPage(page)
                    val (text,partial)=collector.finish();val number=active;active=0
                    emit(UnitText(number,text,partial||text.isBlank()))
                }
            }
            stripper.startPage=start;stripper.endPage=end;stripper.sortByPosition=true;stripper.pageStart="";stripper.pageEnd=""
            try{stripper.writeText(pdf,writer);gap(end+1)}catch(_:StopScan){/* exact completed cursor is kept by caller */}
        }
    }
    private class StopScan:IOException()
    private class PageCollector{
        private val value=StringBuilder()
        var clipped=false
        fun append(chars:CharArray,start:Int,length:Int){
            val limit=minOf(length,MAX_PAGE_CHARS-value.length)
            if(limit>0)value.append(chars,start,limit)
            if(limit<length)clipped=true
        }
        fun finish():Pair<String,Boolean>{
            val cleaned=StringBuilder(value.length);var idx=0
            while(idx<value.length){
                val c=value[idx++]
                when{
                    c.isHighSurrogate()->if(idx<value.length&&value[idx].isLowSurrogate())cleaned.append(c).append(value[idx++])else clipped=true
                    c.isLowSurrogate()->clipped=true
                    c<' '&&c !in "\t\r\n"->{clipped=true;cleaned.append(' ')}
                    else->cleaned.append(c)
                }
            }
            return cleaned.toString().trim() to clipped
        }
    }
    companion object {
        private const val MAX_ORIGINAL=12*1024*1024
        private const val MAX_PDF_UNITS=10000
        private const val MAX_UNITS=100000
        private const val CHUNK_SIZE=4000
        private const val MAX_PAGE_CHARS=24000
        private const val MAX_POSITIONS=60000
        private const val MAX_READ_PDF_UNITS=12
        private const val MAX_READ_LOGICAL_UNITS=64
        private const val MAX_READ_CHARS=32000
        private const val MAX_SCAN_PDF_UNITS=128
        private const val MAX_SCAN_LOGICAL_UNITS=2048
        private const val MAX_SCAN_CHARS=512000
        private const val MAX_SCAN_NS=8_000_000_000L
        private const val MAX_QUERY=160
        private const val MAX_HITS=20
        private const val MAX_CACHE_CHARS=4_000_000L
        private const val MAX_CACHE_SEGMENTS=12_000
        private val DOCX_EXTRA=Regex("word/(?:header[0-9]+|footer[0-9]+|footnotes|endnotes)\\.xml")
        private val WORD_NS=setOf("http://schemas.openxmlformats.org/wordprocessingml/2006/main","http://purl.oclc.org/ooxml/wordprocessingml/main")
        private val MATH_NS=setOf("http://schemas.openxmlformats.org/officeDocument/2006/math","http://purl.oclc.org/ooxml/officeDocument/math")
        private const val ODT_NS="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
        private val TEXT_EXTENSIONS=setOf("txt","md","csv","tsv","json","jsonl","xml","html","log","yaml","yml","js","mjs","cjs","ts","jsx","tsx","css","scss","py","kt","kts","java","rs","c","h","cpp","hpp","go","swift","sh","sql","toml","ini")
        private val WS=Regex("[\\s\\p{Z}]+")
        private fun normalized(s:String)=s.replace(WS," ").trim()
        /** Literal text remains first. Only the optional number sign and its
         * nearby spacing are adapted, e.g. "работа 7" / "работа № 7".
         * Never rewrite the returned excerpt and never match 7 to 70. */
        private fun numberVariants(query:String):List<String>{
            val variants=linkedSetOf(query)
            if('№' in query){
                variants.add(normalized(query.replace(Regex("\\s*№\\s*(?=\\d)")," ")))
                variants.add(normalized(query.replace(Regex("№\\s*(?=\\d)"),"№")))
                variants.add(normalized(query.replace(Regex("№\\s*(?=\\d)"),"№ ")))
            }else{
                val match=Regex(" (\\d+)$").find(query)
                if(match!=null){val prefix=query.substring(0,match.range.first);val digits=match.groupValues[1];variants.add("$prefix № $digits");variants.add("$prefix №$digits")}
            }
            return variants.filter{it.isNotBlank()}
        }
        private fun findLiteral(haystack:String,needle:String,leadingDigitJoined:Boolean):Int {
            val startsDigit=Character.isDigit(Character.codePointAt(needle,0))
            val endsDigit=Character.isDigit(Character.codePointBefore(needle,needle.length))
            var from=0
            while(from<haystack.length){
                val at=haystack.indexOf(needle,from,ignoreCase=true)
                if(at<0)return -1
                val end=at+needle.length
                val leftOkay=!startsDigit||if(at==0)!leadingDigitJoined else !Character.isDigit(Character.codePointBefore(haystack,at))
                val rightOkay=!endsDigit||end==haystack.length||!Character.isDigit(Character.codePointAt(haystack,end))
                if(leftOkay&&rightOkay)return at
                from=at+1
            }
            return -1
        }
        private fun boundary(s:String,index:Int):Int=if(index in 1 until s.length&&s[index-1].isHighSurrogate()&&s[index].isLowSurrogate())index-1 else index
        private fun String.safePrefix(n:Int)=substring(0,boundary(this,minOf(n.coerceAtLeast(0),length)))
        private fun sha256(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt()and 255)}
        private fun kindOf(a:ChatAttachment):DocumentUnitKind?{
            val mime=a.mime.lowercase(Locale.ROOT).substringBefore(';');val ext=a.name.substringAfterLast('.',"").lowercase(Locale.ROOT)
            return when{
                mime=="application/pdf"->DocumentUnitKind.PDF_PAGE
                mime=="application/vnd.openxmlformats-officedocument.wordprocessingml.document"->DocumentUnitKind.DOCX_PARAGRAPH
                mime=="application/vnd.oasis.opendocument.text"->DocumentUnitKind.ODT_PARAGRAPH
                mime.startsWith("image/")||mime.contains("spreadsheet")||mime.contains("presentation")||ext in setOf("xlsx","xlsm","pptx","pptm")->null
                mime.startsWith("text/")||mime in setOf("application/json","application/xml","application/javascript","application/typescript","application/x-python-code")||ext in TEXT_EXTENSIONS->DocumentUnitKind.TEXT_CHUNK
                else->null
            }
        }
        fun supports(a:ChatAttachment):Boolean=validLocalId(a.id)&&a.originalPath==a.id&&a.originalSha256.matches(Regex("[0-9a-f]{64}"))&&a.sizeBytes in 1..MAX_ORIGINAL.toLong()&&a.imagePath.isEmpty()&&kindOf(a)!=null
    }
}
