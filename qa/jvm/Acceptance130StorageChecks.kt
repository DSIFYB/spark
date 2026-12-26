package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files

/** One high-value acceptance scenario, not an exhaustive store unit suite:
 * existing saved chats survive, temporary conversation writes only RAM, and
 * profile / project / per-chat memory remain isolated across endpoint changes. */
private object Acceptance130StorageResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external read")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external read")
    override fun openInputStream(uri:Uri):InputStream?=error("no external read")
}
fun main(){
    val home=Files.createTempDirectory("spark130-acceptance-storage-").toFile()
    try{
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},Acceptance130StorageResolver)
        val endpoint="https://qa-primary.invalid/v1"
        val otherEndpoint="https://qa-other.invalid/v1"
        val store=ChatStore(ctx)
        store.saveSettings(ChatSettings(baseUrl=endpoint,model="qa-fixture"))
        val p1=store.newProject("Botany")
        val p2=store.newProject("Zoology")
        store.saveProject(p1.copy(instructions="BOTANY_ONLY_INSTRUCTION"))
        store.saveProject(p2.copy(instructions="ZOOLOGY_ONLY_INSTRUCTION"))
        val a=store.newChat(p1.id);val b=store.newChat(p2.id);val inbox=store.newChat()
        store.saveMemoryFor(endpoint,"BOTANY_ONLY_MEMORY",p1.id)
        store.saveMemoryFor(endpoint,"ZOOLOGY_ONLY_MEMORY",p2.id)
        store.saveMemoryFor(endpoint,"LEGACY_INBOX_MEMORY")
        check(store.saveChatContextMemoryFor(endpoint,a.id,"","CHAT_A_ONLY_MEMORY"))
        val p0=store.profileMemoryFor(endpoint)
        check(!p0.enabled&&p0.facts.isEmpty())
        check(store.saveProfileMemoryFor(endpoint,p0,p0.copy(enabled=true)))
        val fact="Я изучаю ботанику"
        val latest=ChatMessage("user",fact)
        store.saveChat(inbox.copy(messages=listOf(latest)))
        check(!store.rememberProfileFactIfCurrent(endpoint,inbox.id,latest.id,"Я изучаю зоологию"))
        check(store.rememberProfileFactIfCurrent(endpoint,inbox.id,latest.id,fact))
        check(store.rememberProfileFactIfCurrent(endpoint,inbox.id,latest.id,fact))
        check(store.profileMemoryFor(endpoint).facts.single().text==fact)
        val scopeA=store.requestMemoryFor(endpoint,a.id)
        val scopeB=store.requestMemoryFor(endpoint,b.id)
        check(scopeA.context.contains("BOTANY_ONLY_MEMORY")&&scopeA.context.contains("CHAT_A_ONLY_MEMORY"))
        check(listOf("ZOOLOGY_ONLY_MEMORY","LEGACY_INBOX_MEMORY",fact).none{it in scopeA.context||it in scopeA.profile.contextText()})
        check(scopeB.context=="ZOOLOGY_ONLY_MEMORY"&&scopeB.profile.contextText().isEmpty())
        check(store.requestMemoryFor(endpoint,inbox.id).profile.contextText().contains(fact))

        val before=store.listChats().map{it.id}.toSet()
        val temp=store.newTemporaryChat()
        val transient=ChatMessage("user","Я предпочитаю TEMP_PRIVATE_NEVER_DISK_130")
        val draft=temp.copy(draft="TEMP_PRIVATE_NEVER_DISK_130",messages=listOf(transient))
        store.saveChat(draft)
        check(store.getChat(temp.id)==draft&&store.listChats().map{it.id}.toSet()==before)
        check(store.requestMemoryFor(endpoint,temp.id)==ChatRequestMemory())
        check(!store.saveChatContextMemoryFor(endpoint,temp.id,"","TEMP_PRIVATE_NEVER_DISK_130"))
        check(!store.rememberProfileFactIfCurrent(endpoint,temp.id,transient.id,transient.text))
        check(store.moveChatToProject(temp.id,p1.id)==null&&store.setChatPinned(temp.id,true)==null)
        check(runCatching{store.saveChat(draft.copy(temporary=false))}.isFailure)
        check(home.walkTopDown().filter{it.isFile}.none{it.name.contains(temp.id)||runCatching{"TEMP_PRIVATE_NEVER_DISK_130" in it.readText()}.getOrDefault(false)})
        check(store.discardTemporaryChat(temp.id)&&store.getChat(temp.id)==null)
        check(runCatching{store.saveChat(draft)}.isFailure&&runCatching{store.saveChat(draft.copy(temporary=false))}.isFailure)
        check(ChatStore(ctx).listChats().map{it.id}.toSet()==before&&ChatStore(ctx).getChat(temp.id)==null)

        val snapshot=store.profileMemoryFor(endpoint)
        check(store.saveProfileMemoryFor(endpoint,snapshot,snapshot.copy(enabled=false)))
        check(store.requestMemoryFor(endpoint,inbox.id).profile.contextText().isEmpty())
        check(store.profileMemoryFor(endpoint).facts==snapshot.facts)
        store.saveSettings(ChatSettings(baseUrl=otherEndpoint,model="qa-fixture"))
        check(store.requestMemoryFor(otherEndpoint,a.id).context.isEmpty())
        check(store.requestMemoryFor(otherEndpoint,inbox.id).profile.contextText().isEmpty())
        check(!store.saveProfileMemoryFor(endpoint,snapshot,snapshot.copy(facts=emptyList())))
        store.saveSettings(ChatSettings(baseUrl=endpoint,model="qa-fixture"))
        check(store.getProject(p1.id)?.instructions=="BOTANY_ONLY_INSTRUCTION")
        check(store.requestMemoryFor(endpoint,a.id).context==scopeA.context)
        check(store.profileMemoryFor(endpoint).facts==snapshot.facts)
        println("PASS real store: old chat/project memories survive; exact opt-in fact, edit/disable endpoint CAS; temporary messages absent on disk/history, no memory and stale save fenced")
    } finally {home.deleteRecursively()}
}
