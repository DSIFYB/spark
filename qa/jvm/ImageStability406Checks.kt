package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import java.util.Random
import javax.crypto.KeyGenerator
import javax.imageio.ImageIO

private val choice=SparkImageConnection(SparkImageModel.SUNBURST,"synthetic-image-credential")
private const val fresh="Нарисуй уютный домик у лесного озера с тёплым вечерним светом и маленькой лодкой на спокойной воде"
private const val edit="Оставь всё как было, но сделай фон светлее и добавь маленькое дерево возле лодки у берега"
private object NoResolver406:ContentResolver(){
    override fun getType(uri:Uri):String?=error("No external inputs")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No external inputs")
    override fun openInputStream(uri:Uri):InputStream?=error("No external inputs")
}
private class MemoryResponse(url:URL,private val file:File,private val declared:Long=file.length(),
                             private val source:ByteArray?=null,private val fail:Boolean=false):HttpURLConnection(url){
    var count=0L;var closed=false;var statusObserved=false;private val digest=MessageDigest.getInstance("SHA-256")
    var sourceBytes=0
    override fun connect()=Unit
    override fun disconnect(){closed=true}
    override fun usingProxy()=false
    override fun getResponseCode()=200.also{statusObserved=true}
    override fun getHeaderField(name:String)=if(name.equals("Content-Type",true))"application/json" else null
    override fun getContentLengthLong()=declared
    override fun getInputStream():InputStream=if(fail)throw OutOfMemoryError("synthetic response allocation fault") else file.inputStream()
    override fun getOutputStream():OutputStream=object:OutputStream(){
        override fun write(b:Int){count++}
        override fun write(b:ByteArray,off:Int,len:Int){count+=len;if(b===source){digest.update(b,off,len);sourceBytes+=len}}
    }
    fun checkWire(expect:ByteArray?=null){
        check(closed&&statusObserved&&requestMethod=="POST"&&!instanceFollowRedirects&&count>0&&fixedContentLengthLong==count)
        if(expect!=null){check(url.toString()==TookenImageClient.EDIT_ENDPOINT)
            if(source!=null)check(sourceBytes==expect.size&&digest.digest().contentEquals(MessageDigest.getInstance("SHA-256").digest(expect)))}
        else check(url.toString()==TookenImageClient.ENDPOINT)
    }
}
private fun differential(){
    fun legacy(raw:String,cap:Int):ByteArray?=runCatching{
        val root=ApiWireJson.objectOrNull(raw)?:return null
        val data=root.optJSONArray("data")?.takeIf{it.length()==1}?:return null
        val text=(data.optJSONObject(0)?.opt("b64_json") as? String)?.takeIf{it.length in 1..cap}?:return null
        Base64.getDecoder().decode(text)
    }.getOrNull()
    fun checkOne(raw:String,cap:Int=256){
        val a=legacy(raw,cap);val b=ApiWireJson.imageBytesOrNull(raw,cap)
        check(if(a==null)b==null else b!=null&&a.contentEquals(b)){"strict JSON/base64 extraction changed"}
    }
    fun envelope(value:String)="""{"data":[{"b64_json":$value}],"extra":{"test":[1,null,true,{"name":"ignored"}]}}"""
    val rand=Random(406)
    repeat(1000){n->
        val bytes=ByteArray(n%127+1).also(rand::nextBytes)
        var b64=Base64.getEncoder().encodeToString(bytes)
        if(n%2==0)b64=b64.trimEnd('=')
        val literal=buildString{append('"');for((i,c) in b64.withIndex()){
            if(i%7==0)append("\\u%04x".format(c.code))else if(c=='/')append("\\/")else append(c)
        };append('"')}
        checkOne(envelope(literal));checkOne(envelope(literal),b64.length-1)
    }
    for(raw in listOf(
        "{}","[]","null","{\"data\":null}","{\"data\":[]}","{\"data\":[1]}","{\"data\":[[{}]]}",
        """{"nested":{"data":[{"b64_json":"AA=="}]}}""", """{"data":{"0":{"b64_json":"AA=="}}}""",
        """{"data":[{"b64_json":"AA=="},{}]}""", """{"data":[{"b64_json":1}]}""",
        """{"data":[{"b64_json":"AA==","b64_json":"AA=="}]}""",
        """{"data":[{"b64_json":"AA==","b64_\u006ason":"AA=="}]}""",
        """{"data":[{"b64_json":"AA=="}],"d\u0061ta":[]}""",
        """{"d\u0061ta":[{"b64_\u006ason":"AA=="}]}""",
        """{"data":[{"b64_json":"AA==","unknown":{"x":1,"\u0078":2}}]}""",
        envelope("\"AA==\"")+" garbage", envelope("\"AA==\"").dropLast(1),
        """{"data":[{"b64_json":"AA=="}],"n":${"[".repeat(50)}0${"]".repeat(50)}}"""))checkOne(raw)
    for(raw in listOf("", "A", "AA=", "A===", "AAAA=", "AA==AA==", "AA==\u00ff", "AA==\\n", "AA== ","AA =", "\\u00ff", "-AAA", "AQ", "AQA", "AQ==", "AQA=")){
        checkOne(envelope("\"$raw\""))
    }
    println("PASS strict differential 2000 escaped/cap cases and malformed/duplicate/depth/base64 controls against previous scanner+JSONObject contract")
}
private fun worker(root:File,body:File,png:File,hash:String){
    val ctx=Context(File(root,"nb").apply{mkdirs()},File(root,"cache").apply{mkdirs()},NoResolver406)
    val encryption=KeyGenerator.getInstance("AES").apply{init(256)}.generateKey()
    val db=ChatStore(ctx,encryption)
    val settings=ChatSettings(baseUrl="https://synthetic.invalid/v1",model="fixture",memoryEnabled=false)
    db.saveSettings(settings);db.saveImageSettings(true,SparkImageModel.SUNBURST,choice.apiKey)
    val config=db.imageSettings()
    val blobRoot=File(ctx.noBackupFilesDir,"lumen_local_v1/generated_images_v1")
    var failDecode=false
    val images=GeneratedImageStore(blobRoot){bytes,w,h->
        if(failDecode)throw OutOfMemoryError("synthetic bitmap allocation fault")
        ImageIO.read(ByteArrayInputStream(bytes)).let{it.width==w&&it.height==h}
    }
    val frame=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.GenerateImage)
    fun run(base:ChatThread,text:String,isEdit:Boolean,failResponse:Boolean=false,failVerify:Boolean=false):ChatThread{
        val thread=base.copy(draft=text).also(db::saveChat);val user=ChatMessage("user",text)
        val request=GenerationRequest(thread,thread.messages+user,thread.title,true,settings,
            ApiConfig(settings.baseUrl,if(isEdit)"" else "synthetic-chat-credential"),null,false,"",
            projectScope=thread.projectId,memoryEndpoint=settings.baseUrl,modelDirectedTools=!isEdit,imageSettings=config)
        val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
        var models=0;var calls=0;var mocks=mutableListOf<MemoryResponse>()
        failDecode=failVerify
        fun make(openSource:ByteArray?,prompt:String,call:ApiCall):GeneratedChatImage{
            // Durable commit precedes actual attempted purchase.
            val committed=checkNotNull(ChatStore(ctx,encryption).getChat(thread.id))
            check(committed.draft.isEmpty()&&committed.messages.last().text==text)
            val opener:(URL)->HttpURLConnection={url->calls++;MemoryResponse(url,body,source=openSource,fail=failResponse).also(mocks::add)}
            val bytes=if(openSource==null)TookenImageClient.generate(choice,prompt,call,open=opener)
                else TookenImageClient.edit(choice,prompt,openSource,call,open=opener)
            return images.save(bytes,call)
        }
        GenerationWorkerExecution.run(ledger,job,{GenerationWorkerStorage(db)}){storage->
            GenerationRunner.run(ledger,job,GenerationBackend(save=storage::save,scopeCheck=storage::scopeCheck,readImage={error("no vision upload")},
                committed={},elapsedMillis=System::currentTimeMillis,stream={_,_,_,emit->check(!isEdit);models++;emit(frame);null},
                streamInfo={_,_,_,_,_,emit->check(!isEdit);models++;emit(frame);null},
                generateImage={_,prompt,call->check(!isEdit);make(null,prompt,call)},
                editImage={_,prompt,target,call->check(isEdit);val source=checkNotNull(loadImageReference(request,db,images,target,prompt,call));make(source,prompt,call)},
                discardImage=images::discard))
        }
        val snap=checkNotNull(ledger.snapshot(thread.id));check(!snap.busy&&calls==1&&models==if(isEdit)0 else 1)
        val persisted=checkNotNull(ChatStore(ctx,encryption).getChat(thread.id))
        check(persisted.messages.count{it.id==user.id}==1&&persisted.messages.single{it.id==user.id}.text==text&&persisted.draft.isEmpty())
        if(isEdit){val previous=checkNotNull(base.messages.last().generatedImage);check(persisted.messages[base.messages.lastIndex].generatedImage==previous)}
        if(failResponse||failVerify){
            check(snap.failure?.contains("Не хватило памяти")==true&&snap.failure?.contains("не повторён")==true)
            check(persisted.messages.last().role=="user"&&persisted.messages.none{it.id==job.assistantId&&it.generatedImage!=null})
        }else{
            check(snap.failure==null){snap.failure.orEmpty()}
            val receipt=checkNotNull(persisted.messages.last().generatedImage)
            check(receipt.sha256==hash&&receipt.sizeBytes.toLong()==png.length()&&receipt==snap.thread.messages.last().generatedImage)
            check(SparkImagePng.sha256(images.load(receipt))==hash)
        }
        check(mocks.single().closed)
        return persisted
    }
    check(fresh.split(' ').size in 15..20&&edit.split(' ').size in 15..20)
    val first=run(db.newChat(),fresh,false)
    val second=run(first,edit,true)
    val before=blobRoot.listFiles()!!.size
    run(second,edit,true,failResponse=true)
    check(blobRoot.listFiles()!!.size==before)
    run(db.newChat(),fresh,false,failVerify=true)
    check(blobRoot.listFiles()!!.size==before)
    println("PASS actual GenerationWorkerExecution/GenerationRunner + reopened ChatStore: near-limit generated PNG and actual edit, unchanged exact user text, one attempt, OOM response/verification visible failure, no duplicate or orphan receipt")
}
fun main(args:Array<String>){
    val body=File(args[0]);val png=File(args[1]);val hash=args[2]
    if(args.getOrNull(3)=="edit-heap"){
        val source=png.readBytes();var calls=0;lateinit var http:MemoryResponse
        val result=TookenImageClient.edit(choice,edit,source,ApiCall(),open={url->calls++;MemoryResponse(url,body,-1,source).also{http=it}})
        http.checkWire(source);check(calls==1&&SparkImagePng.sha256(result)==hash)
        println("PASS constrained heap shared edit response and exact streamed source, one mock edit POST");return
    }
    differential()
    val syntheticFailure=IllegalStateException("synthetic-private-text")
    val oldReceipt=CrashReceiptPolicy.encode("3.5",57,true,syntheticFailure)
    val currentReceipt=CrashReceiptPolicy.encode("4.0.6",75,true,syntheticFailure)
    check(CrashReceiptPolicy.version(oldReceipt)==CrashReceiptPolicy.Version("3.5",57))
    check(CrashReceiptPolicy.version(currentReceipt)==CrashReceiptPolicy.Version("4.0.6",75))
    check(CrashReceiptPolicy.version(oldReceipt)!=CrashReceiptPolicy.version(currentReceipt))
    check("synthetic-private-text" !in currentReceipt)
    check(CrashReceiptPolicy.version(JSONObject(currentReceipt).put("hidden_text","synthetic-private-text").toString())==null)
    println("PASS current/old receipt versions differ; unvalidated report fields stay private")
    val home=Files.createTempDirectory("spark-image-stability").toFile()
    try{worker(home,body,png,hash)}finally{home.deleteRecursively()}
}
