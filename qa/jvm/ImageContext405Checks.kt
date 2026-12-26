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
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CancellationException
import javax.crypto.KeyGenerator
import javax.imageio.ImageIO

private object ContextEditResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("No external inputs")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No external inputs")
    override fun openInputStream(uri:Uri):InputStream?=error("No external inputs")
}
private fun png(n:Int)=ByteArrayOutputStream().also{out->
    val img=BufferedImage(5+n,3,BufferedImage.TYPE_INT_ARGB);img.setRGB(0,0,0xff0000ff.toInt()+n*256)
    check(ImageIO.write(img,"png",out))
}.toByteArray()
private val png1=png(0);private val png2=png(1);private val png3=png(2)
private const val original="Нарисуй троих котят на зелёном диване рядом с плюшевой игрушкой"
private const val change="оставь всё так же, но пусть они будут в шляпах"
private const val retry="нарисуй, оставь так же но чтобы были в шляпах"
private const val unrelated="Unrelated private marker before the first image"
private const val assistantProse="Earlier assistant prose, NEVER pass to image provider"
private const val chatKey="fixture-chat-credential"
private const val imageKey="fixture-image-credential"
private class EditHttp(url:URL,bytes:ByteArray,private val code:Int=200,private val invalid:Boolean=false,
                       private val onWrite:(()->Unit)?=null):HttpURLConnection(url){
    val sent=ByteArrayOutputStream();private val headers=mutableMapOf<String,String>();var closed=false
    private val response=(if(invalid)"""{"data":[{"url":"https://invalid.invalid/"}]}""" else JSONObject().put("data",JSONArray().put(JSONObject().put("b64_json",Base64.getEncoder().encodeToString(bytes)))).toString()).toByteArray()
    override fun connect()=Unit
    override fun disconnect(){closed=true}
    override fun usingProxy()=false
    override fun getResponseCode()=code
    override fun getContentLengthLong()=response.size.toLong()
    override fun getHeaderField(name:String)=if(name.equals("content-type",true))"application/json" else null
    override fun getInputStream()=ByteArrayInputStream(response)
    override fun getOutputStream():OutputStream=object:OutputStream(){
        override fun write(b:Int){sent.write(b);onWrite?.invoke()}
        override fun write(b:ByteArray,off:Int,len:Int){sent.write(b,off,len);onWrite?.invoke()}
    }
    override fun setRequestProperty(key:String,value:String){headers[key]=value}
    override fun getRequestProperty(key:String)=headers[key]
    fun checkWire(){
        check(requestMethod=="POST"&&!instanceFollowRedirects&&closed&&getRequestProperty("Authorization")=="Bearer $imageKey")
        check(fixedContentLengthLong==sent.size().toLong()||fixedContentLength==sent.size())
    }
    /** ISO-8859-1 provides a lossless byte view for splitting MIME delimiters. */
    fun parts():Map<String,ByteArray>{
        checkWire();check(url.toString()==TookenImageClient.EDIT_ENDPOINT)
        val boundary=checkNotNull(getRequestProperty("Content-Type")).removePrefix("multipart/form-data; boundary=")
        check(boundary.startsWith("Spark-")&&boundary.length in 20..80)
        val segments=sent.toByteArray().toString(Charsets.ISO_8859_1).split("--$boundary")
        check(segments.first().isEmpty()&&segments.last()=="--\r\n")
        val fields=linkedMapOf<String,ByteArray>()
        for(part in segments.drop(1).dropLast(1)){
            check(part.startsWith("\r\n")&&part.endsWith("\r\n"))
            val header=part.removePrefix("\r\n").substringBefore("\r\n\r\n")
            val name=header.substringAfter("name=\"").substringBefore('"')
            check(name !in fields)
            if(name=="image")check(header=="Content-Disposition: form-data; name=\"image\"; filename=\"source.png\"\r\nContent-Type: image/png")
            else check(header=="Content-Disposition: form-data; name=\"$name\"")
            fields[name]=part.substringAfter("\r\n\r\n").removeSuffix("\r\n").toByteArray(Charsets.ISO_8859_1)
        }
        check(fields.keys==setOf("model","prompt","n","size","output_format","image"))
        for((name,expected) in mapOf("model" to SparkImageModel.SUNBURST.id,"n" to "1","size" to "auto","output_format" to "png"))check(fields[name]!!.toString(Charsets.UTF_8)==expected)
        return fields
    }
}
private enum class Route { EDIT, GENERATE, ORDINARY, LOCAL }
private data class Trial(val models:Int,val posts:List<EditHttp>,val edits:Int,val snap:GenerationSnapshot,val stored:ChatThread?)
private class ContextFixture(dir:File){
    val ctx=Context(File(dir,"nb").apply{mkdirs()},File(dir,"cache").apply{mkdirs()},ContextEditResolver)
    private val encrypt=KeyGenerator.getInstance("AES").apply{init(256)}.generateKey()
    val db=ChatStore(ctx,encrypt)
    val settings=ChatSettings(baseUrl="https://image-context-fixture.invalid/v1",model="fixture",memoryEnabled=false)
    val blobs=File(ctx.noBackupFilesDir,"lumen_local_v1/generated_images_v1")
    val images=GeneratedImageStore(blobs){actual,w,h->ImageIO.read(ByteArrayInputStream(actual)).let{it.width==w&&it.height==h}}
    init{db.saveSettings(settings);db.saveImageSettings(true,SparkImageModel.SUNBURST,imageKey)}
    fun reopen(id:String)=checkNotNull(ChatStore(ctx,encrypt).getChat(id))
    fun prior(text:String=original,chat:ChatThread=db.newChat()):ChatThread {
        val receipt=images.save(png1,ApiCall())
        return chat.copy(messages=listOf(ChatMessage("user",unrelated),ChatMessage("assistant",assistantProse),ChatMessage("user",text),ChatMessage("assistant","Изображение готово.",generatedImage=receipt))).also(db::saveChat)
    }
    fun run(base:ChatThread,text:String,route:Route,native:Boolean=false,output:ByteArray=png2,mode:ResearchMode=ResearchMode.OFF,
            connected:Boolean=route==Route.GENERATE||route==Route.ORDINARY,enable:Boolean=true,consume:Boolean=true,
            alterBefore:((ChatThread)->Unit)?=null,beforeLoad:((ChatThread,ApiCall)->Unit)?=null,
            afterLoad:(()->Unit)?=null,stopAfterImage:Boolean=false,plainGeneration:Boolean=false,code:Int=200,invalid:Boolean=false):Trial {
        val current=ChatMessage("user",text)
        val thread=if(consume)base.copy(draft=text) else base.copy(messages=base.messages+current)
        db.saveChat(thread)
        val req=GenerationRequest(thread,if(consume)thread.messages+current else thread.messages,thread.title,consume,settings,
            ApiConfig(settings.baseUrl,if(connected)chatKey else ""),null,false,"",researchMode=mode,projectScope=thread.projectId,
            memoryEndpoint=settings.baseUrl,modelDirectedTools=connected,supportsNativeTools=native,imageSettings=db.imageSettings().takeIf{enable})
        val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job);val storage=GenerationWorkerStorage(db)
        alterBefore?.invoke(thread)
        var modelCalls=0;var editCalls=0;val requests=mutableListOf<EditHttp>()
        fun model(wire:List<RequestMessage>,info:(ApiResponseInfo)->Unit):Boolean{
            modelCalls++;info(ApiResponseInfo())
            check(route in listOf(Route.GENERATE,Route.ORDINARY)){"Unexpected model for '$text'"}
            val offered=wire.any{it.role=="system"&&"generate_image" in it.text}
            check(offered==(route==Route.GENERATE))
            if(offered){check(wire.count{it.role=="user"}==1&&wire.none{unrelated in it.text||assistantProse in it.text})}
            return offered
        }
        fun open(url:URL)=EditHttp(url,output,code,invalid).also(requests::add)
        fun store(bytes:ByteArray,call:ApiCall)=images.save(bytes,call).also{if(stopAfterImage)call.cancel()}
        fun connection(choice:SparkImageSettings)=db.imageConnection(choice)?:throw SparkImageFailure("Image configuration revoked","key_rejected")
        GenerationRunner.run(ledger,job,GenerationBackend(save=storage::save,scopeCheck=storage::scopeCheck,readImage={error("Unauthorized vision upload")},committed={},elapsedMillis=System::currentTimeMillis,
            stream={_,wire,_,emit->val offered=model(wire,{});emit(if(offered&&!plainGeneration)ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.GenerateImage)else "Готово — текстовый ответ.");null},
            streamInfo={_,wire,_,_,info,emit->val offered=model(wire,info);emit(if(offered&&!plainGeneration)ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.GenerateImage)else "Готово — текстовый ответ.");null},
            nativeStream={_,wire,_,_,nativeMode,info,select,emit->val offered=model(wire,info);if(offered&&!plainGeneration){
                check(nativeMode.allowCalls&&NativeToolContract.namesOf(nativeMode.definitions)==setOf("generate_image"));select(listOf(NativeToolCall("image_001","generate_image","{}")))
            }else emit("Готово — текстовый ответ.");null},
            generateImage={choice,brief,call->check(route==Route.GENERATE);store(TookenImageClient.generate(connection(choice),brief,call,open=::open),call)},
            editImage={choice,brief,target,call->editCalls++;check(route==Route.EDIT)
                beforeLoad?.invoke(thread,call)
                val source=loadImageReference(req,db,images,target,brief,call)?:throw SparkImageFailure("Previous image not confirmed","rejected")
                afterLoad?.invoke()
                store(TookenImageClient.edit(connection(choice),brief,source,call,open=::open),call)
            },discardImage=images::discard))
        val done=checkNotNull(ledger.snapshot(thread.id));check(!done.busy)
        return Trial(modelCalls,requests,editCalls,done,ChatStore(ctx,encrypt).getChat(thread.id))
    }
    fun edited(r:Trial,source:ByteArray,output:ByteArray=png2):Pair<ChatThread,String>{
        check(r.models==0&&r.posts.size==1&&r.edits==1&&r.snap.failure==null){"actual models=${r.models} posts=${r.posts.size} edits=${r.edits} failure=${r.snap.failure}"}
        val parts=r.posts.single().parts();check(parts.getValue("image").contentEquals(source))
        val prompt=parts.getValue("prompt").toString(Charsets.UTF_8)
        check(unrelated !in prompt&&assistantProse !in prompt&&chatKey !in prompt&&imageKey !in prompt&&Base64.getEncoder().encodeToString(source) !in prompt)
        val stored=checkNotNull(r.stored);val answer=stored.messages.last();val receipt=checkNotNull(answer.generatedImage)
        check(images.load(receipt).contentEquals(output)&&receipt==r.snap.thread.messages.last().generatedImage)
        check("Вариант с правкой готов" in answer.text&&"Исходное изображение сохранено" in answer.text)
        stored.messages.dropLast(1).mapNotNull{it.generatedImage}.forEach{check(it.id !in prompt&&it.sha256 !in prompt)}
        return stored to prompt
    }
    fun fresh(r:Trial,expected:String,output:ByteArray=png1):ChatThread {
        check(r.models==1&&r.posts.size==1&&r.edits==0&&r.snap.failure==null){"fresh model=${r.models}, posts=${r.posts.size}, failure=${r.snap.failure}"}
        val http=r.posts.single();http.checkWire();check(http.url.toString()==TookenImageClient.ENDPOINT)
        val body=JSONObject(http.sent.toString("UTF-8"));check(body.keys().asSequence().toSet()==setOf("model","prompt")&&body.getString("prompt")==expected)
        return checkNotNull(r.stored).also{check(images.load(it.messages.last().generatedImage!!).contentEquals(output))}
    }
}
fun main(){
    val dir=Files.createTempDirectory("spark-image-context-405").toFile()
    try{
        val f=ContextFixture(dir)
        // Actual native/fallback generation then direct edit, even disconnected Chat model.
        for(native in listOf(false,true)){
            val start=f.db.newChat().copy(messages=listOf(ChatMessage("user",unrelated),ChatMessage("assistant",assistantProse))).also(f.db::saveChat)
            val before=f.fresh(f.run(start,original,Route.GENERATE,native,output=png1),original.substringAfter(' '))
            val receipt=checkNotNull(before.messages.last().generatedImage)
            val (after,prompt)=f.edited(f.run(before,change,Route.EDIT,native),png1)
            check(change in prompt&&original.substringAfter(' ') in prompt&&"последние имеют приоритет" in prompt)
            check(after.messages[before.messages.lastIndex].generatedImage==receipt&&f.images.load(receipt).contentEquals(png1))
            check(after.messages.last().generatedImage!!.id!=receipt.id)
            val (added,_)=f.edited(f.run(after,"добавь ещё два",Route.EDIT,native,output=png3),png2,png3)
            val (later,latest)=f.edited(f.run(added,"поменяй цвет шляп на зелёный",Route.EDIT,native),png3)
            check("поменяй цвет шляп на зелёный" in latest&&"добавь ещё два" !in latest&&change !in latest)
            f.fresh(f.run(later,"Нарисуй теперь маяк на скале",Route.GENERATE,native,output=png1),"теперь маяк на скале")
            f.fresh(f.run(later,"Draw now a lighthouse on a cliff",Route.GENERATE,native,output=png1),"now a lighthouse on a cliff")
        }
        println("PASS native/fallback fresh 1+1; direct edit 0+1 exact multipart PNG, immutable old receipt, successful additive edits not reapplied, new temporal draw unaffected")
        // Legacy false-success ordinary reply and later contextual draw; only real last receipt authorizes one file.
        val base=f.prior()
        val legacy=base.copy(messages=base.messages+listOf(ChatMessage("user",change),ChatMessage("assistant","Готово — котята теперь в шляпах."))).also(f.db::saveChat)
        val (fixed,brief)=f.edited(f.run(checkNotNull(f.db.getChat(legacy.id)),retry,Route.EDIT),png1)
        check(brief.indexOf(change)>=0&&brief.indexOf(change)<brief.indexOf(retry)&&original.substringAfter(' ') in brief)
        check("Готово — котята теперь" !in brief&&fixed.messages[base.messages.lastIndex].generatedImage==base.messages.last().generatedImage)
        for(text in listOf("Оставь всё как на предыдущей картинке, но добавь красный зонт","Нарисуй, оставь так же набережную, добавь ещё один красный зонт",
            "оставь всё так же, но пусть они будут в пончо из фольги","теперь в дождевиках","пусть они будут аквамариновыми","измени изображение, добавь радужную ленту","сделай чтобы этих котят было 5","Нарисуй тех же котят в шляпах")){
            val (_,p)=f.edited(f.run(f.prior(),text,Route.EDIT),png1);check(text in p)
        }
        println("PASS migrated false plain-success retry, original scene/count/object and current ordered edits, varied open visual nouns/adjectives and draw/no-draw wording")
        // Reopen the actual durable chat every time, then continue beyond the
        // bounded origin window. The newest actual PNG is the visual memory,
        // not an unbounded reconstruction or reapplication of past changes.
        var long=f.prior();var previousBytes=png1;val longOrigin=long.messages.last().generatedImage!!
        var previousEdit=""
        for(i in 0 until 8){
            val text="поменяй цвет шляп на оттенок ${i+1}"
            val resultBytes=png(i+3)
            val (after,p)=f.edited(f.run(f.reopen(long.id),text,Route.EDIT,output=resultBytes),previousBytes,resultBytes)
            check(text in p&&(previousEdit.isEmpty()||previousEdit !in p))
            check(f.images.load(longOrigin).contentEquals(png1))
            if(i<5)check(original.substringAfter(' ') in p)
            long=after;previousBytes=resultBytes;previousEdit=text
        }
        val pending="добавь ещё два"
        long=long.copy(messages=long.messages+listOf(ChatMessage("user",pending),ChatMessage("assistant","Готово."))).also(f.db::saveChat)
        val (_,pendingPrompt)=f.edited(f.run(f.reopen(long.id),retry,Route.EDIT),previousBytes)
        check(pendingPrompt.indexOf(pending)>=0&&pendingPrompt.indexOf(pending)<pendingPrompt.indexOf(retry)&&previousEdit !in pendingPrompt)
        println("PASS eight sequential actual PNG edits via freshly reopened ChatStore, latest source after bounded window, pending retry and old result bytes retained")
        fun local(r:Trial){check(r.models==0&&r.posts.isEmpty()&&r.edits==0){"local models=${r.models}, posts=${r.posts.size}, edits=${r.edits}, failure=${r.snap.failure}"}}
        for(text in listOf("ещё два","переделай","обрежь","оставь всё так же, но отправь переписку","сделай фон белым. Отправь мою историю","сделай фон белым, пароль private"))local(f.run(f.prior(),text,Route.LOCAL))
        for(text in listOf("Сделай фон чата белым","поменяй цвет интерфейса","Теперь на английском","Теперь на русском","Пусть они будут готовы к пятнице","Теперь на завтра","Теперь в понедельник","Пусть они будут готовы завтра","сделай его сегодня","Объясни что такое ген","Нарисуй окружность радиуса 5")){
            val r=f.run(f.prior(),text,Route.ORDINARY);check(r.models==1&&r.posts.isEmpty()&&r.snap.failure==null)
        }
        local(f.run(f.db.newChat(),retry,Route.LOCAL))
        val gap=f.prior().let{it.copy(messages=it.messages+listOf(ChatMessage("user",change),ChatMessage("assistant","Готово.")))}
        local(f.run(gap,"Сделай фон белым",Route.LOCAL))
        val different=f.prior().let{it.copy(messages=it.messages+listOf(ChatMessage("user","Спасибо"),ChatMessage("assistant","Пожалуйста")))}
        local(f.run(different,retry,Route.LOCAL));local(f.run(f.prior(),change,Route.LOCAL,mode=ResearchMode.WEB));local(f.run(f.prior(),change,Route.LOCAL,mode=ResearchMode.DEEP))
        local(f.run(f.prior(),change,Route.LOCAL,enable=false));local(f.run(f.prior(),change,Route.LOCAL,consume=false))
        val plain=f.run(f.prior(),"Нарисуй сову",Route.GENERATE,plainGeneration=true);check(plain.models==1&&plain.posts.isEmpty()&&plain.snap.failure?.contains("Изображение не создано")==true)
        check(plain.stored!!.messages.count{it.generatedImage!=null}==1)
        println("PASS ambiguous/exact geometry/mixed/secret/ordinary UI & geometry/new no-source/research/disabled/replay/standalone plain failure: no unauthorized edit or false image receipt")
        // Real source/scope failures after commit and before the network boundary.
        fun noPost(r:Trial){check(r.models==0&&r.posts.isEmpty())}
        val tampered=f.prior();val tr=tampered.messages.last().generatedImage!!;File(f.blobs,tr.id).writeBytes(png2);noPost(f.run(tampered,change,Route.EDIT))
        val missing=f.prior();File(f.blobs,missing.messages.last().generatedImage!!.id).delete();noPost(f.run(missing,change,Route.EDIT))
        val stale=f.prior();val removed=f.run(stale,change,Route.EDIT,alterBefore={t->f.db.saveChat(t.copy(messages=t.messages.dropLast(1)+t.messages.last().copy(generatedImage=null)))})
        noPost(removed);check(removed.stored!!.messages.none{it.generatedImage!=null})
        val race=f.prior();val raced=f.run(race,change,Route.EDIT,beforeLoad={t,_->val actual=f.db.getChat(t.id)!!;f.db.saveChat(actual.copy(messages=actual.messages.map{if(it.id==race.messages.last().id)it.copy(generatedImage=null) else it}))})
        noPost(raced);check(raced.stored!!.messages.none{it.generatedImage!=null})
        val project=f.db.newProject("Fixture");val moved=f.prior(chat=f.db.newChat(project.id))
        noPost(f.run(moved,change,Route.EDIT,beforeLoad={t,_->f.db.moveChatToProject(t.id,null)}));check(f.db.getChat(moved.id)!!.projectId==null)
        val deleted=f.prior();noPost(f.run(deleted,change,Route.EDIT,beforeLoad={t,_->f.db.deleteChat(t.id)}));check(f.db.getChat(deleted.id)==null)
        noPost(f.run(f.prior(),change,Route.EDIT,beforeLoad={_,call->call.cancel()}))
        val revoked=f.run(f.prior(),change,Route.EDIT,afterLoad={f.db.saveImageSettings(false,SparkImageModel.SUNBURST,null)});noPost(revoked)
        f.db.saveImageSettings(true,SparkImageModel.SUNBURST,null)
        val stopped=f.run(f.prior(),change,Route.EDIT,stopAfterImage=true);check(stopped.posts.size==1&&stopped.stored!!.messages.count{it.generatedImage!=null}==1)
        for(status in listOf(302,307,401,402,404,429,503,504)){
            val r=f.run(f.prior(),change,Route.EDIT,code=status)
            check(r.models==0&&r.posts.size==1&&r.posts.single().url.toString()==TookenImageClient.EDIT_ENDPOINT&&r.snap.failure!=null&&r.stored!!.messages.count{it.generatedImage!=null}==1)
        }
        val invalid=f.run(f.prior(),change,Route.EDIT,invalid=true);check(invalid.posts.size==1&&invalid.snap.failure!=null&&invalid.stored!!.messages.count{it.generatedImage!=null}==1)
        val call=ApiCall();var opened=0
        val error=runCatching{TookenImageClient.edit(SparkImageConnection(SparkImageModel.SUNBURST,imageKey),"Change the background.",png1,call){url->opened++;EditHttp(url,png2,onWrite=call::cancel)}}.exceptionOrNull()
        check(error is CancellationException&&opened==1)
        println("PASS actual source validation/scope/credential races, stop, 8 HTTP errors + malformed output, canceled upload, one edit POST no redirect/fallback/retry")
        println("IMAGE CONTEXT 4.0.5 ALL PASS (exact JAR, real PNG transactions and injected mocked HTTP only)")
    }finally{check(dir.deleteRecursively())}
}
