package dev.lumen.chat

import android.content.Context
import java.io.File
import java.io.InputStream
import java.io.Writer

/** Verifies the production importer can link its published PDFBox reflective API. */
fun main() {
    val prefix = "com.tom_roush.pdfbox."
    val currentLoader = Thread.currentThread().contextClassLoader
    fun get(name: String) = Class.forName(prefix + name, false, currentLoader)
    val loader = get("android.PDFBoxResourceLoader")
    val config = get("io.MemoryUsageSetting")
    val doc = get("pdmodel.PDDocument")
    val stripper = get("text.PDFTextStripper")
    val long = Long::class.javaPrimitiveType
    val int = Int::class.javaPrimitiveType
    val symbols = listOf(loader.getMethod("init", Context::class.java),
        config.getMethod("setupMixed", long, long), config.getMethod("setTempDir", File::class.java),
        doc.getMethod("load", InputStream::class.java, config), doc.getMethod("isEncrypted"),
        doc.getMethod("getNumberOfPages"), doc.getMethod("close"), stripper.getConstructor(),
        stripper.getMethod("setEndPage", int), stripper.getMethod("writeText", doc, Writer::class.java))
    check(symbols.size == 10)
    println("PASS: 10 required PDFBox methods/constructor present in dependency; extraction not exercised.")
}
