package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

internal const val LEGACY_PROVIDER = "https://same-provider.invalid/v1"
internal const val OTHER_PROVIDER = "https://different-provider.invalid/v1"
internal const val LEGACY_MODEL = "fixture-v4"
internal const val CHAT_DRAFT = "CHAT_DRAFT_4f859c 🧬"
internal const val WORK_DRAFT = "WORK_DRAFT_0a161b 📄"
internal const val CHAT_PRIVATE = "CHAT_ANSWER_PRIVATE_101db6"
internal const val WORK_PRIVATE = "WORK_ANSWER_PRIVATE_39ac87"
internal const val AGENT_PRIVATE = "AGENT_PRIVATE_45a1e5"
internal const val PROJECT_PRIVATE = "PROJECT_PRIVATE_95899e"
internal const val CHAT_DOCUMENT = "CHAT_RESULT_a1f53a"
internal const val WORK_DOCUMENT = "WORK_RESULT_9439e1"
internal const val CHAT_ORIGINAL = "CHAT_ORIGINAL_5d8439"
internal const val WORK_ORIGINAL = "WORK_ORIGINAL_bf0c98"
internal const val WORK_DRAFT_ORIGINAL = "WORK_DRAFT_ORIGINAL_c6422d"
internal const val CHAT_DRAFT_ORIGINAL = "CHAT_DRAFT_ORIGINAL_1afee6"
internal const val LEGACY_TITLE = "Два разных диалога с одним названием"
internal const val CHAT_MEMORY = "CHAT_CONTEXT_MEMORY_56a36a"
internal const val IN_FLIGHT_CHAT = "PARTIAL_CHAT_80339f"
internal const val IN_FLIGHT_WORK = "PARTIAL_WORK_257af8"

internal class FixtureResolver(private val picked: File): ContentResolver() {
    private fun path(uri: Uri):File=File(picked,uri.path).canonicalFile.also{check(it.parentFile==picked.canonicalFile)}
    override fun getType(uri:Uri)="text/plain"
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor=object:Cursor{
        val file=path(uri)
        override fun moveToFirst()=true
        override fun getColumnIndex(columnName:String)=when(columnName){"_display_name"->0;"_size"->1;else->-1}
        override fun getString(columnIndex:Int)=file.name
        override fun isNull(columnIndex:Int)=false
        override fun getLong(columnIndex:Int)=file.length()
        override fun close(){}
    }
    override fun openInputStream(uri:Uri):InputStream=path(uri).inputStream()
}

internal fun fixtureContext(home:File)=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},
    FixtureResolver(File(home,"picked").apply{mkdirs()}))
internal fun fixtureManifest(home:File)=JSONObject(File(home,"manifest.json").readText())
internal fun hashFixtureBytes(raw: ByteArray):String=MessageDigest.getInstance("SHA-256").digest(raw).joinToString(""){"%02x".format(it)}
internal fun readFixtureWord(bytes:ByteArray):String=ZipInputStream(ByteArrayInputStream(bytes)).use{zip->
    var doc:String?=null
    while(true){
        val entry=zip.nextEntry?:break
        if(entry.name=="word/document.xml")doc=zip.readBytes().toString(Charsets.UTF_8)
    }
    checkNotNull(doc){"No OOXML document.xml entry"}
}
private fun fixtureOriginal(marker:String)="Synthetic local source. No private data.\n\n"+
    (if(marker==CHAT_DRAFT_ORIGINAL)"Synthetic retained text for bounded preview. ".repeat(65)+"\n\n" else "")+marker+"\n"
private fun fixtureBody(marker:String)="# Проверка сохранения\n\nДокумент действительно создан.\n\n"+marker+"\n"
private fun fixtureUri(home:File,name:String,marker:String):Uri {
    File(home,"picked/$name").writeText(fixtureOriginal(marker))
    return Uri("content",name)
}

internal fun seedLegacy(home:File, standaloneDraft:Boolean=false) {
    val context=fixtureContext(home)
    val store=ChatStore(context)
    val repo=WorkspaceRepository(context)
    val importer=AttachmentImporter(context)
    store.saveSettings(ChatSettings(baseUrl=LEGACY_PROVIDER,model=LEGACY_MODEL,memoryEnabled=true))
    val chatAttachment=importer.importFile(fixtureUri(home,"chat-original.txt",CHAT_ORIGINAL),retainOriginal=true)
    val pendingChatAttachment=importer.importFile(fixtureUri(home,"chat-draft.txt",CHAT_DRAFT_ORIGINAL),retainOriginal=true)
    val chatDoc=ChatArtifact.create(context,ChatArtifactReply.Draft(ArtifactFormat.DOCX,"legacy-chat.docx",fixtureBody(CHAT_DOCUMENT)))
    val user=ChatMessage("user","Original user message",attachments=listOf(chatAttachment))
    val answer=ChatMessage("assistant",CHAT_PRIVATE,chatArtifact=chatDoc)
    val chat=store.newChat().copy(title=LEGACY_TITLE,draft=CHAT_DRAFT,draftAttachments=listOf(pendingChatAttachment),
        messages=listOf(user,answer),chatPinned=true,pinnedMessageIds=listOf(answer.id)).also(store::saveChat)
    check(store.saveChatContextMemoryFor(LEGACY_PROVIDER,chat.id,"",CHAT_MEMORY))
    val project=store.newProject("Отдельный проект")
    val projectChat=store.newChat(project.id).copy(messages=listOf(ChatMessage("user",PROJECT_PRIVATE))).also(store::saveChat)
    val agent=store.getOrCreateAgentProfile()
    val agentChat=checkNotNull(store.getChat(agent.chatId)).copy(messages=listOf(ChatMessage("user",AGENT_PRIVATE))).also(store::saveChat)

    val workDraftId=newLocalId()
    val workSource=repo.importWorkInput(workDraftId,fixtureUri(home,"work-original.txt",WORK_ORIGINAL),24_000,importer)
    fun legacyDraft(id:String,text:String,files:List<WorkInput>,parentId:String?=null)=JSONObject().apply{
        put("version",7);put("id",id);put("title",LEGACY_TITLE);put("prompt",text)
        put("files",JSONArray(files.map(WorkInputCodec::encode)));parentId?.let{put("parentId",it)}
    }
    check(repo.saveSourceDraft(legacyDraft(workDraftId,"make a Word file",listOf(workSource))))
    val work=repo.createWorkTask(LEGACY_TITLE,"Создай legacy-work.docx",listOf(workSource),
        baseUrl=LEGACY_PROVIDER,model=LEGACY_MODEL,autoOutputs=true,sourceDraftId=workDraftId)
    val step=WorkStep(title="Сохранить документ",tool=WorkTool.SAVE_ARTIFACT,status=WorkStepStatus.RUNNING,
        outputTarget=WorkOutputTarget("legacy-work.docx",ArtifactFormat.DOCX))
    val compose=WorkStep(title="Подготовить документ",tool=WorkTool.COMPOSE,status=WorkStepStatus.COMPLETED,
        output=WORK_PRIVATE,outputFiles=listOf(WorkOutputContent(step.id,fixtureBody(WORK_DOCUMENT))))
    val read=WorkStep(title="Прочитать файл",tool=WorkTool.READ_DOCUMENT,status=WorkStepStatus.COMPLETED,
        fileId=workSource.id,output=workSource.text)
    val planning=checkNotNull(repo.checkpoint(work.id,0L){it.copy(status=WorkStatus.PLANNING,modelCalls=1)})
    val running=checkNotNull(repo.checkpoint(work.id,planning.revision){
        it.copy(status=WorkStatus.RUNNING,steps=listOf(read,compose,step))
    })
    val written=repo.writeArtifact(work.id,step.id,"legacy-work.docx",ArtifactFormat.DOCX,fixtureBody(WORK_DOCUMENT))
    check(repo.openArtifact(work.id,written.id)==null){"Unconfirmed output must not be visible"}
    val published=checkNotNull(repo.checkpoint(work.id,running.revision){
        it.copy(artifacts=listOf(written),steps=listOf(read,compose,step.copy(status=WorkStepStatus.COMPLETED,artifactId=written.id)))
    })
    val completed=checkNotNull(repo.checkpoint(work.id,published.revision){it.copy(status=WorkStatus.COMPLETE)})
    check(completed.status==WorkStatus.COMPLETE&&completed.artifacts.size==1)
    check(repo.setWorkPinned(work.id,true))
    val workOutput=completed.artifacts.single()
    val workBytes=checkNotNull(repo.openArtifact(work.id,workOutput.id)).use{it.readBytes()}
    check(WORK_DOCUMENT in readFixtureWord(workBytes))
    val newDraftId=newLocalId()
    val workDraftSource=repo.importWorkInput(newDraftId,fixtureUri(home,"work-draft.txt",WORK_DRAFT_ORIGINAL),24_000,importer)
    check(repo.saveSourceDraft(legacyDraft(newDraftId,WORK_DRAFT,listOf(workDraftSource),work.id.takeUnless{standaloneDraft})))
    val interrupted=repo.createWorkTask("Незаконченный независимый Work","Need manual recovery",
        baseUrl=LEGACY_PROVIDER,model=LEGACY_MODEL)
    checkNotNull(repo.checkpoint(interrupted.id,0L){it.copy(status=WorkStatus.PLANNING,modelCalls=1)})
    val partialQuestion=ChatMessage("user","Question with in-flight API response")
    val partial=store.newChat().copy(title="Незаконченный независимый Chat",messages=listOf(partialQuestion)).also(store::saveChat)
    val partialId=newLocalId()
    val partialAnchor=checkNotNull(store.startPartialGeneration(partial,LEGACY_PROVIDER,partialId))
    check(store.savePartialGeneration(PartialGenerationRecord(partialAnchor,IN_FLIGHT_CHAT,System.currentTimeMillis())))
    val unrelatedId=newLocalId()
    File(home,"manifest.json").writeText(JSONObject().apply{
        put("chat",chat.id);put("work",work.id);put("project",project.id);put("projectChat",projectChat.id)
        put("agent",agentChat.id);put("workDraft",newDraftId);put("workDraftSource",workDraftSource.id)
        put("standaloneDraft",standaloneDraft);put("workSource",workSource.id);put("workOutput",workOutput.id)
        put("workHash",hashFixtureBytes(workBytes));put("chatInput",chatAttachment.id);put("chatDraftInput",pendingChatAttachment.id)
        put("pendingWork",interrupted.id);put("pendingChat",partial.id);put("pendingChatAnswer",partialId);put("missing",unrelatedId)
        put("chatAnswer",answer.id);put("chatUser",user.id)
    }.toString())
    println("PASS 2.8.2 cold fixture: old Chat and Work share title but have distinct identities, real originals/DOCX/drafts, plus separate Agent/project and in-flight work.")
}

internal fun checkLegacyData(home:File) {
    val manifest=fixtureManifest(home)
    val context=fixtureContext(home)
    val store=ChatStore(context)
    val repo=WorkspaceRepository(context)
    val importer=AttachmentImporter(context)
    val chat=checkNotNull(store.getChat(manifest.getString("chat")))
    val work=checkNotNull(repo.getWorkTask(manifest.getString("work")))
    check(chat.id!=work.id&&chat.title==LEGACY_TITLE&&work.title==LEGACY_TITLE)
    check(chat.chatPinned&&chat.pinnedMessageIds==listOf(manifest.getString("chatAnswer")))
    check(chat.messages.map{it.id}==listOf(manifest.getString("chatUser"),manifest.getString("chatAnswer")))
    check(chat.draft==CHAT_DRAFT&&chat.messages.last().text==CHAT_PRIVATE)
    val draftInput=chat.draftAttachments.single()
    val chatInput=chat.messages.first().attachments.single()
    check(chatInput.id==manifest.getString("chatInput")&&importer.loadOriginal(chatInput).contentEquals(fixtureOriginal(CHAT_ORIGINAL).toByteArray()))
    check(draftInput.id==manifest.getString("chatDraftInput")&&importer.loadOriginal(draftInput).let{
        hashFixtureBytes(it)==draftInput.originalSha256&&CHAT_DRAFT_ORIGINAL in it.toString(Charsets.UTF_8)
    })
    check(store.chatContextMemoryFor(LEGACY_PROVIDER,chat.id)==CHAT_MEMORY&&store.chatContextMemoryFor(OTHER_PROVIDER,chat.id).isEmpty())
    check(chat.messages.last().generatedChatArtifacts().single().let{CHAT_DOCUMENT in readFixtureWord(ChatArtifact.materialize(context,it).file.readBytes())})
    check(work.status==WorkStatus.COMPLETE&&work.modelCalls==1&&work.files.single().id==manifest.getString("workSource"))
    check(repo.listWorkHistory().rows.single{it.id==work.id}.pinned)
    check(repo.openWorkOriginal(work.id,work.files.single().id)?.contentEquals(fixtureOriginal(WORK_ORIGINAL).toByteArray())==true)
    val workOutput=manifest.getString("workOutput")
    check(checkNotNull(repo.openArtifact(work.id,workOutput)).use{it.readBytes()}.let{
        hashFixtureBytes(it)==manifest.getString("workHash")&&WORK_DOCUMENT in readFixtureWord(it)})
    check(repo.openArtifact(manifest.getString("pendingWork"),workOutput)==null)
    check(store.getChat(manifest.getString("agent"))?.let{isPermanentAgent(it)&&it.messages.single().text==AGENT_PRIVATE}==true)
    check(store.listChats(manifest.getString("project")).single().messages.single().text==PROJECT_PRIVATE)
    val draftFile=File(context.noBackupFilesDir,"spark_work_compose_draft.json")
    check(draftFile.isFile)
    val draft=JSONObject(draftFile.readText())
    check(draft.getString("id")==manifest.getString("workDraft")&&draft.getString("prompt")==WORK_DRAFT&&
        draft.optString("parentId")==if(manifest.getBoolean("standaloneDraft"))"" else work.id)
    val source=WorkInputCodec.decode(draft.getJSONArray("files").getJSONObject(0))
    check(source.id==manifest.getString("workDraftSource"))
    check(File(context.noBackupFilesDir,"spark_workspace_v1/source_inputs/${source.id}").readText()==fixtureOriginal(WORK_DRAFT_ORIGINAL))
    println("PASS old independent rows, both drafts, scoped memory, exact original bytes, chat/Work DOCX, Agent/project isolation.")
}

fun main(args:Array<String>){
    val home=File(args[1]).absoluteFile
    when(args[0]){
        "seed"->seedLegacy(home,args.getOrNull(2)=="standalone")
        "legacy"->checkLegacyData(home)
        else->error("unexpected command")
    }
}
