package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import kotlin.system.measureTimeMillis

private class Sources(private val folder:File):ContentResolver(){
    override fun getType(uri:Uri):String=when(uri.path.substringAfterLast('.')){
        "pdf"->"application/pdf"
        "docx"->"application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "odt"->"application/vnd.oasis.opendocument.text"
        else->"text/plain"
    }
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
    override fun openInputStream(uri:Uri):InputStream=File(folder,uri.path).inputStream()
}
fun main(args:Array<String>){
    val fixtures=File(args.single());val home=File(fixtures,"private").apply{mkdirs()};val context=Context(home,home,Sources(fixtures))
    val importer=AttachmentImporter(context);val access=DocumentAccess(context)
    fun import(name:String)=importer.importFile(Uri("content",name),retainOriginal=true)
    val pdf=import("long.pdf");check(pdf.truncated&&"LATE-LAB-SEVEN-061" !in pdf.text)
    check(access.describe(pdf).kind==DocumentUnitKind.PDF_PAGE&&access.describe(pdf).totalUnits==120)
    var page61:DocumentReadResult?=null
    val readMs=measureTimeMillis{page61=access.read(pdf,61,61)}
    check(page61?.slices?.singleOrNull()?.let{it.unit==61&&"LATE-LAB-SEVEN-061" in it.text&&!it.truncated}==true)
    check("LATE-LAST-114" in access.read(pdf,114,114).slices.single().text)
    var start=1;var calls=0;var hits=emptyList<DocumentHit>();val searchMs=measureTimeMillis{
        while(start>0){val result=access.search(pdf,"LATE-LAB-SEVEN-061",start);calls++;hits=hits+result.hits;check(result.scannedThrough>=start);start=result.nextStart?:0;if(calls>20)error("search continuation did not progress")}
    }
    check(hits.single().unit==61)
    val natural=access.search(pdf,"Лабораторная работа 7",61);check(natural.hits.single().unit==61&&"№ 7" in natural.hits.single().snippet)
    println("PASS PDF preview=${pdf.text.length} chars cannot see p61; direct p61=${readMs}ms; actual p114; full 120-page search=${searchMs}ms in $calls call(s)")
    val bounded=access.read(pdf,1,120);check(bounded.slices.size<=12&&bounded.nextStart==bounded.slices.last().unit+1&&bounded.truncated)
    val common=access.search(pdf,"Контрольная строка документа");check(common.hits.size==20&&common.nextStart==21&&common.scannedThrough==20&&common.truncated)
    val dense=import("dense.pdf");val denseRead=access.read(dense,1,1);check(denseRead.incompleteUnits==listOf(1)&&denseRead.slices.single().truncated&&denseRead.truncated)
    check(access.search(dense,"DENSE-END-MARKER").incompleteUnits==listOf(1))
    val blank=import("blank-prefix.pdf");check(blank.truncated&&blank.text.isBlank());check(access.describe(blank).totalUnits==71)
    val empty=access.read(blank,60,60);check(empty.incompleteUnits==listOf(60)&&empty.slices.single().text.isEmpty())
    check("AFTER-SIXTY-BLANK-PAGES" in access.read(blank,71,71).slices.single().text)
    val docx=import("long.docx");check(docx.truncated&&"DOCX-LATE-LAB-061" !in docx.text)
    val docInfo=access.describe(docx);check(docInfo.kind==DocumentUnitKind.DOCX_PARAGRAPH&&docInfo.totalUnits==120)
    check("DOCX-LATE-LAB-061" in access.read(docx,61,61).slices.single().text)
    check(access.search(docx,"DOCX-LATE-LAST-114").hits.single().unit==114)
    val many=import("many.docx");check(many.truncated&&"MANY-LOGICAL-LATE-1175" !in many.text)
    val logical=access.search(many,"MANY-LOGICAL-LATE-1175")
    check(logical.info.totalUnits==1300&&logical.hits.single().unit==1175&&logical.scannedThrough==1300&&logical.nextStart==null)
    val batch=access.read(many,1000,1300)
    check(batch.slices.size==64&&batch.slices.first().unit==1000&&batch.slices.last().unit==1063&&batch.nextStart==1064&&batch.truncated&&batch.incompleteUnits.isEmpty())
    println("PASS complete local search of 1,300 short DOCX logical units in one operation, 64-unit read exact cursor")
    val txt=import("long.txt");check(txt.truncated&&access.search(txt,"boundary phrase").hits.single().unit==1) // spans exact 4k boundary
    check(access.search(txt,"TEXT-LATE-MARKER").hits.isNotEmpty())
    val odt=import("notes.odt");check(access.describe(odt).kind==DocumentUnitKind.ODT_PARAGRAPH&&access.read(odt,3,3).slices.single().text=="ODT-MARKER")
    val work=importer.importWorkFile(Uri("content","long.docx"));val workFile=File(home,"spark_workspace_v1/source_inputs/${work.id}")
    check(workFile.isFile&&!File(home,"lumen_local_v1/originals/${work.id}").exists())
    val workAccess=DocumentAccess(context,originalLoader={check(it==work);workFile.readBytes()})
    check(workAccess.read(work,61,61).slices.single().text.contains("DOCX-LATE-LAB-061"))
    check(runCatching{access.describe(work)}.isFailure)
    check(runCatching{DocumentAccess(context,{ByteArray(work.sizeBytes.toInt())}).describe(work)}.isFailure)
    check(runCatching{access.describe(docx.copy(originalPath="",originalSha256=""))}.isFailure&&!DocumentAccess.supports(docx.copy(originalPath="")))
    val retained=File(home,"lumen_local_v1/originals/${docx.id}");val original=retained.readBytes()
    retained.writeBytes(original.copyOf().apply{this[0]=(this[0].toInt() xor 1).toByte()});check(runCatching{access.read(docx,61,61)}.isFailure);retained.writeBytes(original)
    val linkHome=File(fixtures,"link-private").apply{mkdirs()};val outside=File(fixtures,"outside").apply{mkdirs()}
    java.nio.file.Files.createSymbolicLink(File(linkHome,"spark_workspace_v1").toPath(),outside.toPath())
    check(runCatching{AttachmentImporter(Context(linkHome,home,Sources(fixtures))).importWorkFile(Uri("content","long.docx"))}.isFailure&&!File(outside,"source_inputs").exists())
    var checked=0;check(runCatching{DocumentAccess(context,cancellationCheck={if(++checked>4)error("cancelled")}).search(pdf,"late")}.isFailure)
    println("PASS DOCX paragraph 61/114, cross-chunk TXT query, ODT logical units, later text after blank PDF preview, Work exact separate source, SHA mismatch/preview-only/symlink rejected, hit continuation, dense page incomplete, cancellation")
}
