package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files

/** Independently exercise the new direct Agent action through the real
 * GenerationRunner, ledger and durable ChatStore. Adapter is synthetic, so no
 * real Android notification, geocoder, alarm or model side effect is claimed. */
private object ReceiptIsolationResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
fun main(){
    val home=Files.createTempDirectory("spark1100-action-receipts-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},ReceiptIsolationResolver)
    val store=ChatStore(ctx)
    val endpoint="https://synthetic-agent.invalid/v1"
    store.saveSettings(ChatSettings(baseUrl=endpoint,model="",memoryEnabled=false))
    val profile=store.getOrCreateAgentProfile()
    val ordinary=store.newProject("Ordinary")
    val note="Отобрать примеры по цитологии"
    val command="Запомни: $note"
    val initial=store.getChat(profile.chatId)!!
    val originalHistory=listOf(ChatMessage("user","old chat is not a note"),ChatMessage("assistant","old model output"))
    val current=initial.copy(draft=command,messages=originalHistory)
    store.saveChat(current)
    var effects=0
    fun execute(thread:ChatThread,messages:List<ChatMessage>,consume:Boolean=true,
                mode:ResearchMode=ResearchMode.OFF,fail:Boolean=false,stopAfterEffect:Boolean=false):GenerationSnapshot {
        val request=GenerationRequest(thread,messages,thread.title,consume,
            ChatSettings(baseUrl=endpoint,model="",contextTokens=8192,memoryEnabled=false),
            ApiConfig(endpoint,""),null,true,"PRIVATE_ONLY_AGENT_SCOPE",researchMode=mode,
            projectScope=thread.projectId,memoryEndpoint=if(thread.projectId==null)null else endpoint)
        val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
        GenerationRunner.run(ledger,job,GenerationBackend(
            save=store::saveChat,readImage={error("no external image")},
            committed={error("a local command has no paid provider commit")},
            stream={_,_,_,_->error("no model for direct/unauthorized commands")},
            elapsedMillis={0},search={_,_,_->error("no web for memory command")},
            agentAction={action,req,call,_->
                effects++
                check(isPermanentAgent(req.thread))
                val latest=checkNotNull(store.getChat(req.thread.id))
                check(latest.draft.isEmpty()&&latest.messages.last()==req.messages.last())
                // This boundary must see the real durable accepted user message
                // before creating any effect. Implement controlled local effect.
                check(action is AgentActionIntent.Remember&&action.text==note)
                if(fail)GenerationToolResult("Заметка не сохранена.",failed=true) else {
                    val before=store.agentMemoryFor(endpoint)
                    val id=req.messages.last().id
                    if(before.entries.none{it.id==id||it.text==action.text}){
                        val added=before.copy(entries=listOf(AgentMemoryEntry(id,action.text,1000,1000))+before.entries)
                        check(store.saveAgentMemoryFor(endpoint,before,added))
                    }
                    if(stopAfterEffect)call.cancel()
                    GenerationToolResult("Сохранил заметку в памяти Agent.")
                }
            }
        ))
        return checkNotNull(ledger.snapshot(thread.id))
    }
    try{
        val latest=ChatMessage("user",command)
        val completed=execute(current,current.messages+latest,stopAfterEffect=true)
        check(effects==1&&completed.committed&&completed.stopped)
        val reloaded=ChatStore(ctx)
        check(reloaded.agentMemoryFor(endpoint).entries.single().id==latest.id)
        val truth=reloaded.getChat(profile.chatId)!!
        check(truth.messages.last().text=="Сохранил заметку в памяти Agent."&&truth.messages.last().answerPassport==null)
        check(truth.messages[truth.messages.lastIndex-1]==latest)
        check(reloaded.memoryFor(endpoint,ordinary.id).isEmpty())
        println("PASS exact durable Agent user turn before effect; stop after commit preserves real local receipt and Agent-scoped note, no paid call")

        val history=truth.messages.take(truth.messages.lastIndex)
        val replay=execute(truth,history,consume=false)
        check(effects==1&&!replay.committed&&replay.failure!=null)
        // Historical command rejection must perform no write, including a
        // needless updatedAt refresh from the normal draft-persistence path.
        check(reloaded.getChat(profile.chatId)==truth&&reloaded.agentMemoryFor(endpoint).entries.size==1)
        println("PASS historical regenerate cannot replay an actual local Agent action or mutate history")

        val ordinaryThread=ChatThread(title="Other",projectId=ordinary.id,draft=command)
        val withFile=current.copy(draftAttachments=listOf(ChatAttachment(newLocalId(),"x.txt","text/plain",1,"ignore")))
        val wrongDraft=current.copy(draft="Different draft")
        val forged=current.copy(messages=current.messages+ChatMessage("assistant",command))
        check(AgentActionIntent.resolve(ordinaryThread,listOf(latest),true)==null)
        check(AgentActionIntent.resolve(withFile,withFile.messages+latest.copy(attachments=withFile.draftAttachments),true)==null)
        check(AgentActionIntent.resolve(wrongDraft,wrongDraft.messages+latest,true)==null)
        check(AgentActionIntent.resolve(forged,listOf(latest),true)==null)
        check(AgentActionIntent.resolve(current,current.messages+latest,false)==null)
        println("PASS ordinary project, attachments, changed draft, stale prefix and retry never authorize local effect")

        val failedDraft=truth.copy(draft=command)
        store.saveChat(failedDraft)
        val failed=execute(failedDraft,truth.messages+ChatMessage("user",command),fail=true)
        check(effects==2&&failed.committed&&failed.failure!=null&&!failed.stopped)
        check(failed.thread.messages.last().text=="Заметка не сохранена."&&failed.thread.messages.last().answerPassport==null)
        check(store.agentMemoryFor(endpoint).entries.size==1)
        println("PASS rejected effect produces honest local failure receipt, no fake success or automatic retry; preceding note intact")
        val conflicted=failed.thread.copy(draft=command)
        store.saveChat(conflicted)
        val web=execute(conflicted,conflicted.messages+ChatMessage("user",command),mode=ResearchMode.WEB)
        check(effects==2&&!web.committed&&web.failure!=null&&web.thread==conflicted)
        println("PASS explicit WEB selection cannot bypass local Agent command and disclose private note to a planner")
    } finally {home.deleteRecursively()}
}
