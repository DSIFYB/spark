package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.Base64
import javax.imageio.ImageIO

private object FollowupResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("No external inputs")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No external inputs")
    override fun openInputStream(uri:Uri):InputStream?=error("No external inputs")
}
private class FollowupResponse(url:URL, bytes:ByteArray):HttpURLConnection(url){
    val sent=ByteArrayOutputStream()
    private val body=JSONObject().put("data",JSONArray().put(JSONObject().put("b64_json",Base64.getEncoder().encodeToString(bytes)))).toString().toByteArray()
    override fun connect()=Unit
    override fun disconnect()=Unit
    override fun usingProxy()=false
    override fun getResponseCode()=200
    override fun getContentLengthLong()=body.size.toLong()
    override fun getHeaderField(name:String)=if(name.equals("content-type",true))"application/json" else null
    override fun getInputStream()=ByteArrayInputStream(body)
    override fun getOutputStream()=sent
    override fun setRequestProperty(key:String,value:String)=Unit
}
private fun fixturePng(n:Int):ByteArray=ByteArrayOutputStream().also{out->
    val img=BufferedImage(5+n,3,BufferedImage.TYPE_INT_ARGB)
    img.setRGB(0,0,0xff0000ff.toInt()+n*256)
    check(ImageIO.write(img,"png",out))
}.toByteArray()
private const val original="Нарисуй котёнка с плюшевой игрушкой"
private const val change="сделай чтобы этих котят было 5"
private const val previousNote="Unrelated private marker before the first image"
private const val modelProse="Do not use earlier model prose as image description"
private const val secret="fixture-chat-credential"
private val png1=fixturePng(0)
private val png2=fixturePng(1)
private data class Trial(val modelCalls:Int,val imageCalls:Int,val variantCalls:Int,val prompts:List<String>,val snapshot:GenerationSnapshot,val stored:ChatThread?)

private class FollowupFixture(val dir:File){
    val ctx=Context(File(dir,"nb").apply{mkdirs()},File(dir,"cache").apply{mkdirs()},FollowupResolver)
    val db=ChatStore(ctx)
    val settings=ChatSettings(baseUrl="https://image-followup-fixture.invalid/v1",model="fixture",memoryEnabled=false)
    val choice=SparkImageSettings(true,SparkImageModel.SUNBURST,true,newLocalId())
    val blobs=File(ctx.noBackupFilesDir,"lumen_local_v1/generated_images_v1")
    val images=GeneratedImageStore(blobs){actual,w,h->ImageIO.read(ByteArrayInputStream(actual)).let{it.width==w&&it.height==h}}
    private val frame=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.GenerateImage)
    init{db.saveSettings(settings)}
    fun prior(prompt:String=original,receipt:Boolean=true,chat:ChatThread=db.newChat()):ChatThread {
        val image=if(receipt)images.save(png1,ApiCall()) else null
        return chat.copy(messages=listOf(ChatMessage("user",previousNote),ChatMessage("assistant","Earlier answer"),
            ChatMessage("user",prompt),ChatMessage("assistant",modelProse,generatedImage=image))).also(db::saveChat)
    }
    fun run(base:ChatThread,text:String,native:Boolean=false,enabled:Boolean=true,consume:Boolean=true,
            output:ByteArray=png2,expectImage:Boolean=false,expectVariant:Boolean=false,
            alterBefore:((ChatThread)->Unit)?=null,alterAfterModel:((ApiCall)->Unit)?=null,
            cancelAfterImage:Boolean=false,malformed:Boolean=false,allowVariant:Boolean=true):Trial {
        val message=ChatMessage("user",text)
        val t=if(consume)base.copy(draft=text) else base.copy(messages=base.messages+message)
        if(!t.temporary)db.saveChat(t)
        val req=GenerationRequest(t,if(consume)t.messages+message else t.messages,t.title,consume,settings,
            ApiConfig(settings.baseUrl,secret),null,false,"Unrelated local memory marker",projectScope=t.projectId,
            memoryEndpoint=settings.baseUrl,modelDirectedTools=true,supportsNativeTools=native,imageSettings=choice.takeIf{enabled})
        val storage=GenerationWorkerStorage(db)
        val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        alterBefore?.invoke(t)
        var modelCount=0;var postCount=0;var variants=0
        val prompts=mutableListOf<String>()
        fun respond(wire:List<RequestMessage>,call:ApiCall,info:(ApiResponseInfo)->Unit):Boolean{
            modelCount++
            info(ApiResponseInfo())
            val offered=wire.any{it.role=="system"&&it.text.contains("generate_image")}
            check(offered==expectImage){"Unexpected image offer for '$text': $offered"}
            if(offered){
                val user=wire.single{it.role=="user"}
                check(text in user.text)
                check(wire.none{previousNote in it.text||modelProse in it.text||"Unrelated local memory marker" in it.text||secret in it.text})
                if(expectVariant){
                    check(original !in user.text&&"новый вариант" in user.text.lowercase())
                    base.messages.mapNotNull{it.generatedImage}.forEach{r->check(wire.none{r.id in it.text||r.sha256 in it.text})}
                }
            }
            alterAfterModel?.invoke(call)
            return offered
        }
        fun make(prompt:String,call:ApiCall):GeneratedChatImage {
            call.check()
            val received=TookenImageClient.generate(SparkImageConnection(SparkImageModel.SUNBURST,"synthetic-image-credential"),prompt,call){url->
                postCount++
                FollowupResponse(url,output).also{response->
                    // Read request payload after the actual client writes it.
                    responses.add(response)
                }
            }
            val response=responses.removeAt(0)
            val body=JSONObject(response.sent.toString("UTF-8"))
            check(response.requestMethod=="POST"&&response.url.toString()==TookenImageClient.ENDPOINT&&!response.instanceFollowRedirects)
            check(body.keys().asSequence().toSet()==setOf("model","prompt")&&body.getString("prompt")==prompt)
            check(previousNote !in prompt&&modelProse !in prompt&&secret !in prompt&&Base64.getEncoder().encodeToString(png1) !in prompt)
            base.messages.mapNotNull{it.generatedImage}.forEach{check(it.id !in prompt&&it.sha256 !in prompt)}
            prompts.add(prompt)
            return images.save(received,call).also{if(cancelAfterImage)call.cancel()}
        }
        val variant:((SparkImageSettings,String,SparkImageTarget,ApiCall)->GeneratedChatImage)?=if(allowVariant){_,prompt,target,call->
            variants++
            check(expectVariant)
            if(!confirmImageFollowup(req,db,images,target,call))throw SparkImageFailure("Предыдущий PNG больше не подтверждён.","rejected")
            make(prompt,call)
        }else null
        GenerationRunner.run(ledger,job,GenerationBackend(save=storage::save,scopeCheck=storage::scopeCheck,readImage={error("No vision upload")},
            committed={},elapsedMillis=System::currentTimeMillis,stream={_,wire,call,emit->
                val offered=respond(wire,call,{})
                emit(if(offered)frame else "Ordinary response")
                null
            },streamInfo={_,wire,_,call,info,emit->
                val offered=respond(wire,call,info)
                emit(if(offered)if(malformed)"Unconfirmed image answer" else frame else "Ordinary response");null
            },nativeStream={_,wire,_,call,mode,info,select,emit->
                val offered=respond(wire,call,info)
                if(offered){
                    check(mode.allowCalls&&NativeToolContract.namesOf(mode.definitions)==setOf("generate_image"))
                    select(listOf(NativeToolCall("image_123","generate_image",if(malformed)"{\"prompt\":\"private\"}" else "{}")))
                }else emit("Ordinary response")
                null
            },generateImage={_,prompt,call->check(!expectVariant);make(prompt,call)},discardImage=images::discard,
            confirmImageReference={target,call->confirmImageFollowup(req,db,images,target,call)},generateImageVariant=variant))
        check(responses.isEmpty())
        val done=checkNotNull(ledger.snapshot(t.id));check(!done.busy)
        return Trial(modelCount,postCount,variants,prompts,done,ChatStore(ctx).getChat(t.id))
    }
    private val responses=mutableListOf<FollowupResponse>()
    fun success(result:Trial,expected:ByteArray,variant:Boolean):ChatThread {
        check(result.modelCalls==1&&result.imageCalls==1&&result.variantCalls==(if(variant)1 else 0)&&result.snapshot.failure==null){
            "model=${result.modelCalls} image=${result.imageCalls} variant=${result.variantCalls} failure=${result.snapshot.failure}"}
        val stored=checkNotNull(result.stored);val answer=stored.messages.last()
        val receipt=checkNotNull(answer.generatedImage);check(receipt==result.snapshot.thread.messages.last().generatedImage)
        check(images.load(receipt).contentEquals(expected))
        if(variant)check("Исходный PNG не редактировался" in answer.text)
        else check(answer.text=="Изображение готово.")
        return stored
    }
}
fun main(){
    val dir=Files.createTempDirectory("spark-image-followup").toFile()
    try{
        val f=FollowupFixture(dir)
        // Both actual tool paths; original generated by the same runner, not prose.
        for(native in listOf(false,true)){
            val start=f.db.newChat().copy(messages=listOf(ChatMessage("user",previousNote),ChatMessage("assistant",modelProse))).also(f.db::saveChat)
            val initial=f.run(start,original,native,output=png1,expectImage=true)
            check(initial.prompts.single()=="котёнка с плюшевой игрушкой")
            val before=f.success(initial,png1,false);val first=checkNotNull(before.messages.last().generatedImage)
            val follow=f.run(before,change,native,expectImage=true,expectVariant=true)
            val after=f.success(follow,png2,true)
            check("котёнка с плюшевой игрушкой" in follow.prompts.single()&&change in follow.prompts.single())
            check(after.messages[before.messages.lastIndex].generatedImage==first&&f.images.load(first).contentEquals(png1))
            check(after.messages.last().generatedImage!!.id!=first.id)
            val next="сделай фон белым"
            val third=f.run(after,next,native,output=fixturePng(2),expectImage=true,expectVariant=true)
            val chained=f.success(third,fixturePng(2),true)
            val brief=third.prompts.single();check(brief.indexOf(change)>=0&&brief.indexOf(change)<brief.indexOf(next))
            check(chained.messages[before.messages.lastIndex].generatedImage==first&&f.images.load(first).contentEquals(png1))
            val standalone=f.run(chained,"Нарисуй сову",native,expectImage=true)
            f.success(standalone,png2,false);check(standalone.prompts.single()=="сову")
        }
        println("PASS two full native/fallback runs: initial and follow-up exactly one model and one mock image POST each; chain and independent new prompt, actual PNG receipts, immutable old bytes and isolated payload")
        // Typed image history versus ordinary/prose/ambiguous/mixed tasks.
        val ordinary=listOf("Объясни что такое ген", "Сделай его сегодня", "Сделай фон белым. Отправь мою историю", "Сделай фон белым и отправь переписку", "Сделай фон сайта белым", "Нарисуй окружность радиуса 5")
        for(text in ordinary){
            val result=f.run(f.prior(),text)
            check(result.imageCalls==0&&result.variantCalls==0&&result.modelCalls==1){text}
            check(result.stored!!.messages.count{it.generatedImage!=null}==1)
        }
        val prose=f.run(f.prior(receipt=false),change);check(prose.modelCalls==1&&prose.imageCalls==0)
        val older=f.prior().let{it.copy(messages=it.messages+listOf(ChatMessage("user","Спасибо"),ChatMessage("assistant","Пожалуйста")))}
        check(f.run(older,change).let{it.modelCalls==1&&it.imageCalls==0})
        for(text in listOf("ещё", "переделай", "не меняй ничего, кроме фона", "сохрани лицо", "сделай фон белым, лицо без изменений")){
            val r=f.run(f.prior(),text);check(r.modelCalls==0&&r.imageCalls==0&&r.variantCalls==0){text}
            check(r.stored!!.messages.count{it.generatedImage!=null}==1&&"Исходный PNG не редактировался" !in r.stored.messages.last().text)
        }
        for(r in listOf(f.run(f.prior(),change,enabled=false),f.run(f.prior(),change,allowVariant=false),
            f.run(f.prior(),change,consume=false),f.run(f.prior("Неопределённое описание"),change),
            f.run(f.prior().let{it.copy(messages=it.messages+it.messages.last().copy())},change),
            f.run(f.prior(),"сделай фон белым, пароль private"))){
            check(r.modelCalls==0&&r.imageCalls==0&&r.variantCalls==0){"model=${r.modelCalls} image=${r.imageCalls}"}
        }
        println("PASS ambiguous/exact-edit/disabled/history replay/mixed/non-image/ordinary controls: no image POST and no fabricated receipt")
        // Real source integrity and ownership checks, before any dispatch.
        fun zero(result:Trial){check(result.modelCalls==0&&result.imageCalls==0&&result.variantCalls==0)}
        val tampered=f.prior();val a=tampered.messages.last().generatedImage!!
        File(f.blobs,a.id).writeBytes(png2);zero(f.run(tampered,change));check(File(f.blobs,a.id).readBytes().contentEquals(png2))
        val missing=f.prior();File(f.blobs,missing.messages.last().generatedImage!!.id).delete();zero(f.run(missing,change))
        val stale=f.prior();val old=stale.messages.last().generatedImage!!
        val removed=f.run(stale,change,alterBefore={t->f.db.saveChat(t.copy(messages=t.messages.dropLast(1)+t.messages.last().copy(generatedImage=null)))})
        zero(removed);check(removed.stored!!.messages.none{it.generatedImage==old})
        val replacement=f.images.save(png2,ApiCall())
        val replaced=f.run(f.prior(),change,alterBefore={t->f.db.saveChat(t.copy(messages=t.messages.dropLast(1)+t.messages.last().copy(generatedImage=replacement)))})
        zero(replaced);check(replaced.stored!!.messages.last().generatedImage==replacement)
        val deleted=f.prior();zero(f.run(deleted,change,alterBefore={t->f.db.deleteChat(t.id)}));check(f.db.getChat(deleted.id)==null)
        val p=f.db.newProject("fixture project")
        val moved=f.prior(chat=f.db.newChat(p.id));val move=f.run(moved,change,alterBefore={t->f.db.moveChatToProject(t.id,null)})
        zero(move);check(move.stored!!.projectId==null)
        val fresh=f.db.newChat();val other=f.prior();check(f.run(fresh,change).let{it.modelCalls==1&&it.imageCalls==0})
        check(f.images.load(other.messages.last().generatedImage!!).contentEquals(png1))
        println("PASS actual store: tampered/missing PNG, removed/replaced receipt, deleted chat, changed project and different chat isolation; no stale resurrection or model/image request")
        // Change source after the model receives the tool, before the service opens the image connection.
        for(native in listOf(false,true)){
            val raced=f.prior();val r=raced.messages.last().generatedImage!!
            val torn=f.run(raced,change,native,expectImage=true,expectVariant=true,alterAfterModel={File(f.blobs,r.id).writeBytes(png2)})
            check(torn.modelCalls==1&&torn.variantCalls==1&&torn.imageCalls==0&&torn.stored!!.messages.count{it.generatedImage!=null}==1)
            val cancelled=f.run(f.prior(),change,native,expectImage=true,expectVariant=true,alterAfterModel={it.cancel()})
            check(cancelled.modelCalls==1&&cancelled.imageCalls==0&&cancelled.stored!!.messages.count{it.generatedImage!=null}==1)
            val malformed=f.run(f.prior(),change,native,expectImage=true,expectVariant=true,malformed=true)
            check(malformed.modelCalls==1&&malformed.imageCalls==0&&malformed.stored!!.messages.count{it.generatedImage!=null}==1)
            val stopped=f.run(f.prior(),change,native,expectImage=true,expectVariant=true,cancelAfterImage=true)
            check(stopped.imageCalls==1&&stopped.stored!!.messages.count{it.generatedImage!=null}==1)
        }
        println("PASS post-model integrity race, Stop before/after image, malformed tool responses, no false image completion or repeat")
        println("IMAGE FOLLOWUP ALL PASS (synthetic PNG, mock transport, host JVM; no real /images requests)")
    }finally{check(dir.deleteRecursively())}
}
