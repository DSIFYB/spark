package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.system.measureNanoTime

private val mimeDocx="application/vnd.openxmlformats-officedocument.wordprocessingml.document"
private val mimeOdt="application/vnd.oasis.opendocument.text"
private val uuidA="00000000-0000-4000-8000-000000000001"
private val uuidB="00000000-0000-4000-8000-000000000002"
private val resolver=object:ContentResolver(){
    override fun getType(uri:Uri):String?=null
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
    override fun openInputStream(uri:Uri):InputStream?=null
}
private fun attachment(bytes:ByteArray,name:String="sample.txt",mime:String="text/plain",id:String=uuidA)=
    ChatAttachment(id,name,mime,bytes.size.toLong(),originalPath=id,
        originalSha256=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt()and 255)})
private fun zip(entry:String,source:String):ByteArray=ByteArrayOutputStream().also{out->
    ZipOutputStream(out).use{z->z.putNextEntry(ZipEntry(entry));z.write(source.toByteArray());z.closeEntry()}
}.toByteArray()
private fun cache(access:DocumentAccess):Any?=access.javaClass.getDeclaredField("cachedText").also{it.isAccessible=true}.get(access)
private fun checkExact(cacheExpected:Boolean,ctx:Context,data:ByteArray,a:ChatAttachment,word:String){
    var loads=0;var original=data;var canceled=false;var unavailable=false;var cancelLoaded=false
    val access=DocumentAccess(ctx,originalLoader={
        loads++;if(unavailable)error("Missing original")
        if(cancelLoaded)canceled=true
        original
    },cancellationCheck={if(canceled)throw CancellationException("Synthetic cancellation")})
    val info=access.describe(a);check(info.totalUnits>=2)
    val hit=if(cacheExpected)checkNotNull(cache(access)) else null
    val first=access.read(a,1,1);check(first.slices.single().text.contains(word))
    val search=access.search(a,word);check(search.hits.any{it.snippet.contains(word)})
    if(cacheExpected)check(cache(access)===hit)
    check(loads==3)
    // Reject same-length replacement even after a warmed cache hit.
    original=data.copyOf().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()}
    check(runCatching{access.read(a,1,1)}.isFailure&&loads==4)
    if(cacheExpected)check(cache(access)==null)
    original=data;check(access.read(a,1,1)==first);check(loads==5)
    val replacement=if(cacheExpected)checkNotNull(cache(access))else null
    unavailable=true
    check(runCatching{access.describe(a)}.isFailure&&loads==6)
    if(cacheExpected)check(cache(access)==null)
    unavailable=false;check(access.describe(a)==info)
    if(cacheExpected)check(cache(access)!==replacement)
    val beforeOther=if(cacheExpected)cache(access)else null
    check(access.read(a.copy(id=uuidB,originalPath=uuidB),1,1)==first)
    if(cacheExpected)check(cache(access)!==beforeOther)
    val beforeCancel=loads
    canceled=true
    check(runCatching{access.describe(a)}.exceptionOrNull() is CancellationException&&loads==beforeCancel)
    canceled=false
    cancelLoaded=true
    check(runCatching{access.describe(a)}.exceptionOrNull() is CancellationException&&loads==beforeCancel+1)
    if(cacheExpected)check(cache(access)==null)
    canceled=false;cancelLoaded=false
    check(access.describe(a)==info)
    // Reader from another scope must perform its own loading and parse.
    val independent=DocumentAccess(ctx,originalLoader={data})
    if(cacheExpected)check(cache(independent)==null)
    check(independent.describe(a)==info)
    if(cacheExpected)check(cache(independent)!==cache(access))
}
private fun timings(ctx:Context,label:String,data:ByteArray,a:ChatAttachment,word:String){
    val access=DocumentAccess(ctx,originalLoader={data})
    fun measure(stage:String,block:()->Unit){
        repeat(2){block()};val ms=List(5){measureNanoTime(block)/1e6}.sorted()[2]
        println("TIMING $label bytes=${data.size} $stage median_host_ms=${"%.3f".format(java.util.Locale.ROOT,ms)}")
    }
    access.describe(a)
    measure("describe"){check(access.describe(a).totalUnits>0)}
    measure("read"){check(access.read(a,1,1).slices.single().text.contains(word))}
    measure("search"){check(access.search(a,word).hits.isNotEmpty())}
}
fun main(args:Array<String>){
    val cacheExpected=args[0]=="candidate";val xml=args.getOrNull(1)=="xml"
    val home=Files.createTempDirectory("spark-cache-qa").toFile()
    try {
        val ctx=Context(home,File(home,"cache").apply{mkdirs()},resolver)
        val line="Наблюдение QUIZ_AUDIT: независимое измерение, 1.23 и символ 🌙.\n"
        val text=line.repeat(50_000).toByteArray();val a=attachment(text)
        checkExact(cacheExpected,ctx,text,a,"QUIZ_AUDIT");timings(ctx,"TXT",text,a,"QUIZ_AUDIT")
        val oversize=("x".repeat(4_000_001)).toByteArray()
        val oversized=DocumentAccess(ctx,originalLoader={oversize})
        check(oversized.describe(attachment(oversize)).totalUnits>1000)
        if(cacheExpected)check(cache(oversized)==null)
        val scoped=DocumentAccess(ctx,originalLoader={text})
        check(scoped.describe(a).totalUnits>1)
        if(cacheExpected){
            check(cache(scoped)!=null)
            val badPdf=a.copy(name="sample.pdf",mime="application/pdf")
            check(runCatching{scoped.describe(badPdf)}.isFailure)
            check(cache(scoped)==null)
        }
        // Chat's actual local loader (not the injected Work-style path):
        // file bytes are reread through AttachmentImporter on every hit.
        val diskSource=File(home,"lumen_local_v1/originals/${a.id}")
        check(checkNotNull(diskSource.parentFile).mkdirs());diskSource.writeBytes(text)
        val local=DocumentAccess(ctx)
        check(local.describe(a).totalUnits>1)
        val localHit=if(cacheExpected)checkNotNull(cache(local))else null
        check(local.read(a,1,1).slices.single().text.contains("QUIZ_AUDIT"))
        if(cacheExpected)check(cache(local)===localHit)
        val corruption=text.copyOf().also{it[0]=(it[0].toInt() xor 1).toByte()}
        diskSource.writeBytes(corruption)
        check(runCatching{local.read(a,1,1)}.isFailure)
        if(cacheExpected)check(cache(local)==null)
        diskSource.writeBytes(text);check(local.describe(a).totalUnits>1)
        check(diskSource.delete());check(runCatching{local.search(a,"QUIZ_AUDIT")}.isFailure)
        if(cacheExpected)check(cache(local)==null)
        println("PASS Chat's actual persisted-original loader: warmed cache cannot bypass same-size corruption or deletion")
        println("PASS TXT bounded retention, same identity reuse, exact SHA every hit, deletion/tamper/scope/cancellation, oversized non-cache")
        if(xml){
            val w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
            val o="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
            val p="Текст DOC_AUDIT с данными, число 42."
            val docx=zip("word/document.xml","<w:document xmlns:w=\"$w\"><w:body>"+("<w:p><w:r><w:t>$p</w:t></w:r></w:p>").repeat(5_000)+"</w:body></w:document>")
            val odt=zip("content.xml","<r xmlns:t=\"$o\">"+("<t:p>$p</t:p>").repeat(5_000)+"</r>")
            for((data,source) in listOf(docx to attachment(docx,"manual.docx",mimeDocx),odt to attachment(odt,"manual.odt",mimeOdt))){
                checkExact(cacheExpected,ctx,data,source,"DOC_AUDIT")
                timings(ctx,source.name,data,source,"DOC_AUDIT")
            }
            println("PASS DOCX + ODT bounded cache uses actual ZIP/XML extraction; exact identity, tamper, missing original and cancellation checks")
        }
    }finally{home.deleteRecursively()}
}
