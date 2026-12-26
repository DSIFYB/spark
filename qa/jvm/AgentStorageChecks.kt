package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private object NoAgentResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}

fun main(){
    val home=Files.createTempDirectory("spark-agent-store-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoAgentResolver)
    val root=File(ctx.noBackupFilesDir,"lumen_local_v1")
    var store=ChatStore(ctx)
    var groups=0
    fun pass(s:String){groups++;println("PASS: $s")}
    try {
        val ordinary=store.newProject("Ordinary",instructions="ORDINARY_RULE")
        val chat=store.newChat(ordinary.id).copy(draft="ORDINARY_DRAFT",messages=listOf(ChatMessage("user","ORDINARY_HISTORY")))
        store.saveChat(chat)
        val inbox=store.newChat().copy(draft="INBOX_DRAFT");store.saveChat(inbox)
        check(store.getAgentProfile()==null)
        val pool=Executors.newFixedThreadPool(8);val go=CountDownLatch(1)
        val profiles=try{
            val tasks=List(16){pool.submit<AgentProfile>{check(go.await(10,TimeUnit.SECONDS));ChatStore(ctx).getOrCreateAgentProfile()}}
            go.countDown()
            tasks.map{it.get(10,TimeUnit.SECONDS)}
        }finally{go.countDown();pool.shutdownNow()}
        val profile=profiles.first()
        check(profiles.all{it==profile}&&profile.projectId!=profile.chatId)
        check(store.getAgentProfile()==profile&&store.getProject(profile.projectId)!=null)
        check(store.listChats(profile.projectId).single().id==profile.chatId)
        check(store.listChats().map{it.id}.toSet()==setOf(chat.id,inbox.id))
        check(store.listProjects().map{it.id}==listOf(ordinary.id)&&store.listChats(null).single().id==inbox.id)
        check(File(root,"chats").listFiles().orEmpty().count{it.name.endsWith(".json")}==3)
        check(File(root,"projects").listFiles().orEmpty().count{it.name.endsWith(".json")}==2)
        store=ChatStore(ctx)
        check(store.getOrCreateAgentProfile()==profile)
        pass("16 concurrent profile requests across store instances produce exactly one hidden permanent Agent conversation/project; normal history unchanged after restart")

        val agent=store.getChat(profile.chatId)!!.copy(
            draft="AGENT_DRAFT",messages=listOf(ChatMessage("user","AGENT_HISTORY"),ChatMessage("assistant","AGENT_ANSWER")))
        store.saveChat(agent)
        store.saveProject(store.getProject(profile.projectId)!!.copy(instructions="AGENT_RULE"))
        store.saveMemory("AGENT_MEMORY",profile.projectId)
        store.saveMemory("ORDINARY_MEMORY",ordinary.id)
        store.saveMemory("INBOX_MEMORY")
        store=ChatStore(ctx)
        check(store.getOrCreateAgentProfile()==profile&&store.getChat(profile.chatId)!!.draft=="AGENT_DRAFT")
        check(store.memory(profile.projectId)=="AGENT_MEMORY"&&store.memory(ordinary.id)=="ORDINARY_MEMORY"&&store.memory()=="INBOX_MEMORY")
        val prep=ContextBuilder.build(store.getChat(profile.chatId)!!.messages,
            store.settings().copy(systemPrompt=projectSystemPrompt("GLOBAL_QA",store.getProject(profile.projectId)!!.instructions)),
            store.memory(profile.projectId))
        val joined=prep.messages.joinToString("\n"){it.text}
        check(listOf("AGENT_HISTORY","AGENT_ANSWER","AGENT_RULE","AGENT_MEMORY","GLOBAL_QA").all{it in joined})
        check(listOf("ORDINARY_HISTORY","ORDINARY_DRAFT","ORDINARY_MEMORY","ORDINARY_RULE","INBOX_DRAFT","INBOX_MEMORY").none{it in joined})
        pass("permanent Agent history/draft/instructions/memory survive reopen with isolated context; no regular-chat/project data passed implicitly")

        check(runCatching{store.newChat(profile.projectId)}.isFailure)
        check(store.moveChatToProject(chat.id,profile.projectId)==null)
        check(store.moveChatToProject(profile.chatId,ordinary.id)==null&&store.moveChatToProject(profile.chatId,null)==null)
        check(runCatching{store.saveChat(agent.copy(projectId=ordinary.id))}.isFailure)
        check(runCatching{store.saveChat(chat.copy(projectId=profile.projectId))}.isFailure)
        store.deleteChat(profile.chatId)
        check(!store.deleteProject(profile.projectId))
        check(store.getAgentProfile()==profile&&store.getChat(profile.chatId)!!.messages==agent.messages)
        check(store.listChats(profile.projectId).size==1&&store.getChat(chat.id)!!.projectId==ordinary.id)
        pass("normal new/move/delete and forged membership APIs cannot remove, duplicate or relocate the permanent Agent chat")

        val ordinaryMode=ChatModeSelection("study","QUIZ")
        val agentMode=ChatModeSelection("skill",newLocalId())
        val beforeAgent=checkNotNull(store.getChat(profile.chatId))
        val beforeChat=checkNotNull(store.getChat(chat.id))
        store.saveChat(beforeChat.copy(modeSelection=ordinaryMode))
        store.saveChat(beforeAgent.copy(modeSelection=agentMode))
        store=ChatStore(ctx)
        val afterChat=checkNotNull(store.getChat(chat.id));val afterAgent=checkNotNull(store.getChat(profile.chatId))
        check(afterChat.modeSelection==ordinaryMode&&afterAgent.modeSelection==agentMode&&store.getChat(inbox.id)!!.modeSelection==null)
        check(beforeChat.messages==afterChat.messages&&beforeChat.draft==afterChat.draft&&beforeChat.draftAttachments==afterChat.draftAttachments)
        check(beforeAgent.messages==afterAgent.messages&&beforeAgent.draft==afterAgent.draft&&beforeAgent.draftAttachments==afterAgent.draftAttachments)
        val raw=org.json.JSONObject(File(File(root,"chats"),"${profile.chatId}.json").readText()).getJSONObject("modeSelection")
        check(raw.keys().asSequence().toSet()==setOf("kind","value")&&raw.getString("value")==agentMode.value)
        // Selection is not history and corrupt metadata never changes the
        // visible messages nor reinterprets an inactive chat as active.
        val modeFile=File(File(root,"chats"),"${chat.id}.json")
        modeFile.writeText(org.json.JSONObject(modeFile.readText()).put("modeSelection",org.json.JSONObject().put("kind","skill").put("value","../foreign")).toString())
        check(store.getChat(chat.id)!!.modeSelection==null&&store.getChat(chat.id)!!.messages==beforeChat.messages)
        store.saveChat(afterAgent.copy(modeSelection=null))
        check(ChatStore(ctx).getChat(profile.chatId)!!.modeSelection==null)
        val disposable=store.newChat().copy(modeSelection=ordinaryMode);store.saveChat(disposable);store.deleteChat(disposable.id)
        check(store.getChat(disposable.id)==null&&store.newChat().modeSelection==null)
        // The extra empty chat created above is not part of this fixture's original history.
        store.listChats(null).filter{it.id!=inbox.id}.forEach{store.deleteChat(it.id)}
        pass("one selected study/skill ID per chat and Agent persists separately, raw messages/drafts preserved, unknown IDs and deletion don't leak metadata")

        val imageId=newLocalId()
        val imageFile=File(File(root,"images").apply{mkdirs()},imageId).apply{writeBytes(byteArrayOf(1,2,3))}
        val image=ChatAttachment(imageId,"agent.png","image/png",3L,imagePath=imageId,width=1,height=1)
        store.saveChat(store.getChat(profile.chatId)!!.copy(draftAttachments=listOf(image)))
        store.saveChat(store.getChat(inbox.id)!!.copy(draftAttachments=listOf(image)))
        store.deleteChat(inbox.id)
        check(imageFile.isFile&&!store.removeImageIfUnreferenced(image))
        store.saveChat(store.getChat(profile.chatId)!!.copy(draftAttachments=emptyList()))
        check(store.removeImageIfUnreferenced(image)&&!imageFile.exists())
        pass("orphan cleanup accounts for invisible Agent attachments, protecting shared references")

        // Synthetic partial on-disk state only: recreate missing project without deleting existing Agent chat.
        File(File(root,"projects"),"${profile.projectId}.json").delete()
        check(store.getAgentProfile()==null)
        store=ChatStore(ctx)
        check(store.getOrCreateAgentProfile()==profile)
        check(store.getChat(profile.chatId)!!.messages==agent.messages&&store.getChat(profile.chatId)!!.draft=="AGENT_DRAFT")
        check(store.memory(profile.projectId)=="AGENT_MEMORY")
        check(store.listChats(profile.projectId).size==1)
        pass("partial profile storage state recovers reserved project id, preserves existing permanent chat history and memory")
        println("$groups Agent storage scenario groups passed (production ChatStore with JVM Android filesystem doubles)")
    }finally{home.deleteRecursively()}
}
