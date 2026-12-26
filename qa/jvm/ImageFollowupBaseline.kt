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
private object Resolver:ContentResolver(){
 override fun getType(uri:Uri):String?=error("No external inputs")
 override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No external inputs")
 override fun openInputStream(uri:Uri):InputStream?=error("No external inputs")
}
fun main(){
 val h=Files.createTempDirectory("spark-image-followup-base").toFile()
 try{
 val ctx=Context(File(h,"nb").apply{mkdirs()},File(h,"cache").apply{mkdirs()},Resolver)
 val store=ChatStore(ctx)
 val settings=ChatSettings(baseUrl="https://image-followup-fixture.invalid/v1",model="fixture",memoryEnabled=false)
 store.saveSettings(settings)
 val png=ByteArrayOutputStream().also{check(ImageIO.write(BufferedImage(5,3,BufferedImage.TYPE_INT_ARGB),"png",it))}.toByteArray()
 val images=GeneratedImageStore(File(ctx.noBackupFilesDir,"lumen_local_v1/generated_images_v1")){b,w,h->ImageIO.read(ByteArrayInputStream(b)).let{it.width==w&&it.height==h}}
 for((original,follow) in listOf("Нарисуй котёнка с плюшевой игрушкой" to "сделай чтобы этих котят было 5")){
 val receipt=images.save(png,ApiCall());val first=ChatMessage("user",original);val second=ChatMessage("assistant","Изображение готово.",generatedImage=receipt)
 val t=store.newChat().copy(messages=listOf(first,second),draft=follow).also(store::saveChat)
 val msg=ChatMessage("user",follow)
 val req=GenerationRequest(t,t.messages+msg,t.title,true,settings,ApiConfig(settings.baseUrl,"synthetic-key"),null,false,"",memoryEndpoint=settings.baseUrl,modelDirectedTools=true,imageSettings=SparkImageSettings(true,SparkImageModel.SUNBURST,true,newLocalId()))
 val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job);val storage=GenerationWorkerStorage(store)
 var chat=0;var picture=0
 GenerationRunner.run(ledger,job,GenerationBackend(save=storage::save,scopeCheck=storage::scopeCheck,readImage={error("No vision upload")},committed={},elapsedMillis=System::currentTimeMillis,
 stream={_,m,_,emit->chat++;check(m.none{it.text.contains("generate_image")});emit("Ordinary chat response; no generator offered.");null},
 generateImage={_,_,_->picture++;error("Unexpected generation")},discardImage=images::discard))
 val done=checkNotNull(ledger.snapshot(t.id));check(!done.busy&&done.failure==null&&chat==1&&picture==0)
 val reopened=checkNotNull(ChatStore(ctx).getChat(t.id));check(reopened.messages.count{it.generatedImage!=null}==1&&reopened.messages[1].generatedImage==receipt&&images.load(receipt).contentEquals(png))
 }
 println("BASELINE: 1 adjacent genuine PNG case, one ordinary chat mock, zero image dispatch, existing PNG bytes and receipt preserved.")
 }finally{h.deleteRecursively()}
}
