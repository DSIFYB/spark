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
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CancellationException
import javax.crypto.KeyGenerator
import javax.imageio.ImageIO

private object ImageNoExternal:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no resolver")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no resolver")
    override fun openInputStream(uri:Uri):InputStream?=error("no resolver")
}

private class ImageFixture(url:URL, private val body:String, private val code:Int=200,
                           private val mime:String="application/json", private val declared:Long=-1,
                           private val duringRead:(()->Unit)?=null):HttpURLConnection(url){
    val sent=ByteArrayOutputStream()
    private val headers=mutableMapOf<String,String>()
    var disconnected=false
    override fun connect(){}
    override fun disconnect(){disconnected=true}
    override fun usingProxy()=false
    override fun getResponseCode()=code
    override fun getHeaderField(name:String)=if(name.equals("content-type",true))mime else null
    override fun getContentLengthLong()=declared
    override fun getInputStream():InputStream=object:ByteArrayInputStream(body.toByteArray(Charsets.UTF_8)){
        override fun read(b:ByteArray,off:Int,len:Int):Int{
            duringRead?.invoke()
            return super.read(b,off,len)
        }
    }
    override fun getOutputStream()=sent
    override fun setRequestProperty(key:String,value:String){headers[key]=value}
    override fun getRequestProperty(key:String)=headers[key]
}

fun main(){
    val russian="Сгенерируй изображение пеликана на велосипеде"
    val brief="пеликана на велосипеде"
    check(SparkImageIntent.brief(russian)==brief)
    check(SparkImageIntent.brief("Можешь нарисовать кота?")=="кота?")
    check(SparkImageIntent.brief("Can you draw a fox?")=="a fox?")
    val notImage=listOf("Draw an SVG of a pelican riding a bicycle.","Нарисуй окружность радиуса 5",
        "Draw a circle with radius 5","Нарисуй интерактивный график","Нарисуй: код на HTML",
        "Объясни, как «нарисуй осла» должно работать","Нарисуй вид, не используй генератор",
        "Создай картинку из https://local.invalid/secret","Сгенерируй картинку по приложенному файлу",
        "Нарисуй кота и напиши рассказ","Нарисуй пароль password")
    for(text in notImage)check(SparkImageIntent.brief(text)==null){text}
    println("PASS explicit raster only, polite RU/EN, native geometry/SVG, no private references or mixed requests")

    val bytes=ByteArrayOutputStream().also{check(ImageIO.write(BufferedImage(5,3,BufferedImage.TYPE_INT_ARGB),"png",it))}.toByteArray()
    check(SparkImagePng.inspect(bytes)==(5 to 3))
    val b64=Base64.getEncoder().encodeToString(bytes)
    val success=JSONObject().put("data",JSONArray().put(JSONObject().put("b64_json",b64))).toString()
    val key="synthetic-tooken-image-credential"
    val chatKey="synthetic-lachuga-chat-credential"
    val tookenChat="synthetic-tooken-chat-credential"
    val choice=SparkImageConnection(SparkImageModel.SUNBURST,key)
    lateinit var exact:ImageFixture
    val received=TookenImageClient.generate(choice,brief,ApiCall()){url->
        ImageFixture(url,success).also{exact=it}
    }
    check(received.contentEquals(bytes)&&exact.disconnected&&exact.url.toString()==TookenImageClient.ENDPOINT)
    check(!exact.instanceFollowRedirects&&exact.requestMethod=="POST"&&exact.getRequestProperty("Authorization")=="Bearer $key")
    check(exact.getRequestProperty("Content-Type")?.startsWith("application/json")==true)
    val sent=JSONObject(exact.sent.toString("UTF-8"))
    check(sent.keys().asSequence().toSet()==setOf("model","prompt"))
    check(sent.getString("model")==SparkImageModel.SUNBURST.id&&sent.getString("prompt")==brief)
    println("PASS exact documented request/PNG response, only explicit brief; no redirect, fallback, chat key, history or image URL")

    for((code,expected) in listOf(302 to "rejected",401 to "key_rejected",402 to "insufficient_quota",404 to "model_not_found",
        429 to "rate_limit",503 to "upstream_error",504 to "timeout")){
        var requests=0
        val error=runCatching{TookenImageClient.generate(choice,brief,ApiCall()){url->
            requests++;ImageFixture(url,"private payload not for logs",code)
        }}.exceptionOrNull() as SparkImageFailure
        check(error.code==expected&&error.status==code&&requests==1&&!error.safeMessage.contains("private"))
    }
    val badPng=bytes.copyOf().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()}
    val negatives=listOf(
        """{"data":[{"url":"https://attacker.invalid/"}]}""",
        """{"data":[{"b64_json":"@@@"}]}""",
        """{"data":[{"b64_json":"$b64"},{"b64_json":"$b64"}]}""",
        """{"data":[{"b64_json":"$b64","b64_json":"$b64"}]}""",
        JSONObject().put("data",JSONArray().put(JSONObject().put("b64_json",Base64.getEncoder().encodeToString(badPng)))).toString(),
        success.dropLast(1))
    for(body in negatives){
        var requests=0
        val error=runCatching{TookenImageClient.generate(choice,brief,ApiCall()){url->
            requests++;ImageFixture(url,body)
        }}.exceptionOrNull() as SparkImageFailure
        check(error.code=="invalid_image"&&requests==1)
    }
    for((mime,size) in listOf("image/png" to -1L,"application/json" to 12_000_000L,"application/json" to 100L)){
        val ex=runCatching{TookenImageClient.generate(choice,brief,ApiCall()){url->ImageFixture(url,success,mime=mime,declared=size)}}
            .exceptionOrNull() as SparkImageFailure
        check(ex.code=="invalid_image")
    }
    val cancel=ApiCall()
    var canceledRequests=0
    check(runCatching{TookenImageClient.generate(choice,brief,cancel){url->
        canceledRequests++;ImageFixture(url,success,duringRead=cancel::cancel)
    }}.exceptionOrNull() is CancellationException)
    check(canceledRequests==1)
    println("PASS bounded malformed JSON/duplicates/PNG CRC/MIME/length failures, redacted HTTP errors, canceled read, no paid retry")

    val root=Files.createTempDirectory("spark-image-qa").toFile()
    try {
        val ctx=Context(File(root,"no_backup").apply{mkdirs()},File(root,"cache").apply{mkdirs()},ImageNoExternal)
        val encryption=KeyGenerator.getInstance("AES").apply{init(256)}.generateKey()
        fun store()=ChatStore(ctx,encryption)
        val db=store()
        check(db.imageSettings()==SparkImageSettings())
        db.saveApiKeyFor(ModelProvider.LACHUGA.baseUrl,chatKey)
        db.saveApiKeyFor(TookenImageClient.BASE,tookenChat)
        val local=File(ctx.noBackupFilesDir,"lumen_local_v1")
        val chatCredentials=File(local,"credential.json")
        val before=chatCredentials.readBytes()
        check(runCatching{db.saveImageSettings(true,SparkImageModel.SUNBURST,null)}.isFailure)
        db.saveImageSettings(true,SparkImageModel.SUNBURST,key)
        val enabled=db.imageSettings()
        check(enabled.enabled&&enabled.hasKey&&store().imageSettings()==enabled&&enabled.revision.isNotBlank())
        check(store().imageConnection(enabled)?.apiKey==key&&chatCredentials.readBytes().contentEquals(before))
        check(db.apiKeyFor(ModelProvider.LACHUGA.baseUrl)==chatKey&&db.apiKeyFor(TookenImageClient.BASE)==tookenChat)
        val imageConfig=File(local,"image_generator_v1.json")
        check(!imageConfig.readText().contains(key))
        db.saveImageSettings(false,SparkImageModel.SUNBURST,null)
        check(db.imageSettings().hasKey&&db.imageConnection(enabled)==null&&db.imageConnection(db.imageSettings())==null)
        db.saveImageSettings(true,SparkImageModel.SUNBURST,null)
        val frozen=db.imageSettings()
        check(db.imageConnection(frozen)?.apiKey==key&&db.imageConnection(enabled)==null)
        println("PASS real AES/GCM separation from both chat providers, no fallback, opt-in and stale snapshot revoked, survives process reopen")

        val blobs=File(local,"generated_images_v1")
        val imageStore=GeneratedImageStore(blobs){actual,w,h->
            ImageIO.read(ByteArrayInputStream(actual)).let{it.width==w&&it.height==h}
        }
        val callFrame=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.GenerateImage)
        check(ModelToolProtocol.parseFrame(callFrame.substringAfter('\n'))==ModelToolProtocol.Tool.GenerateImage)
        check(ModelToolProtocol.native("generate_image","{}")==ModelToolProtocol.Tool.GenerateImage)
        for(args in listOf("""{"prompt":"private history"}""","[]","{","""{"model":"other"}"""))
            check(ModelToolProtocol.native("generate_image",args)==null)
        check(NativeToolContract.namesOf(ModelToolProtocol.definitions(false,false,false,false,image=true))==setOf("generate_image"))

        data class Trial(val paid:Int,val chat:Int,val snapshot:GenerationSnapshot,val made:GeneratedChatImage?)
        fun trial(user:String=russian,native:Boolean=false,choice:SparkImageSettings?=frozen,
                  response:String=callFrame,truncated:Boolean=false,consume:Boolean=true,cancelAfterBlob:Boolean=false,
                  failSave:Boolean=false,stopWhileSaving:Boolean=false,agent:Boolean=false):Trial {
            val earlier=ChatMessage("assistant","do not send old chat or current memory to image service")
            val latest=ChatMessage("user",user)
            val base=if(agent)checkNotNull(db.getChat(db.getOrCreateAgentProfile().chatId))else ChatThread()
            val thread=base.copy(messages=if(consume)listOf(earlier) else listOf(earlier,latest),draft=if(consume)user else "")
            db.saveChat(thread)
            val chatBase=ModelProvider.LACHUGA.baseUrl
            val seededMemory="private saved memory"
            check(db.saveChatContextMemoryFor(chatBase,thread.id,db.chatContextMemoryFor(chatBase,thread.id),seededMemory))
            val request=GenerationRequest(thread,listOf(earlier,latest),thread.title,consume,
                ChatSettings(model="fixture",contextTokens=8192),ApiConfig(ModelProvider.LACHUGA.baseUrl,chatKey),
                null,false,db.requestMemoryFor(chatBase,thread.id).context,projectScope=thread.projectId,
                memoryEndpoint=ModelProvider.LACHUGA.baseUrl,modelDirectedTools=true,supportsNativeTools=native,imageSettings=choice)
            val ledger=GenerationLedger()
            val job=checkNotNull(ledger.begin(request))
            val storage=GenerationWorkerStorage(db)
            var made:GeneratedChatImage?=null
            var paid=0
            var chat=0
            fun respond(actual:GenerationRequest,wire:List<RequestMessage>,info:(ApiResponseInfo)->Unit,emit:(String)->Unit){
                check(actual.config.apiKey==chatKey&&actual.config.baseUrl==ModelProvider.LACHUGA.baseUrl)
                if(consume&&choice?.enabled==true&&SparkImageIntent.brief(user)!=null){
                    check(wire.any{it.role=="system"&&it.text.contains("generate_image")})
                    check(wire.count{it.role=="user"}==1&&wire.none{it.text.contains(earlier.text)||it.text.contains(seededMemory)||it.text.contains("LUMEN")||it.text.contains("self-contained SVG")})
                }else check(wire.none{it.role=="system"&&it.text.contains("generate_image")})
                chat++
                info(ApiResponseInfo(outputTruncated=truncated))
                if(!native)response.chunked(3).forEach(emit)
            }
            GenerationRunner.run(ledger,job,GenerationBackend(
                save={value->
                    if(failSave&&value.messages.last().generatedImage!=null)throw IOException("synthetic disk error")
                    if(stopWhileSaving&&value.messages.last().generatedImage!=null)job.call.cancel()
                    storage.save(value)
                },readImage={error("unexpected vision read")},committed={},
                scopeCheck=storage::scopeCheck,stream={_,_,_,_->error("legacy stream unexpected")},
                elapsedMillis=System::currentTimeMillis,streamInfo={actual,wire,_,_,info,emit->
                    respond(actual,wire,info,emit);null
                },nativeStream={actual,wire,_,_,mode,info,select,emit->
                    check(mode.allowCalls&&NativeToolContract.namesOf(mode.definitions)==setOf("generate_image"))
                    respond(actual,wire,info,emit);select(listOf(NativeToolCall("img_123","generate_image",response)));null
                },generateImage={config,prompt,call->
                    paid++
                    check(db.imageConnection(config)?.apiKey==key&&prompt==brief)
                    val png=TookenImageClient.generate(checkNotNull(db.imageConnection(config)),prompt,call){url->ImageFixture(url,success)}
                    imageStore.save(png,call).also{made=it;if(cancelAfterBlob)call.cancel()}
                },discardImage=imageStore::discard))
            val out=checkNotNull(ledger.snapshot(thread.id))
            check(store().getChat(thread.id)?.messages?.lastOrNull()?.generatedImage==
                out.thread.messages.lastOrNull()?.generatedImage)
            return Trial(paid,chat,out,made)
        }
        for(native in listOf(false,true)){
            val ok=trial(native=native,response=if(native)"{}" else callFrame)
            val receipt=checkNotNull(ok.snapshot.thread.messages.last().generatedImage){"native=$native paid=${ok.paid} chat=${ok.chat} failure=${ok.snapshot.failure}"}
            check(ok.paid==1&&ok.chat==1&&ok.snapshot.failure==null&&receipt==ok.made)
            check(imageStore.load(receipt).contentEquals(bytes))
            val prepared=ContextBuilder.build(ok.snapshot.thread.messages,ChatSettings(model="fixture"))
            check(prepared.messages.all{it.generatedImage==null&&it.attachments.isEmpty()&&receipt.id !in it.text&&b64 !in it.text})
            File(blobs,receipt.id).writeBytes(badPng)
            check(runCatching{imageStore.load(receipt)}.isFailure)
            db.deleteChat(ok.snapshot.chatId)
            check(!File(blobs,receipt.id).exists())
        }
        val agent=trial(agent=true)
        check(agent.paid==1&&agent.chat==1&&agent.snapshot.failure==null&&
            agent.snapshot.thread.messages.last().generatedImage==agent.made)
        println("PASS full native and fallback runner, Chat/Agent, one model round/one image POST, verified exact stored PNG, reopen, tamper rejection and delete; no future implicit vision upload")

        for(result in listOf(trial(choice=null),trial(user=notImage.first()),trial(consume=false),
            trial(response=callFrame+"\n"+callFrame),trial(native=true,response="""{"prompt":"private"}"""),
            trial(response="Изображение создано",truncated=true),trial(truncated=true),
            trial(user="Нарисуй фигуру $chatKey"))){
            check(result.paid==0&&result.snapshot.thread.messages.none{it.generatedImage!=null}&&
                "Изображение создано" !in result.snapshot.text){"paid=${result.paid}, chat=${result.chat}, failure=${result.snapshot.failure}"}
        }
        for(user in listOf("Нарисуй картинку","Can you draw an image?")){
            val clarify=trial(user=user)
            check(clarify.chat==0&&clarify.paid==0&&clarify.snapshot.failure==null&&
                clarify.snapshot.thread.messages.last().text.let{it.startsWith("Что нарисовать?")||it.startsWith("What should I draw?")}&&
                clarify.snapshot.thread.messages.none{it.generatedImage!=null})
        }
        println("PASS missing visual brief asks locally in Chat without model/tool calls or fictional receipt")
        val secret=trial(user="Нарисуй картинку с паролем TEST-ONLY")
        check(secret.chat==0&&secret.paid==0&&secret.snapshot.failure?.contains("Удали из описания")==true&&
            secret.snapshot.thread.messages.none{it.generatedImage!=null})
        println("PASS explicit raster credential text fails locally rather than reaching chat or image API")
        val stopped=trial(cancelAfterBlob=true)
        check(stopped.paid==1&&stopped.snapshot.stopped&&stopped.snapshot.thread.messages.none{it.generatedImage!=null})
        check(!File(blobs,checkNotNull(stopped.made).id).exists())
        val failed=trial(failSave=true)
        check(failed.paid==1&&failed.snapshot.failure!=null&&failed.snapshot.thread.messages.none{it.generatedImage!=null})
        check(!File(blobs,checkNotNull(failed.made).id).exists())
        val completed=trial(stopWhileSaving=true)
        check(completed.paid==1&&!completed.snapshot.stopped&&completed.snapshot.failure==null&&
            completed.snapshot.thread.messages.last().generatedImage==completed.made)
        val orphan=imageStore.save(bytes,ApiCall())
        db.pruneGeneratedImages()
        check(!File(blobs,orphan.id).exists()&&imageStore.load(checkNotNull(completed.made)).contentEquals(bytes))
        val current=checkNotNull(db.getChat(completed.snapshot.chatId))
        val edited=current.copy(messages=current.messages.dropLast(1))
        db.saveChat(edited)
        db.pruneGeneratedImages(current.generatedImageIds()-edited.generatedImageIds())
        check(!File(blobs,checkNotNull(completed.made).id).exists())
        db.saveImageSettings(false,SparkImageModel.SUNBURST,"")
        check(!db.imageSettings().hasKey&&db.imageConnection(frozen)==null&&chatCredentials.readBytes().contentEquals(before))
        println("PASS covert and truncated tool refusal, no fake success, cancellation, disk failure, orphan pruning and image-only credential deletion")
    }finally{root.deleteRecursively()}
}
