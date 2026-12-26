package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.system.measureNanoTime

private object NoReads:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
private fun fixture()=buildString {
    appendLine("# Точный отчёт")
    repeat(220){i->
        appendLine("## Раздел ${i+1}")
        appendLine("Текст отчёта, проверка **выделения**, числа 42 и формулы \\(x^2+2x+1\\). ".repeat(5))
        appendLine("| Факт | Значение |")
        appendLine("| --- | --- |")
        appendLine("| Образец | ${i+1} |")
        appendLine()
    }
}
fun main(){
    val home=Files.createTempDirectory("spark-doc-prep-").toFile()
    try {
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoReads)
        val store=ArtifactStore(ctx);val source=fixture()
        check(source.length in 70_000..200_000)
        fun create():ByteArray {
            val artifact=store.prepare(ArtifactFormat.DOCX,"Отчёт",source,true)
            try {
                check(artifact.title=="Отчёт.docx")
                return ZipFile(artifact.file).use{z->z.getInputStream(z.getEntry("word/document.xml")).readBytes()}
            } finally { artifact.file.delete() }
        }
        val expected=create();val xml=expected.toString(Charsets.UTF_8)
        check("Раздел 220" in xml&&"Образец" in xml&&"<w:tbl>" in xml&&"<m:oMath>" in xml)
        check(create().contentEquals(expected))
        for(bad in listOf("Раздел\u0000","[PAGE_BREAK]\nРаздел","Раздел\n[PAGE_BREAK]","Текст\u000cнеизвестно")){
            check(runCatching{store.prepare(ArtifactFormat.DOCX,"bad",bad,true)}.isFailure)
        }
        val amounts=(1..7).map{measureNanoTime{check(create().contentEquals(expected))}/1_000_000.0}.sorted()
        println("PASS document preparation: ${source.length} chars, complete XML invariant, invalid input rejected, median ${"%.2f".format(java.util.Locale.US,amounts[amounts.size/2])} ms (host JVM, 7 runs)")
        println("XML SHA256="+java.security.MessageDigest.getInstance("SHA-256").digest(expected).joinToString(""){"%02x".format(it.toInt()and 255)})
    } finally { home.deleteRecursively() }
}
