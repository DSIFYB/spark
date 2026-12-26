package dev.lumen.chat
import android.content.ContentResolver
import android.content.Context
import android.content.res.AssetManager
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.file.Files
private fun makePdf(): ByteArray {
    val sb = StringBuilder("%PDF-1.4\n")
    val stream = "BT /F1 14 Tf 50 700 Td (Lumen PDF test) Tj ET\n"
    val objects = listOf(
        "<< /Type /Catalog /Pages 2 0 R >>",
        "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
        "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
        "<< /Length " + stream.length + " >>\nstream\n" + stream + "endstream"
    )
    val offsets = objects.mapIndexed { i,o ->
        sb.length.also { sb.append("${i+1} 0 obj\n$o\nendobj\n") }
    }
    val start = sb.length
    sb.append("xref\n0 ${objects.size+1}\n0000000000 65535 f \n")
    offsets.forEach { sb.append(it.toString().padStart(10,'0')).append(" 00000 n \n") }
    sb.append("trailer\n<< /Size ${objects.size+1} /Root 1 0 R >>\nstartxref\n$start\n%%EOF\n")
    return sb.toString().toByteArray(Charsets.US_ASCII)
}
fun main(args:Array<String>) {
    val data = makePdf()
    val temp = Files.createTempDirectory("lumen-pdf-smoke").toFile()
    try {
        val cr = object:ContentResolver() {
            override fun getType(uri:Uri)="application/pdf"
            override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor? = null
            override fun openInputStream(uri:Uri):InputStream = ByteArrayInputStream(data)
        }
        val context = Context(temp,temp,cr,AssetManager(File(args.single())))
        val importer = AttachmentImporter(context)
        val result = try { importer.importFile(Uri("content","fixture.pdf")) } catch (e: AttachmentImportException) {
            AttachmentImporter::class.java.getDeclaredMethod("extractPdf", ByteArray::class.java)
                .apply { isAccessible = true }.invoke(importer, data)
            throw e
        }
        check(result.text.contains("Lumen PDF test")) { "Wrong extracted text: " + result.text }
        println("PASS: official Android PDFBox runtime extracts text from synthetic PDF with JVM Android asset/log shims.")
    } finally { temp.deleteRecursively() }
}
