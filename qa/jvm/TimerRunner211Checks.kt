package dev.lumen.chat

private const val ENDPOINT="https://fixture.invalid/v1"
private const val COMMAND="засеки время 5 минут"
private fun request(t:ChatThread,text:String,consume:Boolean=true):GenerationRequest{
    val thread=if(consume)t.copy(draft=text)else t
    val messages=if(consume)thread.messages+ChatMessage("user",text) else thread.messages.take(1)
    return GenerationRequest(thread,messages,thread.title,consume,ChatSettings(model="fixture",contextTokens=8192),
        ApiConfig(ENDPOINT,""),null,true,"",projectScope=thread.projectId,
        memoryEndpoint=if(thread.projectId==null)null else ENDPOINT,modelDirectedTools=true)
}
fun main(){
    val agent=ChatThread(id="00000000-0000-4000-8000-000000000002",
        projectId="00000000-0000-4000-8000-000000000001")
    val other=ChatThread()
    val ledger=GenerationLedger()
    // Another conversation already owns an unrelated live generation.
    val ordinary=checkNotNull(ledger.begin(request(other,"Объясни биологию")))
    check(ledger.claim(ordinary.id)===ordinary&&ledger.activeCount()==1)
    var registrations=0
    var authorizations=0
    var modelCalls=0
    var armed=false
    var fail=false
    var wrongReceipt=false
    var lastReceipt:SparkTimerReceipt?=null
    val writes=mutableListOf<ChatThread>()
    fun run(req:GenerationRequest,stopAtReceipt:Boolean=false):GenerationSnapshot{
        val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        GenerationRunner.run(ledger,job,GenerationBackend(
            save={writes+=it},readImage={error("no files")},committed={},
            stream={_,_,_,delta->modelCalls++;delta("Обычный ответ.");null},elapsedMillis={100L},
            localActionAuthorization={r->
                authorizations++
                if(r.consumeDraft&&isPermanentAgent(r.thread)&&AgentTimerIntent.parse(r.messages.last().text)!=null)"timer" else null
            },
            localAuthorizedAction={name,r,call,_->
                check(name=="timer"&&r.consumeDraft&&isPermanentAgent(r.thread))
                check(writes.last().draft.isEmpty()&&writes.last().messages.last().text==COMMAND)
                val parsed=AgentTimerIntent.parse(r.messages.last().text) as AgentTimerIntent.Command.Create
                check(parsed.durationMs==300_000L)
                registrations++
                if(fail)GenerationToolResult("Android не подтвердил таймер.",failed=true)
                else{
                    armed=true
                    val m=r.messages.last()
                    val receipt=SparkTimerReceipt(if(wrongReceipt)"11111111-1111-4111-8111-111111111111" else m.id,
                        parsed.durationMs,10_000L,310_000L,1,true,true)
                    lastReceipt=receipt
                    if(stopAtReceipt)call.cancel()
                    GenerationToolResult("Таймер запущен.",timerReceipt=receipt)
                }
            }))
        return checkNotNull(ledger.snapshot(req.thread.id))
    }
    val result=run(request(agent,COMMAND))
    check(armed&&registrations==1&&authorizations==1&&modelCalls==0&&result.committed&&result.failure==null)
    check(result.thread.messages.last().timerReceipt==lastReceipt&&result.thread.messages.last().answerPassport==null)
    check(result.thread.messages.last().timerReceipt!!.id==result.thread.messages.first().id)
    check(ledger.activeCount()==1&&ledger.running(ordinary.id)&&ledger.canStart(agent.id))
    // Same Agent can immediately chat while the independently registered timer
    // remains armed, even with an ordinary chat's request occupying capacity.
    val follow=run(request(result.thread,"Расскажи о фотосинтезе"))
    check(armed&&modelCalls==1&&follow.committed&&ledger.activeCount()==1)
    println("PASS 1 — actual GenerationRunner registers timer once, no model echo, receipt tied to user ID, releases slot for Agent follow-up while timer and other chat remain active")

    val beforeWrites=writes.size;val beforeAuth=authorizations
    val retry=run(request(result.thread,COMMAND,consume=false))
    check(retry.failure?.contains("отдельное сообщение")==true&&writes.size==beforeWrites&&registrations==1&&authorizations==beforeAuth&&modelCalls==1)
    fail=true
    val denied=run(request(agent,COMMAND));check(denied.failure!=null&&denied.thread.messages.last().timerReceipt==null)
    fail=false;wrongReceipt=true
    val spoof=run(request(agent,COMMAND));check(spoof.thread.messages.last().timerReceipt==null)
    wrongReceipt=false
    val stopped=run(request(agent,COMMAND),stopAtReceipt=true)
    check(stopped.stopped&&stopped.thread.messages.last().timerReceipt==lastReceipt)
    check(ledger.activeCount()==1&&ledger.running(ordinary.id)&&modelCalls==1)
    println("PASS 2 — historical replay denied before write/auth; failed/mismatched receipts not displayed; actual receipt retained through Stop")
}
