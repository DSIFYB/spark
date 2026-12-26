package dev.lumen.chat

/** Exact GenerationRunner pipeline, controlled stream callback; never calls provider. */
fun main(args:Array<String>){
    val baseline=args.singleOrNull()=="baseline"
    val api=ApiConfig("https://gateway.example.invalid/v1","test_local_key_987654")
    val settings=ChatSettings(baseUrl=api.baseUrl,model="fixture-selected-model",reasoning="high",temperature=0.37,
        contextTokens=1_024,memoryEnabled=false,systemPrompt="KEEP_CUSTOM_SYSTEM_301")
    val oldUser=ChatMessage("user","KEEP_USER_301: выбери синий формат.")
    val oldAnswer=ChatMessage("assistant","KEEP_ANSWER_301: сохранил формат как синий.")
    val latest=ChatMessage("user","Что мы решили?")
    val thread=ChatThread(title="Проверка",messages=listOf(oldUser,oldAnswer),draft=latest.text,hasUnifiedWork=true)
    val context="assistant: "+"аб🧪 ".repeat(1_800)+"\nWORK_TAIL_301"
    check(UnifiedConversation.validContext(context))
    val request=GenerationRequest(thread,thread.messages+latest,thread.title,true,settings,api,"high",true,"")
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(request))
    check(ledger.claim(job.id)===job)
    val outbound=ArrayList<List<RequestMessage>>()
    var saved=thread
    var scopeReads=0
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={saved=it},readImage={error("No image")},committed={},
        streamInfo={req,wire,level,_,_,delta->
            check(req.config==api&&req.settings.model==settings.model&&req.settings.temperature==settings.temperature&&level=="high")
            outbound.add(wire)
            delta("Модель получила запрос.")
            null
        },
        stream={_,_,_,_->error("Unexpected unobserved callback")},elapsedMillis={1L},
        search={_,_,_->error("No search authorized")},
        readUnifiedWorkContext={ req->check(req.thread.id==thread.id);scopeReads++;context }
    ))
    val snapshot=checkNotNull(ledger.snapshot(thread.id))
    check(snapshot.failure==null){"${snapshot.failure}"}
    check(outbound.size==1&&scopeReads==1)
    val wire=outbound.single()
    check(wire.last().role=="user"&&wire.last().text.endsWith(latest.text))
    check(wire.any{"KEEP_CUSTOM_SYSTEM_301" in it.text})
    check(saved.messages.take(3).map{it.text}==listOf(oldUser.text,oldAnswer.text,latest.text))
    check(saved.messages.last().role=="assistant")
    if(baseline) {
        check(wire.none{"KEEP_USER_301" in it.text||"KEEP_ANSWER_301" in it.text})
        println("REPRO 3.0 beta1: oversized scoped Work data drops both real prior turns before the sole model request")
    } else {
        check(wire.map{it.role}==listOf("system","user","assistant","user"))
        check(wire[1].text==oldUser.text&&wire[2].text==oldAnswer.text)
        check("WORK_TAIL_301" in wire.last().text&&"Trimmed excerpt" in wire.last().text)
        check("Previous Work history from the same chat" in wire.last().text)
        val estimated=wire.sumOf{ContextBuilder.estimate(ChatMessage(it.role,it.text))}
        check(estimated<=settings.contextTokens)
        println("PASS 3.0 correction: actual runner keeps both real turns, latest query, model, effort and one call; Work excerpt stays budgeted")
    }
}
