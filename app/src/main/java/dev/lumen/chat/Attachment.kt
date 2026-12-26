package dev.lumen.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.io.Writer
import java.lang.reflect.InvocationTargetException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.ZipInputStream

class AttachmentImportException(message: String) : IOException(message)

/**
 * Reads only a URI chosen by the system picker. Never sends a file to a server.
 * Run on a background worker; a chosen attachment's text should be shown for confirmation.
 */
class AttachmentImporter(context: Context) {
    private val context = context.applicationContext
    private val resolver = this.context.contentResolver
    private val imageDir = File(this.context.noBackupFilesDir, "lumen_local_v1/images")

    fun importFile(uri: Uri,retainOriginal:Boolean=false,allowSourceCode:Boolean=false): ChatAttachment {
        // Multiple chat/Work jobs may import concurrently. Limit the expensive
        // bitmap/PDF/XML phase to one; waiting workers remain interruptible.
        return AttachmentReadBudget.withPermit{importSelected(uri,retainOriginal,allowSourceCode,false)}
    }
    /** Work owns its retained originals separately from Chat/project GC. */
    internal fun importWorkFile(uri:Uri):ChatAttachment = AttachmentReadBudget.withPermit{
        importSelected(uri,true,true,true)
    }
    private fun importSelected(uri:Uri,retainOriginal:Boolean,allowSourceCode:Boolean,workOriginal:Boolean):ChatAttachment {
        if (uri.scheme != "content") throw AttachmentImportException("Выбери файл через системное окно")
        val suppliedMime = resolver.getType(uri)?.substringBefore(';')?.lowercase(Locale.ROOT).orEmpty()
        var label: String? = null
        var size: Long? = null
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameColumn >= 0) label = cursor.getString(nameColumn)
                        if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn)
                    }
                }
        }
        val name = label.orEmpty().replace(Regex("[\\p{Cntrl}/\\\\]"), "_").trim().take(180).ifBlank { "Файл" }
        val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val type = classify(suppliedMime, extension,allowSourceCode) ?: throw AttachmentImportException(
            "Формат не поддерживается. Подходят текст, DOCX, PDF, XLSX, PPTX, ODT, PNG, JPEG и WebP."
        )
        val sizeLimit = if (type == "image") MAX_IMAGE_INPUT else MAX_INPUT
        if ((size ?: 0L) > sizeLimit) throw AttachmentImportException("Файл слишком большой (максимум 12 МБ)")
        val data = try {
            resolver.openInputStream(uri)?.use { readBounded(it, sizeLimit) }
                ?: throw AttachmentImportException("Не удалось открыть выбранный файл")
        } catch (_: SecurityException) {
            throw AttachmentImportException("Нет доступа к файлу. Выбери его заново.")
        }
        if (data.isEmpty()) throw AttachmentImportException("В файле нет данных")
        if (type == "image") return importImage(name, data)

        val text = try {
            when (type) {
                "pdf" -> extractPdf(data)
                "docx" -> extractDocx(data)
                "odt" -> extractOdt(data)
                "pptx" -> extractPptx(data)
                "xlsx" -> extractXlsx(data)
                else -> extractText(data)
            }
        } catch (e: AttachmentImportException) {
            throw e
        } catch (_: LinkageError) {
            throw AttachmentImportException("В этой сборке модуль чтения файла недоступен")
        } catch (_: Exception) {
            throw AttachmentImportException("Не удалось прочитать файл. Проверь формат и целостность.")
        }
        if (text.value.isBlank() && !(retainOriginal&&type=="pdf")) {
            val message = if (type == "pdf") "В PDF нет извлекаемого текста. OCR для сканов недоступно."
                else "В файле не найден текст"
            throw AttachmentImportException(message)
        }
        val mime = when (type) {
            "pdf" -> "application/pdf"
            "docx" -> DOCX_MIME
            "odt" -> ODT_MIME
            "pptx" -> PPTX_MIME
            "xlsx" -> XLSX_MIME
            else -> suppliedMime.ifBlank { "text/plain" }
        }
        val id=newLocalId()
        val hash=if(retainOriginal)retainDocument(workOriginal,id,data) else ""
        return ChatAttachment(
            id = id, name = name, mime = mime, sizeBytes = data.size.toLong(),
            text = text.value, truncated = text.truncated || (type=="pdf"&&text.value.isBlank()),
            originalPath=if(hash.isNotEmpty())id else "",originalSha256=hash
        )
    }

    /** Returns the sanitized image contents, not the original EXIF-bearing input. */
    fun loadImage(attachment: ChatAttachment): ByteArray =
        imageFile(attachment).inputStream().use { readBounded(it, MAX_IMAGE_OUTPUT) }

    fun loadImageDataUrl(attachment: ChatAttachment): String {
        require(attachment.mime == "image/jpeg" || attachment.mime == "image/png")
        return "data:" + attachment.mime + ";base64," + Base64.encodeToString(loadImage(attachment), Base64.NO_WRAP)
    }

    /** New non-image imports retain exact private source bytes; model requests still use
     * the bounded extracted text only. Old imports were not retained and never pretend otherwise. */
    fun hasOriginal(attachment:ChatAttachment):Boolean=runCatching{
        val f=originalFile(attachment);f.isFile&&f.length()==attachment.sizeBytes&&f.length() in 1L..MAX_INPUT.toLong()
    }.getOrDefault(false)
    fun loadOriginal(attachment:ChatAttachment):ByteArray{
        val f=originalFile(attachment)
        val bytes=f.inputStream().use{readBounded(it,MAX_INPUT)}
        require(bytes.size.toLong()==attachment.sizeBytes&&digest(bytes)==attachment.originalSha256){"Исходный файл повреждён"}
        return bytes
    }
    /** Private ownership handoff for an explicitly selected Chat attachment.
     * Read/verify the exact source before writing a separately owned Work copy. */
    internal fun copyChatOriginalToWork(attachment:ChatAttachment,newId:String):WorkOriginalRef?{
        if(attachment.originalPath.isEmpty())return null
        val bytes=loadOriginal(attachment)
        return WorkOriginalRef(bytes.size.toLong(),retainDocument(true,newId,bytes))
    }
    internal fun copyWorkInputToChat(file:WorkInput,verifiedBytes:ByteArray?):ChatAttachment{
        require(WorkInputCodec.valid(file))
        val id=newLocalId()
        val ref=file.original
        require((ref==null)==(verifiedBytes==null))
        if(ref==null||verifiedBytes==null)return ChatAttachment(id,file.name,file.mime,0L,
            text=file.text,truncated=file.truncated)
        require(verifiedBytes.size.toLong()==ref.sizeBytes&&digest(verifiedBytes)==ref.sha256)
        val hash=retainDocument(false,id,verifiedBytes)
        return ChatAttachment(id,file.name,file.mime,ref.sizeBytes,text=file.text,
            truncated=file.truncated,originalPath=id,originalSha256=hash)
    }

    private fun originalFile(a:ChatAttachment):File{
        require(validLocalId(a.id)&&a.originalPath==a.id&&a.originalSha256.matches(Regex("[0-9a-f]{64}"))&&a.imagePath.isEmpty()){"Исходник не сохранён"}
        val root=retentionDirectory(false,create=false)
        return File(root,a.id).also{require(it.canonicalFile==it){"Некорректный исходник"}}
    }
    private fun digest(bytes:ByteArray)=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    /** Fixed independent namespace for Chat and Work. Reject directory/file
     * redirects even inside private storage before writing an original. */
    private fun retentionDirectory(work:Boolean,create:Boolean):File {
        val root=context.noBackupFilesDir.canonicalFile
        val dir=File(root,if(work)"spark_workspace_v1/source_inputs" else "lumen_local_v1/originals")
        require(dir.canonicalFile==dir){"Некорректная папка исходников"}
        if(create){check(dir.isDirectory||dir.mkdirs()){ "Не удалось сохранить исходный файл" };require(dir.canonicalFile==dir)}
        return dir
    }
    private fun retainDocument(work:Boolean,id:String,bytes:ByteArray):String=synchronized(originalLock){
        require(validLocalId(id)&&bytes.size in 1..MAX_INPUT)
        val dir=retentionDirectory(work,create=true)
        val retained=dir.listFiles()?.filter{it.isFile&&it.canonicalFile==it}?.sumOf{it.length()}?:0L
        if(retained+bytes.size>MAX_RETAINED_ORIGINALS)throw AttachmentImportException("Лимит сохранённых исходников: 96 МБ. Удали ненужные вложения или чаты.")
        val target=File(dir,id);require(target.canonicalFile==target&&target.createNewFile()){"Конфликт идентификатора исходника"}
        try{
            target.outputStream().use{it.write(bytes);it.flush();it.fd.sync()}
            val expected=digest(bytes);val sha=java.security.MessageDigest.getInstance("SHA-256");var size=0L
            target.inputStream().use{input->val buf=ByteArray(32768);while(true){
                check(!Thread.currentThread().isInterrupted){"Сохранение исходника остановлено"}
                val n=input.read(buf);if(n<0)break;if(n>0){size+=n;require(size<=MAX_INPUT);sha.update(buf,0,n)}
            }}
            require(size==bytes.size.toLong()&&sha.digest().joinToString(""){"%02x".format(it.toInt()and 255)}==expected){"Исходник не прошёл проверку записи"}
            expected
        }catch(e:Exception){target.delete();throw e}
    }
    fun removeImage(attachment: ChatAttachment) {
        if (attachment.imagePath.isNotEmpty()) imageFile(attachment).delete()
        if(attachment.originalPath.isNotEmpty())runCatching{originalFile(attachment).delete()}
    }

    private fun imageFile(attachment: ChatAttachment): File {
        require(validLocalId(attachment.imagePath) && attachment.imagePath == attachment.id) {
            "Некорректный идентификатор вложения"
        }
        return File(imageDir, attachment.imagePath)
    }

    private fun importImage(name: String, data: ByteArray): ChatAttachment {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (bounds.outMimeType !in IMAGE_FORMATS || width <= 0 || height <= 0 ||
            width > 32768 || height > 32768 || width.toLong() * height.toLong() > 160000000L) {
            throw AttachmentImportException("Не удалось прочитать изображение PNG, JPEG или WebP")
        }
        val sample = AttachmentReadBudget.imageSample(width,height,MAX_IMAGE_EDGE)
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bitmap = BitmapFactory.decodeByteArray(data, 0, data.size, options)
            ?: throw AttachmentImportException("Не удалось открыть изображение")
        try {
            val orientation = runCatching {
                ExifInterface(ByteArrayInputStream(data)).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            val transform = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> transform.setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> transform.setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> transform.setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { transform.setRotate(90f); transform.postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> transform.setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { transform.setRotate(-90f); transform.postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> transform.setRotate(-90f)
            }
            val scale = MAX_IMAGE_EDGE.toFloat() / maxOf(bitmap.width, bitmap.height)
            if (scale < 1f) transform.postScale(scale, scale)
            if (!transform.isIdentity) {
                val fixed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, transform, true)
                if (bitmap !== fixed) bitmap.recycle()
                bitmap = fixed
            }
            var bytes: ByteArray
            var mime: String
            while (true) {
                val png = bitmap.hasAlpha() && bounds.outMimeType != "image/jpeg"
                mime = if (png) "image/png" else "image/jpeg"
                val output = ByteArrayOutputStream()
                if (!bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, output)) {
                    throw AttachmentImportException("Не удалось подготовить изображение")
                }
                bytes = output.toByteArray()
                if (bytes.size <= MAX_IMAGE_OUTPUT) break
                val nextWidth = (bitmap.width * 3 / 4).coerceAtLeast(1)
                val nextHeight = (bitmap.height * 3 / 4).coerceAtLeast(1)
                if (nextWidth == bitmap.width && nextHeight == bitmap.height) {
                    throw AttachmentImportException("Изображение слишком большое")
                }
                val scaled = Bitmap.createScaledBitmap(bitmap, nextWidth, nextHeight, true)
                bitmap.recycle()
                bitmap = scaled
            }
            if (!imageDir.isDirectory && !imageDir.mkdirs()) throw IOException("Не удалось сохранить вложение")
            val id = newLocalId()
            val attachment = ChatAttachment(id, name, mime, data.size.toLong(), imagePath = id,
                width = bitmap.width, height = bitmap.height)
            val file = imageFile(attachment)
            try {
                file.writeBytes(bytes)
            } catch (e: Exception) {
                file.delete()
                throw e
            }
            return attachment
        } finally {
            bitmap.recycle()
        }
    }

    private fun extractText(data: ByteArray): TextClip {
        val decoded = try {
            decodeText(data)
        } catch (_: CharacterCodingException) {
            throw AttachmentImportException("Текст должен быть в UTF-8 или UTF-16 с BOM")
        }
        if (decoded.take(MAX_TEXT).any { it == '\u0000' || (it < ' ' && it != '\t' && it != '\r' && it != '\n') }) {
            throw AttachmentImportException("Этот файл не похож на текстовый")
        }
        return TextClip(decoded.prefix(MAX_TEXT).trim(), decoded.length > MAX_TEXT)
    }

    private fun extractDocx(data: ByteArray): TextClip {
        val xml = unzip(data) {
            it == "word/document.xml" || it.matches(DOCX_EXTRA)
        }
        val document = xml["word/document.xml"] ?: throw AttachmentImportException("Не найден текст документа DOCX")
        val sink = TextSink()
        fun append(source: ByteArray) {
            parse(source) { parser, event ->
                when {
                    event == XmlPullParser.START_TAG && parser.name == "t" && parser.namespace.contains("wordprocessingml") ->
                        sink.add(parser.nextText())
                    event == XmlPullParser.START_TAG && parser.name == "tab" -> sink.add("\t")
                    event == XmlPullParser.START_TAG && parser.name in setOf("br", "cr") -> sink.newline()
                    event == XmlPullParser.END_TAG && parser.name == "p" -> sink.newline()
                    event == XmlPullParser.END_TAG && parser.name == "tc" -> sink.add("\t")
                }
            }
        }
        append(document)
        for ((entry, bytes) in xml) {
            if (entry == "word/document.xml" || sink.truncated) continue
            sink.add("\n")
            append(bytes)
        }
        return sink.clip()
    }

    private fun extractOdt(data: ByteArray): TextClip {
        val xml = unzip(data) { it == "content.xml" }["content.xml"]
            ?: throw AttachmentImportException("Не найден текст документа ODT")
        val sink = TextSink()
        var paragraphDepth = 0
        parse(xml) { parser, event ->
            val textNamespace = (event == XmlPullParser.START_TAG || event == XmlPullParser.END_TAG) &&
                parser.namespace == "urn:oasis:names:tc:opendocument:xmlns:text:1.0"
            when {
                textNamespace && event == XmlPullParser.START_TAG && parser.name in setOf("p", "h") -> paragraphDepth++
                textNamespace && event == XmlPullParser.END_TAG && parser.name in setOf("p", "h") -> {
                    paragraphDepth = maxOf(0, paragraphDepth - 1); sink.newline()
                }
                textNamespace && event == XmlPullParser.START_TAG && parser.name == "tab" -> sink.add("\t")
                textNamespace && event == XmlPullParser.START_TAG && parser.name == "line-break" -> sink.newline()
                textNamespace && event == XmlPullParser.START_TAG && parser.name == "s" -> {
                    val count = parser.getAttributeValue("urn:oasis:names:tc:opendocument:xmlns:text:1.0", "c")
                        ?.toIntOrNull()?.coerceIn(1, 200) ?: 1
                    sink.add(" ".repeat(count))
                }
                event == XmlPullParser.TEXT && paragraphDepth > 0 -> sink.add(parser.text)
            }
        }
        return sink.clip()
    }

    private fun extractPptx(data: ByteArray): TextClip {
        val xml = unzip(data) { PPTX_SLIDE.matches(it) }.entries.sortedBy { sheetNumber(it.key) }
        if (xml.isEmpty()) throw AttachmentImportException("Не найдены слайды PPTX")
        val sink = TextSink()
        for ((name, slide) in xml.take(MAX_SHEETS)) {
            sink.add("\nСлайд " + sheetNumber(name) + "\n")
            parse(slide) { parser, event ->
                when {
                    event == XmlPullParser.START_TAG && parser.name == "t" && parser.namespace.contains("drawingml") ->
                        sink.add(parser.nextText())
                    event == XmlPullParser.END_TAG && parser.name == "p" -> sink.newline()
                }
            }
            if (sink.truncated) break
        }
        return sink.clip(xml.size > MAX_SHEETS)
    }

    /** Bound inline and shared values the same way, without dropping the fact
     * that a visible cell was clipped. Never fill a clipped prefix again with
     * a later rich-text run, even if a surrogate boundary left space. */
    private class SpreadsheetCell {
        private val value=StringBuilder()
        private var clipped=false
        fun clear(){value.setLength(0);clipped=false}
        fun append(part:String){
            if(clipped)return
            val left=MAX_CELL-value.length
            clipped=part.length>left
            value.append(part.prefix(left))
        }
        fun clip()=TextClip(value.toString(),clipped)
    }

    private fun extractXlsx(data: ByteArray): TextClip {
        val entries = unzip(data) { it in XLSX_MANIFEST || it == "xl/sharedStrings.xml" || XLSX_SHEET.matches(it) }
        val shared = ArrayList<TextClip>()
        entries.remove("xl/sharedStrings.xml")?.let { xml ->
            val current = SpreadsheetCell()
            var inside = false
            parse(xml) { p, event ->
                when {
                    event == XmlPullParser.START_TAG && p.name == "si" -> { inside = true; current.clear() }
                    inside && event == XmlPullParser.START_TAG && p.name == "t" -> current.append(p.nextText())
                    event == XmlPullParser.END_TAG && p.name == "si" -> {
                        if (shared.size < MAX_SHARED) shared.add(current.clip())
                        inside = false
                    }
                }
            }
        }
        val plan = sheetPlan(entries)
        val sheets=plan.sheets
        if (sheets.isEmpty()) throw AttachmentImportException("Не найдены листы XLSX")
        val sink = TextSink()
        var cells = 0
        var emitted = false
        var incomplete = plan.incomplete
        for ((path,label) in sheets.take(MAX_SHEETS)) {
            val xml=entries.remove(path)?:continue
            sink.add("\nЛист " + label + "\n")
            var cellType = ""
            var cellRef = ""
            val value = SpreadsheetCell()
            var inCell = false
            var formula=false
            parse(xml) { p, event ->
                when {
                    event == XmlPullParser.START_TAG && p.name == "c" -> {
                        cellType = p.getAttributeValue(null, "t").orEmpty()
                        cellRef = p.getAttributeValue(null, "r").orEmpty().filter { it.isLetterOrDigit() }.take(12)
                        value.clear(); inCell = true;formula=false
                    }
                    event == XmlPullParser.START_TAG && inCell && p.name == "f" -> formula=true
                    event == XmlPullParser.START_TAG && inCell && p.name in setOf("v", "t") -> value.append(p.nextText())
                    event == XmlPullParser.END_TAG && p.name == "c" && inCell -> {
                        val raw = value.clip()
                        if (raw.value.isNotEmpty() || raw.truncated) cells++
                        val resolved = when {
                            cellType != "s" -> raw
                            raw.value.isEmpty() && !raw.truncated -> raw
                            raw.truncated -> null
                            else -> raw.value.toIntOrNull()?.let { shared.getOrNull(it) }
                        }
                        if (resolved == null || resolved.truncated || (formula&&resolved.value.isBlank())) incomplete = true
                        if (resolved != null && resolved.value.isNotBlank() && cells <= MAX_CELLS) {
                            if (cellRef.isNotBlank()) sink.add("$cellRef: ")
                            sink.add(resolved.value.replace("\n", " ").replace("\t", " "))
                            if(formula)sink.add(" [сохранённое значение формулы]")
                            sink.add("\t")
                            emitted = true
                        }
                        inCell = false
                    }
                    event == XmlPullParser.END_TAG && p.name == "row" -> sink.newline()
                }
            }
            if (sink.truncated || cells > MAX_CELLS) break
        }
        if (!emitted) throw AttachmentImportException(if(incomplete)"Не удалось извлечь значения ячеек XLSX" else "В таблице не найдено ячеек со значениями")
        return sink.clip(incomplete || sheets.size > MAX_SHEETS || cells > MAX_CELLS)
    }

    /** Follow the workbook's own relationship IDs, not the incidental numeric
     * order of ZIP entry names. Never resolve external or filesystem paths.
     * Missing or unsupported sheet relationships make the result partial. */
    private data class SheetPlan(val sheets:List<Pair<String,String>>,val incomplete:Boolean)
    private fun sheetPlan(parts:MutableMap<String,ByteArray>):SheetPlan{
        val book=parts.remove("xl/workbook.xml")
        val rels=parts.remove("xl/_rels/workbook.xml.rels")
        if(book==null||rels==null){
            // Legacy extraction for minimal packages without a workbook manifest.
            return SheetPlan(parts.keys.filter{XLSX_SHEET.matches(it)}.sortedBy(::sheetNumber).map{it to sheetNumber(it).toString()},book!=null||rels!=null)
        }
        val targets=HashMap<String,String>();val duplicates=HashSet<String>()
        parse(rels){p,event->if(event==XmlPullParser.START_TAG&&p.name=="Relationship"&&p.namespace=="http://schemas.openxmlformats.org/package/2006/relationships"){
            val id=p.getAttributeValue(null,"Id").orEmpty()
            val target=p.getAttributeValue(null,"Target").orEmpty()
            val type=p.getAttributeValue(null,"Type").orEmpty()
            val mode=p.getAttributeValue(null,"TargetMode")
            val normalized=if(target.startsWith("/"))target.removePrefix("/") else "xl/$target"
            if(id.length in 1..128&&type.endsWith("/worksheet")&&(mode==null||mode=="Internal")&&XLSX_SHEET.matches(normalized)){
                if(targets.putIfAbsent(id,normalized)!=null)duplicates.add(id)
            }
        }}
        val ordered=ArrayList<Pair<String,String>>();val seen=HashSet<String>();var incomplete=false
        parse(book){p,event->if(event==XmlPullParser.START_TAG&&p.name=="sheet"&&p.namespace in SPREADSHEET_NAMESPACES){
            val id=p.getAttributeValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships","id")
                ?:p.getAttributeValue("http://purl.oclc.org/ooxml/officeDocument/relationships","id")
            val target=targets[id]
            val name=p.getAttributeValue(null,"name").orEmpty().filterNot{it.isISOControl()}.take(64)
            if(target==null||id in duplicates||target !in parts||name.isBlank()||!seen.add(target))incomplete=true
            else ordered.add(target to name)
        }}
        return SheetPlan(ordered,incomplete)
    }

    private fun extractPdf(data: ByteArray): TextClip {
        if (data.size < 5 || !String(data, 0, 5, Charsets.US_ASCII).startsWith("%PDF-")) {
            throw AttachmentImportException("Файл не является PDF")
        }
        val loader = try { Class.forName("com.tom_roush.pdfbox.android.PDFBoxResourceLoader") }
        catch (_: ClassNotFoundException) {
            throw AttachmentImportException("В этой сборке модуль чтения PDF недоступен")
        }
        loader.getMethod("init", Context::class.java).invoke(null, context)
        val pdfPackage = "com.tom_roush.pdfbox."
        val configClass = Class.forName(pdfPackage + "io.MemoryUsageSetting")
        val docClass = Class.forName(pdfPackage + "pdmodel.PDDocument")
        val stripperClass = Class.forName(pdfPackage + "text.PDFTextStripper")
        val sink = TextSink()
        val writer = object : Writer() {
            override fun write(cbuf: CharArray, off: Int, len: Int) {
                if (len <= 0) return
                val take = minOf(len, MAX_TEXT + 1)
                sink.add(String(cbuf, off, take))
                if (sink.truncated || len > take) throw PdfLimit()
            }
            override fun flush() {}
            override fun close() {}
        }
        val config = configClass.getMethod("setupMixed", Long::class.javaPrimitiveType, Long::class.javaPrimitiveType)
            .invoke(null, 8L * 1024 * 1024, 24L * 1024 * 1024)
        configClass.getMethod("setTempDir", File::class.java).invoke(config, context.cacheDir)
        val document = try {
            docClass.getMethod("load", InputStream::class.java, configClass)
                .invoke(null, ByteArrayInputStream(data), config)
        } catch (e: InvocationTargetException) {
            if (e.cause?.javaClass?.simpleName == "InvalidPasswordException")
                throw AttachmentImportException("Защищённый паролем PDF не поддерживается")
            throw e
        }
        try {
            if (docClass.getMethod("isEncrypted").invoke(document) == true) {
                throw AttachmentImportException("Зашифрованный PDF не поддерживается")
            }
            val pages = docClass.getMethod("getNumberOfPages").invoke(document) as Int
            val stripper = stripperClass.getConstructor().newInstance()
            stripperClass.getMethod("setEndPage", Int::class.javaPrimitiveType)
                .invoke(stripper, minOf(MAX_PDF_PAGES, pages))
            try {
                stripperClass.getMethod("writeText", docClass, Writer::class.java).invoke(stripper, document, writer)
            } catch (e: InvocationTargetException) {
                if (e.cause !is PdfLimit) throw e
            }
            return sink.clip(pages > MAX_PDF_PAGES)
        } finally {
            docClass.getMethod("close").invoke(document)
        }
    }

    private class PdfLimit : IOException()

    internal fun parse(xml: ByteArray, step: (XmlPullParser, Int) -> Unit) {
        val raw = decodeText(xml)
        if (raw.contains("<!DOCTYPE", ignoreCase = true) || raw.contains("<!ENTITY", ignoreCase = true)) {
            throw AttachmentImportException("В документе недопустимое XML-объявление")
        }
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(StringReader(raw))
        var event = parser.eventType
        var events = 0
        while (event != XmlPullParser.END_DOCUMENT) {
            if(events%2048==0&&Thread.currentThread().isInterrupted)throw AttachmentImportException("Чтение файла остановлено")
            if (++events > 500000 || parser.depth > 120) {
                throw AttachmentImportException("Слишком сложная структура документа")
            }
            step(parser, event)
            event = parser.next()
        }
    }

    internal fun unzip(data: ByteArray, use: (String) -> Boolean): LinkedHashMap<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        val buffer = ByteArray(8192)
        var total = 0
        ZipInputStream(ByteArrayInputStream(data)).use { zip ->
            var entryCount = 0
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++entryCount > MAX_ZIP_ENTRIES) throw AttachmentImportException("Слишком много частей документа")
                if (entry.size > MAX_ZIP_EXPANDED - total) {
                    throw AttachmentImportException("Документ слишком большой после распаковки")
                }
                val output = if (!entry.isDirectory && use(entry.name)) ByteArrayOutputStream() else null
                while (true) {
                    if(Thread.currentThread().isInterrupted)throw AttachmentImportException("Чтение файла остановлено")
                    var read = zip.read(buffer)
                    if (read < 0) break
                    if(read==0){val one=zip.read();if(one<0)break;buffer[0]=one.toByte();read=1}
                    total += read
                    if (total > MAX_ZIP_EXPANDED || (output != null && output.size() + read > MAX_XML)) {
                        throw AttachmentImportException("Документ слишком большой после распаковки")
                    }
                    output?.write(buffer, 0, read)
                }
                if (output != null) {
                    if (result.containsKey(entry.name)) throw AttachmentImportException("Повреждённая структура документа")
                    result[entry.name] = output.toByteArray()
                }
                zip.closeEntry()
            }
        }
        return result
    }

    private fun classify(mime: String, extension: String,allowSourceCode:Boolean=false): String? = when {
        mime in IMAGE_FORMATS || extension in setOf("png", "jpg", "jpeg", "webp") -> "image"
        mime == DOCX_MIME || extension in setOf("docx", "docm") -> "docx"
        mime == XLSX_MIME || extension in setOf("xlsx", "xlsm") -> "xlsx"
        mime == PPTX_MIME || extension in setOf("pptx", "pptm") -> "pptx"
        mime == ODT_MIME || extension == "odt" -> "odt"
        mime == "application/pdf" || extension == "pdf" -> "pdf"
        allowSourceCode && (extension in setOf("js","mjs","cjs","ts","jsx","tsx","css","scss","py","kt","kts","java","rs","c","h","cpp","hpp","go","swift","sh","sql","toml","ini") || mime in setOf("application/javascript","application/typescript","application/x-python-code")) -> "text"
        mime.startsWith("text/") || mime in setOf("application/json", "application/xml") ||
            extension in setOf("txt", "md", "csv", "tsv", "json", "jsonl", "xml", "html", "log", "yaml", "yml") -> "text"
        else -> null
    }

    private companion object {
        const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        const val PPTX_MIME = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        const val ODT_MIME = "application/vnd.oasis.opendocument.text"
        private val originalLock=Any()
        private val XLSX_MANIFEST=setOf("xl/workbook.xml","xl/_rels/workbook.xml.rels")
        private val SPREADSHEET_NAMESPACES=setOf("http://schemas.openxmlformats.org/spreadsheetml/2006/main","http://purl.oclc.org/ooxml/spreadsheetml/main")
        private const val MAX_RETAINED_ORIGINALS=96L*1024L*1024L
        const val MAX_INPUT = 12 * 1024 * 1024
        const val MAX_IMAGE_INPUT = 12 * 1024 * 1024
        const val MAX_IMAGE_OUTPUT = 3 * 1024 * 1024
        const val MAX_IMAGE_EDGE = 1600
        const val MAX_ZIP_EXPANDED = 24 * 1024 * 1024
        const val MAX_XML = 4 * 1024 * 1024
        const val MAX_ZIP_ENTRIES = 512
        const val MAX_PDF_PAGES = 60
        const val MAX_SHEETS = 15
        const val MAX_CELLS = 2500
        const val MAX_CELL = 3000
        const val MAX_SHARED = 10000
        val IMAGE_FORMATS = setOf("image/jpeg", "image/png", "image/webp")
        val DOCX_EXTRA = Regex("word/(?:header[0-9]+|footer[0-9]+|footnotes|endnotes)\\.xml")
        val PPTX_SLIDE = Regex("ppt/slides/slide[0-9]+\\.xml")
        val XLSX_SHEET = Regex("xl/worksheets/sheet[0-9]+\\.xml")
        fun sheetNumber(path: String): Int =
            path.substringAfterLast('/').substringBefore('.').dropWhile { !it.isDigit() }.toIntOrNull() ?: 0
    }
}

private data class TextClip(val value: String, val truncated: Boolean)
private const val MAX_TEXT = 64000

private class TextSink {
    private val text = StringBuilder()
    var truncated = false
        private set
    fun add(value: String) {
        if(truncated)return
        val left = MAX_TEXT - text.length
        if (value.length > left) truncated = true
        if (left > 0) text.append(value.prefix(left))
    }
    fun newline() {
        if (text.isNotEmpty() && text.last() != '\n') add("\n")
    }
    fun clip(extra: Boolean = false) = TextClip(text.toString().trim(), truncated || extra)
}

private fun String.prefix(size: Int): String {
    if (length <= size) return this
    if (size <= 0) return ""
    return substring(0, if (this[size - 1].isHighSurrogate()) size - 1 else size)
}

internal fun decodeText(data: ByteArray): String {
    fun byte(index: Int) = if (index < data.size) data[index].toInt() and 0xff else -1
    val (charset, skip) = when {
        byte(0) == 0xff && byte(1) == 0xfe -> Charsets.UTF_16LE to 2
        byte(0) == 0xfe && byte(1) == 0xff -> Charsets.UTF_16BE to 2
        byte(0) == 0xef && byte(1) == 0xbb && byte(2) == 0xbf -> Charsets.UTF_8 to 3
        else -> Charsets.UTF_8 to 0
    }
    return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(data, skip, data.size - skip)).toString()
}

private fun readBounded(input: InputStream, limit: Int): ByteArray {
    val result = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        if(Thread.currentThread().isInterrupted)throw AttachmentImportException("Чтение файла остановлено")
        var count = input.read(buffer)
        if (count < 0) break
        if(count==0){val one=input.read();if(one<0)break;buffer[0]=one.toByte();count=1}
        if (result.size() + count > limit) throw AttachmentImportException("Файл превышает допустимый размер")
        result.write(buffer, 0, count)
    }
    return result.toByteArray()
}

/** Conservative decoded bitmap bound; rounding follows the requested sample. */
internal object AttachmentReadBudget {
    private val permit=java.util.concurrent.Semaphore(1,true)
    fun <T> withPermit(cancellationCheck:()->Unit={},operation:()->T):T {
        cancellationCheck()
        while(!permit.tryAcquire(100,java.util.concurrent.TimeUnit.MILLISECONDS))cancellationCheck()
        try{cancellationCheck();return operation()}finally{permit.release()}
    }
    fun imageSample(width:Int,height:Int,maxEdge:Int):Int {
        require(width in 1..32768&&height in 1..32768&&maxEdge>0)
        val edge=maxOf(width,height);var sample=1
        while((edge.toLong()+sample-1)/sample>maxEdge)sample*=2
        return sample
    }
}
