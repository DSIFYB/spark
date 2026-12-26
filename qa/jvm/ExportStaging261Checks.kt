package dev.lumen.chat

import android.content.Context
import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Actual temporary file lifecycles against the production staging code.
 * Context/content resolver are host stubs; no Android SAF picker is executed. */
fun main(){
    val temp=kotlin.io.path.createTempDirectory("spark-export-staging").toFile()
    try{
        val context=Context(File(temp,"private").apply{mkdirs()},File(temp,"cache").apply{mkdirs()},object:ContentResolver(){
            override fun getType(uri:Uri):String?=null
            override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
            override fun openInputStream(uri:Uri):InputStream?=null
        })
        val original=ArtifactStore(context).prepare(ArtifactFormat.TXT,"report","Привет, Spark")
        val byteCopy=original.file.readBytes()
        val pending=ExportStaging.stage(context,original)
        check(!original.file.exists()&&pending.file.isFile&&pending.file.readBytes().contentEquals(byteCopy))
        check(pending.file.parentFile==File(context.noBackupFilesDir,"workspace-export-staging"))
        // Another chat preparing its own file after the old one-hour GC
        // threshold must not invalidate an active picker.
        pending.file.setLastModified(System.currentTimeMillis()-TimeUnit.DAYS.toMillis(8))
        val next=ArtifactStore(context).prepare(ArtifactFormat.TXT,"next","Следующий файл")
        val nextStage=ExportStaging.stage(context,next)
        check(pending.file.isFile&&pending.file.readBytes().contentEquals(byteCopy))
        val restored=ExportStaging.restore(context,pending.file.name,pending.format,pending.title)
        check(restored==pending)
        check(ExportStaging.release(context,pending)&&!pending.file.exists())
        check(nextStage.file.isFile)
        println("PASS active staged file survives other generation and stale-cache threshold, exact restore and release")
        // A pre-upgrade picker may still have the exact legacy name in cache.
        val legacy=ArtifactStore(context).prepare(ArtifactFormat.MD,"notes","# Данные")
        val migrated=ExportStaging.restore(context,legacy.file.name,legacy.format,legacy.title)
            ?:error("legacy staging missing")
        check(!legacy.file.exists()&&migrated.file.readText()=="# Данные")
        check(ExportStaging.restore(context,migrated.file.name,ArtifactFormat.TXT,"bad")==null)
        check(ExportStaging.restore(context,"../foreign.txt",ArtifactFormat.TXT,"bad")==null)
        val dir=nextStage.file.parentFile
        val oldOrphan=File(dir,UUID.randomUUID().toString()+".txt").apply{writeText("orphan");setLastModified(System.currentTimeMillis()-TimeUnit.DAYS.toMillis(8))}
        val unrelated=File(dir,"not-an-app-cache-file.txt").apply{writeText("preserve");setLastModified(System.currentTimeMillis()-TimeUnit.DAYS.toMillis(8))}
        val another=ExportStaging.stage(context,ArtifactStore(context).prepare(ArtifactFormat.TXT,"another","Good"))
        check(!oldOrphan.exists()&&unrelated.readText()=="preserve")
        check(ExportStaging.release(context,another))
        check(ExportStaging.release(context,nextStage))
        check(ExportStaging.release(context,migrated))
        // Source and unrelated files may not be touched by a forged picker release.
        val untouched=File(temp,"private-original.txt").apply{writeText("original")}
        check(!ExportStaging.release(context,SavedArtifact(untouched,"original.txt",ArtifactFormat.TXT)))
        check(untouched.readText()=="original")
        val cacheDir=File(context.cacheDir,"workspace-artifacts")
        val unrelatedCache=File(cacheDir,"old-original.txt").apply{writeText("keep");setLastModified(System.currentTimeMillis()-TimeUnit.DAYS.toMillis(8))}
        val concurrentSource=ArtifactStore(context).prepare(ArtifactFormat.TXT,"concurrent","bounded")
        check(unrelatedCache.readText()=="keep")
        val pool=java.util.concurrent.Executors.newFixedThreadPool(2)
        val gate=java.util.concurrent.CountDownLatch(1)
        try{
            val results=(1..2).map{pool.submit<SavedArtifact?>{gate.await();runCatching{ExportStaging.stage(context,concurrentSource)}.getOrNull()}}
            gate.countDown()
            val one=results.map{it.get(5,TimeUnit.SECONDS)}.filterNotNull().single()
            check(one.file.readText()=="bounded"&&!concurrentSource.file.exists())
            check(ExportStaging.release(context,one))
        }finally{pool.shutdownNow()}
        check(ArtifactEncoding.filename("",ArtifactFormat.TXT)=="Документ Spark.txt")
        check(ArtifactEncoding.filename("Отчёт.DOCX",ArtifactFormat.DOCX)=="Отчёт.docx")
        val longName=ArtifactEncoding.filename("a".repeat(95)+"😀",ArtifactFormat.PDF)
        check(longName=="a".repeat(95)+".pdf")
        check(ArtifactEncoding.filename("a\uD800b",ArtifactFormat.TXT)=="a_b.txt")
        check(WorkspaceText.safePrefix("a😀b",2)=="a")
        check(WorkspaceText.safePrefix("a😀b",3)=="a😀")
        check(WorkspaceText.validUnicode("текст\n😀"))
        check(!WorkspaceText.validUnicode("a\uD800b"))
        val sel=checkNotNull(WorkspaceText.capture("abc",1,2,1))
        check(WorkspaceText.apply("abc",1,sel,"\uD800")==null)
        check(WorkspaceText.apply("abc",1,sel,"")=="ac")
        println("PASS legacy exact-file migration, format/path isolation, orphan-only cleanup, concurrent stage claim, no unrelated file deletion and safe Unicode/name")
    }finally{temp.deleteRecursively()}
}
