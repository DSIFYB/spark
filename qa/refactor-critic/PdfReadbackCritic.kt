package dev.lumen.chat

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

/** Tiny independently assembled PDF: explicit xref offsets, one actual page,
 * one content stream. No Android renderer or external document service. */
private fun samplePdf(file:File,content:String) {
    val stream=content.toByteArray(Charsets.US_ASCII)
    val objects=listOf(
        "<< /Type /Catalog /Pages 2 0 R >>",
        "<< /Type /Pages /Count 1 /Kids [3 0 R] >>",
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>",
        "<< /Length ${stream.size} >>\nstream\n$content\nendstream",
        "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"
    )
    val out=ByteArrayOutputStream()
    fun put(s:String){out.write(s.toByteArray(Charsets.US_ASCII))}
    val offsets=mutableListOf(0)
    put("%PDF-1.4\n")
    for((i,obj) in objects.withIndex()){
        offsets.add(out.size());put("${i+1} 0 obj\n$obj\nendobj\n")
    }
    val xref=out.size()
    put("xref\n0 ${offsets.size}\n0000000000 65535 f \n")
    for(offset in offsets.drop(1))put(String.format(java.util.Locale.ROOT,"%010d 00000 n \n",offset))
    put("trailer\n<< /Size ${offsets.size} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
    file.writeBytes(out.toByteArray())
}

fun main(args:Array<String>){
    val baseline=args.single()=="baseline"
    val dir=Files.createTempDirectory("spark-critic-pdf").toFile()
    try {
        val valid=File(dir,"valid.pdf").also{samplePdf(it,"0 0 1 rg 10 10 30 20 re f")}
        val blank=File(dir,"blank.pdf").also{samplePdf(it,"q Q")}
        val emptyText=File(dir,"empty.pdf").also{samplePdf(it,"BT /F1 12 Tf 10 20 Td () Tj ET")}
        val fake=File(dir,"fake.pdf").apply{writeText("%PDF-1.4\nnot a PDF object\n%%EOF\n")}
        fun verify(file:File):Boolean=runCatching{
            DocumentExportVerification.verify(file,ArtifactFormat.PDF,null /* PAGE_COUNT */)
        }.isSuccess
        check(verify(valid)){"Actually valid filled-page PDF was rejected"}
        if(baseline) {
            check(verify(fake)&&verify(blank)&&verify(emptyText))
            println("BASELINE DEFECT REPRODUCED: superficial PDF signature accepted fake and valid-but-blank structures.")
        }else{
            check(!verify(fake)){"PDF accepted invalid container"}
            check(!verify(blank)){"PDF accepted no-paint page"}
            check(!verify(emptyText)){"PDF accepted empty text as drawn content"}
            println("PASS independently assembled PDF with real painted page; fake/blank/empty-text all rejected")
        }
    } finally {dir.deleteRecursively()}
}
