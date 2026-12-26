package dev.lumen.chat

/** Actual runner with a controlled model/search seam. No Internet request
 * leaves the fixture. The callback count proves dispatch authorization. */
private const val KEY="synthetic-document-critic-key"
private const val LOCAL_PROMPT="Лабораторная работа 7: реши по прикреплённому документу."
private const val LOCAL_QUERY="лабораторная работа 7"
private const val PUBLIC_PROMPT="Найди в интернете свежие новости о космосе."
private const val PUBLIC_QUERY="новости космосе"
private const val PRIVATE_MARKER="FIXTURE_PRIVATE_CONTENT_UNRELATED_938"
private fun history()=listOf(
    ChatMessage("user","Прикрепляю учебный файл.",attachments=listOf(
        ChatAttachment(newLocalId(),"Практикум.docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            100L,"Лабораторная работа 7: учебный опыт. $PRIVATE_MARKER",truncated=false))),
    ChatMessage("assistant","Документ доступен для работы."))
private data class PrivacyOutcome(val state:GenerationSnapshot,val modelCalls:Int,val searched:List<String>,val wire:List<List<RequestMessage>>)
private fun run(prompt:String,query:String,native:Boolean=false,withHistory:Boolean=true,isolatedPlanner:Boolean=false):PrivacyOutcome {
    val thread=ChatThread(title="Fixture",draft=prompt,messages=if(withHistory)history() else emptyList())
    val request=GenerationRequest(thread,thread.messages+ChatMessage("user",prompt),"Fixture",true,
        ChatSettings(model="fixture",contextTokens=8192),ApiConfig("https://private-document-fixture.invalid/v1",KEY),
        null,true,"",modelDirectedTools=true,supportsNativeTools=native)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
    val searches=mutableListOf<String>()
    val wire=mutableListOf<List<RequestMessage>>()
    var calls=0
    val frame=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Search(listOf(query)))
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={},readImage={error("No image")},committed={},
        stream={_,messages,_,emit->wire+=messages;emit(if(++calls==1)frame else "Контролируемый итог.");null},
        nativeStream={_,messages,_,_,_,_,tools,emit->
            wire+=messages
            if(++calls==1)tools(listOf(NativeToolCall("fixture-search","search",
                org.json.JSONObject().put("queries",org.json.JSONArray(listOf(query))).toString())))
            else emit("Контролируемый итог.")
            null
        },
        elapsedMillis={System.nanoTime()/1_000_000L},
        planInfo={_,messages,_,_,_,emit->
            check(isolatedPlanner&&messages.size==2&&messages.last().text==prompt)
            check(messages.none{PRIVATE_MARKER in it.text||KEY in it.text||"Практикум.docx" in it.text})
            wire+=messages;calls++
            emit(org.json.JSONObject().put("queries",org.json.JSONArray(listOf(query))).toString());null
        },
        search={actual,_,call->
            call.check()
            check(actual==query&&!actual.contains(PRIVATE_MARKER)&&!actual.contains(KEY))
            searches+=actual
            listOf(WebSource("Controlled evidence","https://example.org/public-fixture","Independent fixture summary."))
        }
    ))
    return PrivacyOutcome(checkNotNull(ledger.snapshot(thread.id)),calls,searches,wire)
}
fun main(args:Array<String>){
    val baseline=args.single()=="baseline"
    val local=run(LOCAL_PROMPT,LOCAL_QUERY)
    check(local.wire.isNotEmpty()&&local.wire.first().any{PRIVATE_MARKER in it.text}){"Complete legacy attachment text never reached allowed model context"}
    if(baseline){
        check(local.searched==listOf(LOCAL_QUERY)){"Baseline did not reproduce undesired public search"}
        println("BASELINE DEFECT REPRODUCED: local-document follow-up unexpectedly dispatched public search.")
    }else{
        check(local.searched.isEmpty()){"Private document follow-up dispatched search"}
        check(local.state.thread.messages.none{it.role=="assistant"&&ModelToolProtocol.MARKER in it.text})
        val native=run(LOCAL_PROMPT,LOCAL_QUERY,true)
        check(native.searched.isEmpty()){"Native/fallback path allowed public search on local evidence"}
        val missing=run(LOCAL_PROMPT,LOCAL_QUERY,withHistory=false)
        check(missing.searched.isEmpty()&&missing.state.thread.messages.none{it.role=="assistant"&&ModelToolProtocol.MARKER in it.text}){"Missing local source silently substituted public lookup"}
        println("PASS document follow-up and absent-source task did not dispatch public search (fallback/native), complete legacy excerpt remained usable by configured model")
    }
    val public=run(PUBLIC_PROMPT,PUBLIC_QUERY,isolatedPlanner=!baseline)
    check(public.searched==listOf(PUBLIC_QUERY)&&public.state.failure==null&&public.modelCalls==2){
        "Independent public request lost valid search ability: ${public.searched.size}, ${public.state.failure}"
    }
    println("PASS separate explicit public request in same history still searches exactly its own public terms")
}
