package dev.lumen.chat

import android.content.SharedPreferences
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.Properties
import org.json.JSONObject

/** New adapters reread the same journal and timer records from disk. */
private class TimerDisk(private val file:File) {
    var denyRecordWrite=false
    private fun read()=Properties().apply {
        if(file.exists())file.inputStream().use{load(it)}
    }
    @Suppress("UNCHECKED_CAST")
    private fun <T> fake(type:Class<T>,call:(Any,String,Array<out Any?>)->Any?):T=
        Proxy.newProxyInstance(type.classLoader,arrayOf(type)){proxy,method,args->
            call(proxy,method.name,args.orEmpty())
        } as T
    val prefs:SharedPreferences=fake(SharedPreferences::class.java){_,method,args->
        when(method){
            "getAll"->read().entries.associate{it.key.toString() to it.value}
            "getString"->read().getProperty(args[0] as String)?:args[1]
            "contains"->read().containsKey(args[0])
            "edit"->{
                val changes=linkedMapOf<String,String>()
                fake(SharedPreferences.Editor::class.java){editor,op,params->
                    when(op){
                        "putString"->{changes[params[0] as String]=params[1] as String;editor}
                        "commit"->if(denyRecordWrite&&changes.keys.any{it.startsWith("timer_")})false else {
                            val next=read()
                            for((k,v) in changes)next[k]=v
                            file.outputStream().use{next.store(it,null)}
                            true
                        }
                        else->error("unexpected preference edit: $op")
                    }
                }
            }
            else->error("unexpected preference call: $method")
        }
    }
    fun put(r:SparkTimerReceipt, phase:String="RUNNING"){
        check(prefs.edit().putString("timer_"+r.id,JSONObject().put("receipt",r.toJson()).put("phase",phase).toString()).commit())
    }
    fun phase(r:SparkTimerReceipt)=JSONObject(checkNotNull(prefs.getString("timer_"+r.id,null))).getString("phase")
}
private val agent=ChatThread(id="00000000-0000-4000-8000-000000000002",
    projectId="00000000-0000-4000-8000-000000000001")
private fun pending(createdAt:Long):Pair<SparkTimerReceipt,List<ChatMessage>> {
    val start=ChatMessage("user","таймер 5 минут")
    val receipt=SparkTimerReceipt(start.id,300_000,createdAt,createdAt+300_000,5,true,true)
    return receipt to listOf(start,ChatMessage("assistant","Таймер запущен.",timerReceipt=receipt))
}
private fun request(thread:ChatThread,text:String,consume:Boolean=true,mode:ResearchMode=ResearchMode.OFF):GenerationRequest{
    val from=if(consume)thread.copy(draft=text) else thread
    val messages=if(consume)from.messages+ChatMessage("user",text)
        else from.messages.take(from.messages.indexOfLast{it.role=="user"}+1)
    val endpoint="https://fixture.invalid/v1"
    return GenerationRequest(from,messages,from.title,consume,ChatSettings(model="fixture",contextTokens=8192),
        ApiConfig(endpoint,""),null,true,"",researchMode=mode,projectScope=from.projectId,memoryEndpoint=endpoint,modelDirectedTools=true)
}
fun main(){
    val temp=Files.createTempDirectory("spark-timer-context").toFile()
    try{
        val file=File(temp,"timers.properties")
        val (earlier,oldTurns)=pending(100L)
        val (later,newTurns)=pending(2000L)
        val disk=TimerDisk(file).also{it.put(earlier);it.put(later)}
        val thread=agent.copy(messages=oldTurns+newTurns)
        val latest=ChatMessage("user","отключить")
        val command=AgentTimerIntent.resolve(thread,thread.messages+latest) as AgentTimerIntent.Command.CancelReceipt
        check(command.receipt==later)
        for(raw in listOf("Отключить.", "отмени", "выключи его", "отключить таймер", "пожалуйста, отключи", "cancel it")){
            check(AgentTimerIntent.resolve(thread,thread.messages+ChatMessage("user",raw))==command)
        }
        check(AgentTimerIntent.resolve(thread,thread.messages+latest.copy(text="«отключить»"))==null)
        check(AgentTimerIntent.resolve(thread,thread.messages+latest.copy(text="не отключить"))==null)
        check(AgentTimerIntent.resolve(thread.copy(temporary=true),thread.messages+latest)==null)
        check(AgentTimerIntent.resolve(ChatThread(),thread.messages+latest)==null)
        check(AgentTimerIntent.resolve(thread,thread.messages+latest.copy(role="assistant"))==null)
        check(AgentTimerIntent.resolve(thread,thread.messages+latest.copy(attachments=listOf(ChatAttachment(newLocalId(),"input.txt","text/plain",4L,text="fake"))))==null)
        val unrelated=thread.messages+listOf(ChatMessage("user","объясни клетку"),ChatMessage("assistant","Готово."),latest)
        check(AgentTimerIntent.resolve(thread,unrelated)==null)
        // The old infinitive alias is contextual: without a receipt it asks.
        // 2.6.1 only changes the standalone *explicitly parsed* imperative,
        // which may use the safe local single-target selector.
        check(AgentTimerIntent.resolve(agent,listOf(ChatMessage("user","отключить таймер")))==AgentTimerIntent.Command.NeedsCancelTarget)
        check(AgentTimerIntent.resolve(agent,listOf(ChatMessage("user","отмени таймер")))==AgentTimerIntent.Command.CancelOnly)
        check(AgentTimerIntent.parse("отмени таймер")==AgentTimerIntent.Command.CancelOnly)
        val list=thread.messages+listOf(ChatMessage("user","покажи таймеры"),ChatMessage("assistant","Список."),latest)
        check(AgentTimerIntent.resolve(thread,list)==AgentTimerIntent.Command.NeedsCancelTarget)
        val forged=thread.messages.dropLast(1)+newTurns.last().copy(timerReceipt=earlier)+latest
        check(AgentTimerIntent.resolve(thread,forged)==AgentTimerIntent.Command.NeedsCancelTarget)
        val legacy=thread.messages+listOf(ChatMessage("user","отключить"),ChatMessage("assistant","Не могу."),latest)
        check(AgentTimerIntent.resolve(thread,legacy)==command)

        var disarms=0
        fun execute(r:SparkTimerReceipt,id:String,now:Long,boot:Int=5,store:TimerDisk=TimerDisk(file))=
            SparkTimers.cancelReceiptForTurn(store.prefs,r,id,boot,{now}){target->
                disarms++
                check(target==r&&disk.phase(r)=="CANCELLED")
            }
        check(execute(command.receipt,latest.id,2500)==SparkTimers.ReceiptCancellation.CANCELLED)
        check(disk.phase(earlier)=="RUNNING"&&disarms==1)
        val (replacement,_)=pending(6000L)
        disk.put(replacement)
        check(execute(command.receipt,latest.id,6500)==SparkTimers.ReceiptCancellation.REPLAY_DONE)
        check(execute(replacement,latest.id,6500)==SparkTimers.ReceiptCancellation.REPLAY_DONE)
        check(disk.phase(replacement)=="RUNNING"&&disarms==1)

        // The screenshot showed 00:00 for the previous receipt; another
        // currently active timer is deliberately present and must stay armed.
        val expiredTurn=ChatMessage("user","отключить")
        check(execute(earlier,expiredTurn.id,301000)==SparkTimers.ReceiptCancellation.FINISHED)
        check(disk.phase(replacement)=="RUNNING"&&disk.phase(earlier)=="RUNNING"&&disarms==1)
        check(execute(earlier,expiredTurn.id,301001)==SparkTimers.ReceiptCancellation.REPLAY_DONE)
        check(execute(replacement.copy(startedElapsed=6001L,deadlineElapsed=306001L),newLocalId(),7000)==SparkTimers.ReceiptCancellation.UNAVAILABLE)
        check(execute(replacement,newLocalId(),7000,boot=6)==SparkTimers.ReceiptCancellation.INTERRUPTED)
        val bad=TimerDisk(file).also{it.denyRecordWrite=true}
        val badId=newLocalId()
        check(execute(replacement,badId,7000,store=bad)==SparkTimers.ReceiptCancellation.UNCONFIRMED)
        check(execute(replacement,badId,7001)==SparkTimers.ReceiptCancellation.REPLAY_UNCERTAIN)
        check(disk.phase(replacement)=="RUNNING"&&disarms==1)
        println("PASS 1 — persisted exact timer receipt, 00:00 and live states, same-duration sibling untouched, fresh turn and clean scope, ambiguous and unverified receipts clarified, failed/replayed write cannot stop a replacement")

        val ledger=GenerationLedger()
        val writes=mutableListOf<ChatThread>()
        var executed=0;var model=0;var authorization=true
        fun run(req:GenerationRequest):GenerationSnapshot{
            val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
            GenerationRunner.run(ledger,job,GenerationBackend(
                save={writes+=it},readImage={error("No files")},committed={},
                stream={_,_,_,delta->model++;delta("fixture");null},elapsedMillis={100L},
                localActionAuthorization={req->
                    if(authorization&&req.consumeDraft&&AgentTimerIntent.resolve(req.thread,req.messages)!=null)"timer" else null
                },
                localAuthorizedAction={name,req,_,_->
                    check(name=="timer"&&writes.last().draft.isEmpty()&&writes.last().messages==req.messages)
                    val exact=AgentTimerIntent.resolve(req.thread,req.messages) as AgentTimerIntent.Command.CancelReceipt
                    check(exact.receipt==earlier)
                    executed++
                    val result=execute(exact.receipt,req.messages.last().id,301000L)
                    check(result==SparkTimers.ReceiptCancellation.FINISHED)
                    GenerationToolResult("Этот таймер уже завершился. Другие таймеры не изменены.",timerReceipt=earlier)
                }))
            return checkNotNull(ledger.snapshot(req.thread.id))
        }
        val real=run(request(agent.copy(messages=oldTurns),"отключить"))
        check(real.failure==null&&executed==1&&model==0)
        check(real.thread.messages.last().text.contains("уже завершился")&&real.thread.messages.last().timerReceipt==null)
        val written=writes.size
        val replay=run(request(real.thread,"отключить",false))
        check(replay.failure?.contains("отдельное сообщение")==true&&writes.size==written&&executed==1&&model==0)
        val research=run(request(agent.copy(messages=oldTurns),"отключить",mode=ResearchMode.WEB))
        check(research.failure?.contains("локально")==true&&executed==1&&model==0)
        authorization=false
        val denied=run(request(agent.copy(messages=oldTurns),"отключить"))
        check(denied.failure?.contains("локальную команду таймера")==true&&executed==1&&model==0)
        println("PASS 2 — actual GenerationRunner uses local authorization only, preserves finished response, rejects replay/WEB/denied authorization without provider calls")
    }finally{temp.deleteRecursively()}
}
