package dev.lumen.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

enum class ArtifactFormat(val extension: String, val mime: String, val label: String, val guidance: String) {
    TXT("txt", "text/plain", "TXT", "Готовый текст без обрамления."),
    MD("md", "text/markdown", "Markdown", "Исходный Markdown без внешнего блока кода."),
    CSV("csv", "text/csv", "CSV", "Только CSV с заголовком, запятыми и корректными кавычками."),
    JSON("json", "application/json", "JSON", "Только синтаксически корректный JSON, без пояснений и блока кода."),
    HTML("html", "text/html", "HTML", "Только исходный HTML, самодостаточный; не используй внешние ссылки или скрипты."),
    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "Word · DOCX", DocumentStructure.GUIDANCE+" "+DocxLayoutDirective.PROMPT),
    PDF("pdf", "application/pdf", "PDF", DocumentStructure.GUIDANCE+PageStyle.GUIDE);
}

data class SelectionSnapshot(val start: Int, val end: Int, val selected: String, val revision: Long, val hash: String)
data class SavedArtifact(val file: File, val title: String, val format: ArtifactFormat)

/** Generated temporary artifact paths are UUIDs with one supported extension. */
private val generatedArtifactFilename=Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.(?:docx|pdf|md|txt|csv|json|html)")
internal fun ownsGeneratedArtifactFilename(name:String):Boolean=generatedArtifactFilename.matches(name)

object WorkspaceText {
    const val MAX_CHARS = 100_000
    const val MAX_SELECTION = 36_000

    /** Cut only at a UTF-16 boundary; preserve text otherwise. */
    fun safePrefix(text:String,max:Int):String {
        val end=max.coerceAtLeast(0).coerceAtMost(text.length)
        return text.substring(0,if(splitPair(text,end))end-1 else end)
    }

    /** Reject malformed model replacement rather than silently dropping code
     * units or exporting corrupted text. Ordinary Unicode and line breaks stay. */
    fun validUnicode(text:String):Boolean{
        var i=0
        while(i<text.length){
            val c=text[i++]
            if(c.isHighSurrogate()){
                if(i==text.length||!text[i++].isLowSurrogate())return false
            }else if(c.isLowSurrogate()||(c.isISOControl()&&c !in "\r\n\t")||c=='\uFFFE'||c=='\uFFFF')return false
        }
        return true
    }

    fun capture(text: String, a: Int, b: Int, revision: Long): SelectionSnapshot? {
        val start = minOf(a, b)
        val end = maxOf(a, b)
        if (start !in 0..text.length || end !in 0..text.length || start == end ||
            end - start > MAX_SELECTION || splitPair(text, start) || splitPair(text, end)) return null
        return SelectionSnapshot(start, end, text.substring(start, end), revision, digest(text))
    }

    fun apply(current: String, revision: Long, snapshot: SelectionSnapshot, replacement: String): String? {
        if (revision != snapshot.revision || digest(current) != snapshot.hash ||
            snapshot.start !in 0..current.length || snapshot.end !in snapshot.start..current.length ||
            !current.regionMatches(snapshot.start, snapshot.selected, 0, snapshot.end - snapshot.start) ||
            snapshot.selected.length != snapshot.end - snapshot.start ||
            splitPair(current, snapshot.start) || splitPair(current, snapshot.end) ||
            replacement.length.toLong() + current.length - snapshot.selected.length > MAX_CHARS ||
            !validUnicode(replacement)
        ) return null
        return current.replaceRange(snapshot.start, snapshot.end, replacement)
    }

    fun normalizeModelOutput(raw: String, format: ArtifactFormat): String {
        if (format !in setOf(ArtifactFormat.CSV, ArtifactFormat.JSON, ArtifactFormat.HTML)) return raw
        val trimmed = raw.trim()
        val lines = trimmed.lines()
        if (lines.size < 3 || !lines.last().equals("```")) return raw
        val first = lines.first()
        if (first !in setOf("```", "```" + format.extension, "```" + format.extension.uppercase())) return raw
        return lines.subList(1, lines.lastIndex).joinToString("\n")
    }

    private fun splitPair(s: String, i: Int): Boolean =
        i > 0 && i < s.length && s[i - 1].isHighSurrogate() && s[i].isLowSurrogate()

    private fun digest(s: String): String = MessageDigest.getInstance("SHA-256")
        .digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
}

/** Work's document-only envelope limits and deterministic math text repair.
 * The ordinary editor and Chat artifacts retain their existing 100k bound.
 * Never strip arbitrary control characters or guess at ambiguous tabs/newlines. */
internal object WorkDocumentText {
    const val MAX_DOCUMENT_CHARS=200_000
    const val MAX_TOTAL_FILE_CHARS=400_000
    const val PAGE_BREAK="[PAGE_BREAK]"
    fun document(format:ArtifactFormat)=format==ArtifactFormat.DOCX||format==ArtifactFormat.PDF
    fun limit(format:ArtifactFormat)=if(document(format))MAX_DOCUMENT_CHARS else WorkspaceText.MAX_CHARS
    // A JSON generator occasionally writes a single slash before a known TeX
    // command, so the JSON escape parser produces an illegal backspace/form-feed.
    // These exact suffixes uniquely identify the lost leading b/f in math text.
    private val mathEscapes=mapOf(
        '\b' to listOf("egin","eta","ar","inom","oldsymbol","oxed","ig","igg","iggl","iggr","igcup","igcap","igoplus","igotimes","matrix","mod","ullet","ot","rack","race","f"),
        '\u000c' to listOf("rac","orall","box","boxrule","boxsep","lat")
    )
    private fun letter(c:Char?)=c!=null&&(c in 'a'..'z'||c in 'A'..'Z')
    fun normalize(format:ArtifactFormat,source:String):String{
        require(source.isNotBlank()){"Модель вернула пустой текст файла."}
        val max=limit(format)
        require(source.length<=max){"Текст файла слишком большой: ${source.length} символов, предел $max. Раздели документ на разделы."}
        val isDocument=document(format)
        val out=StringBuilder(source.length)
        var index=0
        while(index<source.length){
            val c=source[index++]
            if(isDocument&&(c=='\b'||c=='\u000c')){
                val suffix=mathEscapes[c].orEmpty().firstOrNull{tail->
                    source.regionMatches(index,tail,0,tail.length)&&!letter(source.getOrNull(index+tail.length))
                }
                if(suffix!=null){
                    out.append('\\').append(if(c=='\b')'b' else 'f').append(suffix)
                    index+=suffix.length
                }else if(c=='\u000c'&&source.getOrNull(index-2) in listOf('\n','\r')&&source.getOrNull(index) in listOf('\n','\r')){
                    out.append(PAGE_BREAK)
                }else throw IllegalArgumentException("В документе недопустимый управляющий символ. Попроси формулы обычными символами или с правильным экранированием LaTeX.")
            }else if(c.isHighSurrogate()){
                require(index<source.length&&source[index].isLowSurrogate()){"В документе повреждён символ Unicode."}
                out.append(c).append(source[index++])
            }else{
                require(!c.isLowSurrogate()&&(!c.isISOControl()||c in "\r\n\t")&&c!='\uFFFE'&&c!='\uFFFF'){
                    "В файле недопустимый управляющий символ или повреждён Unicode."
                }
                out.append(c)
            }
        }
        val value=out.toString()
        require(value.length<=max){"Текст файла превышает предел $max символов."}
        if(isDocument)scanSections(value,null) // validate actual nonempty sections, no padding pages
        return value
    }
    fun validStored(format:ArtifactFormat,source:String):Boolean=
        try{normalize(format,source)==source}catch(_:IllegalArgumentException){false}

    /** Validation needs only the current section's nonblank flag. Export also
     * reconstructs the original LF-normalised sections without retaining lines. */
    private fun scanSections(source:String,output:MutableList<String>?){
        if(!source.contains(PAGE_BREAK)){
            require(source.isNotBlank()){"В документе нет текста."}
            output?.add(source)
            return
        }
        val chunk=if(output!=null)StringBuilder() else null
        var breaks=0
        var nonblank=false
        var first=true
        for(line in source.lineSequence()){
            if(line.trim()==PAGE_BREAK){
                require(nonblank&&breaks<149){"Некорректные разрывы страниц: нужны непустые разделы."}
                output?.add(chunk.toString())
                chunk?.setLength(0)
                breaks++
                first=true
                nonblank=false
            }else{
                if(!first)chunk?.append('\n')
                chunk?.append(line)
                first=false
                if(!nonblank)nonblank=line.isNotBlank()
            }
        }
        require(nonblank){"После разрыва страницы нет текста."}
        output?.add(chunk.toString())
    }
    fun sections(source:String):List<String> = ArrayList<String>().also{scanSections(source,it)}

}

/** One validated source plan per export. The file is still independently
 * examined after serialization; reuse only the immutable expected structure. */
internal object DocumentExportPlan {
    fun parse(format:ArtifactFormat,source:String,workDocument:Boolean):DocumentStructure.Parsed {
        require(WorkDocumentText.document(format))
        val limit=if(workDocument)WorkDocumentText.limit(format) else WorkspaceText.MAX_CHARS
        require(source.isNotBlank()&&source.length<=limit){"Недопустимый объём текста"}
        val normalized=WorkDocumentText.normalize(format,source)
        if(workDocument)require(normalized==source){"Недопустимый текст файла Work"}
        require(DocxLayoutDirective.validFor(format,normalized)){"Некорректные параметры оформления DOCX."}
        return DocumentStructure.parseDocx(normalized)
    }
}

class ArtifactStore(context: Context) {
    private val appContext=context.applicationContext
    private val cache = File(context.cacheDir, "workspace-artifacts")

    fun prepare(format: ArtifactFormat, title: String, source: String, workDocument:Boolean=false): SavedArtifact {
        require(source.isNotBlank()) { "В файле нет текста" }
        val limit=if(workDocument)WorkDocumentText.limit(format) else WorkspaceText.MAX_CHARS
        require(source.length <= limit) { "Не больше $limit символов на файл" }
        val plan=if(WorkDocumentText.document(format))DocumentExportPlan.parse(format,source,workDocument) else null
        val name = ArtifactEncoding.filename(title, format)
        check(cache.isDirectory || cache.mkdirs()) { "Не удалось создать временную папку" }
        // Only regenerable app-generated cache files; files awaiting SAF are
        // staged separately in no-backup storage before the picker opens.
        val cutoff = System.currentTimeMillis() - 3_600_000L
        val root=cache.canonicalFile
        root.listFiles()?.filter{it.isFile&&ownsGeneratedArtifactFilename(it.name)&&
            it.canonicalFile.parentFile==root&&it.lastModified() in 1 until cutoff}?.forEach{it.delete()}
        val file = File(cache, UUID.randomUUID().toString() + "." + format.extension)
        try {
            var pageCount:Int?=null
            FileOutputStream(file).use { output ->
                when(format){
                    ArtifactFormat.DOCX->StructuredDocx.write(checkNotNull(plan),output)
                    ArtifactFormat.PDF->{pageCount=StructuredPdf.write(checkNotNull(plan),output,PageStyle.split(source).first)}
                    else->ArtifactEncoding.write(format,source,output,workDocument)
                }
            }
            check(file.length() in 1..16_777_216L) { "Не удалось собрать файл допустимого размера" }
            if(format==ArtifactFormat.PDF)com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(appContext)
            DocumentExportVerification.verify(file,format,plan,pageCount)
            return SavedArtifact(file, name, format)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

}

/** Encodes actual file formats, never evaluates scripts or template code. */
object ArtifactEncoding {
    fun filename(input: String, format: ArtifactFormat): String {
        val raw=input.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}\\p{Cf}]"),"_").trim(' ','.')
        val suffix="."+format.extension
        val stem=if(raw.endsWith(suffix,ignoreCase=true))raw.dropLast(suffix.length)else raw
        val maxStem=100-suffix.length
        // A maximum-length non-BMP filename must not end on half a surrogate;
        // sanitize a malformed Unicode input before it reaches SAF.
        val valid=buildString{
            var at=0
            while(at<stem.length&&length<maxStem){
                val c=stem[at++]
                when{
                    c.isHighSurrogate()&&at<stem.length&&stem[at].isLowSurrogate()->{
                        if(length+2>maxStem)break
                        append(c).append(stem[at++])
                    }
                    c.isSurrogate()->append('_')
                    else->append(c)
                }
            }
        }.trimEnd(' ','.')
        return valid.ifBlank{"Документ Spark"}+suffix
    }

    /** Shared syntactic preflight for a coordinated batch, before any file is written. */
    internal fun validateSource(format:ArtifactFormat,source:String){
        require(source.isNotBlank()&&source.length<=WorkspaceText.MAX_CHARS)
        require(DocxLayoutDirective.validFor(format,source)){"Некорректные параметры оформления DOCX."}
        when(format){
            ArtifactFormat.DOCX,ArtifactFormat.PDF->DocumentExportPlan.parse(format,source,false)
            ArtifactFormat.JSON->require(StrictJson(source).valid())
            ArtifactFormat.CSV->require(validCsv(source))
            else->Unit
        }
    }

    fun write(format: ArtifactFormat, source: String, target: OutputStream, workDocument:Boolean=false) {
        require(source.isNotBlank() && source.length <= if(workDocument)WorkDocumentText.limit(format) else WorkspaceText.MAX_CHARS) { "Недопустимый объём текста" }
        require(DocxLayoutDirective.validFor(format,source)){"Некорректные параметры оформления DOCX."}
        if(workDocument&&!WorkDocumentText.document(format))require(WorkDocumentText.validStored(format,source)){"Недопустимый текст файла Work"}
        when (format) {
            ArtifactFormat.DOCX -> StructuredDocx.write(DocumentExportPlan.parse(format,source,workDocument),target)
            ArtifactFormat.PDF -> {
                if(workDocument)require(WorkDocumentText.validStored(format,source)){"Недопустимый текст файла Work"}
                error("PDF записывается Android PdfDocument")
            }
            ArtifactFormat.JSON -> {
                require(StrictJson(source).valid()) { "В результате нет валидного JSON. Исправь текст или выбери TXT." }
                target.write(source.toByteArray(Charsets.UTF_8))
            }
            ArtifactFormat.CSV -> {
                require(validCsv(source)) { "Некорректные кавычки в CSV. Исправь текст или выбери TXT." }
                target.write(source.toByteArray(Charsets.UTF_8))
            }
            ArtifactFormat.HTML -> {
                val html = if (Regex("<[!/A-Za-z][^>]*>").containsMatchIn(source)) source
                    else "<!doctype html><meta charset=\"utf-8\"><pre>" + xml(source) + "</pre>"
                target.write(html.toByteArray(Charsets.UTF_8))
            }
            else -> target.write(source.toByteArray(Charsets.UTF_8))
        }
    }

    private fun xml(text: String): String = buildString {
        var index = 0
        while (index < text.length) {
            val c = text[index++]
            when {
                c == '<' -> append("&lt;")
                c == '>' -> append("&gt;")
                c == '&' -> append("&amp;")
                c == '"' -> append("&quot;")
                c == '\'' -> append("&apos;")
                c.isHighSurrogate() && index < text.length && text[index].isLowSurrogate() ->
                    append(c).append(text[index++])
                !c.isSurrogate() && (c >= ' ' && c != '\uFFFE' && c != '\uFFFF' || c == '\n' || c == '\r' || c == '\t') ->
                    append(c)
            }
        }
    }

    private fun validCsv(s: String): Boolean {
        var quoted = false
        var atStart = true
        var closed = false
        var i = 0
        while (i < s.length) {
            val c = s[i++]
            if (quoted) {
                if (c == '"') {
                    if (i < s.length && s[i] == '"') i++ else { quoted = false; closed = true }
                }
            } else {
                if (c == ',' || c == '\n' || c == '\r') { atStart = true; closed = false }
                else if (closed) return false
                else if (c == '"') {
                    if (!atStart) return false
                    quoted = true; atStart = false
                } else atStart = false
            }
        }
        return !quoted
    }
}

private class StrictJson(private val input: String) {
    private var i = 0
    fun valid(): Boolean = try {
        value(0); space(); i == input.length
    } catch (_: IllegalArgumentException) { false }

    private fun value(depth: Int) {
        require(depth < 100)
        space()
        when (peek()) {
            '{' -> {
                i++; space()
                if (match('}')) return
                do { space(); string(); space(); expect(':'); value(depth + 1); space() } while (match(','))
                expect('}')
            }
            '[' -> {
                i++; space()
                if (match(']')) return
                do { value(depth + 1); space() } while (match(','))
                expect(']')
            }
            '"' -> string()
            't' -> literal("true")
            'f' -> literal("false")
            'n' -> literal("null")
            else -> number()
        }
    }

    private fun number() {
        match('-')
        if (!match('0')) { require(peek() in '1'..'9'); digits() }
        if (match('.')) { require(peek() in '0'..'9'); digits() }
        if (match('e') || match('E')) {
            if (!match('+')) match('-')
            require(peek() in '0'..'9'); digits()
        }
    }
    private fun digits() { while (peek() in '0'..'9') i++ }
    private fun string() {
        expect('"')
        while (i < input.length) {
            val c = input[i++]
            if (c == '"') return
            require(c >= ' ')
            if (c == '\\') {
                require(i < input.length)
                when (input[i++]) {
                    '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> Unit
                    'u' -> repeat(4) {
                        val h = peek(); require(h in '0'..'9' || h in 'a'..'f' || h in 'A'..'F'); i++
                    }
                    else -> throw IllegalArgumentException()
                }
            } else if (c.isHighSurrogate()) {
                require(peek().isLowSurrogate()); i++
            } else require(!c.isLowSurrogate())
        }
        throw IllegalArgumentException()
    }

    private fun literal(s: String) { require(input.startsWith(s, i)); i += s.length }
    private fun space() { while (peek() in "\t\r\n ") i++ }
    private fun peek(): Char = input.getOrElse(i) { '\u0000' }
    private fun match(c: Char): Boolean = if (peek() == c) { i++; true } else false
    private fun expect(c: Char) { require(match(c)) }
}

/** Actual Android PDF pagination; Markdown structure is shared with the Word
 * writer. Formula fallback is readable linear math, not a pretend equation image. */
private object StructuredPdf {
    private const val WIDTH=595
    private const val HEIGHT=842
    fun write(doc:DocumentStructure.Parsed,target:OutputStream,style:PageStyle?):Int{
        val document=PdfDocument()
        try{
            val renderer=Renderer(document,style)
            try{
                for((index,block) in doc.blocks.withIndex()){
                    check(!Thread.currentThread().isInterrupted){"Экспорт остановлен"}
                    when(block){
                        is DocumentStructure.Block.Paragraph->renderer.paragraph(block,doc.blocks.getOrNull(index+1))
                        is DocumentStructure.Block.Table->renderer.table(block)
                        DocumentStructure.Block.PageBreak->renderer.finishPage()
                    }
                }
            }finally{renderer.finishPage()}
            document.writeTo(target)
            return document.pages.size
        }finally{document.close()}
    }

    private class Renderer(private val document:PdfDocument,private val pageStyle:PageStyle?){
        private val MARGIN=pageStyle?.let{(it.marginTwips+10)/20}?:49
        private val CONTENT=WIDTH-MARGIN*2
        private val BOTTOM=HEIGHT-MARGIN-14
        private val USABLE=BOTTOM-MARGIN
        private val family=when(pageStyle?.font){"serif"->"serif";"mono"->"monospace";else->"sans-serif"}
        private val bodySize=pageStyle?.points?.toFloat()?:11f
        private var page:PdfDocument.Page?=null
        private var number=0
        private var y=MARGIN
        private val footer=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            color=Color.rgb(95,95,95);textSize=9f;textAlign=when(pageStyle?.footer){"left"->Paint.Align.LEFT;"center"->Paint.Align.CENTER;else->Paint.Align.RIGHT}
        }
        private val border=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            color=Color.rgb(194,199,203);style=Paint.Style.STROKE;strokeWidth=0.45f
        }
        private val header=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.rgb(241,242,243)}
        private val sans=Typeface.create(family,Typeface.NORMAL)
        private val bold=Typeface.create(family,Typeface.BOLD)
        private val mono=Typeface.create("monospace",Typeface.NORMAL)

        fun finishPage(){
            val p=page?:return
            if(pageStyle?.numbered!=false && (number!=1||pageStyle?.hideFirst!=true)){
                val x=when(footer.textAlign){Paint.Align.LEFT->MARGIN.toFloat();Paint.Align.CENTER->WIDTH/2f;else->(WIDTH-MARGIN).toFloat()}
                p.canvas.drawText(number.toString(),x,(HEIGHT-MARGIN/2).toFloat(),footer)
            }
            document.finishPage(p);page=null;y=MARGIN
        }
        private fun canvas():Canvas{
            if(page==null){
                check(number<150){"Документ слишком длинный для одного PDF"}
                check(!Thread.currentThread().isInterrupted){"Экспорт остановлен"}
                number++;page=document.startPage(PdfDocument.PageInfo.Builder(WIDTH,HEIGHT,number).create())
            }
            return checkNotNull(page).canvas
        }
        private fun ensure(height:Int){
            if(page!=null&&y+height>BOTTOM&&y>MARGIN)finishPage()
        }
        private fun layout(spans:List<DocumentStructure.Span>,width:Int,size:Float,isBold:Boolean=false,
            code:Boolean=false,center:Boolean=false,alignment:Layout.Alignment=if(center)Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL):StaticLayout{
            val text=SpannableStringBuilder()
            spans.forEach { span->
                val start=text.length
                text.append(span.math?.let(DocumentStructure::mathText)?:span.text)
                if(span.bold&&text.length>start)text.setSpan(StyleSpan(Typeface.BOLD),start,text.length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val paint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{
                color=Color.rgb(32,32,32);textSize=size;typeface=if(code)mono else if(isBold)bold else sans
            }
            return StaticLayout.Builder.obtain(text,0,text.length,paint,width.coerceAtLeast(1))
                .setAlignment(alignment)
                .setIncludePad(false).setLineSpacing(if(pageStyle==null)2f else 0f,(pageStyle?.spacing?:100)/100f)
                .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).build()
        }
        private fun fit(layout:StaticLayout,start:Int,height:Int):Int{
            if(start>=layout.lineCount)return start
            val top=layout.getLineTop(start)
            var end=start
            while(end<layout.lineCount&&layout.getLineBottom(end)-top<=height)end++
            return end
        }
        private fun portion(layout:StaticLayout,first:Int,end:Int,left:Int,top:Int,width:Int){
            if(end<=first)return
            val c=canvas();val offset=layout.getLineTop(first)
            val h=layout.getLineBottom(end-1)-offset
            c.save()
            try{
                c.clipRect(left,top,left+width,top+h)
                c.translate(left.toFloat(),(top-offset).toFloat());layout.draw(c)
            }finally{c.restore()}
        }
        fun paragraph(p:DocumentStructure.Block.Paragraph,next:DocumentStructure.Block?){
            if(p.style=="Normal"&&p.spans.all{it.text.isBlank()}){
                if(page!=null)y=(y+4).coerceAtMost(BOTTOM)
                return
            }
            val heading=p.style=="Title"||p.style.startsWith("Heading")
            val size=when(p.style){
                "Title"->21f;"Heading1"->16f;"Heading2"->14f;"Heading3"->12f;"Code"->10f;else->bodySize
            }
            val leading=if(heading&&y>MARGIN)10 else 0
            val trailing=when{p.style=="Code"->1;heading->7;p.displayMath->8;p.listId!=0->3;else->6}
            val indent=if(p.listId!=0)maxOf(18,((p.ordinal?.toString()?.length?:1)+1)*7) else 0
            val body=layout(p.spans,CONTENT-indent,size,heading,p.style=="Code",p.displayMath)
            ensure((leading+body.height+if(heading&&next!=null&&next!=DocumentStructure.Block.PageBreak)26 else 0).coerceAtMost(USABLE))
            if(y>MARGIN)y+=leading
            var first=0
            while(first<body.lineCount){
                ensure(body.getLineBottom(first)-body.getLineTop(first))
                val c=canvas()
                val end=fit(body,first,BOTTOM-y)
                check(end>first){"Строка не помещается на странице PDF"}
                if(first==0&&p.listId!=0){
                    val label=p.ordinal?.let{"$it."}?:"•"
                    val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=bodySize;typeface=sans;color=Color.rgb(35,35,35)}
                    c.drawText(label,MARGIN.toFloat(),(y+body.getLineBaseline(0)).toFloat(),paint)
                }
                portion(body,first,end,MARGIN+indent,y,CONTENT-indent)
                y+=body.getLineBottom(end-1)-body.getLineTop(first)
                first=end
                if(first<body.lineCount)finishPage()
            }
            y=(y+trailing).coerceAtMost(BOTTOM)
        }

        fun table(t:DocumentStructure.Block.Table){
            val geometry=DocumentStructure.tableGeometry(t,CONTENT)
            val widths=geometry.widths
            val columns=widths.size
            val pad=if(columns>=7)3 else 5
            fun create(row:List<List<DocumentStructure.Span>>,head:Boolean)=row.mapIndexed{at,spans->
                val alignment=when((if(head)geometry.header else geometry.body)[at]){
                    DocumentStructure.TableAlignment.CENTER->Layout.Alignment.ALIGN_CENTER
                    DocumentStructure.TableAlignment.RIGHT->Layout.Alignment.ALIGN_OPPOSITE
                    else->Layout.Alignment.ALIGN_NORMAL
                }
                layout(spans,widths[at]-2*pad,10.5f,head,alignment=alignment)
            }
            val head=create(t.rows.first(),true)
            fun rowHeight(layouts:List<StaticLayout>)=(layouts.maxOfOrNull{it.height}?:0)+pad*2
            val headerHeight=rowHeight(head)
            fun segment(layouts:List<StaticLayout>,starts:IntArray,ends:IntArray,headRow:Boolean):Int{
                val actual=layouts.indices.maxOf{at->
                    if(ends[at]<=starts[at])0 else layouts[at].getLineBottom(ends[at]-1)-layouts[at].getLineTop(starts[at])
                }+2*pad
                val c=canvas()
                var left=MARGIN
                widths.forEachIndexed{at,width->
                    if(headRow)c.drawRect(left.toFloat(), y.toFloat(),(left+width).toFloat(),(y+actual).toFloat(),header)
                    c.drawRect(left.toFloat(),y.toFloat(),(left+width).toFloat(),(y+actual).toFloat(),border)
                    portion(layouts[at],starts[at],ends[at],left+pad,y+pad,width-2*pad)
                    starts[at]=ends[at];left+=width
                }
                y+=actual;return actual
            }
            fun repeatHeader(){
                if(headerHeight<=USABLE/3){
                    segment(head,IntArray(columns),IntArray(columns){head[it].lineCount},true)
                }
            }
            for((idx,row) in t.rows.withIndex()){
                check(!Thread.currentThread().isInterrupted){"Экспорт остановлен"}
                val layouts=if(idx==0)head else create(row,false)
                val total=rowHeight(layouts)
                if(idx==0&&headerHeight<=USABLE/3){
                    val firstBody=t.rows.getOrNull(1)?.let{create(it,false)}
                    val firstLine=firstBody?.maxOfOrNull{if(it.lineCount==0)0 else it.getLineBottom(0)}?:0
                    val firstBodyHeight=firstBody?.let(::rowHeight)?:0
                    ensure(headerHeight+if(headerHeight+firstBodyHeight<=USABLE)firstBodyHeight else firstLine+2*pad)
                }
                if(page!=null&&y+total>BOTTOM&&total<=USABLE-(if(idx>0&&headerHeight<=USABLE/3)headerHeight else 0)){
                    finishPage();if(idx>0)repeatHeader()
                }
                val starts=IntArray(columns)
                while(starts.indices.any{starts[it]<layouts[it].lineCount}){
                    val min=(layouts.indices.maxOf{at->
                        if(starts[at]>=layouts[at].lineCount)0
                        else layouts[at].getLineBottom(starts[at])-layouts[at].getLineTop(starts[at])
                    })+2*pad
                    if(y+min>BOTTOM){
                        finishPage();if(idx>0)repeatHeader()
                    }
                    val ends=IntArray(columns){at->fit(layouts[at],starts[at],BOTTOM-y-2*pad)}
                    check(ends.indices.any{ends[it]>starts[it]}){"Ячейка таблицы не помещается на странице"}
                    segment(layouts,starts,ends,idx==0)
                    if(starts.indices.any{starts[it]<layouts[it].lineCount}){
                        finishPage();if(idx>0)repeatHeader()
                    }
                }
            }
            y=(y+8).coerceAtMost(BOTTOM)
        }
    }
}

/** Verify actual locally encoded output, not a model's claim that it is ready. */
internal fun verifyPreparedDocument(file:File,format:ArtifactFormat,source:String){
    val parsed=if(format==ArtifactFormat.DOCX)DocumentStructure.parseDocx(WorkDocumentText.normalize(format,source)) else null
    DocumentExportVerification.verify(file,format,parsed)
}

