package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.system.measureTimeMillis

private const val DOCUMENT_XML = "word/document.xml"

private fun variant(origin: File, out: File, altered: String, change: (ByteArray) -> ByteArray?): File {
    ZipFile(origin).use { original ->
        ZipOutputStream(out.outputStream()).use { copy ->
            for (entry in original.entries()) {
                val bytes = original.getInputStream(entry).use { it.readBytes() }
                val replacement = (if (entry.name == altered) change(bytes) else bytes) ?: continue
                copy.putNextEntry(ZipEntry(entry.name))
                copy.write(replacement)
                copy.closeEntry()
            }
        }
    }
    return out
}

private fun verifyWord(dir: File): List<String> {
    val source = """
        # Семинар 🌙
        ## Основы

        Проверочный маркер 中文: & < >, "кавычки", **жирный**.
        ${"текст\tколонка"}
        | Параметр | Результат |
        | --- | --- |
        | Дробь | \(\frac{3}{2}\) |
        | Матрица | \(\begin{pmatrix}1&2\\3&4\end{pmatrix}\) |
        [PAGE_BREAK]
        Последняя страница и \(x_0^2+\sqrt{a}\).
    """.trimIndent()
    val noSaf = object : ContentResolver() {
        override fun getType(uri: Uri): String? = null
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?) = null
        override fun openInputStream(uri: Uri) = null
    }
    val original = ArtifactStore(Context(dir, dir, noSaf)).prepare(ArtifactFormat.DOCX, "test", source, workDocument = true).file
    verifyPreparedDocument(original, ArtifactFormat.DOCX, source)
    original.copyTo(File(dir, "generated.docx"), overwrite = true)
    val wrongText = variant(original, File(dir, "wrong-text.docx"), DOCUMENT_XML) { bytes ->
        val xml = String(bytes, Charsets.UTF_8)
        check("Проверочный маркер 中文" in xml)
        xml.replace("Проверочный маркер 中文", "Удалено").toByteArray(Charsets.UTF_8)
    }
    val wrongFormula = variant(original, File(dir, "wrong-formula.docx"), DOCUMENT_XML) { bytes ->
        val xml = String(bytes, Charsets.UTF_8)
        val originalAtom = "<m:t xml:space=\"preserve\">3</m:t>"
        check(originalAtom in xml)
        xml.replaceFirst(originalAtom, "<m:t xml:space=\"preserve\">4</m:t>").toByteArray(Charsets.UTF_8)
    }
    val wrongTab = variant(original, File(dir, "wrong-tab.docx"), DOCUMENT_XML) { bytes ->
        val xml = String(bytes, Charsets.UTF_8)
        check("<w:tab/>" in xml)
        xml.replaceFirst("<w:tab/>", "").toByteArray(Charsets.UTF_8)
    }
    val noFooter = variant(original, File(dir, "no-footer.docx"), "word/footer1.xml") { null }
    val accepted = listOf(wrongText, wrongFormula, wrongTab, noFooter).filter {
        runCatching { verifyPreparedDocument(it, ArtifactFormat.DOCX, source) }.isSuccess
    }.map { it.name }
    // Stream belongs to the caller, even after the ZIP writer has freed its native deflater.
    val output = object : ByteArrayOutputStream() {
        override fun close() { error("caller-owned output must stay open") }
    }
    ArtifactEncoding.write(ArtifactFormat.DOCX, source, output, workDocument = true)
    check(output.size() > 0)
    return accepted
}

private fun verifyTextBounds(): Long {
    val units = WorkDocumentText.MAX_DOCUMENT_CHARS
    fun fixture(length: Int) = "line with " + "prefix \\( and \\[ ".repeat(length / 18) + " final marker"
    fun parse(text: String) {
        val parsed = DocumentStructure.parse(text, true)
        val para = parsed.blocks.single() as DocumentStructure.Block.Paragraph
        check(DocumentStructure.text(para.spans) == text)
        check(para.spans.single().sourceSlices.single() == DocumentStructure.SourceSlice(0, 0, text.length))
    }
    parse(fixture(1000))
    val large = fixture(units)
    check(large.length <= units && large.length > units / 2)
    return measureTimeMillis { repeat(3) { parse(large) } }
}

fun main(args: Array<String>) {
    val dir = File(args.single()).apply { mkdirs() }
    val accepted = verifyWord(dir)
    val millis = verifyTextBounds()
    println("DOCX verifier accepted defective fixtures: $accepted")
    println("Three max-size literal incomplete-math preview parses: ${millis}ms")
    check(accepted.isEmpty()) { "An openable Word file must preserve the prepared wording, math, tabs, and required parts" }
    check(millis <= 3_000) { "Parsing literal incomplete math took more than three seconds" }
}
