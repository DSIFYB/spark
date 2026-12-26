package dev.lumen.chat

/** Exact released 2.8.0 baseline: reproduce the local-document-follow-up routing
 * defect without any external traffic. These assertions confirm old behavior. */
fun main(){
    val prompt="Лабораторная работа 7: реши по прикреплённому документу"
    val attachment=ChatAttachment("00000000-0000-4000-8000-000000000088","labs.pdf","application/pdf",100000L,
        text="Extract from earlier labs",truncated=true)
    val thread=ChatThread(title="Fixture",messages=listOf(
        ChatMessage("user","Сделай лабораторную 3",attachments=listOf(attachment)),
        ChatMessage("assistant","Решение работы 3")),draft=prompt)
    val req=GenerationRequest(thread,thread.messages+ChatMessage("user",prompt),"",true,
        ChatSettings(model="fixture",contextTokens=16384),ApiConfig("https://fixture.invalid/v1","fixture-key"),
        null,null,"",modelDirectedTools=true)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    var posts=0;var searched=0
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={},readImage={error("No image")},committed={},
        stream={_,_,_,emit->posts++;emit(if(posts==1)"""[[SPARK_TOOL]]
{"tool":"search","queries":["лабораторная работа 7"]}""" else "Ответ.");null},elapsedMillis={0L},
        search={query,_,_->check(query=="лабораторная работа 7");searched++;
            listOf(WebSource("unrelated public","https://example.org/lab","Different lab"))}
    ))
    check(searched==1){"Expected old private follow-up to reach public search"}
    check(ModelToolProtocol.parseFrame("""{"tool":"document_read","source":"d1","start":61,"end":61}""")==null)
    println("REPRO 2.8.0: local file follow-up dispatched a public search; native/fallback contract could not request actual retained document units")
}
