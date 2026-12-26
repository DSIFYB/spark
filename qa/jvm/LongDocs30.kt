package dev.lumen.chat

import com.sun.management.ThreadMXBean
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.lang.management.ManagementFactory
import java.util.zip.ZipFile

private fun source():String=buildString{
    repeat(120){at->
        val n=(at+1).toString().padStart(3,'0')
        if(at>0)appendLine(WorkDocumentText.PAGE_BREAK)
        appendLine(if(at==0)"# Раздел LD$n" else "## Раздел LD$n")
        appendLine()
        appendLine("**Показатели серии LD$n.** Синтетический материал для проверки переноса содержимого.")
        repeat(5){i->appendLine("Наблюдение $i. Условные параметры регистрировали последовательно, при одинаковой температуре и влажности среды.")}
        appendLine()
        appendLine("| Код | Значение, мл | Контроль |")
        appendLine("| :--- | ---: | :---: |")
        appendLine("| LD$n | 1,124 | A |")
        appendLine("| Сверка | 0,325 | B |")
        appendLine()
        appendLine("\\[\\frac{x_1+x_2}{2}=y\\]")
        appendLine("Контрольная метка END$n. Не является фактическим результатом эксперимента.")
    }
}

private class InterruptedDestination:ByteArrayOutputStream(){
    var armed=false
    // Interrupt only after /word/document.xml local header is written, not
    // during the earlier small ZIP parts. Leave destination caller-owned.
    private val marker="word/document.xml".toByteArray()
    private var matched=0
    var closed=false
    override fun write(b:Int){
        super.write(b)
        if(armed)return
        matched=if(b.toByte()==marker[matched])matched+1 else if(b.toByte()==marker[0])1 else 0
        if(matched==marker.size){armed=true;Thread.currentThread().interrupt()}
    }
    override fun write(b:ByteArray,off:Int,len:Int){
        if(armed)super.write(b,off,len) else for(i in off until off+len)write(b[i].toInt() and 255)
    }
    override fun close(){closed=true;super.close()}
}

fun main(args:Array<String>){
    val out=File(args[0]);out.mkdirs();val behavior=args[1]
    val content=source()
    check(content.length<WorkDocumentText.MAX_DOCUMENT_CHARS)
    val plan=DocumentExportPlan.parse(ArtifactFormat.DOCX,content,true)
    val actual=File(out,"long-science.docx")
    actual.outputStream().use{ArtifactEncoding.write(ArtifactFormat.DOCX,content,it,true)}
    DocumentExportVerification.verify(actual,ArtifactFormat.DOCX,plan)
    val expanded=ZipFile(actual).use{it.getEntry("word/document.xml").size}
    println("source=${content.length} chars, main_XML=${expanded} bytes, DOCX=${actual.length()} bytes")
    val bean=ManagementFactory.getThreadMXBean() as? ThreadMXBean
    if(bean?.isThreadAllocatedMemorySupported==true){
        bean.isThreadAllocatedMemoryEnabled=true
        val sink=object:OutputStream(){override fun write(b:Int){};override fun write(b:ByteArray,off:Int,len:Int){}}
        repeat(5){StructuredDocx.write(plan,sink)}
        val values=LongArray(8){
            val before=bean.getCurrentThreadAllocatedBytes()
            StructuredDocx.write(plan,sink)
            bean.getCurrentThreadAllocatedBytes()-before
        }.sorted()
        println("writer_alloc_median=${values[values.size/2]}")
    }
    val interrupted=InterruptedDestination()
    val writer=try{runCatching{StructuredDocx.write(plan,interrupted)}}finally{check(Thread.interrupted())}
    check(interrupted.armed&&!interrupted.closed)
    Thread.currentThread().interrupt()
    val verify=try{runCatching{DocumentExportVerification.verify(actual,ArtifactFormat.DOCX,plan)}}finally{check(Thread.interrupted())}
    if(behavior=="baseline"){
        check(writer.isSuccess&&verify.isSuccess){"The released baseline no longer reproduces neglected interruption"}
        println("REPRO baseline continued writer and verifier despite interrupt")
    }else{
        check(writer.exceptionOrNull()?.message=="Экспорт остановлен"){writer.exceptionOrNull().toString()}
        check(verify.exceptionOrNull()?.message=="Проверка экспорта остановлена"){verify.exceptionOrNull().toString()}
        println("PASS writer interruption after main ZIP entry opened, verifier interruption, destination preserved")
    }
}
