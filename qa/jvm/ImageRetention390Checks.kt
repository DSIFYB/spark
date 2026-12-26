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
import java.nio.file.Files
import javax.imageio.ImageIO

private object NoImageRetentionResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("External access forbidden")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("External access forbidden")
    override fun openInputStream(uri:Uri):InputStream?=error("External access forbidden")
}
private data class RetentionCase(val name:String,val safeIdentity:Boolean,val malformed:(JSONObject,JSONObject,JSONObject)->Unit)
fun main(args:Array<String>){
    val baseline=args.singleOrNull()=="--baseline"
    val png=ByteArrayOutputStream().also{check(ImageIO.write(BufferedImage(5,3,BufferedImage.TYPE_INT_ARGB),"png",it))}.toByteArray()
    val known=listOf(
        RetentionCase("future field",true){_,_,receipt->receipt.put("futureFormat","v2")},
        RetentionCase("bad width",true){_,_,receipt->receipt.put("width",0)},
        RetentionCase("wrong hash",true){_,_,receipt->receipt.put("sha256","broken")},
        RetentionCase("missing metadata",true){_,_,receipt->receipt.remove("width")},
        RetentionCase("unknown role",true){_,row,_->row.put("role","user")}
    )
    val unknown=listOf(
        RetentionCase("missing ID",false){_,_,receipt->receipt.remove("id")},
        RetentionCase("invalid path ID",false){_,_,receipt->receipt.put("id","../must-not-touch")},
        RetentionCase("numeric ID",false){_,_,receipt->receipt.put("id",42)},
        RetentionCase("scalar receipt",false){_,row,_->row.put("generatedImage","unreadable")},
        RetentionCase("null receipt",false){_,row,_->row.put("generatedImage",JSONObject.NULL)},
        RetentionCase("array receipt",false){_,row,_->row.put("generatedImage",JSONArray())},
        RetentionCase("wrong messages shape",false){record,_,_->record.put("messages",JSONObject())},
        RetentionCase("missing messages",false){record,_,_->record.remove("messages")},
        RetentionCase("malformed message row",false){record,_,_->record.put("messages",JSONArray().put("unreadable"))}
    )
    fun withStorage(block:(Context,ChatStore,GeneratedImageStore,File,File)->Unit){
        val temp=Files.createTempDirectory("spark-image-retain390").toFile()
        try{
            val ctx=Context(File(temp,"nb").apply{mkdirs()},File(temp,"cache").apply{mkdirs()},NoImageRetentionResolver)
            val db=ChatStore(ctx)
            val root=File(ctx.noBackupFilesDir,"lumen_local_v1")
            val blobs=File(root,"generated_images_v1")
            val imageStore=GeneratedImageStore(blobs){actual,w,h->
                ImageIO.read(ByteArrayInputStream(actual)).let{it.width==w&&it.height==h}
            }
            block(ctx,db,imageStore,root,blobs)
        }finally{temp.deleteRecursively()}
    }
    fun attach(db:ChatStore,receipt:GeneratedChatImage,project:String?=null):Pair<ChatThread,SparkImageTarget>{
        val msg=ChatMessage("assistant","Изображение готово.",generatedImage=receipt)
        val t=db.newChat(project).copy(messages=listOf(ChatMessage("user","Нарисуй лису"),msg)).also(db::saveChat)
        return t to checkNotNull(SparkImageTarget.of(t.id,msg.id,receipt))
    }
    fun record(root:File,chat:ChatThread)=File(root,"chats/${chat.id}.json")
    for(case in known+unknown)withStorage{ctx,db,images,root,blobs->
        val receipt=images.save(png,ApiCall())
        val (owner,target)=attach(db,receipt)
        val sibling=images.save(png,ApiCall())
        val project=db.newProject("Isolated project")
        val (other,otherTarget)=attach(db,sibling,project.id)
        val ordinary=db.newChat().copy(draft="Keep draft",messages=listOf(ChatMessage("user","Химия"),ChatMessage("assistant","Краткий ответ"))).also(db::saveChat)
        val workspace=WorkspaceRepository(ctx)
        val task=workspace.createWorkTask("Work independent","Keep separate local work task",autoOutputs=true,linkedChatId=ordinary.id)
        val orphan=images.save(png,ApiCall())
        val original=record(root,owner).readText()
        val raw=JSONObject(original)
        val row=raw.getJSONArray("messages").getJSONObject(1)
        case.malformed(raw,row,row.getJSONObject("generatedImage"))
        val changed=raw.toString().also{record(root,owner).writeText(it)}
        val siblingRecord=record(root,other).readBytes();val ordinaryRecord=record(root,ordinary).readBytes()
        val sentinel=File(root,"must-not-touch").apply{writeText("sibling sentinel")}
        val cold=ChatStore(ctx)
        // Presentation refuses the receipt both before and after retention.
        check(target.receipt(cold.getChat(owner.id))==null){case.name}
        check(target.receipt(cold.getChat(other.id))==null&&otherTarget.receipt(cold.getChat(other.id))==sibling)
        cold.pruneGeneratedImages()
        val keep=File(blobs,receipt.id).isFile
        check(keep==!baseline){"${case.name}: actual retained $keep; baseline $baseline"}
        if(!baseline)check(images.load(receipt).contentEquals(png))
        check(File(blobs,orphan.id).isFile==(!baseline&&!case.safeIdentity)){"${case.name}: genuine orphan policy"}
        check(images.load(sibling).contentEquals(png)&&otherTarget.receipt(cold.getChat(other.id))==sibling)
        check(target.receipt(cold.getChat(owner.id))==null&&record(root,owner).readText()==changed)
        check(record(root,other).readBytes().contentEquals(siblingRecord)&&record(root,ordinary).readBytes().contentEquals(ordinaryRecord))
        check(WorkspaceRepository(ctx).getWorkTask(task.id)==task&&task.modelCalls==0&&sentinel.readText()=="sibling sentinel")
        // Repair was deliberate fixture action, not sweeping side effect. A
        // retained file with original valid metadata can now be opened again.
        record(root,owner).writeText(original)
        check(target.receipt(ChatStore(ctx).getChat(owner.id))==receipt)
        check(runCatching{images.load(receipt).contentEquals(png)}.getOrDefault(false)==!baseline)
        ChatStore(ctx).pruneGeneratedImages()
        check(!File(blobs,orphan.id).exists())
    }
    println(if(baseline)"BASELINE: ${known.size+unknown.size} readable damaged/unknown references lost genuine stored PNG, despite refusal to display"
        else "PASS: ${known.size} known-ID damaged references retained, real orphans removed; ${unknown.size} unidentifiable reference/message shapes retain all until safe; no fake receipt or other-chat/Work mutation")
    // Host org.json rejects duplicated keys that Android can accept. Exercise
    // both exact host paths and the shared strict syntax gate; never claim an
    // Android JSONObject reproduction from this JVM-only test.
    val malformedRaw=listOf<(String,String,String)->String>(
        {text,_,_->text.dropLast(1)+",\"messages\":[]}"},
        {text,_,other->text.replaceFirst("\"generatedImage\":","\"generatedImage\":{\"id\":\"$other\"},\"generatedImage\":")},
        {text,_,other->text.replaceFirst("\"generatedImage\":","\"generated\\u0049mage\":{\"id\":\"$other\"},\"generatedImage\":")},
        {text,id,other->text.replaceFirst("\"id\":\"$id\"","\"id\":\"$other\",\"id\":\"$id\"")},
        {text,_,_->text+" trailing"},
        {text,_,_->text.replaceFirst("\"generatedImage\":","'generatedImage':")},
        {text,_,_->text.dropLast(1)+",\"futureNested\":"+"[".repeat(50)+"0"+"]".repeat(50)+"}"}
    )
    var oldAmbiguousDeletes=0
    for(mutate in malformedRaw)withStorage{ctx,db,images,root,blobs->
        val first=images.save(png,ApiCall());val second=images.save(png,ApiCall());val orphan=images.save(png,ApiCall())
        val (owner,_)=attach(db,first);val file=record(root,owner);val original=file.readText()
        val raw=mutate(original,first.id,second.id);check(raw!=original&&ApiWireJson.objectOrNull(raw)==null)
        file.writeText(raw);ChatStore(ctx).pruneGeneratedImages()
        val present=listOf(first,second,orphan).count{File(blobs,it.id).isFile}
        if(baseline)oldAmbiguousDeletes+=3-present else check(present==3)
        check(file.readText()==raw)
        file.writeText(original);ChatStore(ctx).pruneGeneratedImages()
        check(!File(blobs,second.id).exists()&&!File(blobs,orphan.id).exists())
        if(!baseline)check(images.load(first).contentEquals(png))
    }
    withStorage{ctx,db,images,root,blobs->
        val first=images.save(png,ApiCall());val orphan=images.save(png,ApiCall());val (owner,target)=attach(db,first)
        val file=record(root,owner);val original=file.readText()
        val at=original.substring(0,original.indexOf(first.id)).toByteArray(Charsets.UTF_8).size
        val invalid=original.toByteArray(Charsets.UTF_8).also{it[at]=0xc0.toByte()}
        file.writeBytes(invalid);ChatStore(ctx).pruneGeneratedImages()
        check(File(blobs,first.id).isFile==!baseline&&File(blobs,orphan.id).isFile==!baseline&&file.readBytes().contentEquals(invalid))
        file.writeText(original);check(target.receipt(ChatStore(ctx).getChat(owner.id))==first)
        if(!baseline)check(images.load(first).contentEquals(png))
        ChatStore(ctx).pruneGeneratedImages();check(!File(blobs,orphan.id).exists())
    }
    withStorage{ctx,db,images,root,blobs->
        val first=images.save(png,ApiCall());val orphan=images.save(png,ApiCall());val (owner,target)=attach(db,first)
        val f=record(root,owner);val original=f.readText()
        f.writeText(original.dropLast(1)+",\"futurePadding\":\""+"x".repeat(16*1024*1024)+"\"}")
        check(f.length()>16L*1024*1024&&target.receipt(ChatStore(ctx).getChat(owner.id))==first)
        ChatStore(ctx).pruneGeneratedImages()
        check(File(blobs,orphan.id).isFile==!baseline&&images.load(first).contentEquals(png))
        // Bound belongs to reclamation only; ordinary history remains readable.
        check(f.length()>16L*1024*1024&&target.receipt(ChatStore(ctx).getChat(owner.id))==first)
        f.writeText(original);ChatStore(ctx).pruneGeneratedImages();check(!File(blobs,orphan.id).exists())
    }
    println(if(baseline)"BASELINE: invalid UTF-8 loses PNG; $oldAmbiguousDeletes candidate blobs removed across ${malformedRaw.size} raw syntax cases on host only; oversized valid record still readable"
        else "PASS: ${malformedRaw.size} strict ambiguous syntax cases, invalid UTF-8 and >16 MiB record hold candidates; repair resumes ordinary cleanup; no tighter history/share parser")
    withStorage{ctx,db,images,root,blobs->
        val receipt=images.save(png,ApiCall())
        val (first,target)=attach(db,receipt)
        val (second,secondTarget)=attach(db,receipt)
        val orphan=images.save(png,ApiCall())
        db.pruneGeneratedImages()
        check(!File(blobs,orphan.id).exists()&&target.receipt(db.getChat(first.id))==receipt)
        // A genuine deletion must not collect another chat's reference.
        db.deleteChat(first.id)
        check(db.getChat(first.id)==null&&target.receipt(db.getChat(first.id))==null&&secondTarget.receipt(db.getChat(second.id))==receipt)
        check(images.load(receipt).contentEquals(png))
        db.deleteChat(second.id);check(!File(blobs,receipt.id).exists())
        // Unpublished/cancelled save and genuinely abandoned pending blob.
        val cancel=ApiCall().apply{cancel()}
        val names=blobs.listFiles().orEmpty().map{it.name}.toSet()
        check(runCatching{images.save(png,cancel)}.isFailure&&blobs.listFiles().orEmpty().map{it.name}.toSet()==names)
        val crash=images.save(png,ApiCall());db.pruneGeneratedImages();check(!File(blobs,crash.id).exists())
        val kept=images.save(png,ApiCall());val (owner,valid)=attach(db,kept)
        val inaccessible=images.save(png,ApiCall());val broken=db.newChat();val old=record(root,broken).readBytes()
        record(root,broken).writeText("{broken")
        ChatStore(ctx).pruneGeneratedImages();check(File(blobs,inaccessible.id).exists()&&images.load(kept).contentEquals(png))
        check(valid.receipt(ChatStore(ctx).getChat(owner.id))==kept)
        record(root,broken).writeBytes(old)
        ChatStore(ctx).pruneGeneratedImages();check(!File(blobs,inaccessible.id).exists())
        var now=100L
        val tickets=SparkImageShareTickets{now}
        val token=tickets.issue(valid,kept.sizeBytes);check(tickets.find(token)!=null)
        now+=300_000;check(tickets.find(token)==null&&valid.receipt(ChatStore(ctx).getChat(owner.id))==kept)
    }
    println("PASS valid same-blob cross-chat reference, explicit deletion, orphan/cancel/crash cleanup, corrupt JSON fail closed and expired share ticket; no model/network calls")
    withStorage{ctx,db,images,root,blobs->
        val settings=ChatSettings(baseUrl="https://image-retention.invalid/v1",model="fixture",memoryEnabled=false,contextTokens=8192)
        db.saveSettings(settings)
        val choice=SparkImageSettings(enabled=true,hasKey=true,revision=newLocalId())
        var modelCalls=0;var imageCalls=0;var made:GeneratedChatImage?=null
        fun send(prompt:String,image:Boolean,stop:Boolean=false):ChatThread{
            val t=db.newChat().copy(draft=prompt).also(db::saveChat)
            val request=GenerationRequest(t,listOf(ChatMessage("user",prompt)),t.title,true,settings,
                ApiConfig(settings.baseUrl,"synthetic-fixture-key"),null,false,"",memoryEndpoint=settings.baseUrl,
                modelDirectedTools=image,imageSettings=choice.takeIf{image})
            val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
            val storage=GenerationWorkerStorage(db)
            GenerationRunner.run(ledger,job,GenerationBackend(save=storage::save,scopeCheck=storage::scopeCheck,
                readImage={error("No image upload")},committed={},elapsedMillis=System::currentTimeMillis,
                stream={actual,wire,call,emit->
                    check(actual.config.baseUrl==settings.baseUrl&&actual.settings.model==settings.model)
                    check(wire.count{it.role=="user"}==1&&wire.none{it.text.contains("futureFormat")})
                    call.check();modelCalls++
                    emit(if(image)ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.GenerateImage)else "Обычный ответ.");null
                },generateImage={config,brief,call->
                    check(config==choice&&brief=="лису");imageCalls++
                    images.save(png,call).also{made=it;if(stop)call.cancel()}
                },discardImage={db.pruneGeneratedImages(setOf(it.id))}))
            val done=checkNotNull(ledger.snapshot(t.id));check(!done.busy&&done.stopped==stop)
            if(!stop)check(done.failure==null&&done.committed){done.failure.orEmpty()}
            return checkNotNull(ChatStore(ctx).getChat(t.id))
        }
        val owner=send("Нарисуй лису",true)
        val receipt=checkNotNull(made);val msg=owner.messages.last()
        val target=checkNotNull(SparkImageTarget.of(owner.id,msg.id,receipt))
        check(target.receipt(owner)==receipt&&modelCalls==1&&imageCalls==1)
        val original=record(root,owner).readBytes()
        val raw=JSONObject(String(original,Charsets.UTF_8));raw.getJSONArray("messages").getJSONObject(1).getJSONObject("generatedImage").put("futureFormat","v2")
        // Real legacy AtomicFile backup restoration; base is an old valid
        // record, backup is authoritative newer unknown receipt metadata.
        val (alias,_)=attach(db,receipt)
        val backup=File(record(root,owner).path+".bak");backup.writeText(raw.toString())
        // Explicit deletion targets one valid alias; that must not erase the
        // known but UI-hidden reference in another chat's recovered backup.
        db.deleteChat(alias.id)
        check(!backup.exists()&&record(root,owner).readText()==raw.toString())
        check(File(blobs,receipt.id).isFile==!baseline)
        ChatStore(ctx).pruneGeneratedImages()
        check(target.receipt(ChatStore(ctx).getChat(owner.id))==null&&File(blobs,receipt.id).isFile==!baseline)
        val ordinary=send("Что такое клетка?",false)
        check(ordinary.messages.last().text=="Обычный ответ."&&ordinary.messages.last().generatedImage==null&&modelCalls==2&&imageCalls==1)
        val stopped=send("Нарисуй лису",true,true);val cancelled=checkNotNull(made)
        check(modelCalls==3&&imageCalls==2&&stopped.messages.none{it.generatedImage!=null}&&!File(blobs,cancelled.id).exists())
        val repo=WorkspaceRepository(ctx)
        val work=repo.createWorkTask("Local Work","Создай отчёт в Markdown",baseUrl=settings.baseUrl,model=settings.model,autoOutputs=true,linkedChatId=ordinary.id)
        var workCalls=0
        val result=checkNotNull(WorkRunner.run(work.id,ApiCall(),WorkBackend(get=repo::getWorkTask,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
            model={frozen,wire,call,emit->
                check(frozen.baseUrl==settings.baseUrl&&frozen.model==settings.model);call.check();workCalls++
                val payload=JSONObject(wire.last().text)
                if(workCalls==1)emit("""{"steps":[{"tool":"compose","title":"Итог"},{"tool":"save_artifact","title":"Сохранение","name":"report.md","format":"md"}]}""")
                else emit(JSONObject().put("answer","Готово.").put("files",JSONArray().put(JSONObject().put("step_id",payload.getJSONArray("output_targets").getJSONObject(0).getString("step_id")).put("content","# Локальный отчёт\n\nСодержимое сохранено."))).toString());null
            })))
        check(workCalls==2&&result.modelCalls==2&&result.status==WorkStatus.COMPLETE){result.error.orEmpty()}
        val artifact=result.artifacts.single();val body=repo.openArtifact(result.id,artifact.id)!!.use{String(it.readBytes(),Charsets.UTF_8)}
        check(body=="# Локальный отчёт\n\nСодержимое сохранено.")
        ChatStore(ctx).pruneGeneratedImages()
        check(WorkspaceRepository(ctx).getWorkTask(result.id)==result&&ChatStore(ctx).getChat(ordinary.id)?.messages==ordinary.messages)
        check(File(blobs,receipt.id).isFile==!baseline&&record(root,owner).readText()==raw.toString())
        record(root,owner).writeBytes(original)
        check(target.receipt(ChatStore(ctx).getChat(owner.id))==receipt)
        if(!baseline)check(images.load(receipt).contentEquals(png))
        db.deleteChat(owner.id);check(!File(blobs,receipt.id).exists())
    }
    println("PASS actual GenerationRunner image→legacy backup→reopen, ordinary Chat 1 mock model call, cancelled image mock dispatch unchanged, targeted GC, actual Work 2 mock calls and real Markdown; no new API requests")
}
