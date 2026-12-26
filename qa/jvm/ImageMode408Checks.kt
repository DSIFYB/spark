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
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import javax.crypto.spec.SecretKeySpec
import javax.imageio.ImageIO

private object NoOutside408:ContentResolver(){
    override fun getType(uri:Uri):String?=error("No outside inputs")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No outside inputs")
    override fun openInputStream(uri:Uri):java.io.InputStream?=error("No outside inputs")
}
private fun png408(n:Int)=ByteArrayOutputStream().also{out->
    val image=BufferedImage(5+n,4,BufferedImage.TYPE_INT_ARGB);image.setRGB(0,0,0xff00ff00.toInt()+n)
    check(ImageIO.write(image,"png",out))
}.toByteArray()
private val firstPng=png408(0)
private val secondPng=png408(1)
private val thirdPng=png408(2)
private const val imageKey="fixture-image-407-key"
private const val chatKey="fixture-chat-407-key"
private class Http408(url:URL,bytes:ByteArray):HttpURLConnection(url){
    val sent=ByteArrayOutputStream();var closed=false
    private val headers=mutableMapOf<String,String>()
    private val body=JSONObject().put("data",JSONArray().put(JSONObject().put("b64_json",Base64.getEncoder().encodeToString(bytes)))).toString().toByteArray()
    override fun connect()=Unit
    override fun disconnect(){closed=true}
    override fun usingProxy()=false
    override fun getResponseCode()=200
    override fun getContentLengthLong()=body.size.toLong()
    override fun getHeaderField(name:String)=if(name.equals("content-type",true))"application/json" else null
    override fun getInputStream()=ByteArrayInputStream(body)
    override fun getOutputStream()=sent
    override fun setRequestProperty(key:String,value:String){headers[key]=value}
    override fun getRequestProperty(key:String)=headers[key]
    fun checkWire(){check(closed&&requestMethod=="POST"&&!instanceFollowRedirects&&getRequestProperty("Authorization")=="Bearer $imageKey"&&fixedContentLengthLong==sent.size().toLong())}
    fun parts():Map<String,ByteArray>{
        checkWire();check(url.toString()==TookenImageClient.EDIT_ENDPOINT)
        val boundary=checkNotNull(headers["Content-Type"]).removePrefix("multipart/form-data; boundary=")
        val chunks=sent.toByteArray().toString(Charsets.ISO_8859_1).split("--$boundary")
        check(chunks.first().isEmpty()&&chunks.last()=="--\r\n")
        val result=linkedMapOf<String,ByteArray>()
        for(part in chunks.drop(1).dropLast(1)){
            check(part.startsWith("\r\n")&&part.endsWith("\r\n"))
            val header=part.removePrefix("\r\n").substringBefore("\r\n\r\n")
            val key=header.substringAfter("name=\"").substringBefore('"');check(key !in result)
            if(key=="image")check(header=="Content-Disposition: form-data; name=\"image\"; filename=\"source.png\"\r\nContent-Type: image/png")
            else check(header=="Content-Disposition: form-data; name=\"$key\"")
            result[key]=part.substringAfter("\r\n\r\n").removeSuffix("\r\n").toByteArray(Charsets.ISO_8859_1)
        }
        check(result.keys==setOf("model","prompt","n","size","output_format","image"))
        check(result.getValue("n").toString(Charsets.UTF_8)=="1"&&result.getValue("output_format").toString(Charsets.UTF_8)=="png")
        return result
    }
}
private data class Trial408(val job:Long,val snap:GenerationSnapshot,val stored:ChatThread?,val models:Int,val posts:List<Http408>,val sourceReads:Int)
private class Fixture408(val root:File){
    private val ctx=Context(File(root,"nb").apply{mkdirs()},File(root,"cache").apply{mkdirs()},NoOutside408)
    private val key=SecretKeySpec(ByteArray(32){(it*7+12).toByte()},"AES")
    val db=ChatStore(ctx,key)
    private val settings=ChatSettings(baseUrl="https://synthetic407.invalid/v1",model="fixture",memoryEnabled=false)
    private val blobs=File(ctx.noBackupFilesDir,"lumen_local_v1/generated_images_v1")
    val images=GeneratedImageStore(blobs){actual,w,h->ImageIO.read(ByteArrayInputStream(actual)).let{it.width==w&&it.height==h}}
    init{db.saveSettings(settings);if(!db.imageSettings().hasKey)db.saveImageSettings(true,SparkImageModel.SUNBURST,imageKey)}
    fun reopen(id:String)=checkNotNull(ChatStore(ctx,key).getChat(id))
    fun run(base:ChatThread,text:String,turn:ExplicitImageTurn?,output:ByteArray=secondPng,marker:Boolean=turn!=null,
            consume:Boolean=true,mode:ResearchMode=ResearchMode.OFF,enable:Boolean=true,attachments:List<ChatAttachment> = emptyList(),
            priorHook:((ChatThread)->Unit)?=null,categoryLegacy:Boolean=false,actualChatKey:String=if(turn==null)chatKey else ""):Trial408{
        val user=ChatMessage("user",text,attachments=attachments,explicitImageRequest=marker)
        val t=if(consume)base.copy(draft=text,draftAttachments=attachments)else base
        val turns=if(consume)t.messages+user else t.messages.take(t.messages.indexOfLast{it.role=="user"}+1).also{check(it.lastOrNull()?.text==text)}
        db.saveChat(t)
        val request=GenerationRequest(t,turns,t.title,consume,settings,ApiConfig(settings.baseUrl,actualChatKey),null,false,"",
            researchMode=mode,projectScope=t.projectId,memoryEndpoint=settings.baseUrl,modelDirectedTools=turn==null,
            imageSettings=db.imageSettings().takeIf{enable},explicitImageTurn=turn)
        val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
        var models=0;var reads=0;val posts=mutableListOf<Http408>()
        fun model(wire:List<RequestMessage>,emit:(String)->Unit){models++;if(categoryLegacy){check(wire.any{it.role=="system"&&"generate_image" in it.text});emit(ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.GenerateImage))}else emit("Synthetic ordinary reply.")}
        fun open(url:URL)=Http408(url,output).also(posts::add)
        fun connection(c:SparkImageSettings)=db.imageConnection(c)?:throw SparkImageFailure("Synthetic revoked image configuration","key_rejected")
        fun prepare(c:SparkImageSettings,brief:String,call:ApiCall,target:SparkImageTarget?):GeneratedChatImage{
            priorHook?.invoke(t)
            call.check()
            val source=if(target==null)null else {reads++;loadImageReference(request,db,images,target,brief,call)
                ?:throw SparkImageFailure("Synthetic source check rejected","rejected")}
            val conn=connection(c)
            if(brief.contains(conn.apiKey)||request.config.apiKey.isNotBlank()&&brief.contains(request.config.apiKey.trim()))
                throw SparkImageFailure("Synthetic secret rejected","rejected")
            if(target==null&&turn!=null&&!confirmExplicitImageGeneration(request,db,brief,call))
                throw SparkImageFailure("Synthetic NEW no longer confirmed","rejected")
            val received=if(source==null)TookenImageClient.generate(conn,brief,call,open=::open)
                else TookenImageClient.edit(conn,brief,source,call,open=::open)
            return images.save(received,call)
        }
        GenerationWorkerExecution.run(ledger,job,{GenerationWorkerStorage(db)}){storage->
            GenerationRunner.run(ledger,job,GenerationBackend(save=storage::save,scopeCheck=storage::scopeCheck,readImage={error("Unauthorized vision upload")},
                committed={},elapsedMillis=System::currentTimeMillis,stream={_,wire,_,emit->model(wire,emit);null},
                streamInfo={_,wire,_,_,_,emit->model(wire,emit);null},
                generateImage={c,brief,call->prepare(c,brief,call,null)},editImage={c,brief,target,call->prepare(c,brief,call,target)},
                discardImage=images::discard))
        }
        val done=checkNotNull(ledger.snapshot(t.id));check(!done.busy)
        return Trial408(job.id,done,ChatStore(ctx,key).getChat(t.id),models,posts,reads)
    }
    fun newResult(base:ChatThread,text:String,r:Trial408,output:ByteArray,legacy:Boolean=false):ChatThread{
        check(r.models==(if(legacy)1 else 0)&&r.posts.size==1&&r.sourceReads==0&&r.snap.failure==null){"Expected generation; models=${r.models}, calls=${r.posts.size}, failure=${r.snap.failure}"}
        val hit=r.posts.single();hit.checkWire();check(hit.url.toString()==TookenImageClient.ENDPOINT)
        val body=JSONObject(hit.sent.toString("UTF-8"))
        check(body.keys().asSequence().toSet()==setOf("model","prompt")&&body.getString("prompt")==if(legacy)text.substringAfter(' ')else text.trim())
        val stored=checkNotNull(r.stored);check(stored.messages.take(base.messages.size)==base.messages)
        check(stored.messages[base.messages.size].explicitImageRequest==!legacy&&stored.messages[base.messages.size].text==text)
        check(images.load(checkNotNull(stored.messages.last().generatedImage)).contentEquals(output))
        return stored
    }
    fun editResult(base:ChatThread,text:String,r:Trial408,source:ByteArray,output:ByteArray):ChatThread{
        check(r.models==0&&r.posts.size==1&&r.sourceReads==1&&r.snap.failure==null){"Expected edit; models=${r.models}, posts=${r.posts.size}, failure=${r.snap.failure}"}
        val parts=r.posts.single().parts();check(parts.getValue("image").contentEquals(source))
        val prompt=parts.getValue("prompt").toString(Charsets.UTF_8)
        check(prompt.endsWith(text)&&imageKey !in prompt&&chatKey !in prompt)
        base.messages.forEach{check(it.id !in prompt&&it.generatedImage?.sha256?.let{h->h !in prompt}!=false)}
        val stored=checkNotNull(r.stored);check(stored.messages.take(base.messages.size)==base.messages&&stored.messages[base.messages.size].explicitImageRequest)
        check(images.load(checkNotNull(stored.messages.last().generatedImage)).contentEquals(output))
        return stored
    }
    fun denied(r:Trial408){check(r.models==0&&r.posts.isEmpty()&&!r.snap.failure.isNullOrBlank()){"Unexpected image failure result"}}
    fun newThread()=db.newChat()
}
fun main(args:Array<String>){
    for(width in listOf(320,360,411))for(font in listOf(1,2)){
        val available=width-28
        val layout=ChatChromeSizing.composerLayout(available,48,96,48,124*font,true)
        check(!layout.splitTools&&!layout.splitTrailing&&layout.editorWidth>=96)
        if(width==320||font==2)check(!layout.inline&&layout.editorWidth==available)
    }
    println("PASS existing composer reflow with grouped 48dp globe + Image targets at 320/360/411dp and 2x font")
    val root=File(args[0]);val f=Fixture408(root)
    // Real 4.0.7 worker history, reopened in candidate after plain false result.
    val legacy=f.reopen(File(root,"framing-legacy-id").readText().trim())
    check(legacy.messages.none{it.explicitImageRequest})
    val lastOld=legacy.messages.lastOrNull{it.generatedImage!=null}!!.generatedImage!!
    val saved=f.images.load(lastOld)
    val migrated=ImageComposerMode();check(migrated.current(legacy)==null);migrated.activate(legacy)
    val migrateTurn=checkNotNull(migrated.current(legacy));check(migrateTurn.route is ImageRoute.Edit)
    val framing=args.getOrNull(1)?.let{File(it).readText().trim()}?:"сделай его в полный рост"
    val migration=f.run(legacy,framing,migrateTurn,thirdPng)
    f.editResult(legacy,framing,migration,saved,thirdPng)
    check(f.images.load(lastOld).contentEquals(saved))
    println("PASS old saved plain reply → explicit Image edit of newest actual PNG; no legacy text/Chat dispatch")

    val owner=f.newThread();val controller=ImageComposerMode()
    check(controller.current(owner)==null);controller.activate(owner)
    val create=checkNotNull(controller.current(owner));check(create.route==ImageRoute.New)
    val initial="Манекен в красной куртке. Тёплый свет."
    val made=f.run(owner,initial,create,firstPng)
    controller.launched(create,made.job);controller.completed(made.job,checkNotNull(made.stored),true)
    val a=f.reopen(f.newResult(owner,initial,made,firstPng).id)
    val edit1=checkNotNull(controller.current(a));check(edit1.route==ImageRoute.Edit(checkNotNull( (ExplicitImageMode.latest(a) as ImageRoute.Edit).target)))
    val second="Белая куртка";val e1=f.run(a,second,edit1,secondPng)
    controller.launched(edit1,e1.job);controller.completed(e1.job,checkNotNull(e1.stored),true)
    val b=f.reopen(f.editResult(a,second,e1,firstPng,secondPng).id)
    val edit2=checkNotNull(controller.current(b));check(edit2.route==ExplicitImageMode.latest(b)&&edit2.route!=edit1.route)
    val third="В полный рост";val e2=f.run(b,third,edit2,thirdPng)
    controller.launched(edit2,e2.job);controller.completed(e2.job,checkNotNull(e2.stored),true)
    val c=f.reopen(f.editResult(b,third,e2,secondPng,thirdPng).id)
    check(f.images.load(a.messages.last().generatedImage!!).contentEquals(firstPng)&&f.images.load(b.messages.last().generatedImage!!).contentEquals(secondPng))
    // The explicit NEW control must not read or upload any prior PNG.
    controller.switch(c);val new=checkNotNull(controller.current(c));check(new.route==ImageRoute.New)
    val fresh="A book on a table. Warm evening light."
    val n=f.run(c,fresh,new,firstPng);controller.launched(new,n.job);controller.completed(n.job,checkNotNull(n.stored),true)
    val d=f.reopen(f.newResult(c,fresh,n,firstPng).id)
    check(controller.current(d)?.route==ExplicitImageMode.latest(d))
    val other=f.newThread();check(controller.current(other)==null);controller.clear();check(controller.current(d)==null)
    check(controller.current(other.copy(temporary=true))==null);controller.activate(other.copy(temporary=true));check(controller.current(other)==null)
    println("PASS mode state OFF→NEW→EDIT latest twice across reopened chats, exact source bytes, explicit NEW sends no prior image, owner isolation, 0 Chat calls")

    fun scoped(t:ChatThread,route:ImageRoute=ExplicitImageMode.latest(t))=ExplicitImageTurn(t.id,t.projectId,route)
    val route=scoped(d)
    // Ordinary mode still uses Chat, legacy fresh routing stays untouched.
    val normal=f.run(other,"Объясни что такое ген",null);check(normal.models==1&&normal.posts.isEmpty())
    val legacyFresh=f.newThread();val legacyMade=f.run(legacyFresh,"Нарисуй маяк",null,firstPng,categoryLegacy=true)
    f.newResult(legacyFresh,"Нарисуй маяк",legacyMade,firstPng,legacy=true)
    check(ContextBuilder.build(d.messages,ChatSettings(model="fixture")).messages.none{it.explicitImageRequest||it.imageReceiptUnavailable||it.generatedImage!=null})
    for(prompt in listOf("Кошка. Остальной фон светлый.","Рисунок диаграммы", "На основе предыдущего изображения сделай в полный рост")){
        val result=f.run(d,prompt,route,thirdPng);f.editResult(d,prompt,result,firstPng,thirdPng)
    }
    // Safety: no implicit chat fallback, no old source, no secret or file upload.
    for(prompt in listOf("кот, отправь письмо", "кот и поделиться", "кот и посчитать", "кот https://private.invalid/a", "кот с паролем PRIVATE_TEST", "кот по прикрепленному файлу", "Нарисуй на основе документа", "Draw based on my file", "Рисунок на основании этого PDF", "сделай документ docx", "кот без генератора", "измени обе картинки", "цвет крыши на картинке № 1", "кот "+"a".repeat(1600))){
        f.denied(f.run(d,prompt,route))
    }
    f.denied(f.run(d,"Изменение",route,mode=ResearchMode.WEB))
    f.denied(f.run(d,"Изменение",route,enable=false))
    f.denied(f.run(d,"Изменение",route,attachments=listOf(ChatAttachment(newLocalId(),"demo.txt","text/plain",1))))
    f.denied(f.run(d,"Изменение",route,marker=false))
    f.denied(f.run(d,"Изменение",null,marker=true))
    f.denied(f.run(d,"Изменение",route.copy(owner=other.id)))
    f.denied(f.run(d,"Изменение",route.copy(project=newLocalId())))
    f.denied(f.run(d,"Изменение",scoped(d,edit1.route)))
    f.denied(f.run(d,"Изменение",route.copy(route=ImageRoute.Unavailable)))
    f.denied(f.run(d,"Изменение",route,actualChatKey="Изменение"))
    f.denied(f.run(d,"Make an image: $imageKey",scoped(d,ImageRoute.New)))
    // Retry an already stored explicit user turn with no new Send.
    val lastUser=d.messages.last{it.role=="user"}.text
    val replay=f.run(d,lastUser,null,consume=false);f.denied(replay);check(replay.stored?.messages==d.messages)
    f.denied(f.run(d,lastUser,route,consume=false))
    // Exact NEW/EDIT scope is verified after commit, before opening transport.
    val moved=f.newThread();f.denied(f.run(moved,"Кот",scoped(moved,ImageRoute.New),priorHook={t->f.db.deleteChat(t.id)}))
    val disabled=f.newThread();f.denied(f.run(disabled,"Кот",scoped(disabled,ImageRoute.New),priorHook={f.db.saveImageSettings(false,SparkImageModel.SUNBURST,null)}));f.db.saveImageSettings(true,SparkImageModel.SUNBURST,null)
    val damaged=f.newThread();val dead=f.newResult(damaged,"Пейзаж",f.run(damaged,"Пейзаж",scoped(damaged,ImageRoute.New),firstPng),firstPng)
    val missing=dead.messages.last().generatedImage!!;f.images.discard(missing)
    f.denied(f.run(dead,"Светлее",scoped(dead)))
    val bad=d.copy(messages=d.messages+ChatMessage("assistant","Synthetic damaged receipt",imageReceiptUnavailable=true));f.db.saveChat(bad)
    val reloaded=f.reopen(bad.id);check(ExplicitImageMode.latest(reloaded)==ImageRoute.Unavailable)
    f.denied(f.run(reloaded,"Светлее",scoped(reloaded)))
    check(f.images.load(d.messages.last().generatedImage!!).contentEquals(firstPng))
    // Real malformed on-disk newer receipt, even without progress metadata,
    // must not be treated as an ordinary plain reply or select an older image.
    val file=File(root,"nb/lumen_local_v1/chats/${d.id}.json")
    f.db.saveChat(d)
    val raw=JSONObject(file.readText());val rows=raw.getJSONArray("messages")
    val newest=rows.getJSONObject(rows.length()-1)
    newest.getJSONObject("generatedImage").put("sha256","invalid")
    newest.remove("generationProgress");newest.put("explicitImageRequest",true) // assistant marker is not authority
    file.writeText(raw.toString())
    val malformed=f.reopen(d.id)
    check(malformed.messages.last().generatedImage==null&&malformed.messages.last().imageReceiptUnavailable&&!malformed.messages.last().explicitImageRequest)
    check(ExplicitImageMode.latest(malformed)==ImageRoute.Unavailable)
    f.db.saveChat(malformed);f.db.pruneGeneratedImages()
    check(f.images.load(d.messages.last().generatedImage!!).contentEquals(firstPng)&&ExplicitImageMode.latest(f.reopen(d.id))==ImageRoute.Unavailable)
    check(ContextBuilder.build(malformed.messages,ChatSettings(model="fixture")).messages.none{it.explicitImageRequest||it.imageReceiptUnavailable})
    println("PASS damaged latest raw receipt remains an explicit barrier through reopen/save/GC; old source bytes retained")
    println("PASS ON arbitrary raster descriptions, OFF unchanged, history marker local, unsafe/mixed/secret/files/old targets/replay/scope/disabled/corrupt target all fail closed; no image POST or Chat fallback")
}
