package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

private class Fixture(private val dir:File):ContentResolver(){
    override fun getType(uri:Uri):String=if(uri.path.endsWith(".odt"))"application/vnd.oasis.opendocument.text" else "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
    override fun openInputStream(uri:Uri):InputStream=File(dir,uri.path).inputStream()
}
private fun archive(dir:File,name:String,parts:Map<String,String>){
    ZipOutputStream(File(dir,name).outputStream()).use{zip->for((path,xml) in parts){zip.putNextEntry(ZipEntry(path));zip.write(xml.toByteArray());zip.closeEntry()}}
}
fun main(args:Array<String>){
    val dir=File(args.single()).apply{mkdirs()};val importer=AttachmentImporter(Context(dir,dir,Fixture(dir)))
    val ns="http://schemas.openxmlformats.org/spreadsheetml/2006/main";val rel="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    val workbook="<workbook xmlns='$ns' xmlns:r='$rel'><sheets><sheet name='Первый' sheetId='1' r:id='rId2'/><sheet name='Второй' sheetId='2' r:id='rId1'/><sheet name='Пропуск' sheetId='3' r:id='rId3'/></sheets></workbook>"
    val rels="<Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'><Relationship Id='rId1' Type='$rel/worksheet' Target='worksheets/sheet1.xml'/><Relationship Id='rId2' Type='$rel/worksheet' Target='/xl/worksheets/sheet2.xml'/><Relationship Id='rId3' Type='$rel/worksheet' Target='worksheets/sheet3.xml'/></Relationships>"
    fun sheet(cells:String)="<worksheet xmlns='$ns'><sheetData><row r='1'>$cells</row></sheetData></worksheet>"
    archive(dir,"workbook.xlsx",linkedMapOf("xl/worksheets/sheet1.xml" to sheet("<c r='A1'><v>11</v></c>"), "xl/worksheets/sheet2.xml" to sheet("<c r='A1'><f>20+2</f><v>22</v></c>"),"xl/workbook.xml" to workbook,"xl/_rels/workbook.xml.rels" to rels))
    val excel=importer.importFile(Uri("content","workbook.xlsx"),retainOriginal=true)
    println("Workbook extraction: ${excel.text}; truncated=${excel.truncated}")
    check(importer.loadOriginal(excel).contentEquals(File(dir,"workbook.xlsx").readBytes()))
    archive(dir,"unicode.odt",mapOf("content.xml" to "<office:document-content xmlns:office='urn:oasis:names:tc:opendocument:xmlns:office:1.0' xmlns:text='urn:oasis:names:tc:opendocument:xmlns:text:1.0'><office:body><office:text><text:p>"+"x".repeat(63999)+"<text:span>🌙</text:span><text:span>Z</text:span></text:p></office:text></office:body></office:document-content>"))
    val odt=importer.importFile(Uri("content","unicode.odt"))
    println("Clipped ODT ended with post-cut letter: ${odt.text.endsWith('Z')}, length=${odt.text.length}")
    check(excel.truncated&&excel.text.indexOf("Первый") in 0 until excel.text.indexOf("Второй")&&"A1: 22 [сохранённое значение формулы]" in excel.text&&"A1: 11" in excel.text)
    check(odt.truncated&&odt.text=="x".repeat(63999))
    val budget=Class.forName("dev.lumen.chat.AttachmentReadBudget")
    val sample=budget.getMethod("imageSample",Int::class.javaPrimitiveType,Int::class.javaPrimitiveType,Int::class.javaPrimitiveType).invoke(budget.getField("INSTANCE").get(null),3199,3199,1600) as Int
    check(sample==2)
    println("PASS actual workbook order/names, missing relationship partial, cached formula label, original bytes and Unicode exact clip; conservative image sample policy")
    val calls=AtomicInteger();val entered=CountDownLatch(1);val proceed=CountDownLatch(1)
    val resolver=object:ContentResolver(){
        override fun getType(uri:Uri)="text/plain"
        override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
        override fun openInputStream(uri:Uri):InputStream{
            calls.incrementAndGet();entered.countDown();check(proceed.await(5,TimeUnit.SECONDS))
            // Some provider wrappers return zero once from bulk read. The
            // importer must make progress using a single-byte read.
            return object:ByteArrayInputStream("fixture 🌙".toByteArray()){
                var zero=true
                override fun read(b:ByteArray,off:Int,len:Int):Int=if(zero){zero=false;0}else super.read(b,off,len)
            }
        }
    }
    val heavy=AttachmentImporter(Context(dir,dir,resolver));var first:Result<ChatAttachment>?=null;var second:Result<ChatAttachment>?=null
    val active=thread { first=runCatching{heavy.importFile(Uri("content","first.txt"))} }
    check(entered.await(5,TimeUnit.SECONDS));val waiting=CountDownLatch(1)
    val queued=thread { waiting.countDown();second=runCatching{heavy.importFile(Uri("content","second.txt"))} }
    check(waiting.await(5,TimeUnit.SECONDS));queued.interrupt();queued.join(5000);check(second?.isFailure==true&&calls.get()==1)
    proceed.countDown();active.join(5000);check(first?.getOrThrow()?.text=="fixture 🌙")
    check(heavy.importFile(Uri("content","after.txt")).text=="fixture 🌙"&&calls.get()==2)
    println("PASS heavy import single permit: interrupted waiter never opened provider, permit reclaimed after operation; zero-read wrapper preserved all text")
}
