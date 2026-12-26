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

private object NoOutside407:ContentResolver(){
    override fun getType(uri:Uri):String?=error("No outside inputs")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No outside inputs")
    override fun openInputStream(uri:Uri):java.io.InputStream?=error("No outside inputs")
}
private fun png407(n:Int)=ByteArrayOutputStream().also{out->
    val image=BufferedImage(5+n,4,BufferedImage.TYPE_INT_ARGB);image.setRGB(0,0,0xff00ff00.toInt()+n)
    check(ImageIO.write(image,"png",out))
}.toByteArray()
private val originalPng=png407(0)
private val outputPng=png407(1)
private val extraPng=png407(2)
private const val origin="Нарисуй манекен в красной куртке и серых брюках"
private const val edit="можешь поменять цвет куртки на зелёный"
private const val strongRetry="оставь всё как на предыдущей картинке, только поменяй цвет куртки на зелёный"
private const val plaintextRefusal="Synthetic text model response, no image result."
private const val chatKey="fixture-chat-407-key"
private const val imageKey="fixture-image-407-key"
private class Http407(url:URL,bytes:ByteArray):HttpURLConnection(url){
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
private data class Trial407(val snap:GenerationSnapshot,val stored:ChatThread,val models:Int,val posts:List<Http407>,val editCalls:Int)
private class Fixture407(private val root:File){
    private val ctx=Context(File(root,"nb").apply{mkdirs()},File(root,"cache").apply{mkdirs()},NoOutside407)
    private val encryption=SecretKeySpec(ByteArray(32){(it*7+12).toByte()},"AES")
    val db=ChatStore(ctx,encryption)
    private val settings=ChatSettings(baseUrl="https://synthetic407.invalid/v1",model="fixture",memoryEnabled=false)
    private val blobs=File(ctx.noBackupFilesDir,"lumen_local_v1/generated_images_v1")
    val images=GeneratedImageStore(blobs){actual,w,h->ImageIO.read(ByteArrayInputStream(actual)).let{it.width==w&&it.height==h}}
    init{db.saveSettings(settings);if(!db.imageSettings().hasKey)db.saveImageSettings(true,SparkImageModel.SUNBURST,imageKey)}
    fun reopen(id:String)=checkNotNull(ChatStore(ctx,encryption).getChat(id))
    fun run(base:ChatThread,text:String,fresh:Boolean=false,output:ByteArray=outputPng,mode:ResearchMode=ResearchMode.OFF,
            enable:Boolean=true,consume:Boolean=true,attachments:List<ChatAttachment> = emptyList()):Trial407{
        val user=ChatMessage("user",text,attachments=attachments)
        val t=if(consume)base.copy(draft=text,draftAttachments=attachments)else base
        val turns=if(consume)t.messages+user else t.messages.take(t.messages.indexOfLast{it.role=="user"}+1).also{
            check(it.lastOrNull()?.text==text)
        }
        db.saveChat(t)
        val request=GenerationRequest(t,turns,t.title,consume,settings,
            ApiConfig(settings.baseUrl,chatKey),null,false,"",researchMode=mode,projectScope=t.projectId,memoryEndpoint=settings.baseUrl,
            modelDirectedTools=true,imageSettings=db.imageSettings().takeIf{enable})
        val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
        var models=0;var edits=0;val posts=mutableListOf<Http407>()
        fun model(wire:List<RequestMessage>,emit:(String)->Unit){
            models++
            if(fresh){check(wire.any{it.role=="system"&&"generate_image" in it.text});emit(ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.GenerateImage))}
            else emit(plaintextRefusal)
        }
        fun open(url:URL)=Http407(url,output).also(posts::add)
        fun connection(c:SparkImageSettings)=checkNotNull(db.imageConnection(c))
        GenerationWorkerExecution.run(ledger,job,{GenerationWorkerStorage(db)}){storage->
            GenerationRunner.run(ledger,job,GenerationBackend(save=storage::save,scopeCheck=storage::scopeCheck,readImage={error("Unauthorized vision upload")},
                committed={},elapsedMillis=System::currentTimeMillis,stream={_,wire,_,emit->model(wire,emit);null},
                streamInfo={_,wire,_,_,_,emit->model(wire,emit);null},
                generateImage={c,brief,call->check(fresh);images.save(TookenImageClient.generate(connection(c),brief,call,open=::open),call)},
                editImage={c,brief,target,call->edits++;check(reopen(t.id).messages.last().text==text)
                    val source=checkNotNull(loadImageReference(request,db,images,target,brief,call))
                    images.save(TookenImageClient.edit(connection(c),brief,source,call,open=::open),call)},discardImage=images::discard))
        }
        val done=checkNotNull(ledger.snapshot(t.id));check(!done.busy)
        return Trial407(done,reopen(t.id),models,posts,edits)
    }
    fun makeOrigin(prompt:String=origin):ChatThread {
        val r=run(db.newChat(),prompt,fresh=true,output=originalPng)
        check(r.models==1&&r.posts.size==1&&r.editCalls==0&&r.snap.failure==null)
        r.posts.single().checkWire();check(r.posts.single().url.toString()==TookenImageClient.ENDPOINT)
        check(images.load(checkNotNull(r.stored.messages.last().generatedImage)).contentEquals(originalPng))
        return r.stored
    }
    fun edited(base:ChatThread,text:String,r:Trial407,source:ByteArray=originalPng,output:ByteArray=outputPng):Pair<ChatThread,String>{
        check(r.models==0&&r.posts.size==1&&r.editCalls==1&&r.snap.failure==null){"Expected exact 0 chat/1 edit; models=${r.models}, posts=${r.posts.size}, edits=${r.editCalls}, failure=${r.snap.failure}"}
        val parts=r.posts.single().parts();check(parts.getValue("image").contentEquals(source))
        val prompt=parts.getValue("prompt").toString(Charsets.UTF_8);check(text in prompt&&chatKey !in prompt&&imageKey !in prompt&&plaintextRefusal !in prompt)
        check(r.stored.messages.take(base.messages.size)==base.messages&&r.stored.messages[base.messages.size].text==text)
        val receipt=checkNotNull(r.stored.messages.last().generatedImage);check(!base.messages.any{it.generatedImage?.id==receipt.id}&&images.load(receipt).contentEquals(output))
        base.messages.mapNotNull{it.generatedImage}.forEach{previous->check(images.load(previous).size==previous.sizeBytes&&previous.id !in prompt&&previous.sha256 !in prompt)}
        return r.stored to prompt
    }
    fun noPost(r:Trial407){check(r.posts.isEmpty()&&r.editCalls==0)}
}
fun main(args:Array<String>){
    val mode=args[0];val root=File(args[1]).apply{mkdirs()};val f=Fixture407(root)
    // Optional private reproducer is supplied externally; no actual user text
    // or screenshot is committed or printed. Public fixture is synthetic.
    val privatePrompt=args.getOrNull(2)?.let{File(it).readLines().also{lines->check(lines.size==3)}}
    val inputOrigin=privatePrompt?.get(0)?:origin;val inputEdit=privatePrompt?.get(1)?:edit;val inputRetry=privatePrompt?.get(2)?:strongRetry
    if(mode=="baseline"){
        for(marker in listOf("legacy-id","legacy-repeat-id")){
            val base=f.makeOrigin(inputOrigin)
            val user=ChatMessage("user",inputEdit)
            check(SparkImageIntent.forTurn(base,base.messages+user)==null)
            val result=f.run(base,inputEdit)
            check(result.models==1&&result.posts.isEmpty()&&result.editCalls==0&&result.stored.messages.last().text==plaintextRefusal)
            check(result.stored.messages.count{it.generatedImage!=null}==1&&f.images.load(base.messages.last().generatedImage!!).contentEquals(originalPng))
            File(root,marker).writeText(result.stored.id)
        }
        println("REPRO baseline real worker+reopened ChatStore: 1 mock chat model, 0 image POST; old PNG unchanged; ordinary reply persisted")
        return
    }
    check(mode=="candidate")
    val legacy=f.reopen(File(root,"legacy-id").readText().trim())
    check(legacy.messages.last().text==plaintextRefusal&&legacy.messages[legacy.messages.lastIndex-1].text==inputEdit)
    val weak=SparkImageIntent.forTurn(legacy,legacy.messages+ChatMessage("user","можешь сделать фон белым"))
    check(weak?.brief==null)
    val (_,retryBrief)=f.edited(legacy,inputRetry,f.run(legacy,inputRetry))
    check(inputEdit in retryBrief&&retryBrief.lastIndexOf(inputEdit)<retryBrief.lastIndexOf(inputRetry))
    val repeatBase=f.reopen(File(root,"legacy-repeat-id").readText().trim())
    // The automatic retry path consumes no new user draft and must never edit.
    val replay=f.run(repeatBase,inputEdit,consume=false);f.noPost(replay);check(replay.stored.messages==repeatBase.messages)
    val (_,repeatBrief)=f.edited(repeatBase,inputEdit,f.run(repeatBase,inputEdit))
    check(repeatBrief.indexOf(inputEdit)==repeatBrief.lastIndexOf(inputEdit))
    val base=f.makeOrigin(inputOrigin)
    val route=SparkImageIntent.forTurn(base,base.messages+ChatMessage("user",inputEdit))
    check(route?.issue==null&&route?.target!=null&&route.brief?.contains(inputEdit)==true)
    val (after,_)=f.edited(base,inputEdit,f.run(base,inputEdit))
    check(f.images.load(base.messages.last().generatedImage!!).contentEquals(originalPng))
    if(privatePrompt!=null){println("PASS private exact classifier/real worker/migration reproduced and fixed (no private text in logs)");return}
    val follow="можешь сделать фон белым"
    val (_,latest)=f.edited(after,follow,f.run(after,follow,output=extraPng),outputPng,extraPng)
    check(inputEdit !in latest&&follow in latest)
    println("PASS direct polite edit and persisted old model-refusal retry via strong reference or identical new request; latest PNG exactly once, old PNG untouched, no completed edits replay or auto-retry")
    for(text in listOf(
        "Можешь поменять цвет крыши на зелёный?", "Можете изменить фон на голубой",
        "Можешь, пожалуйста, поменять цвет куртки на чёрный", "Можно заменить цвет куртки с красного на белый",
        "Пожалуйста, можешь сделать куртку светлее", "Можешь сделать цвет куртки более светлым",
        "Не мог бы поменять цвет куртки на бежевый?", "Можешь теперь поменять цвет крыши на бордовый",
        "Could you change the background to white?", "Можешь отредактировать предыдущую картинку, добавить красный зонт?",
        "Можешь убрать дерево с картинки?", "Измени изображение, добавь красный зонт",
        "Можешь изменить фон предыдущего изображения на светлый", "Можешь поменять цвет волос на каштановый",
        "Можешь поменять цвет крыши на картинке на зелёный?")){
        val before=f.makeOrigin();val result=f.run(before,text)
        f.edited(before,text,result)
    }
    println("PASS 15 natural RU/EN edits (capitalization, polite comma, different verbs, visual target, explicit source/object); each 0 chat + 1 exact multipart edit")
    val protected=listOf(
        "можешь поменять цвет куртки?", "можешь поменять цвет на белый?", "можешь поменять фон на другой",
        "можешь поменять цвет красной куртки", "можешь поменять фон на завтра",
        "можешь поменять цвет крыши на картинке?", "можешь поменять цвет крыши на этом изображении?",
        "можешь поменять цвет с красного на белый?", "можешь поменять фон на новый",
        "можешь поменять цвет куртки на пароль PRIVATE_TEST_ONLY", "можешь поменять цвет куртки на белый и отправить",
        "можешь поменять цвет куртки на белый и поделиться в соцсетях", "можешь поменять цвет куртки на белый и поискать картинки",
        "можешь поменять цвет куртки на белый без генератора", "можешь поменять цвет куртки на белый на первой картинке",
        "можешь поменять цвет куртки на белый на обеих картинках", "можешь изменить цвет обеих картинок на красный",
        "можешь изменить цвет 2 картинок на красный", "можешь поменять цвет крыши на зелёный на картинке № 1",
        "Можешь поменять цвет куртки на белый. Потом отправить письмо")
    for(text in protected){
        val before=f.makeOrigin();val r=f.run(before,text);f.noPost(r);check(r.models==0){"Expected local refusal or clarification"}
        check(r.stored.messages.count{it.generatedImage!=null}==1)
    }
    val ordinary=listOf("можешь объяснить как поменять цвет куртки", "можешь не менять цвет куртки",
        "можешь поменять цвет сайта на белый", "можешь поменять цвет кнопки на белый", "поменять цвет текста на белый",
        "Could you change the background of this chat to white?", "Change the color of the interface to green", "можешь поменять расписание на завтра",
        "можешь отредактировать файл", "можешь убрать задачу", "можешь изменить цвет темы на зелёный")
    for(text in ordinary){val r=f.run(f.makeOrigin(),text);f.noPost(r);check(r.models==1)}
    val noSource=f.run(f.db.newChat(),edit);f.noPost(noSource)
    val gap=f.makeOrigin().let{it.copy(messages=it.messages+listOf(ChatMessage("user","Спасибо"),ChatMessage("assistant","Пожалуйста")))}
    f.noPost(f.run(gap,edit));f.noPost(f.run(f.makeOrigin(),edit,mode=ResearchMode.WEB));f.noPost(f.run(f.makeOrigin(),edit,enable=false))
    val subject=f.makeOrigin();val latestUser=ChatMessage("user",edit)
    check(SparkImageIntent.forTurn(subject.copy(temporary=true),subject.messages+latestUser)==null)
    val attached=latestUser.copy(attachments=listOf(ChatAttachment(newLocalId(),"fixture.txt","text/plain",1)))
    check(SparkImageIntent.forTurn(subject,subject.messages+attached)==null)
    val duplicate=subject.copy(messages=subject.messages+subject.messages)
    check(SparkImageIntent.forTurn(duplicate,duplicate.messages+latestUser)?.brief==null)
    val multiple=f.edited(subject,edit,f.run(subject,edit)).first
    f.noPost(f.run(multiple,"можешь поменять цвет куртки на белый на первой картинке"))
    val damaged=f.makeOrigin();val old=damaged.messages.last().generatedImage!!;f.images.discard(old)
    val broken=f.run(damaged,edit);check(broken.posts.isEmpty()&&broken.snap.failure!=null&&broken.stored.messages.count{it.generatedImage!=null}==1)
    println("PASS 20 local ambiguous/mixed/secret/older-source controls, 11 ordinary nonvisual/education/UI controls, no source/gap/research/disabled/replay/temp/attachment/duplicate/deleted-source protections")
}
