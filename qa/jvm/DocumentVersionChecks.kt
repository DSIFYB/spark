package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.concurrent.CancellationException
import java.util.zip.ZipInputStream
import org.json.JSONObject

private object DocumentResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external source")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external source")
    override fun openInputStream(uri:Uri):InputStream?=error("no external source")
}
fun main(){
    val home=Files.createTempDirectory("spark-document-versions-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},DocumentResolver)
    val chats=ChatStore(ctx)
    var checks=0
    fun test(label:String,fn:()->Unit){fn();checks++;println("PASS: $label")}
    val original="# Биология\n\nТочный старый абзац.\n\nКонец документа."
    val created=ChatArtifact.create(ctx,ChatArtifactReply.Draft(ArtifactFormat.DOCX,"Учебный документ.docx",original))
    val msg=ChatMessage("assistant",ChatArtifact.summary(created),chatArtifact=created)
    val chat=chats.newChat().copy(messages=listOf(ChatMessage("user","Сделай документ"),msg))
    chats.saveChat(chat)
    val originalChat=checkNotNull(chats.getChat(chat.id))
    val originalFile=File(ctx.cacheDir,"workspace-artifacts/${created.cacheId}.docx")
    val originalBytes=originalFile.readBytes()
    val source=checkNotNull(DocumentSourceResolver.resolve(ctx,DocumentOrigin(DocumentOriginKind.CHAT,chat.id,msg.id)))
    val store=DocumentVersionStore(ctx)
    try{
        test("exact durable Chat/Agent identifiers only; no pasted text or sibling metadata accepted"){
            check(source.text==original&&source.name==created.name&&source.format==ArtifactFormat.DOCX)
            check(DocumentSourceResolver.resolve(ctx,source.origin)==source)
            check(DocumentSourceResolver.resolve(ctx,source.origin.copy(itemId=newLocalId()))==null)
            check(DocumentSourceResolver.chat(originalChat.copy(messages=listOf(msg.copy(role="user"))),msg.id)==null)
            check(DocumentSourceResolver.chat(originalChat.copy(messages=listOf(msg,msg)),msg.id)==null)
            val agent=chats.getOrCreateAgentProfile()
            val permanent=checkNotNull(chats.getChat(agent.chatId)).copy(messages=listOf(msg.copy(id=newLocalId())))
            chats.saveChat(permanent)
            check(DocumentSourceResolver.resolve(ctx,DocumentOrigin(DocumentOriginKind.CHAT,permanent.id,permanent.messages.last().id))?.text==original)
        }
        test("Work artifact resolves preceding completed canonical outputFiles, not later sibling/summary"){
            val id=newLocalId();val other=newLocalId(); val a=WorkArtifact(id,"Теория.docx",ArtifactFormat.DOCX.mime,ArtifactFormat.DOCX,100,100L,"$id.docx")
            val compose=WorkStep(title="Draft",tool=WorkTool.COMPOSE,status=WorkStepStatus.COMPLETED,output="UNRELATED_SUMMARY",
                outputFiles=listOf(WorkOutputContent(id,"# Старый текст\n\nНужный документ"),WorkOutputContent(other,"UNRELATED_FILE")))
            val save=WorkStep(id=id,title="Save",tool=WorkTool.SAVE_ARTIFACT,status=WorkStepStatus.COMPLETED,artifactId=id,outputTarget=WorkOutputTarget(a.name,a.format))
            val newer=compose.copy(id=newLocalId(),outputFiles=listOf(WorkOutputContent(id,"WRONG_LATER_DRAFT")))
            val task=WorkTask(title="task",prompt="UNRELATED_TASK",autoOutputs=true,steps=listOf(compose,save,newer),artifacts=listOf(a))
            val hash="a".repeat(64)
            val selected=checkNotNull(DocumentSourceResolver.work(task,id,hash))
            check(selected.text=="# Старый текст\n\nНужный документ")
            check(DocumentSourceResolver.work(task,id,"b".repeat(64))?.identity!=selected.identity)
            check(DocumentSourceResolver.work(task,other,hash)==null)
            check(DocumentSourceResolver.work(task.copy(steps=listOf(compose,save.copy(status=WorkStepStatus.RUNNING))),id,hash)==null)
            check(DocumentSourceResolver.work(task.copy(steps=listOf(compose.copy(outputFiles=listOf(WorkOutputContent(other,"unrelated"))),save)),id,hash)==null)
        }
        val empty=store.read(source)
        val a=original.indexOf("Точный");val b=original.indexOf("\n\nКонец")
        val selected=checkNotNull(DocumentEditPolicy.capture(source,empty,1,original,7,a,b,false))
        val instruction="Улучшить формулировку"
        var modelCalls=0
        val proposal=DocumentModelEditor.propose(source.format,selected,instruction,"SYNTHETIC-KEY",ApiCall()){messages,info,delta->
            modelCalls++
            check(messages.map{it.role}==listOf("system","user")&&messages[0].text==DocumentEditPolicy.SYSTEM)
            val payload=JSONObject(messages[1].text)
            check(payload.keys().asSequence().toSet()==setOf("format","scope","instruction","source_text"))
            check(payload.getString("source_text")==original.substring(a,b)&&payload.getString("instruction")==instruction)
            check("Конец документа" !in messages[1].text&&source.origin.ownerId !in messages[1].text)
            info(ApiResponseInfo(outputTruncated=false))
            val response=JSONObject().put("replacement","Новый проверенный текст.").toString()
            for(chunk in response.chunked(5))delta(chunk)
        }
        val revised=checkNotNull(DocumentEditPolicy.apply(source,empty,1,original,7,proposal))
        test("single explicit model proposal scoped to selected text; exact surrounding text preserved, no side effects on response"){
            check(modelCalls==1&&revised=="# Биология\n\nНовый проверенный текст.\n\nКонец документа.")
            check(store.read(source)==empty&&chats.getChat(chat.id)==originalChat&&originalFile.readBytes().contentEquals(originalBytes))
            check(DocumentEditPolicy.apply(source,empty,1,original,8,proposal)==null)
            check(DocumentEditPolicy.apply(source,empty,1,original+" changed",7,proposal)==null)
            check(DocumentEditPolicy.apply(source,empty,1,original,7,proposal.copy(selection=selected.copy(start=a+1)))==null)
        }
        val v2=checkNotNull(store.append(source,empty,1,revised,DocumentEditKind.MODEL,{DocumentSourceResolver.resolve(ctx,source.origin)==source},123L))
        test("saved version CAS and read-back; stale and changed source do not overwrite; original unchanged"){
            check(v2.head==2&&v2.sourceAt(source,1)==original&&v2.sourceAt(source,2)==revised)
            check(DocumentVersionStore(ctx).read(source)==v2)
            check(store.append(source,empty,1,"stale",DocumentEditKind.MANUAL,{true})==null)
            check(store.append(source,v2,2,"changed",DocumentEditKind.MANUAL,{false})==null)
            check(DocumentEditPolicy.apply(source,v2,1,original,7,proposal)==null)
            check(store.read(source)==v2&&chats.getChat(chat.id)==originalChat&&originalFile.readBytes().contentEquals(originalBytes))
        }
        val v3=checkNotNull(store.append(source,v2,1,original.replace("старый","ручной"),DocumentEditKind.MANUAL,{true},124L))
        test("versions can branch from original without replacing v2, actual DOCX encodes new revision and unique name"){
            check(v3.head==3&&v3.versions.last().parent==1&&v3.sourceAt(source,2)==revised&&v3.sourceAt(source,1)==original)
            val name=store.filename(source,2);check(name=="Учебный документ_v2.docx"&&name!=source.name)
            val exported=ArtifactStore(ctx).prepare(source.format,name,revised,workDocument=true)
            check(exported.title==name&&exported.file.readBytes().isNotEmpty())
            var xml=""
            ZipInputStream(exported.file.inputStream()).use{zip->while(true){val entry=zip.nextEntry?:break;if(entry.name=="word/document.xml")xml=zip.readBytes().toString(Charsets.UTF_8)}}
            check("Новый проверенный текст." in xml&&"Конец документа." in xml&&"Точный старый абзац." !in xml)
            check(originalFile.readBytes().contentEquals(originalBytes))
        }
        test("whole document reaches 200k without trimming; selection bound, surrogate and malformed/truncated JSON fail closed"){
            val long="Начало\n"+"а".repeat(199_960)+"\nУникальный хвост"
            val longSource=source.copy(text=long,identity="b".repeat(64))
            val h=DocumentHistory(longSource.identity)
            val whole=checkNotNull(DocumentEditPolicy.capture(longSource,h,1,long,0,0,long.length,true))
            check(whole.selected==long&&whole.selected.endsWith("Уникальный хвост"))
            check(DocumentEditPolicy.capture(longSource,h,1,long,0,0,40_000,false)==null)
            val copy=DocumentEditPolicy.apply(longSource,h,1,long,0,DocumentProposal(whole,long.replace("Начало","Правка")))
            check(copy?.endsWith("Уникальный хвост")==true&&copy.length==long.length)
            check(DocumentEditPolicy.parse("{\"replacement\":\"yes\"}",true)==null)
            check(DocumentEditPolicy.parse("{\"replacement\":\"yes\",\"replacement\":\"no\"}",false)==null)
            check(DocumentEditPolicy.parse("{\"replacement\":\"\\ud800\"}",false)==null)
            check(DocumentEditPolicy.parse("{\"replacement\":\"\"}",false)=="")
            check(runCatching{DocumentModelEditor.propose(source.format,selected,instruction,"SYNTHETIC-KEY",ApiCall()){_,info,delta->
                info(ApiResponseInfo(outputTruncated=true));delta("{\"replacement\":\"incomplete\"}")
            }}.isFailure)
            val cancelled=ApiCall();cancelled.cancel()
            check(runCatching{DocumentModelEditor.propose(source.format,selected,instruction,"SYNTHETIC-KEY",cancelled){_,_,_->error("unexpected call")}}.exceptionOrNull() is CancellationException)
        }
        println("PASS $checks document versions groups")
    }finally{home.deleteRecursively()}
}
