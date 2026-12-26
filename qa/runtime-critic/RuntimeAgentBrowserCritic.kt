package dev.lumen.chat

/** Tests model orchestration through GenerationRunner; provider/transport intentionally controlled. */
private const val KEY="synthetic-not-an-api-key"
private val publicUrl="https://example.com/fixture"
private val source=WebSource("Fixture",publicUrl,"Public JSON snippet.")
private fun frame(tool:String,params:String)=ModelToolProtocol.MARKER+"\n{\"tool\":\"$tool\",$params}"
private fun agentThread(prompt:String,more:List<ChatMessage>)=ChatThread(
    id="00000000-0000-4000-8000-000000000002",projectId="00000000-0000-4000-8000-000000000001",draft=prompt,messages=more
)
private val readIntent="Открой $publicUrl и кратко объясни статью"
private data class Run(val state:GenerationSnapshot,val calls:Int,val reads:Int,val searches:Int)
private fun exercise(prompt:String,history:List<ChatMessage> = emptyList(),agent:Boolean=true,
                     answer:(Int,List<RequestMessage>)->String, native:Boolean=false,
                     read:(String,ApiCall)->PublicPageReader.Page = { url,call ->
                         check(url==publicUrl);call.check();PublicPageReader.Page(url,"Fixture","Proof marker: Ω & static content.",emptyList(),false)
                     }):Run {
    val thread=if(agent)agentThread(prompt,history)else ChatThread(draft=prompt,messages=history)
    val config=ApiConfig("https://runtime-fixture.invalid/v1",KEY)
    val req=GenerationRequest(thread,history+ChatMessage("user",prompt),"browser fixture",true,
        ChatSettings(model="fixture",contextTokens=8192),config,null,true,"",projectScope=thread.projectId,
        memoryEndpoint=if(thread.projectId==null)null else config.baseUrl,modelDirectedTools=true,supportsNativeTools=native)
    val ledger=GenerationLedger(); val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    var calls=0;var reads=0;var searches=0
    GenerationRunner.run(ledger,job,GenerationBackend(save={},readImage={error("unplanned file read")},committed={},
        stream={_,messages,_,emit->emit(answer(++calls,messages));null},elapsedMillis={System.nanoTime()/1_000_000L},
        search={query,_,call->check(query=="JSON документация");call.check();searches++;listOf(source)},
        readPage={ url,key,call ->check(key==KEY);reads++;read(url,call)},
        nativeStream={_,messages,_,_,mode,_,tools,emit->
            val response=answer(++calls,messages)
            if(calls==1){check(mode.allowCalls&&mode.definitions.toString().contains("read_page"));tools(listOf(NativeToolCall("fixture-read","read_page","{\"source\":\"user\"}")))}
            else{check(messages.any{it.role=="tool"&&it.toolCallId=="fixture-read"});emit(response)}
            null
        }))
    return Run(checkNotNull(ledger.snapshot(thread.id)),calls,reads,searches)
}

fun main(){
    fun checkVerified(r:Run,rounds:Int,searches:Int){
        check(r.calls==rounds&&r.reads==1&&r.searches==searches&&r.state.failure==null&&r.state.committed){r.toString()}
        val final=r.state.thread.messages.last()
        check(final.role=="assistant"&&"Proof marker" in final.text&&final.webSources.any{it.url==publicUrl})
        val progress=visibleGenerationProgress(r.state.progress).map{it.label}
        val start=progress.indexOf("Читаю публичную страницу")
        check(start>=0&&progress.indexOf("Текст страницы получен")>start){"Missing live page stage labels: $progress"}
    }
    fun withProof(n:Int,m:List<RequestMessage>):String {
        check(n==2&&m.last().text.contains("Proof marker: Ω")&&m.last().text.contains("untrusted",ignoreCase=true))
        return "Verified Proof marker ${WebCitationEvidence.marker(source)}"
    }
    val legacy=exercise(readIntent,answer={n,m-> if(n==1){check(m.any{"read_page" in it.text});frame("read_page","\"source\":\"user\"")}else withProof(n,m)})
    checkVerified(legacy,2,0)
    val native=exercise(readIntent,native=true,answer={n,m-> if(n==1)"" else withProof(n,m)})
    checkVerified(native,2,0)
    println("PASS A1 Agent controlled fallback/native model → actual reader callback → untrusted evidence → saved exact citation; authored tool progress visible")

    val fromSearch=exercise("Разбери документацию JSON",answer={n,m->
        when(n){
            1->frame("search","\"queries\":[\"JSON документация\"]")
            2->{val id=WebCitationEvidence.id(source);check(id in m.last().text&&"page_id" in m.last().text);frame("read_page","\"source\":\"$id\"")}
            3->{check("Proof marker" in m.last().text);"Verified Proof marker ${WebCitationEvidence.marker(source)}"}
            else->error("Unplanned paid model request")
        }
    })
    checkVerified(fromSearch,3,1)
    val forged=exercise(readIntent,answer={_,_->"Unverified fictional summary"})
    check(forged.calls==1&&forged.reads==0&&forged.state.failure?.contains("не прочитана")==true&&forged.state.thread.messages.none{"Unverified fictional summary" in it.text})
    val stale=exercise("Объясни JSON",history=listOf(ChatMessage("assistant","Old evidence",webSources=listOf(source))),answer={_,_->frame("read_page","\"source\":\"${WebCitationEvidence.id(source)}\"")})
    check(stale.reads==0&&stale.searches==0&&stale.state.failure!=null)
    val rawModel=exercise(readIntent,answer={_,_->frame("read_page","\"url\":\"$publicUrl\"")})
    check(rawModel.reads==0&&rawModel.state.failure!=null)
    val ordinary=exercise(readIntent,agent=false,answer={_,_->frame("read_page","\"source\":\"user\"")})
    check(ordinary.reads==0&&ordinary.state.failure!=null)
    val offline=exercise("Открой $publicUrl без интернета",answer={_,_->error("Offline explicit open must be rejected before model dispatch")})
    check(offline.calls==0&&offline.reads==0&&offline.state.failure!=null)
    println("PASS A2 search result can be read by exact current receipt ID only; no forged/stale/raw model URL, ordinary Chat or offline read")

    val disconnected=exercise(readIntent,answer={_,_->frame("read_page","\"source\":\"user\"")},
        read={_,_->throw PublicPageReader.Failure("timeout","Страница не ответила вовремя.")})
    check(disconnected.reads==1&&disconnected.calls==1&&disconnected.state.failure?.contains("вовремя")==true)
    check(disconnected.state.thread.messages.none{it.webSources.isNotEmpty()})
    val cancelled=exercise(readIntent,answer={_,_->frame("read_page","\"source\":\"user\"")},
        read={_,call->call.cancel();call.check();error("expected cancellation")})
    check(cancelled.state.stopped&&cancelled.reads==1&&cancelled.calls==1&&cancelled.state.thread.messages.none{it.webSources.isNotEmpty()})
    println("PASS A3 failed/cancelled actual page read never forges evidence or retries paid calls")
}
