package dev.lumen.chat
import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream

private object NoResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=null
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
    override fun openInputStream(uri:Uri):InputStream?=null
}
fun main(args:Array<String>){
    val dir=File(args.single())
    val invalid=listOf("signature-only.pdf","blank.pdf","empty-text.pdf","missing-xobject.pdf")
    val accepted=invalid.filter{ runCatching{verifyPreparedDocument(File(dir,it),ArtifactFormat.PDF,"fixture")}.isSuccess }
    println("Defective PDF accepted: $accepted")
    val ctx=Context(dir,dir,NoResolver)
    val original=File(dir,"workspace-artifacts/12345678-1234-1234-1234-123456789012.txt").apply{parentFile.mkdirs();writeText("immutable content")}
    val saved=SavedArtifact(original,"report.txt",ArtifactFormat.TXT)
    val stage1=ExportStaging.stage(ctx,saved)
    val stage2=runCatching{ExportStaging.stage(ctx,saved)}
    println("Original cache remains: ${original.exists()}, second picker success: ${stage2.isSuccess}")
    ExportStaging.release(ctx,stage1);stage2.getOrNull()?.let{ExportStaging.release(ctx,it)}
    check(accepted.isEmpty()&&original.exists()&&stage2.isSuccess){"Old behavior loses original/cache and accepts invalid PDF"}
}
