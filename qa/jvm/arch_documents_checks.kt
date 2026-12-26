package dev.lumen.chat
import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

private object NoDocumentResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=null
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
    override fun openInputStream(uri:Uri):InputStream?=null
}
fun main(args:Array<String>){
    val dir=File(args.single())
    for(name in listOf("signature-only.pdf","blank.pdf","empty-text.pdf","missing-xobject.pdf"))check(runCatching{PdfReadback.verify(File(dir,name))}.isFailure){"Undetected malformed/empty PDF: $name"}
    check(PdfReadback.verify(File(dir,"small.pdf"),2)==2)
    check(PdfReadback.verify(File(dir,"large.pdf"),125)==125)
    check(PdfReadback.verify(File(dir,"path.pdf"),1)==1)
    check(runCatching{PdfReadback.verify(File(dir,"small.pdf"),3)}.isFailure)
    verifyPreparedDocument(File(dir,"small.pdf"),ArtifactFormat.PDF,"fixture")
    println("PASS real PDFBox-Android strict parser: valid 2/125 pages and vector-only content; four malformed/empty variants and wrong writer page count rejected")
    val ctx=Context(dir,dir,NoDocumentResolver)
    val original=File(dir,"workspace-artifacts/12345678-1234-1234-1234-123456789012.txt").apply{parentFile.mkdirs();writeText("immutable content 🌙")}
    val exact=original.readBytes();val saved=SavedArtifact(original,"report.txt",ArtifactFormat.TXT)
    val a=ExportStaging.stage(ctx,saved);val b=ExportStaging.stage(ctx,saved);check(a.file!=b.file&&original.readBytes().contentEquals(exact))
    val proof=ExportStaging.proof(ctx,b);check(ExportStaging.restore(ctx,b.file.name,b.format,b.title,proof)==b)
    val destination=ByteArrayOutputStream()
    ExportStaging.commit(ctx,a,openDestination={destination},readDestination={ByteArrayInputStream(destination.toByteArray())})
    check(destination.toByteArray().contentEquals(exact)&&!a.file.exists()&&b.file.exists()&&original.exists())
    val entered=CountDownLatch(1);val proceed=CountDownLatch(1);var outcome:Result<Unit>?=null
    val active=thread { outcome=runCatching{ExportStaging.commit(ctx,b,proof,openDestination={entered.countDown();proceed.await();destination.reset();destination},readDestination={ByteArrayInputStream(destination.toByteArray())})} }
    check(entered.await(5,java.util.concurrent.TimeUnit.SECONDS));check(!ExportStaging.release(ctx,b));check(runCatching{ExportStaging.commit(ctx,b,openDestination={error("duplicate destination opened")},readDestination={null})}.isFailure)
    proceed.countDown();active.join(5000);check(outcome?.isSuccess==true&&!b.file.exists())
    val corrupted=ExportStaging.stage(ctx,saved);corrupted.file.writeBytes(exact.copyOf().apply{this[0]=(this[0].toInt() xor 1).toByte()})
    var opened=false
    check(runCatching{ExportStaging.commit(ctx,corrupted,openDestination={opened=true;ByteArrayOutputStream()},readDestination={null})}.isFailure&&!opened)
    val faulty=ExportStaging.stage(ctx,saved)
    val dropped=object:OutputStream(){override fun write(b:Int){};override fun write(b:ByteArray,off:Int,len:Int){}}
    check(runCatching{ExportStaging.commit(ctx,faulty,openDestination={dropped},readDestination={ByteArrayInputStream(byteArrayOf())})}.isFailure)
    val writeOnly=ExportStaging.stage(ctx,saved);val external=ByteArrayOutputStream()
    check(runCatching{ExportStaging.commit(ctx,writeOnly,openDestination={external},readDestination={null})}.isFailure&&external.toByteArray().contentEquals(exact))
    val work=ExportStaging.stageOwnedStream(ctx,"work.txt",ArtifactFormat.TXT,exact.size.toLong()){ByteArrayInputStream(exact)}
    val workDestination=ByteArrayOutputStream()
    ExportStaging.commit(ctx,work,openDestination={workDestination},readDestination={ByteArrayInputStream(workDestination.toByteArray())})
    check(workDestination.toByteArray().contentEquals(exact))
    check(runCatching{ExportStaging.stageOwnedStream(ctx,"short.txt",ArtifactFormat.TXT,exact.size.toLong()+1){ByteArrayInputStream(exact)}}.isFailure)
    val codeDestination=ByteArrayOutputStream()
    ExportStaging.writeVerifiedBytes(byteArrayOf(),openDestination={codeDestination},readDestination={ByteArrayInputStream(codeDestination.toByteArray())})
    check(runCatching{ExportStaging.writeVerifiedBytes(exact,openDestination={dropped},readDestination={ByteArrayInputStream(byteArrayOf())})}.isFailure)
    check(original.readBytes().contentEquals(exact));println("PASS unique per-picker stages, restoration, concurrent commit/release exclusion, tampered proof blocked before opening URI, dropped writes and write-only provider not falsely successful; original untouched")
}
