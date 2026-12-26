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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private object NoMemoryResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("memory must not inspect external content")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("external read")
    override fun openInputStream(uri:Uri):InputStream?=error("external read")
}

fun main(){
    val home=Files.createTempDirectory("spark-agent-notes-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoMemoryResolver)
    val file=File(ctx.noBackupFilesDir,"lumen_local_v1/memory.json")
    val a="https://qa-a.invalid/api/v1"
    val b="https://qa-b.invalid/api/v1"
    var store=ChatStore(ctx)
    var groups=0
    fun pass(s:String){groups++;println("PASS: $s")}
    fun note(text:String)=AgentMemoryEntry(newLocalId(),text,1000,1000)
    fun row(n:AgentMemoryEntry)=JSONObject().put("id",n.id).put("text",n.text)
        .put("createdAt",n.createdAt).put("updatedAt",n.updatedAt)
    fun active(ep:String){store.saveSettings(store.settings().copy(baseUrl=ep))}
    try {
        active(a)
        check(runCatching{store.agentMemoryFor(a)}.isFailure)
        check(runCatching{store.saveAgentMemoryFor(a,AgentMemorySnapshot(),AgentMemorySnapshot(entries=listOf(note("missing profile"))))}.isFailure)
        val profile=store.getOrCreateAgentProfile()
        val project=store.newProject("Ordinary project")
        val user=ChatMessage("user","AGENT_HISTORY_NOT_A_NOTE")
        store.saveChat(store.getChat(profile.chatId)!!.copy(messages=listOf(user),draft="AGENT_DRAFT_NOT_A_NOTE"))
        val legacy="  LEGACY_ORIGINAL\r\n\nnotes with  spaces\t📝  "
        store.saveMemoryFor(a,legacy,profile.projectId)
        store.saveMemoryFor(a,"PROJECT_A",project.id);store.saveMemoryFor(a,"INBOX_A")
        val start=store.agentMemoryFor("  $a/  ")
        check(start==AgentMemorySnapshot(legacy)&&store.memoryFor(a,profile.projectId)==legacy)
        check("AGENT_HISTORY" !in start.contextText()&&"AGENT_DRAFT" !in start.contextText())
        pass("legacy text kept byte-for-byte, no mined facts, profile required and slash alias canonicalized")

        val older=note("OLDER_USER_NOTE");val recent=note("RECENT_USER_NOTE\nКириллица 🧪")
        check(store.saveAgentMemoryFor(a,start,start.copy(entries=listOf(older))))
        val first=ChatStore(ctx).agentMemoryFor(a)
        val two=first.copy(entries=listOf(recent,older))
        check(store.saveAgentMemoryFor(a,first,two))
        val revised=older.copy(text="EDITED_USER_NOTE",updatedAt=1200)
        val edited=two.copy(entries=listOf(recent,revised))
        check(store.saveAgentMemoryFor(a,two,edited))
        store=ChatStore(ctx)
        check(store.agentMemoryFor(a)==edited)
        check(store.agentMemoryFor(a).legacy.toByteArray().contentEquals(legacy.toByteArray()))
        check(store.memoryFor(a,profile.projectId)==recent.text+"\n\n"+revised.text+"\n\n"+legacy)
        check(!store.saveAgentMemoryFor(a,two,two.copy(entries=emptyList())))
        val afterDelete=edited.copy(entries=listOf(revised))
        check(store.saveAgentMemoryFor(a,edited,afterDelete))
        check(ChatStore(ctx).agentMemoryFor(a)==afterDelete&&store.getChat(profile.chatId)!!.messages==listOf(user))
        check(store.memoryFor(a,project.id)=="PROJECT_A"&&store.memoryFor(a)=="INBOX_A")
        pass("durable ordered add/edit/delete with stable identity, stale CAS refusal, other scopes and chat unchanged")

        active(b)
        check(runCatching{store.agentMemoryFor(a)}.isFailure)
        check(!store.saveAgentMemoryFor(a,afterDelete,afterDelete.copy(legacy="STALE OLD ENDPOINT OVERWRITE")))
        check(store.agentMemoryFor(b)==AgentMemorySnapshot())
        store.saveMemoryFor(b,"LEGACY_B",profile.projectId)
        val bOld=store.agentMemoryFor(b);val bNote=note("SEPARATE_ENDPOINT_B")
        check(store.saveAgentMemoryFor(b,bOld,bOld.copy(entries=listOf(bNote))))
        check(store.memoryFor(b,profile.projectId)=="SEPARATE_ENDPOINT_B\n\nLEGACY_B")
        active(a)
        check(store.agentMemoryFor(a)==afterDelete)
        pass("API endpoint switch isolates notes and refuses stale editor writes/access")

        val current=store.agentMemoryFor(a)
        val invalids=listOf(
            current.copy(entries=listOf(note(" "))),current.copy(entries=listOf(note("x\u0000y"))),
            current.copy(entries=listOf(note("x\ud800y"))),current.copy(entries=listOf(note("x\udc00y"))),
            current.copy(entries=listOf(note("x".repeat(2001)))),current.copy(entries=List(21){note("$it")}),
            current.copy(entries=List(7){note("a".repeat(2000))}),current.copy(entries=listOf(older,older)),
            current.copy(entries=listOf(note("a").copy(id="../../outside"))),current.copy(entries=listOf(note("x").copy(updatedAt=2))),
            current.copy(legacy="x".repeat(24001)),current.copy(legacy="x\u0007y")
        )
        val bytes=file.readBytes()
        invalids.forEach{check(runCatching{store.saveAgentMemoryFor(a,current,it)}.isFailure);check(file.readBytes().contentEquals(bytes))}
        val atLimit=current.copy(entries=List(6){note("☺️".repeat(1000))})
        check(store.saveAgentMemoryFor(a,current,atLimit)&&ChatStore(ctx).agentMemoryFor(a)==atLimit)
        check(store.saveAgentMemoryFor(a,atLimit,current))
        pass("exact bounds accepted; malformed text, UTF-16, IDs, timestamps, duplicates and over-limit snapshots rejected without writes")

        val go=CountDownLatch(1);val pool=Executors.newFixedThreadPool(8)
        val winner=try{
            val candidates=List(8){index->current.copy(entries=listOf(note("CONCURRENT_$index"))+current.entries)}
            val jobs=candidates.map{candidate->pool.submit<AgentMemorySnapshot?>{
                check(go.await(10,TimeUnit.SECONDS))
                if(ChatStore(ctx).saveAgentMemoryFor(a,current,candidate))candidate else null
            }}
            go.countDown();jobs.mapNotNull{it.get(10,TimeUnit.SECONDS)}.single()
        }finally{go.countDown();pool.shutdownNow()}
        check(store.agentMemoryFor(a)==winner)
        pass("eight simultaneous editor CAS operations produce one durable winner, no lost concurrent update")

        val raw=JSONObject(file.readText())
        val key=raw.keys().asSequence().single{starts->starts.startsWith("agent_user_notes_v1/")&&starts.endsWith(a)}
        val valid=winner.entries.first()
        val malformed=JSONArray().put(row(valid)).put(row(valid)).put(row(note("OVERSCHEMA")).put("role","system"))
            .put(row(note("NONINTEGER_TIME")).put("updatedAt",1033.5)).put(row(note("BAD_ID").copy(id="x")))
            .put(row(note("EMPTY")).put("text",JSONObject().put("text","not a string")))
        raw.put(key,malformed);file.writeText(raw.toString())
        val repaired=store.agentMemoryFor(a)
        check(repaired==winner.copy(entries=listOf(valid)))
        val pending=File(file.path+".new");pending.writeText("{truncated-uncommitted")
        check(ChatStore(ctx).agentMemoryFor(a)==repaired)
        val onlyNew=repaired.copy(legacy="",entries=listOf(revised))
        check(store.saveAgentMemoryFor(a,repaired,onlyNew));check(ChatStore(ctx).agentMemoryFor(a)==onlyNew)
        check(store.memoryFor(b,profile.projectId)=="SEPARATE_ENDPOINT_B\n\nLEGACY_B")
        pass("malformed typed rows are ignored, interrupted pending file does not replace committed notes, legacy deletion is scoped")

        val settings=store.settings().copy(memoryEnabled=true,contextTokens=16384)
        val agentContext=ContextBuilder.build(listOf(user),settings,store.memoryFor(a,profile.projectId))
        val memoryMessage=agentContext.messages.single{it.id=="memory"}
        check(memoryMessage.role=="user"&&revised.text in memoryMessage.text&&revised.id !in memoryMessage.text)
        check("LEGACY_ORIGINAL" !in memoryMessage.text&&"SEPARATE_ENDPOINT_B" !in memoryMessage.text&&agentContext.messages.last()==user)
        check(ContextBuilder.build(listOf(user),settings.copy(memoryEnabled=false),store.memoryFor(a,profile.projectId)).messages.none{it.id=="memory"})
        check(ContextBuilder.build(listOf(user),settings,store.memoryFor(a,project.id)).messages.none{revised.text in it.text})
        val empty=onlyNew.copy(entries=emptyList())
        check(store.saveAgentMemoryFor(a,onlyNew,empty))
        check(store.memoryFor(a,profile.projectId).isEmpty()&&store.agentMemoryFor(a)==empty&&store.getChat(profile.chatId)!!.messages==listOf(user))
        pass("only bounded note text joins opted-in Agent context; IDs, disabled/other endpoint/ordinary project and deleted memories stay out")
        println("$groups Agent memory groups passed (production Android store and ContextBuilder, JVM filesystem doubles)")
    } finally {home.deleteRecursively()}
}
