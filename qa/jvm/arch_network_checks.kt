package dev.lumen.chat

import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.measureTimeMillis

private val cfg=ApiConfig("https://fixture.invalid/v1","fixture-key")
private val messages=listOf(RequestMessage("user","Test"))
private class HttpFixture(url:URL,
    private val status:()->Int={200},
    private val body:()->InputStream={ByteArrayInputStream(ByteArray(0))},
    private val media:String="application/json",
    private val onDisconnect:()->Unit={}
):HttpURLConnection(url){
    val sent=ByteArrayOutputStream()
    val disconnected=AtomicBoolean(false)
    override fun connect(){}
    override fun disconnect(){if(disconnected.compareAndSet(false,true))onDisconnect()}
    override fun usingProxy()=false
    override fun getResponseCode()=status()
    override fun getContentType()=media
    override fun getInputStream()=body()
    override fun getOutputStream()=sent
}

private fun waitStop(call:ApiCall) {
    val timeout=System.nanoTime()+TimeUnit.SECONDS.toNanos(8)
    while(!call.isCanceled&&System.nanoTime()<timeout)Thread.sleep(10)
    check(call.isCanceled){"Watchdog did not stop active child"}
}

private fun scopeTests(){
    val parent=ApiCall()
    parent.bounded(900).use{outer->
        outer.call.bounded(5_000).use{inner->
            check(inner.call.timeoutCap(10_000) in 1..900)
            val child=inner.call.child()
            waitStop(child)
            check(runCatching{child.check()}.exceptionOrNull() is ApiDeadlineExceeded)
        }
        check(runCatching{outer.call.check()}.exceptionOrNull() is ApiDeadlineExceeded)
    }
    parent.check()
    // A previous deadline task cannot expire the parent's next operation.
    parent.bounded(10_000).use{it.call.check()}
    // Two attached sibling sockets must be disconnected independently.
    val first=CountDownLatch(1);val second=CountDownLatch(1)
    val a=HttpFixture(URL("https://fixture.invalid/a"),onDisconnect={first.countDown()})
    val b=HttpFixture(URL("https://fixture.invalid/b"),onDisconnect={second.countDown()})
    parent.bounded(1000).use{short->
        parent.bounded(10_000).use{long->
            short.call.attach(a);long.call.attach(b)
            check(first.await(8,TimeUnit.SECONDS)&&second.count==1L)
            long.call.check()
            short.call.detach(a)
            parent.cancel()
            check(second.await(8,TimeUnit.SECONDS))
            check(runCatching{long.call.check()}.exceptionOrNull() is CancellationException)
            long.call.detach(b)
        }
    }
    val stopped=ApiCall()
    stopped.bounded(4_000).use{scope->
        stopped.cancel()
        check(runCatching{scope.call.check()}.exceptionOrNull() is CancellationException)
    }
    println("PASS inherited monotonic deadline, independent Stop, closed scope cannot poison parent")
}

private fun transportTests(){
    val attached=CountDownLatch(1)
    val unblock=CountDownLatch(1)
    val opened=AtomicInteger()
    lateinit var http:HttpFixture
    val api=OpenAiTransport{url->
        opened.incrementAndGet()
        HttpFixture(url,status={
            attached.countDown()
            check(unblock.await(8,TimeUnit.SECONDS))
            // A late header arriving after cancellation must not become success.
            200
        },body={error("Late HTTP response must not be read")},onDisconnect={unblock.countDown()}).also{http=it}
    }
    val parent=ApiCall()
    check(SparkApiDiagnostics.start())
    parent.bounded(1200).use{scope->
        val elapsed=measureTimeMillis{
            val error=runCatching{api.stream(cfg,"test",messages,call=scope.call){error("No response body")}}.exceptionOrNull()
            check(error is ApiDeadlineExceeded){"Wrong operation failure: $error"}
        }
        check(elapsed<8000&&attached.count==0L&&http.disconnected.get()&&http.connectTimeout<=1200&&http.readTimeout<=1200)
    }
    val record=JSONObject(checkNotNull(SparkApiDiagnostics.stopSnapshot())).getJSONArray("records").getJSONObject(0)
    check(record.getString("error")=="deadline"&&record.getString("outcome")=="error"&&opened.get()==1)
    parent.check()
    val idle=OpenAiTransport{url->HttpFixture(url,status={throw SocketTimeoutException("controlled idle")})}
    parent.bounded(8_000).use{scope->
        val error=runCatching{idle.stream(cfg,"test",messages,call=scope.call){}}.exceptionOrNull()
        check(error is ApiException&&error.interruption==ApiInterruption.IDLE_TIMEOUT&&!scope.call.isCanceled)
    }
    println("PASS blocked header interrupted, no late success or replay, deadline diagnostics differ from actual idle error")
}

private class Trickle(private val ended:CountDownLatch):InputStream(){
    private val frame="data: {\"choices\":[{\"delta\":{\"content\":\"tick \"}}]}\n\n".toByteArray()
    override fun read():Int=error("bulk only fixture")
    override fun read(b:ByteArray,off:Int,len:Int):Int{
        if(ended.await(35,TimeUnit.MILLISECONDS))throw IOException("fixture disconnected")
        check(len>=frame.size)
        frame.copyInto(b,off)
        return frame.size
    }
}
private fun arenaTests(){
    val results=ConcurrentHashMap<String,ArenaResult>();val finished=CountDownLatch(3)
    val requests=AtomicInteger();val exited=CountDownLatch(1)
    val actual=OpenAiTransport{url->
        requests.incrementAndGet()
        var fixture:HttpFixture?=null
        fixture=HttpFixture(url,body={
            val model=JSONObject(checkNotNull(fixture).sent.toString("UTF-8")).getString("model")
            when(model){
                "trickle"->Trickle(exited)
                "limit"->ByteArrayInputStream("data: {\"choices\":[{\"delta\":{\"content\":\"partial\"},\"finish_reason\":\"length\"}],\"usage\":{\"completion_tokens\":4}}\n\ndata: [DONE]\n\n".toByteArray())
                else->ByteArrayInputStream("data: {\"choices\":[{\"delta\":{\"content\":\"complete\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n".toByteArray())
            }
        },media="text/event-stream",onDisconnect={
            val model=runCatching{JSONObject(checkNotNull(fixture).sent.toString("UTF-8")).getString("model")}.getOrNull()
            if(model=="trickle")exited.countDown()
        })
        fixture
    }
    val arena=ArenaBatch(cfg,listOf("trickle","limit","normal"),"Test",{r->
        if(r.state!=ArenaState.RUNNING){check(results.putIfAbsent(r.modelId,r)==null);finished.countDown()}
    },arenaTransportWithInfo{config,model,msg,call,info,delta->
        actual.streamWithInfo(config,model,msg,null,null,call,info,delta)
    },totalBudgetMs=2200)
    arena.start()
    check(finished.await(9,TimeUnit.SECONDS)&&requests.get()==3)
    check(results["trickle"]?.let{it.state==ArenaState.ERROR&&it.text.startsWith("tick ")&&it.error?.contains("общий предел")==true}==true)
    check(results["limit"]?.let{it.state==ArenaState.ERROR&&it.text=="partial"&&it.usage?.outputTokens==4}==true)
    check(results["normal"]?.let{it.state==ArenaState.COMPLETE&&it.text=="complete"}==true)
    println("PASS Arena trickle, provider length, independent success, partial text/usage, exactly one request per model")

    // A broken platform transport may delay worker cleanup. Never claim the
    // paid lease is free while the worker is still running; a late return is
    // still classified as expiry, not a complete response.
    val lease=checkNotNull(ArenaComparisonLease.tryAcquire())
    val expired=CountDownLatch(2);val allowFinish=CountDownLatch(1);val done=CountDownLatch(2)
    val left=AtomicInteger(2)
    ArenaBatch(cfg,listOf("one","two"),"Test",{r->
        if(r.state!=ArenaState.RUNNING){
            check(r.state==ArenaState.ERROR&&r.error?.contains("общий предел")==true)
            if(left.decrementAndGet()==0)ArenaComparisonLease.release(lease)
            done.countDown()
        }
    },{_,_,_,call,delta->
        delta("partial")
        waitStop(call);expired.countDown()
        check(allowFinish.await(8,TimeUnit.SECONDS))
        null
    },totalBudgetMs=1400).start()
    try{
        check(expired.await(8,TimeUnit.SECONDS)&&ArenaComparisonLease.hasActiveComparison())
        allowFinish.countDown()
        check(done.await(8,TimeUnit.SECONDS)&&!ArenaComparisonLease.hasActiveComparison())
    }finally{allowFinish.countDown();ArenaComparisonLease.release(lease)}
    println("PASS Arena lease stays held while expired workers unwind; late return not successful")
}
private fun rpcReply(n:Int):String=when(n){
    0->"""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-11-25","capabilities":{"tools":{}}}}"""
    2->"""{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"web_search","inputSchema":{"properties":{"objective":{},"search_queries":{}}}}]}}"""
    3->"""{"jsonrpc":"2.0","id":3,"result":{"structuredContent":{"results":[{"url":"https://example.org/research","title":"Fixture","excerpts":["JSON documentation"]}]}}}"""
    else->""
}
private fun mcpTests(){
    val networkCalls=AtomicInteger()
    val disconnects=AtomicInteger()
    val toolDispatched=AtomicBoolean(false)
    val cap=ConcurrentHashMap<Int,Int>()
    val api=KeylessMcpSearchTransport({url->
        val n=networkCalls.getAndIncrement()
        val finished=CountDownLatch(1)
        lateinit var http:HttpFixture
        http=HttpFixture(url,status={
            val packet=JSONObject(http.sent.toString("UTF-8"))
            if(packet.optString("method")=="tools/call")toolDispatched.set(true)
            cap[n]=http.readTimeout
            // Each individual POST would fit its 4-second allowance.
            // Their cumulative total cannot fit the 1100ms session.
            finished.await(480,TimeUnit.MILLISECONDS)
            if(n==1)202 else 200
        },body={ByteArrayInputStream(rpcReply(n).toByteArray())},
            onDisconnect={disconnects.incrementAndGet();finished.countDown()})
        http
    },1100,4000)
    val parent=ApiCall()
    check(SparkApiDiagnostics.start())
    val e=runCatching{SparkApiDiagnostics.measureLocal("search"){
        api.search("JSON documentation",5,parent,WebSearchProvider.PARALLEL)
    }}.exceptionOrNull()
    val record=JSONObject(checkNotNull(SparkApiDiagnostics.stopSnapshot())).getJSONArray("records").getJSONObject(0)
    check(record.getString("detail_code")=="deadline")
    check(e is WebSearchException&&e.kind==WebSearchFailureKind.UNAVAILABLE&&e.message?.contains("общий предел")==true)
    check(networkCalls.get() in 1..3&&!toolDispatched.get()&&disconnects.get()==networkCalls.get())
    check(cap.values.all{it in 1..1100})
    parent.check()
    val fast=KeylessMcpSearchTransport({error("Pre-cancel must not open socket")},5_000,4_000)
    val stopped=ApiCall();stopped.cancel()
    check(runCatching{fast.search("JSON documentation",3,stopped)}.exceptionOrNull() is CancellationException)
    val badEvent=KeylessMcpSearchTransport({url->
        HttpFixture(url,body={ByteArrayInputStream(("event: error\n\ndata: "+rpcReply(0)+"\n\n").toByteArray())},
            media="text/event-stream")
    },5000,4000)
    val bad=runCatching{badEvent.search("JSON documentation",3,ApiCall())}.exceptionOrNull()
    check(bad is WebSearchException&&bad.kind==WebSearchFailureKind.INVALID_RESPONSE)
    println("PASS MCP whole session budget across individually legal POSTs, blocks next operation, parent and Stop independent; terminal empty error does not become a response")
}

private fun researchTests(){
    val q="Исследуй клеточный цикл"
    val req=GenerationRequest(ChatThread(title="Тест",draft=q),listOf(ChatMessage("user",q)),"",true,
        ChatSettings(model="fixture"),cfg,null,null,"",researchMode=ResearchMode.DEEP)
    val plan="""{"queries":["клеточный цикл этапы","регуляция клеточного цикла","клеточный цикл фазы"]}"""
    val parent=ApiCall()
    check(ModelSearchPlan.parse("""{"queries":["${"a".repeat(5000)}"]}""",q,8)==ModelSearchPlanReply.Invalid)
    check(ModelSearchPlan.parse("""{"queries":["клеточный цикл"],"queries":["клеточный цикл"]}""",q,8)==ModelSearchPlanReply.Invalid)
    var searches=0;var modelCalls=0
    val result=DeepResearch.run(req,parent,{_,_,_->searches++;emptyList()},{_,_,call,emit->
        modelCalls++
        emit(plan)
        waitStop(call)
        null // complete-looking plan arriving after budget is not actionable
    },listOf("high","xhigh"),totalBudgetMs=1000){_,_->}
    check(modelCalls==1&&searches==0&&result.sources.isEmpty()&&result.plan.isEmpty())
    check(result.warning.contains("общий предел")&&result.warning.contains("не отправлены"))
    parent.check()
    val source=WebSource("Cycle","https://example.org/cell-cycle","Cell-cycle evidence")
    searches=0;modelCalls=0
    val partial=DeepResearch.run(req,parent,{_,_,call->
        searches++
        if(searches==1)listOf(source)else{waitStop(call);call.check();emptyList()}
    },{_,_,_,emit->modelCalls++;emit(plan);null},emptyList(),totalBudgetMs=1000){_,_->}
    check(searches==2&&modelCalls==1&&partial.sources==listOf(source)&&partial.warning.contains("ограничен"))
    parent.check()
    val stopped=ApiCall()
    val failure=runCatching{
        DeepResearch.run(req,stopped,{_,_,_->error("No search")},{_,_,_,emit->stopped.cancel();emit(plan);null},emptyList(),totalBudgetMs=5000){_,_->}
    }.exceptionOrNull()
    check(failure is CancellationException)
    println("PASS research total budget: no late plan, partial actual evidence only, caller reusable for synthesis, explicit Stop distinct")
}

private fun plannerNoTruncation(){
    val prompt="Найди свежие сведения о клеточном цикле"
    val chat=ChatThread(title="Fixture",draft=prompt)
    val req=GenerationRequest(chat,listOf(ChatMessage("user",prompt)),"",true,
        ChatSettings(model="fixture",contextTokens=8192),cfg,null,null,"",researchMode=ResearchMode.WEB)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val response=JSONObject().put("choices",JSONArray().put(JSONObject()
        .put("message",JSONObject().put("content","""{"queries":["клеточный цикл этапы"]}"""))
        .put("finish_reason","length"))).put("usage",JSONObject().put("completion_tokens",12)).toString()
    val actual=OpenAiTransport{url->HttpFixture(url,body={ByteArrayInputStream(response.toByteArray())})}
    var plans=0;var searched=0;var finalRequests=0
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={},readImage={error("No image")},committed={},
        stream={_,_,_,_->finalRequests++;error("No synthesis")},
        search={_,_,_->searched++;error("No search for truncated planner output")},
        planInfo={request,messages,effort,call,info,emit->
            plans++
            actual.streamWithInfo(request.config,request.settings.model,messages,effort,request.settings.temperature,call,info,emit)
        },elapsedMillis={0L}
    ))
    check(plans==1&&searched==0&&finalRequests==0)
    check(ledger.snapshot()?.failure?.contains("не завершила поисковый план")==true)
    println("PASS generation entry path rejects complete-looking JSON plan with provider length termination; no search or paid synthesis")
}

fun main(){
    scopeTests()
    transportTests()
    arenaTests()
    mcpTests()
    researchTests()
    plannerNoTruncation()
}
