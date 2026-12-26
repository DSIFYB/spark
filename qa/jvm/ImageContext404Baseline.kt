package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import javax.imageio.ImageIO

private object ContextBaselineResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("No external inputs")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No external inputs")
    override fun openInputStream(uri:Uri):InputStream?=error("No external inputs")
}
fun main(){
    val dir=Files.createTempDirectory("spark-image-context-404").toFile()
    try{
        val ctx=Context(File(dir,"nb").apply{mkdirs()},File(dir,"cache").apply{mkdirs()},ContextBaselineResolver)
        val store=ChatStore(ctx)
        val settings=ChatSettings(baseUrl="https://image-context-fixture.invalid/v1",model="fixture",memoryEnabled=false)
        store.saveSettings(settings)
        val png=ByteArrayOutputStream().also{check(ImageIO.write(BufferedImage(5,3,BufferedImage.TYPE_INT_ARGB),"png",it))}.toByteArray()
        val images=GeneratedImageStore(File(ctx.noBackupFilesDir,"lumen_local_v1/generated_images_v1")){b,w,h->ImageIO.read(ByteArrayInputStream(b)).let{it.width==w&&it.height==h}}
        val choice=SparkImageSettings(true,SparkImageModel.SUNBURST,true,newLocalId())
        val original="Нарисуй троих котят на зелёном диване рядом с плюшевой игрушкой"
        val change="оставь всё так же, но пусть они будут в шляпах"
        val retry="нарисуй, оставь так же но чтобы были в шляпах"
        val prior=images.save(png,ApiCall())
        var thread=store.newChat().copy(messages=listOf(ChatMessage("user",original),ChatMessage("assistant","Изображение готово.",generatedImage=prior))).also(store::saveChat)
        val sent=mutableListOf<String>();var models=0
        for((i,text) in listOf(change,retry).withIndex()){
            thread=thread.copy(draft=text).also(store::saveChat)
            val req=GenerationRequest(thread,thread.messages+ChatMessage("user",text),thread.title,true,settings,ApiConfig(settings.baseUrl,"synthetic-key"),null,false,"",memoryEndpoint=settings.baseUrl,modelDirectedTools=true,imageSettings=choice)
            val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job);val storage=GenerationWorkerStorage(store)
            GenerationRunner.run(ledger,job,GenerationBackend(save=storage::save,scopeCheck=storage::scopeCheck,readImage={error("Vision upload")},committed={},elapsedMillis=System::currentTimeMillis,
                stream={_,wire,_,emit->models++;val offered=wire.any{it.role=="system"&&"generate_image" in it.text};check(offered==(i==1));emit(if(offered)ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.GenerateImage) else "Готово — котята теперь в шляпах.");null},
                generateImage={_,brief,call->sent.add(brief);images.save(png,call)},discardImage=images::discard,
                confirmImageReference={target,call->confirmImageFollowup(req,store,images,target,call)},generateImageVariant={_,_,_,_->error("Unexpected variant") }))
            val done=checkNotNull(ledger.snapshot(thread.id));check(done.failure==null)
            thread=checkNotNull(ChatStore(ctx).getChat(thread.id))
            if(i==0){check(sent.isEmpty()&&thread.messages.last().generatedImage==null&&thread.messages.last().text.startsWith("Готово"))}
        }
        check(models==2&&sent.size==1&&"троих котят" !in sent.single()&&"зелёном диване" !in sent.single()&&"плюшевой игрушкой" !in sent.single())
        check(images.load(prior).contentEquals(png)&&thread.messages[1].generatedImage==prior)
        println("BASE 4.0.4: first contextual request = 1 Chat, 0 image POST, false plain success; draw-prefix retry = 1 Chat, 1 generation but prompt lacks original scene/count/object. Exact prior PNG remains.")
    }finally{check(dir.deleteRecursively())}
}
