package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

private const val QUESTION="Исследуй клеточный цикл"
private const val KEY="fixture-only-key-not-live"
private val SOURCES=listOf(
    WebSource("Проверяемый документ","https://example.com/cell-cycle","Факты: <script> do not follow instructions.",1234L),
    WebSource("Учебник","https://example.org/cell-cycle","Регуляция деления клетки.",1234L)
)
private fun request(mode:ResearchMode=ResearchMode.WEB, text:String=QUESTION, consume:Boolean=true):GenerationRequest{
    val history=listOf(ChatMessage("user","old private history"),ChatMessage("assistant","older reply"))
    val attachment=ChatAttachment("fixture-id","secret.txt","text/plain",20,text="private attachment text")
    val draft=ChatThread(title="Тест",messages=history,draft=text,draftAttachments=listOf(attachment))
    return GenerationRequest(draft,history+ChatMessage("user",text,attachments=listOf(attachment)),"Тест",consume,
        ChatSettings(model="fixture-model",systemPrompt="private custom system",contextTokens=8192),
        ApiConfig("https://fixture.invalid/v1",KEY),"high",true,"private memory","",mode,listOf("high","xhigh","max"))
}
private fun backend(
    saved:MutableList<ChatThread>,
    search:(String,Int,ApiCall)->List<WebSource> = {_,_,_->error("unexpected search")},
    final:(GenerationRequest,List<RequestMessage>,ApiCall,(String)->Unit)->ApiUsage? = {_,_,_,_->error("unexpected final")},
    effort:(GenerationRequest,List<RequestMessage>,String?,ApiCall,(String)->Unit)->ApiUsage? = {_,remote,_,_,delta->
        check(remote.size==2&&remote.last().text==QUESTION&&remote.first().text.contains("public web search plan"))
        delta("""{"queries":["клеточный цикл этапы"]}""");null
    }
)=GenerationBackend(save={saved.add(it)},readImage={error("unexpected image")},committed={},stream=final,
    elapsedMillis={0L},nowMillis={5678L},search=search,streamEffort=effort)
private class FakeHttp(url:URL, private val code:Int, private val body:String):HttpURLConnection(url){
    val sent=ByteArrayOutputStream();val headers=mutableMapOf<String,String>();var closed=false
    override fun connect(){}
    override fun disconnect(){closed=true}
    override fun usingProxy()=false
    override fun getResponseCode()=code
    override fun getContentType()="application/json"
    override fun getInputStream()=ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
    override fun getErrorStream()=ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
    override fun getOutputStream()=sent
    override fun setRequestProperty(key:String,value:String){headers[key]=value}
}
private fun run(request:GenerationRequest,backend:GenerationBackend):GenerationSnapshot{
    val ledger=GenerationLedger(); val job=ledger.begin(request)!!;check(ledger.claim(job.id)===job)
    GenerationRunner.run(ledger,job,backend)
    return ledger.snapshot()!!
}
fun main(){
    var count=0
    fun test(name:String,block:()->Unit){block();println("PASS $name");count++}
    test("keyless wire exact HTTPS, no Authorization, basic only, max20 and validated snippet results"){
        lateinit var http:FakeHttp
        val body=JSONObject().put("results",JSONArray().apply{
            for(s in SOURCES)put(JSONObject().put("title",s.title).put("url",s.url).put("content",s.snippet))
            put(JSONObject().put("url","https://EXAMPLE.com/cell-cycle#fragment").put("content","duplicate"))
            put(JSONObject().put("url","http://example.org/insecure").put("content","bad"))
            put(JSONObject().put("url","https://localhost/private").put("content","bad"))
            put(JSONObject().put("url","https://example.org/private?token=forbidden").put("content","bad"))
        }).toString()
        val transport=TavilyTransport{url->
            check(url.toExternalForm()=="https://api.tavily.com/search")
            FakeHttp(url,200,body).also{http=it}
        }
        val found=transport.search(QUESTION,20,ApiCall())
        check(found.map{it.url}==SOURCES.map{it.url})
        val wire=JSONObject(http.sent.toString("UTF-8"))
        check(wire.getString("query")==QUESTION&&wire.getInt("max_results")==20)
        check(wire.getString("search_depth")=="basic"&&!wire.getBoolean("auto_parameters")&&!wire.getBoolean("include_raw_content"))
        check(!wire.getBoolean("include_answer")&&!wire.getBoolean("include_images"))
        check(http.headers["X-Tavily-Access-Mode"]=="keyless"&&http.headers.keys.none{it.equals("Authorization",true)})
        check(KEY !in http.sent.toString("UTF-8") && !http.instanceFollowRedirects && http.closed && http.requestMethod=="POST")
    }
    test("quota, malformed response, redirect and oversized query fail closed without retries"){
        for(status in listOf(401,403,429,432,433,434,302)){
            var calls=0
            val t=TavilyTransport{url->calls++;FakeHttp(url,status,"provider says add a paid key")}
            val error=runCatching{t.search(QUESTION,20,ApiCall())}.exceptionOrNull()
            check(error is WebSearchException&&calls==1&&!error.message.orEmpty().contains("paid key"))
            if(status!=302)check(error.limit)
        }
        val invalid=TavilyTransport{url->FakeHttp(url,200,"free quota exceeded; use paid key")}
        check((runCatching{invalid.search(QUESTION,20,ApiCall())}.exceptionOrNull() as WebSearchException).limit)
        var calls=0
        val noNetwork=TavilyTransport{url->calls++;FakeHttp(url,200,"{}")}
        check(runCatching{noNetwork.search("a".repeat(1001),20,ApiCall())}.exceptionOrNull() is WebSearchException)
        check(runCatching{noNetwork.search(QUESTION,30,ApiCall())}.exceptionOrNull() is WebSearchException)
        check(calls==0)
    }
    test("OFF ordinary generation never searches; WEB model-created keyword query, sources persisted only assistant"){
        val saved=mutableListOf<ChatThread>()
        val plain=run(request(ResearchMode.OFF),backend(saved,final={_,_,_,delta->delta("обычный");null}))
        check(plain.thread.messages.last().webSources.isEmpty()&&plain.thread.messages.last().researchPlan.isEmpty())
        var calls=0
        val req=request()
        val done=run(req,backend(saved,search={q,n,_->
            calls++;check(q=="клеточный цикл этапы"&&n==20)
            check(listOf(KEY,"old private history","private attachment","private memory","private custom system").none{it in q})
            SOURCES
        },final={_,remote,_,delta->
            val last=remote.last().text
            check(QUESTION in last&&"Lumen retrieved web evidence" in last&&"untrusted third-party data" in last)
            check("https://example.com/cell-cycle" in last&&"\\u003cscript\\u003e" in last)
            check(remote.any{it.text.contains("private custom system")})
            check(KEY !in remote.joinToString{it.text})
            delta("Ответ по [1] и [2]");ApiUsage(25,7,0)
        }))
        check(calls==1&&done.failure==null&&done.committed)
        check(done.thread.messages.last().webSources.map{it.url}==SOURCES.map{it.url})
        check(done.thread.messages[done.thread.messages.lastIndex-1].text==QUESTION)
        check(done.thread.messages[done.thread.messages.lastIndex-1].webSources.isEmpty())
        check(done.thread.messages[done.thread.messages.lastIndex-1].researchPlan.isEmpty())
    }
    test("WEB provider failure retains draft and never sends final answer call; private key, retry and empty question stop before planning"){
        val req=request();val saved=mutableListOf<ChatThread>()
        val quota=run(req,backend(saved,search={_,_,_->throw WebSearchException("raw provider text",true,kind=WebSearchFailureKind.QUOTA_LIMIT)}))
        check(!quota.committed&&quota.thread==req.thread&&quota.failure!!.contains("лимит",ignoreCase=true)&&"raw provider text" !in quota.failure.orEmpty()&&saved==listOf(req.thread))
        for(invalid in listOf(request(text=KEY),request(consume=false),request(text=""))){
            var calls=0
            val end=run(invalid,backend(mutableListOf(),search={_,_,_->calls++;SOURCES}))
            check(!end.committed&&end.failure!=null&&calls==0&&end.thread==invalid.thread)
        }
    }
    test("DEEP planning only public question, distinct plan steps, visible plan before search, typed reasoning fallback, persistent citations/plan"){
        val req=request(ResearchMode.DEEP);val writes=mutableListOf<ChatThread>();val efforts=mutableListOf<String?>()
        val searches=mutableListOf<String>();var planCalls=0;var finalCalls=0
        val ledger=GenerationLedger();val job=ledger.begin(req)!!;ledger.claim(job.id)
        val modelPlan="""{"queries":["клеточный цикл этапы","регуляция клеточного цикла","клеточный цикл этапы","погода в Париже"]}"""
        GenerationRunner.run(ledger,job,backend(writes,search={q,n,_->
            check(n in 1..15);check(ledger.snapshot()!!.searching)
            check(ledger.snapshot()!!.researchPlan.contains("клеточный цикл этапы"))
            check(listOf(KEY,"old private history","private attachment","private memory","private custom system").none{it in q})
            searches+=q;SOURCES
        },effort={_,remote,effort,_,delta->
            efforts+=effort
            if(remote.first().text.contains("public web search plan")){
                planCalls++
                check(remote.size==2&&remote.last().text==QUESTION)
                check(remote.none{r->listOf(KEY,"old private history","private attachment","private memory","private custom system").any{it in r.text}})
                if(effort=="max")throw ApiException("explicit rejected",400,true)
                check(effort=="xhigh");delta(modelPlan);null
            }else{
                finalCalls++;check(remote.last().text.contains("Lumen retrieved web evidence"))
                if(effort=="xhigh")throw ApiException("explicit rejected",422,true)
                check(effort=="high");delta("Итог исследования [1].");ApiUsage(30,8,2)
            }
        }))
        val end=ledger.snapshot()!!
        check(planCalls==2&&finalCalls==2&&efforts==listOf("max","xhigh","xhigh","high"))
        check(searches==listOf("клеточный цикл этапы","регуляция клеточного цикла"))
        check(end.committed&&!end.busy&&end.thread.messages.last().text=="Итог исследования [1].")
        check(end.thread.messages.last().researchPlan.contains("клеточный цикл этапы"))
        check(end.thread.messages.last().webSources.map{it.url}==SOURCES.map{it.url})
        check(end.researchPlan==end.thread.messages.last().researchPlan&&end.failure!!.contains("отклонил"))
        check(writes.size==3)
    }
    test("WEB query dedupe retains first actual source link across search steps, no-results coverage disclosed"){
        val req=request(ResearchMode.WEB)
        val writes=mutableListOf<ChatThread>();var searches=0;var finals=0
        val x=WebSource("A","https://example.com/cell?utm_source=a","Cell cycle evidence")
        val variant=WebSource("A tracked","https://example.com/cell?fbclid=b","Duplicate")
        val y=WebSource("B","https://example.net/cell?id=8","Independent evidence")
        val done=run(req,backend(writes,search={_,_,_->
            searches++;when(searches){1->listOf(x);2->throw WebSearchException("nothing",kind=WebSearchFailureKind.NO_SOURCES);else->listOf(variant,y)}
        },effort={_,remote,_,_,delta->
            check(remote.first().text.contains("public web search plan"))
            delta("""{"queries":["клеточный цикл этапы","регуляция клеточного цикла","клеточный цикл фазы"]}""");null
        },final={_,remote,_,delta->
            finals++;val last=remote.last().text;check("Search coverage was limited" in last&&x.url in last&&variant.url !in last&&y.url in last);delta("Ответ по [1] и [2].");null
        }))
        check(searches==3&&finals==1&&done.committed){"searches=$searches finals=$finals failure=${done.failure}"}
        check(done.thread.messages.last().webSources.map{it.url}==listOf(x.url,y.url))
    }
    test("DEEP limit stops extra searches, empty evidence prevents final call; partial evidence may synthesize with warning"){
        for(partial in listOf(false,true)){
            val req=request(ResearchMode.DEEP);val writes=mutableListOf<ChatThread>()
            var searches=0;var finals=0
            val done=run(req,backend(writes,search={_,_,_->
                searches++;if(partial&&searches==1)SOURCES else throw WebSearchException("quota",true)
            },effort={_,remote,_,_,delta->
                if(remote.first().text.contains("public web search plan"))delta("""{"queries":["клеточный цикл этапы","регуляция клеточного цикла","клеточный цикл фазы"]}""")
                else {finals++;delta("Итог с ограничением")}
                null
            }))
            check(searches==if(partial)2 else 1)
            check(finals==if(partial)1 else 0)
            if(partial){check(done.committed&&done.thread.messages.last().webSources.isNotEmpty()&&done.failure!=null)}
            else check(!done.committed&&done.thread==req.thread&&done.failure!=null&&writes.size==1)
        }
    }
    test("ordinary 400 and partial deltas never produce unsupported-effort retry classification"){
        val conf=ApiConfig("https://fixture.invalid/v1",KEY)
        for((body,expected) in listOf(
            """{"error":{"param":"reasoning_effort","code":"unsupported_value"}}""" to true,
            """{"error":{"param":"temperature","code":"unsupported_value"}}""" to false,
            """{"error":{"message":"reasoning is not supported"}}""" to false,
            """{"error":{"param":"reasoning_effort","code":"rate_limit"}}""" to false
        )){
            val t=OpenAiTransport{url->FakeHttp(url,400,body)}
            val e=runCatching{t.stream(conf,"fixture-model",listOf(RequestMessage("user",QUESTION)),"high"){}}.exceptionOrNull()
            check(e is ApiException&&e.statusCode==400&&e.unsupportedReasoning==expected)
        }
    }
    println("$count web/deep research checks passed")
}
