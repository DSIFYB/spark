package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object NoProjectResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("QA must not read external files")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("QA must not query external files")
    override fun openInputStream(uri:Uri):InputStream?=error("QA must not open external files")
}
private fun jsonFile(file:File,value:JSONObject){file.parentFile!!.mkdirs();file.writeText(value.toString(),Charsets.UTF_8)}
private fun messageJson(id:String,role:String,text:String,attachments:JSONArray=JSONArray()):JSONObject=JSONObject().put("id",id).put("role",role).put("text",text).put("createdAt",123L).put("attachments",attachments)
private fun attachmentJson(a:ChatAttachment):JSONObject=JSONObject().put("id",a.id).put("name",a.name).put("mime",a.mime).put("sizeBytes",a.sizeBytes).put("text",a.text).put("imagePath",a.imagePath).put("truncated",a.truncated).put("width",a.width).put("height",a.height)

fun main(){
    val home=Files.createTempDirectory("spark-project-fixture-").toFile()
    var groups=0
    fun pass(s:String){groups++;println("PASS: $s")}
    try {
        val nb=File(home,"no_backup").apply{mkdirs()};val cache=File(home,"cache").apply{mkdirs()}
        val ctx=Context(nb,cache,NoProjectResolver)
        val dir=File(nb,"lumen_local_v1");val chats=File(dir,"chats").apply{mkdirs()};val images=File(dir,"images").apply{mkdirs()}
        fun image(name:String):ChatAttachment{
            val path=newLocalId();File(images,path).writeBytes(byteArrayOf(77,12,34))
            return ChatAttachment(path,name,"image/png",3L,imagePath=path,width=1,height=1)
        }
        fun textFile(name:String,text:String)=ChatAttachment(newLocalId(),name,"text/plain",text.length.toLong(),text=text)
        fun exists(a:ChatAttachment)=File(images,a.imagePath).isFile
        val legacyId=newLocalId();val oldUserId=newLocalId();val oldAssistantId=newLocalId()
        val sharedChatImage=image("legacy.png");val oldDraftFile=textFile("legacy.txt","LEGACY_DRAFT_FILE")
        val oldJson=JSONObject().put("title","Старый чат").put("updatedAt",123L).put("draft","LEGACY_DRAFT")
            .put("draftAttachments",JSONArray(listOf(attachmentJson(oldDraftFile))))
            .put("messages",JSONArray(listOf(
                messageJson(oldUserId,"user","LEGACY_USER",JSONArray(listOf(attachmentJson(sharedChatImage)))),
                messageJson(oldAssistantId,"assistant","LEGACY_ASSISTANT")
                    .put("webSources",JSONArray(listOf(JSONObject().put("title","Legacy source").put("url","https://example.org/legacy").put("snippet","LEGACY_SOURCE").put("fetchedAt",123L))))
                    .put("researchPlan","LEGACY_PLAN")
            )))
        val oldFile=File(chats,"$legacyId.json");jsonFile(oldFile,oldJson)
        val endpoint1=ChatSettings().baseUrl;val endpoint2="https://qa.example.org/v1"
        jsonFile(File(dir,"memory.json"),JSONObject().put(endpoint1,"LEGACY_INBOX_MEMORY"))
        val snapshot=oldFile.readBytes()
        var store=ChatStore(ctx)
        val old=store.getChat(legacyId)!!
        check(old.projectId==null&&old.pinnedMessageIds.isEmpty())
        check(old.title=="Старый чат"&&old.draft=="LEGACY_DRAFT"&&old.draftAttachments==listOf(oldDraftFile))
        check(old.messages.map{it.id}==listOf(oldUserId,oldAssistantId)&&old.messages.first().attachments==listOf(sharedChatImage))
        check(old.messages.last().webSources.single().url=="https://example.org/legacy"&&old.messages.last().researchPlan=="LEGACY_PLAN")
        check(oldFile.readBytes().contentEquals(snapshot)&&exists(sharedChatImage))
        check(store.listChats().single().id==legacyId&&store.listChats(null).single().id==legacyId)
        check(store.listProjects().isEmpty()&&store.memory()=="LEGACY_INBOX_MEMORY")
        pass("legacy JSON opens as Inbox without pins; exact chat/draft/files/web sources/research plan/memory preserved, no read rewrite")

        val a=store.newProject("Проект А","A_DESCRIPTION","A_INSTRUCTION")
        val b=store.newProject("Проект Б","B_DESCRIPTION","B_INSTRUCTION")
        check(a.id!=b.id&&store.listProjects().map{it.id}.toSet()==setOf(a.id,b.id))
        val aChat=store.newChat(a.id).copy(title="Чат А",messages=listOf(ChatMessage("user","A_CHAT_SENTINEL")),draft="A_DRAFT")
        val bChat=store.newChat(b.id).copy(title="Чат Б",messages=listOf(ChatMessage("user","B_CHAT_SENTINEL")),draft="B_DRAFT")
        store.saveChat(aChat);store.saveChat(bChat)
        check(store.listChats(a.id).map{it.id}==listOf(aChat.id)&&store.listChats(b.id).map{it.id}==listOf(bChat.id))
        val moved=store.moveChatToProject(legacyId,a.id)!!
        check(moved.projectId==a.id&&moved.messages==old.messages&&moved.draft==old.draft&&moved.draftAttachments==old.draftAttachments)
        check(store.moveChatToProject(legacyId,newLocalId())==null&&store.getChat(legacyId)!!.projectId==a.id)
        check(store.listChats(a.id).map{it.id}.toSet()==setOf(aChat.id,legacyId)&&store.listChats(null).isEmpty())
        check(store.moveChatToProject(aChat.id,null)!!.projectId==null&&store.listChats(null).any{it.id==aChat.id})
        check(store.moveChatToProject(aChat.id,a.id)!!.projectId==a.id)
        val orphanScope=newLocalId()
        val orphanId=newLocalId();jsonFile(File(chats,"$orphanId.json"),JSONObject().put("title","Устаревший проект").put("projectId",orphanScope).put("draft","ORPHAN_DRAFT").put("messages",JSONArray()))
        check(store.getChat(orphanId)!!.projectId==orphanScope&&store.listChats(null).none{it.id==orphanId}&&store.listChats(orphanScope).isEmpty())
        val renamed=store.saveProject(a.copy(name="Проект А переименован"))
        check(renamed.id==a.id&&store.getProject(a.id)!!.name=="Проект А переименован"&&store.listChats(a.id).size==2)
        pass("project CRUD, isolated filters, move preserves data, missing project keeps membership and stays out of Inbox, rename keeps membership")

        store.saveMemory("A_MEMORY_ENDPOINT1",a.id);store.saveMemory("B_MEMORY_ENDPOINT1",b.id)
        check(store.memory(a.id)=="A_MEMORY_ENDPOINT1"&&store.memory(b.id)=="B_MEMORY_ENDPOINT1"&&store.memory()=="LEGACY_INBOX_MEMORY")
        store.saveSettings(store.settings().copy(baseUrl=endpoint2))
        check(store.memory(a.id).isEmpty()&&store.memory(b.id).isEmpty()&&store.memory().isEmpty())
        store.saveMemory("A_MEMORY_ENDPOINT2",a.id);store.saveMemory("INBOX_ENDPOINT2")
        check(store.memory(a.id)=="A_MEMORY_ENDPOINT2"&&store.memory(b.id).isEmpty()&&store.memory()=="INBOX_ENDPOINT2")
        store.saveSettings(store.settings().copy(baseUrl=endpoint1))
        store=ChatStore(ctx) // cold store reopen, no global in-memory state trusted.
        check(store.memory(a.id)=="A_MEMORY_ENDPOINT1"&&store.memory(b.id)=="B_MEMORY_ENDPOINT1"&&store.memory()=="LEGACY_INBOX_MEMORY")
        check(store.memory(newLocalId()).isEmpty()&&runCatching{store.saveMemory("MUST_NOT_LEAK",newLocalId())}.isFailure)
        pass("project memory separated by project and endpoint; legacy Inbox key and restart preserved; invalid scope cannot write")

        val aOnly=image("a-only.png");val both=image("both-projects.png");val bShared=image("b-chat-project.png")
        val aDoc=textFile("a.txt","A_PROJECT_FILE_SENTINEL");val bDoc=textFile("b.txt","B_PROJECT_FILE_SENTINEL")
        val ap=store.saveProject(store.getProject(a.id)!!.copy(files=listOf(sharedChatImage,aOnly,both,aDoc)))
        val bp=store.saveProject(store.getProject(b.id)!!.copy(files=listOf(both,bShared,bDoc)))
        check(ap.files.map{it.id}.toSet()==setOf(sharedChatImage.id,aOnly.id,both.id,aDoc.id)&&bp.files.map{it.id}.toSet()==setOf(both.id,bShared.id,bDoc.id))
        val bCurrent=store.getChat(bChat.id)!!;store.saveChat(bCurrent.copy(draftAttachments=listOf(bShared)))
        val activeA=store.getChat(aChat.id)!!
        val prepared=ContextBuilder.build(activeA.messages,store.settings().copy(systemPrompt=projectSystemPrompt("GLOBAL_INSTRUCTION",ap.instructions)),store.memory(ap.id))
        val wire=prepared.messages.joinToString("\n"){it.text}
        check("A_CHAT_SENTINEL" in wire&&"A_INSTRUCTION" in wire&&"GLOBAL_INSTRUCTION" in wire&&"A_MEMORY_ENDPOINT1" in wire)
        check(listOf("B_CHAT_SENTINEL","B_INSTRUCTION","B_MEMORY_ENDPOINT1","LEGACY_INBOX_MEMORY","A_DESCRIPTION","B_DESCRIPTION",aDoc.text,bDoc.text).none{it in wire})
        val selected=ContextBuilder.build(activeA.messages+ChatMessage("user","Прикрепить явно",attachments=listOf(aDoc)),store.settings(),store.memory(ap.id))
        val selectedWire=selected.messages.joinToString("\n"){it.text}
        check(aDoc.text in selectedWire&&bDoc.text !in selectedWire)
        pass("only selected active chat/instructions/memory in context; project files are not implicitly attached; explicit file survives")
        val removable=image("remove-from-project.png")
        val withTemp=store.saveProject(store.getProject(a.id)!!.copy(files=ap.files+removable))
        check(exists(removable)&&withTemp.files.any{it.id==removable.id})
        store.saveProject(withTemp.copy(files=ap.files));check(!exists(removable)&&exists(sharedChatImage))
        val c=store.newProject("Cap fixture")
        val many=List(25){textFile("c-$it.txt","CAP_SENTINEL_$it")}
        val badRef=textFile("bad.txt","invalid ref").copy(id="../../escape")
        val capped=store.saveProject(c.copy(files=listOf(badRef,many.first(),many.first())+many))
        check(capped.files.size==20&&capped.files.map{it.id}==many.take(20).map{it.id})
        check(runCatching{store.newProject(" \n ")}.isFailure&&store.deleteProject(c.id))
        val abandoned=image("abandoned-import.png")
        check(!store.removeImageIfUnreferenced(sharedChatImage)&&exists(sharedChatImage))
        check(!store.removeImageIfUnreferenced(abandoned.copy(id=newLocalId()))&&exists(abandoned))
        check(store.removeImageIfUnreferenced(abandoned)&&!exists(abandoned))
        pass("project files cap20 distinct IDs, invalid IDs rejected, removal cleans only unreferenced imported image with matching identity")

        check(store.setPin(legacyId,oldUserId,true)!=null&&store.setPin(legacyId,oldAssistantId,true)!=null)
        store.setPin(legacyId,oldUserId,true) // duplicate request is idempotent.
        runCatching{store.setPin(legacyId,newLocalId(),true)}
        check(store.getChat(legacyId)!!.pinnedMessageIds==listOf(oldUserId,oldAssistantId))
        store=ChatStore(ctx);check(store.getChat(legacyId)!!.pinnedMessageIds==listOf(oldUserId,oldAssistantId))
        val before=store.getChat(legacyId)!!
        store.saveChat(before.copy(messages=before.messages.take(1))) // edit/retry removed the assistant.
        val clipped=store.getChat(legacyId)!!
        check(clipped.messages.map{it.id}==listOf(oldUserId)&&clipped.pinnedMessageIds==listOf(oldUserId)&&clipped.draft==old.draft)
        check(store.setPin(legacyId,oldUserId,false)!=null&&store.getChat(legacyId)!!.pinnedMessageIds.isEmpty())
        store.setPin(legacyId,oldUserId,true)
        val largeMessages=List(125){ChatMessage("user","pin-$it")}
        store.saveChat(store.getChat(aChat.id)!!.copy(messages=largeMessages,pinnedMessageIds=largeMessages.map{it.id}+largeMessages.first().id+newLocalId()))
        val normalized=store.getChat(aChat.id)!!
        check(normalized.pinnedMessageIds==largeMessages.take(100).map{it.id})
        check(normalized.messages.size==125)
        pass("stable pin IDs persist, duplicate/unknown ignored, deleted response pin removed, unpin retains text, cap100 and no message loss")

        // Shared/reference-counted file behavior on project and chat deletion.
        check(store.deleteProject(a.id));check(store.getProject(a.id)==null)
        val restoredOld=store.getChat(legacyId)!!;val restoredA=store.getChat(aChat.id)!!
        check(restoredOld.projectId==null&&restoredOld.messages==clipped.messages&&restoredOld.draft==old.draft&&restoredOld.pinnedMessageIds==listOf(oldUserId))
        check(restoredA.projectId==null&&restoredA.messages==normalized.messages&&restoredA.pinnedMessageIds==normalized.pinnedMessageIds)
        check(exists(sharedChatImage)&&!exists(aOnly)&&exists(both)&&exists(bShared))
        check(store.memory(a.id).isEmpty()&&store.memory(b.id)=="B_MEMORY_ENDPOINT1"&&store.memory()=="LEGACY_INBOX_MEMORY")
        check(File(dir,"memory.json").readText().let{it.contains("B_MEMORY_ENDPOINT1")&&!it.contains("A_MEMORY_ENDPOINT1")&&!it.contains("A_MEMORY_ENDPOINT2")})
        store.saveSettings(store.settings().copy(baseUrl=endpoint2));check(store.memory(a.id).isEmpty()&&store.memory()=="INBOX_ENDPOINT2")
        store.saveSettings(store.settings().copy(baseUrl=endpoint1))
        store.deleteChat(bChat.id);check(exists(bShared)&&exists(both)&&store.getProject(b.id)!=null)
        check(store.deleteProject(b.id)&&!exists(bShared)&&!exists(both)&&exists(sharedChatImage))
        check(store.getChat(legacyId)!=null&&store.getChat(aChat.id)!=null&&store.getChat(orphanId)!=null)
        store.deleteChat(legacyId);check(!exists(sharedChatImage)&&store.getChat(aChat.id)!=null&&store.getChat(orphanId)!=null)
        pass("delete project moves chats to Inbox without losing pins/drafts/attachments; cleans only orphan images and project memory; deleteChat preserves project refs")
        println("$groups project/pin storage scenario groups passed (production ChatStore with JVM filesystem double; no Android runtime or API).")
    } finally {home.deleteRecursively()}
}
