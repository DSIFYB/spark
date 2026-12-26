package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.view.View
import java.io.File
import java.nio.file.Files

private object NoThumbExternal:ContentResolver(){
    override fun getType(uri:Uri):String?=error("No external inputs")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No external inputs")
    override fun openInputStream(uri:Uri):java.io.InputStream?=error("No external inputs")
}
private fun waitFor(condition:()->Boolean){
    repeat(400){Handler.drain();if(condition())return;Thread.sleep(10)}
    error("thumbnail worker did not finish")
}
fun main(args:Array<String>){
    val home=Files.createTempDirectory("spark-thumb-lifetime").toFile()
    try{
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoThumbExternal)
        val store=GeneratedImageStore(File(ctx.noBackupFilesDir,"lumen_local_v1/generated_images_v1")){_,_,_->true}
        val bytes=File(args[0]).readBytes();val receipts=List(8){store.save(bytes,ApiCall())}
        val loader=SparkGeneratedImageThumbs(ctx)
        try{
            var failures=0
            val views=receipts.map{SparkGeneratedImageThumb(ctx,it,900,loader){failures++}.apply{attach()}}
            // Scroll through eight same-size cards (each >1 MiB sampled), while
            // all View objects remain attached like an actual ScrollView.
            for((i,view) in views.withIndex()){
                views.forEach{it.viewport=it===view;it.frame()}
                waitFor{view.displayed!=null}
                check(views.count{it.displayed!=null}==1){"Offscreen decoded drawable retained at $i"}
            }
            check(failures==0)
            val last=views.last();val lastBitmap=checkNotNull(last.displayed)
            last.window(View.INVISIBLE);check(last.displayed==null)
            val decodes=BitmapFactory.decodes.get()
            last.window(View.VISIBLE);last.frame();check(last.displayed===lastBitmap&&BitmapFactory.decodes.get()==decodes&&!lastBitmap.recycled)
            last.detach();check(last.displayed==null)
            // Hide before callback: no late completion paints a detached or
            // clipped card; a later return may reuse the verified local cache.
            val first=views.first();first.viewport=true;first.frame();first.viewport=false;first.frame()
            waitFor{BitmapFactory.decodes.get()>decodes}
            check(first.displayed==null)
            first.viewport=true;first.frame();waitFor{first.displayed!=null}
            first.detach();check(first.displayed==null)
            check(views.none{it.displayed!=null})
            println("PASS production thumbnail loader and view on host Android test seams: one visible drawable, offscreen release, bounded reuse, no late hidden completion; device rendering NOT_RUN")
        }finally{loader.close()}
    }finally{home.deleteRecursively()}
}
