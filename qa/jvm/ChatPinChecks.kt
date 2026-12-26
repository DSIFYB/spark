package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object NoPinResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
// No live provider. All request credentials and messages are synthetic.
private fun req(c:ChatThread) =
    GenerationRequest(c,c.messages+ChatMessage("user",c.draft,attachments=c.draftAttachments),c.title,true,
        ChatSettings(model="pin-fixture",contextTokens=8192),ApiConfig("https://pin-fixture.invalid/v1","fixture-key"),null,true,"",
        projectScope=c.projectId,memoryEndpoint=if(c.projectId==null)null else "https://pin-fixture.invalid/v1")

fun main(){
    val home=Files.createTempDirectory("spark-chat-pins-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoPinResolver)
    val root=File(ctx.noBackupFilesDir,"lumen_local_v1")
    val chatsDir=File(root,"chats").apply{mkdirs()}
    var store=ChatStore(ctx)
    var groups=0
    fun pass(s:String){groups++;println("PASS: $s")}
    try {
        val legacyId=newLocalId();val legacyUserId=newLocalId()
        val legacyJson=JSONObject().put("title","Legacy chat").put("draft","LEGACY_DRAFT").put("updatedAt",123L)
            .put("messages",JSONArray(listOf(JSONObject().put("role","user").put("id",legacyUserId).put("text","LEGACY_HISTORY").put("createdAt",42L))))
            .put("pinnedMessageIds",JSONArray(listOf(legacyUserId)))
        val file=File(chatsDir,"$legacyId.json");file.writeText(legacyJson.toString())
        val bytes=file.readBytes()
        val legacy=store.getChat(legacyId)!!
        check(!legacy.chatPinned&&legacy.pinnedMessageIds==listOf(legacyUserId))
        check(legacy.title=="Legacy chat"&&legacy.draft=="LEGACY_DRAFT"&&legacy.messages.single().text=="LEGACY_HISTORY")
        check(file.readBytes().contentEquals(bytes))
        val legacyPinned=store.setChatPinned(legacyId,true)!!
        check(legacyPinned==legacy.copy(chatPinned=true)&&legacyPinned.updatedAt==123L)
        store=ChatStore(ctx);check(store.getChat(legacyId)==legacyPinned)
        check(store.setChatPinned(legacyId,false)==legacy&&store.getChat(legacyId)==legacy)
        check(store.setChatPinned("not-an-id",true)==null&&store.setChatPinned(newLocalId(),true)==null)
        pass("legacy absent chat pin defaults false without rewriting data; set/unset are durable and preserve message pin/history/draft/timestamp; missing IDs rejected")

        val p=store.newProject("Project A")
        val q=store.newProject("Project B")
        store.saveMemory("A scoped memory",p.id);store.saveMemory("B scoped memory",q.id)
        val now=System.currentTimeMillis()+100_000L
        fun make(tag:String,project:String?,offset:Long):ChatThread {
            val messages=listOf(ChatMessage("user","${tag}_HISTORY"),
                ChatMessage("assistant","${tag}_ANSWER",answerPassport=AnswerPassport("model-q",reportedModel="reported-q")))
            val att=ChatAttachment(newLocalId(),"${tag}.txt","text/plain",8,text="${tag}_FILE")
            val chat=store.newChat(project).copy(title=tag,updatedAt=now+offset,draft="${tag}_DRAFT",messages=messages,
                pinnedMessageIds=listOf(messages.first().id),draftAttachments=listOf(att))
            store.saveChat(chat)
            return store.getChat(chat.id)!!
        }
        val a0=make("A old",p.id,1)
        val a1=make("A middle",p.id,2)
        val a2=make("A newest",p.id,3)
        val b0=make("B old",q.id,4)
        val b1=make("B newest",q.id,5)
        val inbox0=make("Inbox old",null,6)
        val inbox1=make("Inbox newest",null,7)
        check(store.listChats(p.id).map{it.id}==listOf(a2.id,a1.id,a0.id))
        check(store.listChats(q.id).map{it.id}==listOf(b1.id,b0.id))
        check(store.setChatPinned(a0.id,true)==a0.copy(chatPinned=true))
        check(store.setChatPinned(a1.id,true)==a1.copy(chatPinned=true))
        check(store.setChatPinned(b0.id,true)==b0.copy(chatPinned=true))
        check(store.setChatPinned(inbox0.id,true)==inbox0.copy(chatPinned=true))
        store=ChatStore(ctx)
        check(store.listChats(p.id).map{it.id}==listOf(a1.id,a0.id,a2.id))
        check(store.listChats(q.id).map{it.id}==listOf(b0.id,b1.id))
        check(store.listChats(null).take(2).map{it.id}==listOf(inbox0.id,inbox1.id))
        val all=store.listChats();val firstUnpinned=all.indexOfFirst{!it.chatPinned}
        check(firstUnpinned==4&&all.take(firstUnpinned).all{it.chatPinned}&&all.drop(firstUnpinned).none{it.chatPinned})
        check(all.take(firstUnpinned).zipWithNext().all{(x,y)->x.updatedAt>=y.updatedAt})
        check(store.listChats(newLocalId()).isEmpty()&&store.memory(p.id)=="A scoped memory"&&store.memory(q.id)=="B scoped memory")
        pass("pinned-first ordering by recency within each project and Inbox; no cross-project history/memory changes; store restart preserves flag")

        val saved=store.getChat(a0.id)!!
        check(saved==a0.copy(chatPinned=true)&&saved.messages.last().answerPassport==a0.messages.last().answerPassport)
        check(store.setChatPinned(a0.id,true)==saved)
        check(store.setPin(a0.id,a0.messages.last().id,true)!!.chatPinned)
        val afterMessagePin=store.getChat(a0.id)!!
        check(afterMessagePin.pinnedMessageIds==a0.messages.map{it.id})
        val unpinned=store.setChatPinned(a0.id,false)!!
        check(unpinned==afterMessagePin.copy(chatPinned=false)&&unpinned.draftAttachments==a0.draftAttachments)
        check(store.listChats(p.id).map{it.id}==listOf(a1.id,a2.id,a0.id))
        pass("whole-chat pin independent of message pins, attachments, passport and draft; idempotent and unpin restores normal order")

        val moved=store.moveChatToProject(b0.id,p.id)!!
        check(moved.chatPinned&&moved.projectId==p.id&&moved.messages==b0.messages&&moved.draft==b0.draft)
        check(store.listChats(q.id).none{it.id==b0.id}&&store.listChats(p.id).first().id==b0.id)
        check(store.deleteProject(p.id))
        val inInbox=store.getChat(b0.id)!!
        check(inInbox.chatPinned&&inInbox.projectId==null&&inInbox.messages==b0.messages&&inInbox.draftAttachments==b0.draftAttachments)
        check(store.listChats(null).takeWhile{it.chatPinned}.map{it.id}.containsAll(listOf(a1.id,b0.id,inbox0.id)))
        pass("move and project deletion preserve whole-chat pin and data when chat returns to Inbox")

        // Same gate invoked by real UI for chat-local mutations; unrelated chat remains mutable.
        val ledger=GenerationLedger()
        val ca=store.getChat(a1.id)!!
        val cb=store.getChat(b1.id)!!
        val cc=store.getChat(inbox1.id)!!
        val ja=ledger.begin(req(ca))!!;val jb=ledger.begin(req(cb))!!
        check(ledger.claim(ja.id)===ja&&ledger.claim(jb.id)===jb)
        check(!ledger.mutateIfCurrent(mapOf(ca.id to ledger.revision(ca.id))){error("active chat pin must be guarded")})
        check(!ledger.mutateIfIdle(listOf(cb.id)){error("active chat pin must be guarded")})
        check(ledger.mutateIfCurrent(mapOf(cc.id to ledger.revision(cc.id))){check(store.setChatPinned(cc.id,true)==cc.copy(chatPinned=true))})
        check(ledger.activeCount()==2&&ledger.snapshot(ca.id)!!.thread.chatPinned&&!ledger.snapshot(cb.id)!!.thread.chatPinned)
        check(store.getChat(cc.id)!!.chatPinned)
        var calls=0
        GenerationRunner.run(ledger,ja,GenerationBackend(
            save=store::saveChat,readImage={error("unexpected image")},committed={},
            stream={_,messages,_,delta->
                calls++;check(messages.last().text.contains(ca.draft));delta("mock final");null
            },elapsedMillis={100L}
        ))
        check(calls==1&&!ledger.snapshot(ca.id)!!.busy&&ledger.snapshot(ca.id)!!.thread.chatPinned)
        check(store.getChat(ca.id)!!.chatPinned&&store.getChat(ca.id)!!.messages.last().text=="mock final")
        check(ledger.isBusy(cb.id)&&!jb.call.isCanceled&&store.getChat(cc.id)!!.chatPinned)
        check(ledger.launchFailed(jb,"end fixture")&&ledger.activeCount()==0)
        pass("unrelated chat pin succeeds while two jobs owned; active-target pin guarded; real runner copies existing chat pin through final persistence")
        println("$groups whole-chat pin scenario groups passed (production store/ledger/runner; JVM shims; no device/API)")
    }finally{home.deleteRecursively()}
}
