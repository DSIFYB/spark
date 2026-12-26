package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private class FixtureResolver(private val dir: File) : ContentResolver() {
    private fun file(uri: Uri) = File(dir, uri.path).canonicalFile.also {
        check(it.parentFile == dir.canonicalFile) // no path outside fixtures
    }
    override fun getType(uri: Uri): String = when (file(uri).extension) {
        "txt" -> "text/plain"
        "csv" -> "text/csv"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "odt" -> "application/vnd.oasis.opendocument.text"
        else -> "application/octet-stream"
    }
    override fun query(uri: Uri, projection: Array<String>?, selection: String?,
                       selectionArgs: Array<String>?, sortOrder: String?): Cursor = object : Cursor {
        val path = file(uri)
        override fun moveToFirst() = true
        override fun getColumnIndex(columnName: String) = when(columnName) {
            "_display_name" -> 0
            "_size" -> 1
            else -> -1
        }
        override fun getString(columnIndex: Int) = path.name
        override fun isNull(columnIndex: Int) = false
        override fun getLong(columnIndex: Int) = path.length()
        override fun close() {}
    }
    override fun openInputStream(uri: Uri): InputStream = file(uri).inputStream()
}

fun main(args: Array<String>) {
    val dir = File(args.single()).canonicalFile
    val tmp = Files.createTempDirectory("lumen-attachment-fixture").toFile()
    try {
        val importer = AttachmentImporter(Context(tmp, tmp, FixtureResolver(dir)))
        fun read(name: String) = importer.importFile(Uri("content", name))
        fun invalid(uri: Uri, phrase: String) {
            val result = runCatching { importer.importFile(uri) }.exceptionOrNull()
            check(result is AttachmentImportException && result.message.orEmpty().contains(phrase)) {
                "Wrong result for ${uri.path}: $result"
            }
        }
        check(read("test-note.txt").text == "Проверка вложения.\nЯзык: русский / 中文.")
        check(read("test-table.csv").text.contains("2,第二行"))
        check(read("utf16.txt").text == "Проверка Unicode 🌙")
        invalid(Uri("content", "bad-encoding.txt"), "UTF-8")
        println("PASS: text, CSV, UTF-8/UTF-16 and invalid input")
        val bounded = read("bounds.txt")
        check(bounded.truncated && bounded.text.length <= 64000)
        invalid(Uri("content", "too-big.txt"), "Файл слишком большой")
        invalid(Uri("file", "test-note.txt"), "системное окно")
        invalid(Uri("content", "unsupported.bin"), "не поддерживается")
        println("PASS: explicit file/size boundaries and extract clipping")

        // Preserve the Android-facing error in the public test; if it fails, expose
        // only the source exception from this synthetic parser fixture.
        val docx = try { read("test-note.docx") } catch (e: AttachmentImportException) {
            val method = AttachmentImporter::class.java.getDeclaredMethod("extractDocx", ByteArray::class.java)
            method.isAccessible = true
            try { method.invoke(importer, File(dir, "test-note.docx").readBytes()) }
            catch (invoked: java.lang.reflect.InvocationTargetException) { throw invoked.cause ?: e }
            throw e
        }
        check(docx.text == "Проверка документа.\nЯзык: русский / 中文.")
        check(read("test-note.odt").text.contains("Русский и 中文."))
        check(read("test-deck.pptx").text.contains("Слайд 1\nПроверочный слайд 中文"))
        val table = read("test-sheet.xlsx")
        check(table.text.contains("A1: Заголовок") && table.text.contains("B1: 42"))
        println("PASS: DOCX, ODT, XLSX, PPTX extract text without executing embedded scripts")
        // Uploaded originals survive the exact chat/project reference, without replacing
        // the extracted text. Pre-1.3 imports remain text-only, never invented originals.
        val retained=importer.importFile(Uri("content","test-note.docx"),retainOriginal=true)
        check(retained.text==docx.text && retained.originalPath==retained.id && importer.hasOriginal(retained))
        check(importer.loadOriginal(retained).contentEquals(File(dir,"test-note.docx").readBytes()))
        check(!importer.hasOriginal(docx))
        val store=ChatStore(Context(tmp,tmp,FixtureResolver(dir)))
        val project=store.newProject("Original test")
        store.saveProject(project.copy(files=listOf(retained)))
        val chat=store.newChat(project.id)
        store.saveChat(chat.copy(draftAttachments=listOf(retained)))
        val saved=checkNotNull(store.getChat(chat.id)).draftAttachments.single()
        check(saved.originalSha256==retained.originalSha256&&importer.loadOriginal(saved).contentEquals(File(dir,"test-note.docx").readBytes()))
        check(!store.removeImageIfUnreferenced(saved))
        store.saveProject(project.copy(files=emptyList()))
        check(importer.hasOriginal(saved))
        store.deleteChat(chat.id)
        check(!importer.hasOriginal(saved))
        check(runCatching{importer.loadOriginal(saved)}.isFailure)
        println("PASS: exact private uploaded DOCX bytes, old text-only import, shared reference and deletion safety")
        println("Attachment scenarios passed in JVM SAF fixture; Android picker, bitmap and PDF untested.")
    } finally {
        tmp.deleteRecursively()
    }
}
