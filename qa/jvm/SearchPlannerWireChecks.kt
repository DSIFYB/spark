package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files

// Independent regression: model-authored search queries must reach actual MCP
// wire, never raw user instructions or private chat/project/document context.
// No real endpoints are contacted; both production transports use these sockets.
private const val ENDPOINT="https://qa-model.invalid/v1"
private const val KEY="fixture-secret-key-never-live"
private const val ASK="Пожалуйста, найди в интернете подробную информацию о строении хлоропластов и объясни своими словами."
private const val Q1="хлоропласты строение тилакоиды"
private const val Q2="хлоропласты структура стромы"
private const val Q3="хлоропласты оболочка мембраны"
private const val Q4="клеточный цикл этапы регуляция"
private const val HISTORY="PRIVATE_HISTORY_NEVER_SEARCH"
private const val FILE_TEXT="PRIVATE_ATTACHMENT_NEVER_SEARCH"
private const val FILE_NAME="private-fixture.txt"
private const val SYSTEM="PRIVATE_SYSTEM_NEVER_SEARCH"
private const val PROJECT="PRIVATE_PROJECT_NEVER_SEARCH"
private const val MEMORY="PRIVATE_AGENT_MEMORY_NEVER_SEARCH"
private const val SKILL="PRIVATE_SKILL_NEVER_SEARCH"
private val forbidden=listOf(KEY,HISTORY,FILE_TEXT,FILE_NAME,SYSTEM,PROJECT,MEMORY,SKILL)
private val queries=listOf(Q1,Q2,Q3)
private val authorizedQueries=queries+Q4
private val plans=JSONObject().put("queries",JSONArray(queries)).toString()
private const val TAVILY="https://mcp.tavily.com/mcp/"
private const val PARALLEL="https://mcp.parallel.ai/mcp?tools=web_search"
private data class Capture(val url:String,val payload:String,val headers:Map<String,String>,val method:String,val follows:Boolean){
    val json get()=JSONObject(payload)
    fun header(name:String)=headers.entries.firstOrNull{it.key.equals(name,true)}?.value
}
private data class Reply(val body:String,val status:Int=200)
private class FakeSocket(url:URL,private val respond:(Capture)->Reply):HttpURLConnection(url){
    val sent=ByteArrayOutputStream()
    private val requestHeaders=mutableMapOf<String,String>()
    private val reply by lazy{respond(Capture(url.toExternalForm(),sent.toString("UTF-8"),requestHeaders.toMap(),requestMethod,instanceFollowRedirects))}
    var disconnected=false
    override fun connect(){}
    override fun disconnect(){disconnected=true}
    override fun usingProxy()=false
    override fun getResponseCode()=reply.status
    override fun getContentType()="application/json"
    override fun getContentLengthLong()=reply.body.toByteArray(Charsets.UTF_8).size.toLong()
    override fun getInputStream()=ByteArrayInputStream(reply.body.toByteArray(Charsets.UTF_8))
    override fun getErrorStream()=ByteArrayInputStream(reply.body.toByteArray(Charsets.UTF_8))
    override fun getOutputStream()=sent
    override fun setRequestProperty(key:String,value:String){requestHeaders[key]=value}
}
private fun modelReply(text:String,length:Boolean=false)=Reply(JSONObject().put("choices",JSONArray().put(JSONObject()
    .put("message",JSONObject().put("content",text)).put("finish_reason",if(length)"length" else "stop"))).toString())
private fun rpc(request:JSONObject,value:JSONObject)=Reply(JSONObject().put("jsonrpc","2.0").put("id",request.get("id")).put("result",value).toString())
private class Wire(
    val provider:WebSearchProvider,
    private val modelAnswer:(Int,Capture)->Reply,
    private val webStatus:(Int)->Int={200},
    private val beforeModel:(Int)->Unit={},
    private val beforeSearch:(Int)->Unit={},
    private val cancelOnSearchResponse:Boolean=false
){
    val events=mutableListOf<String>()
    val modelRequests=mutableListOf<Capture>()
    val webRequests=mutableListOf<Capture>()
    val queriesSent=mutableListOf<String>()
    val bounds=mutableListOf<Int>()
    val returned=mutableListOf<WebSource>()
    private var activeSearchCall:ApiCall?=null
    private val sockets=mutableListOf<FakeSocket>()
    val model=OpenAiTransport{url->FakeSocket(url){c->
        modelRequests+=c;events+="model";beforeModel(modelRequests.size)
        modelAnswer(modelRequests.size,c)
    }.also{sockets+=it}}
    private val web=KeylessMcpSearchTransport{url->FakeSocket(url){c->
        webRequests+=c
        val j=c.json;val op=j.getString("method")
        when(op){
            "initialize"->rpc(j,JSONObject().put("protocolVersion","2025-03-26").put("capabilities",JSONObject().put("tools",JSONObject())))
            "notifications/initialized"->Reply("",202)
            "tools/list"->{
                val props=JSONObject()
                val names=if(provider==WebSearchProvider.TAVILY)listOf("query","max_results","search_depth","include_answer","include_raw_content","auto_parameters") else listOf("objective","search_queries")
                names.forEach{props.put(it,JSONObject())}
                val tool=JSONObject().put("name",if(provider==WebSearchProvider.TAVILY)"tavily-search" else "web_search").put("inputSchema",JSONObject()
                    .put("properties",props).put("required",JSONArray(if(provider==WebSearchProvider.TAVILY)listOf("query") else names)))
                rpc(j,JSONObject().put("tools",JSONArray().put(tool)))
            }
            "tools/call"->{
                val args=j.getJSONObject("params").getJSONObject("arguments")
                val q=if(provider==WebSearchProvider.TAVILY)args.getString("query") else args.getJSONArray("search_queries").getString(0)
                queriesSent+=q;events+="search";beforeSearch(queriesSent.size)
                if(cancelOnSearchResponse)activeSearchCall?.cancel()
                val status=webStatus(queriesSent.size)
                if(status!=200)Reply("Do not echo RAW_VENDOR_ERROR",status)
                else {
                    // Across calls, same canonical shared URL + more than 30
                    // unique candidates. Includes local and credential URLs.
                    val rows=JSONArray()
                    fun row(title:String,url:String,s:String):JSONObject=JSONObject().put("title",title).put("url",url)
                        .put("content",s).put("excerpts",JSONArray().put(s))
                    rows.put(row("shared","https://example.com/common","Factual <script> untrusted excerpt"))
                    rows.put(row("duplicate","https://EXAMPLE.com/common#fragment","duplicate"))
                    rows.put(row("local","https://localhost/private","reject this"))
                    rows.put(row("unsafe","https://example.org/private?token=forbidden","reject this too"))
                    for(i in 0 until 40)rows.put(row("source ${queriesSent.size}-$i","https://example.org/search-${queriesSent.size}-$i","Evidence ${queriesSent.size}-$i"))
                    rpc(j,JSONObject().put("structuredContent",JSONObject().put("results",rows)))
                }
            }
            else->error("unexpected MCP method")
        }
    }.also{sockets+=it}}
    fun search(query:String,max:Int,call:ApiCall):List<WebSource>{
        bounds+=max
        activeSearchCall=call
        try{return web.search(query,max,call,provider).also{returned+=it}}
        finally{activeSearchCall=null}
    }
    fun verifyPrivacy(){
        check(sockets.all{it.disconnected}){"mock socket leaked"}
        check(modelRequests.all{it.url=="$ENDPOINT/chat/completions"&&it.method=="POST"&&!it.follows&&it.header("Authorization")=="Bearer $KEY"&&KEY !in it.payload})
        val target=if(provider==WebSearchProvider.TAVILY)TAVILY else PARALLEL
        check(webRequests.all{it.url==target&&it.method=="POST"&&!it.follows})
        for(c in webRequests){
            check(forbidden.none{it in c.payload||it in c.headers.toString()})
            check(ASK !in c.payload&&c.header("Authorization")==null&&c.header("Cookie")==null&&c.header("X-API-Key")==null)
            val j=c.json
            if(j.getString("method")=="tools/call"){
                val args=j.getJSONObject("params").getJSONObject("arguments")
                if(provider==WebSearchProvider.TAVILY){
                    check(args.getString("query") in authorizedQueries&&args.getInt("max_results") in 1..20)
                    check(args.getString("search_depth")=="basic"&&!args.getBoolean("auto_parameters")&&!args.getBoolean("include_answer"))
                }else {
                    val v=args.getJSONArray("search_queries")
                    check(v.length()==1&&v.getString(0) in authorizedQueries&&args.getString("objective")=="Find relevant public sources about: "+v.getString(0))
                }
            }
        }
        check(bounds.all{it in 1..20})
    }
}
private fun wireContent(c:Capture):List<Pair<String,String>>{
    val a=c.json.getJSONArray("messages")
    return List(a.length()){i->a.getJSONObject(i).let{it.getString("role") to it.getString("content")}}
}
private fun request(mode:ResearchMode=ResearchMode.WEB,provider:WebSearchProvider=WebSearchProvider.PARALLEL,agent:Boolean=false,
                    question:String=ASK,consume:Boolean=true,attachment:Boolean=true):GenerationRequest{
    val profile=AgentProfile(newLocalId(),newLocalId())
    val project=if(agent)profile.projectId else newLocalId()
    val chosen=if(agent)null else FrozenChatMode(ChatModeSelection("skill",newLocalId()),SKILL)
    val files=if(attachment)listOf(ChatAttachment(newLocalId(),FILE_NAME,"text/plain",FILE_TEXT.length.toLong(),FILE_TEXT))else emptyList()
    val history=listOf(ChatMessage("user",HISTORY),ChatMessage("assistant","earlier unrelated response"))
    val thread=ChatThread(id=if(agent)profile.chatId else newLocalId(),projectId=project,messages=history,draft=question,draftAttachments=files,modeSelection=chosen?.selection)
    val message=ChatMessage("user",question,attachments=files)
    val messages=if(consume)history+message else history.take(1)
    return GenerationRequest(thread,messages,"QA",consume,ChatSettings(model="fixture-model",systemPrompt=SYSTEM,contextTokens=65536,webSearchProvider=provider),
        ApiConfig(ENDPOINT,KEY),"high",true,MEMORY,researchMode=mode,researchEfforts=listOf("high","max"),
        projectScope=project,projectInstructions=PROJECT,memoryEndpoint=ENDPOINT,modeInstruction=chosen)
}
private fun runChat(req:GenerationRequest,wire:Wire,cancelAt:String?=null):GenerationSnapshot{
    val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val saved=mutableListOf<ChatThread>()
    fun stream(r:GenerationRequest,m:List<RequestMessage>,effort:String?,call:ApiCall,info:(ApiResponseInfo)->Unit,delta:(String)->Unit):ApiUsage? {
        val n=wire.modelRequests.size
        val result=wire.model.streamWithInfo(r.config,r.settings.model,m,effort,r.settings.temperature,call,info,delta)
        if(cancelAt=="planner"&&n==0)call.cancel()
        return result
    }
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={saved+=it},readImage={error("no image")},committed={},
        stream={r,m,call,delta->stream(r,m,r.effort,call,{},delta)},
        elapsedMillis={100},search={q,n,call->if(cancelAt=="search"){call.cancel();call.check()};wire.search(q,n,call)},
        streamEffort={r,m,e,c,d->stream(r,m,e,c,{},d)},streamInfo=::stream,planInfo=::stream
    ))
    val done=checkNotNull(ledger.snapshot(req.thread.id))
    check(!done.busy&&saved.isNotEmpty())
    check(saved.all{it.id==req.thread.id})
    return done
}
private fun assertChatPlan(req:GenerationRequest,wire:Wire){
    val first=wire.modelRequests.first()
    val content=wireContent(first)
    check(content.size==2&&content[0].first=="system"&&content[1].first=="user"&&content[1].second==req.messages.last().text){
        "planner did not receive exactly one literal user question"
    }
    check(forbidden.none{it in first.payload})
    check(first.json.getString("model")==req.settings.model)
}
private object NoResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external read")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external read")
    override fun openInputStream(uri:Uri):InputStream?=error("no external read")
}
private fun workPlan(file:WorkInput?,query:String?=Q1):String {
    val steps=JSONArray()
    if(file!=null)steps.put(JSONObject().put("tool","read_document").put("title","Read selected file").put("file_id",file.id))
    steps.put(JSONObject().put("tool","compose").put("title","Compose answer").put("instruction","Explain the requested topic from evidence"))
    return JSONObject().put("steps",steps).also{if(query!=null)it.put("search_query",query)}.toString()
}
private fun runWork(repo:WorkspaceRepository,t:WorkTask,wire:Wire,cancelAt:String?=null):WorkTask {
    check(t.webSearchProvider==wire.provider)
    fun model(current:WorkTask,m:List<RequestMessage>,c:ApiCall,info:(ApiResponseInfo)->Unit,d:(String)->Unit):ApiUsage?{
        val n=wire.modelRequests.size
        val result=wire.model.streamWithInfo(ApiConfig(ENDPOINT,KEY),current.model,m,current.reasoning,current.temperature,c,info,d)
        if(cancelAt=="planner"&&n==0)c.cancel()
        return result
    }
    return checkNotNull(WorkRunner.run(t.id,ApiCall(),WorkBackend(get=repo::getWorkTask,
        checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
        model={current,m,c,d->model(current,m,c,{},d)},modelInfo=::model,
        webIntent=WorkInternet::intent,search={q,n,c->if(cancelAt=="search"){c.cancel();c.check()};wire.search(q,n,c)},
        validateSearchQuery={safePublicSearchText(it,240,KEY)==it}
    )))
}
fun main(){
    var groups=0
    fun test(label:String,f:()->Unit){f();println("PASS $label");groups++}
    test("Chat and permanent Agent ordinary WEB: actual selected model wire first; only its planned terms reach selected keyless MCP provider; unique evidence <=30"){
        for((agent,provider) in listOf(false to WebSearchProvider.PARALLEL,true to WebSearchProvider.TAVILY)){
            val req=request(provider=provider,agent=agent)
            val wire=Wire(provider,{n,_->modelReply(if(n==1)plans else "Итог из проверяемых источников [1].")})
            val out=runChat(req,wire)
            check(out.committed&&out.failure==null){out.failure.orEmpty()}
            assertChatPlan(req,wire);wire.verifyPrivacy()
            check(wire.modelRequests.size==2&&wire.queriesSent.isNotEmpty()&&wire.queriesSent.size<=3)
            check(wire.queriesSent==queries.take(wire.queriesSent.size))
            check(wire.events==listOf("model")+List(wire.queriesSent.size){"search"}+"model")
            val answer=out.thread.messages.last()
            val links=answer.webSources.map{it.url}
            check(links.size in 1..30&&links.size==links.distinct().size)
            check(links.all{url->wire.returned.any{it.url==url}}&&links.none{"localhost" in it||"token=" in it||"#" in it})
            val final=wireContent(wire.modelRequests.last())
            check(final.last().second.contains(ASK)&&links.all{it in final.last().second})
            check(final.last().second.contains("untrusted",true)&&final.any{FILE_TEXT in it.second})
            check(final.any{SYSTEM in it.second}&&final.any{MEMORY in it.second}&&final.any{PROJECT in it.second})
            if(!agent)check(final.any{SKILL in it.second})
            check(out.thread.messages[out.thread.messages.lastIndex-1].text==ASK&&answer.answerPassport?.researchMode=="web")
        }
    }
    test("typed natural web request with globe off still uses one actual model planning call; ordinary request does not trigger a search"){
        val req=request(mode=ResearchMode.OFF,attachment=false)
        val w=Wire(WebSearchProvider.PARALLEL,{n,_->modelReply(if(n==1)JSONObject().put("queries",JSONArray().put(Q1)).toString() else "Ответ [1]")})
        val out=runChat(req,w)
        check(out.committed&&out.failure==null&&w.events==listOf("model","search","model"))
        assertChatPlan(req,w);w.verifyPrivacy()
        val no=request(mode=ResearchMode.OFF,question="Расскажи о фотосинтезе",attachment=false)
        val nw=Wire(WebSearchProvider.PARALLEL,{_,_->modelReply("Обычный ответ")})
        check(runChat(no,nw).committed&&nw.events==listOf("model")&&nw.webRequests.isEmpty())
    }
    test("malformed, private, unrelated, raw fallback and over-budget query planning cannot dispatch public request or synthesize; no paid retry"){
    val invalid=listOf("не JSON","{}","{\"queries\":[]}",JSONObject().put("queries",JSONArray().put(ASK)).toString(),JSONObject().put("queries",JSONArray().put("$Q1 $KEY")).toString(),
            JSONObject().put("queries",JSONArray().put("$Q1 owner@example.org")).toString(),
            JSONObject().put("queries",JSONArray().put("unrelated baseball scores")).toString(),
            JSONObject().put("queries",JSONArray().put("$Q1 "+"я".repeat(300))).toString())
        for(mode in listOf(ResearchMode.WEB,ResearchMode.DEEP))for(p in invalid){
            val req=request(mode=mode)
            val w=Wire(WebSearchProvider.PARALLEL,{_,_->modelReply(p)})
            val out=runChat(req,w)
            check(!out.committed&&out.failure!=null&&out.thread==req.thread){"invalid plan was accepted: $p"}
            check(w.events==listOf("model")&&w.webRequests.isEmpty())
            assertChatPlan(req,w);w.verifyPrivacy()
        }
    }
    test("public planner clarification is saved as actual assistant question with no search, fallback answer or replay"){
        val req=request()
        val w=Wire(WebSearchProvider.PARALLEL,{_,_->modelReply("""{"question":"Какой аспект строения хлоропластов тебя интересует?"}""")})
        val out=runChat(req,w)
        check(out.committed&&out.thread.messages.last().text.contains("аспект строения хлоропластов"))
        check(out.thread.messages.last().webSources.isEmpty()&&w.events==listOf("model")&&w.webRequests.isEmpty())
        assertChatPlan(req,w);w.verifyPrivacy()
    }
    test("private key/PII, explicit prohibition, blank attachment-only or retry cannot start a model search planner"){
        val requests=listOf(request(question="$ASK $KEY"),request(question="$ASK owner@example.org"),
            request(question="Расскажи о хлоропластах, не используй интернет"),request(question=""),request(consume=false))
        for(req in requests){
            val w=Wire(WebSearchProvider.PARALLEL,{_,_->error("unexpected model planning")})
            val out=runChat(req,w)
            check(!out.committed&&out.failure!=null&&w.events.isEmpty()&&w.webRequests.isEmpty())
            w.verifyPrivacy()
        }
    }
    test("planner HTTP failure, cancellation before search, free search quota refusal: no new model or alternate provider; draft stays"){
        for(kind in listOf("model429","length","planner-stop","search-stop","search-http-stop","quota")){
            val req=request(provider=WebSearchProvider.TAVILY)
            val w=Wire(WebSearchProvider.TAVILY,{_,_->if(kind=="model429")Reply("{}",429) else modelReply(plans,kind=="length")},
                webStatus={429},cancelOnSearchResponse=kind=="search-http-stop")
            val out=runChat(req,w,cancelAt=when(kind){"planner-stop"->"planner";"search-stop"->"search";else->null})
            check(!out.committed&&out.thread==req.thread&&w.modelRequests.size==1){kind}
            check(out.failure!=null||out.stopped)
            if(kind in listOf("quota","search-http-stop"))check(w.queriesSent.size==1&&"RAW_VENDOR_ERROR" !in out.failure.orEmpty())
            else check(w.queriesSent.isEmpty()){kind}
            assertChatPlan(req,w);w.verifyPrivacy()
        }
    }
    val home=Files.createTempDirectory("spark-search-work-qa").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoResolver)
    val repo=WorkspaceRepository(ctx)
    val selected=WorkInput(newLocalId(),FILE_NAME,"text/plain",FILE_TEXT)
    fun task(prompt:String=ASK,files:List<WorkInput> = listOf(selected),provider:WebSearchProvider=WebSearchProvider.PARALLEL)=repo.createWorkTask(
        title="fixture Work",prompt=prompt,files=files,baseUrl=ENDPOINT,model="fixture-model",reasoning="high",temperature=0.4,autoOutputs=true,parallelHelper=false,webSearchProvider=provider)
    try{
        test("Work actual initial planner returns a model-made query, then search then synthesis; private file only in final model evidence"){
            val t=task()
            val w=Wire(WebSearchProvider.PARALLEL,{n,_->modelReply(if(n==1)workPlan(selected) else """{"answer":"Ответ [1]","files":[]}""")})
            val done=runWork(repo,t,w)
            check(done.status==WorkStatus.COMPLETE&&done.modelCalls==2){done.error.orEmpty()}
            check(w.events==listOf("model","search","model")&&w.queriesSent==listOf(Q1)&&w.bounds.single()<=30)
            val planner=wireContent(w.modelRequests.first())
            check(planner.size==2&&ASK in planner.last().second&&FILE_TEXT !in planner.last().second)
            check(planner.all{KEY !in it.second&&MEMORY !in it.second&&SKILL !in it.second})
            val compose=wireContent(w.modelRequests.last())
            val payload=JSONObject(compose.last().second)
            val evidence=payload.getJSONArray("public_web_evidence")
            check(evidence.length() in 1..30&&FILE_TEXT in compose.last().second)
            val urls=List(evidence.length()){evidence.getJSONObject(it).getString("url")}
            check(urls.size==urls.distinct().size&&urls.all{u->w.returned.any{it.url==u}})
            val answer=done.steps.single{it.tool==WorkTool.COMPOSE}.output
            check(urls.all{it in answer}&&answer.contains("Найденные источники"))
            w.verifyPrivacy()
        }
        test("Work missing, unrelated or private generated query and unauthorized query fails; no public request or paid retry"){
            for((prompt,q) in listOf(ASK to null,ASK to "unrelated baseball scores",ASK to "$Q1 $KEY",ASK to "$Q1 owner@example.org","Расскажи о фотосинтезе" to Q1)){
                val t=task(prompt,emptyList(),WebSearchProvider.TAVILY)
                val w=Wire(WebSearchProvider.TAVILY,{_,_->modelReply(workPlan(null,q))})
                val done=runWork(repo,t,w)
                check(done.status!=WorkStatus.COMPLETE&&done.error!=null&&done.modelCalls==1){done.status.toString()}
                check(repo.getWorkTask(t.id)?.searchPlan==null)
                check(w.events==listOf("model")&&w.webRequests.isEmpty());w.verifyPrivacy()
            }
        }
        test("Work planning cancellation, search stop and provider 429 consume only real planner call, no guessed evidence or automatic replay"){
            for(kind in listOf("planner","search","search-http-stop","quota")){
                val t=task(files=emptyList(),provider=WebSearchProvider.TAVILY)
                val w=Wire(WebSearchProvider.TAVILY,{_,_->modelReply(workPlan(null))},webStatus={429},cancelOnSearchResponse=kind=="search-http-stop")
                val done=runWork(repo,t,w,kind.takeUnless{it=="quota"})
                check(done.status!=WorkStatus.COMPLETE&&done.modelCalls==1&&w.modelRequests.size==1&&done.artifacts.isEmpty())
                check(done.steps.none{it.tool==WorkTool.COMPOSE&&it.status==WorkStepStatus.COMPLETED})
                check(w.queriesSent.size==(if(kind in listOf("quota","search-http-stop"))1 else 0))
                w.verifyPrivacy()
            }
        }
        test("explicit user resume reuses persisted model-authored query; newly authorized topic can replan once within budget, no raw fallback"){
            val t=task(files=emptyList())
            val first=Wire(WebSearchProvider.PARALLEL,{_,_->modelReply(workPlan(null))},webStatus={429})
            val failed=runWork(repo,t,first)
            check(failed.modelCalls==1&&failed.status!=WorkStatus.COMPLETE&&first.events==listOf("model","search"))
            first.verifyPrivacy()
            val durable=checkNotNull(repo.getWorkTask(t.id))
            val resumed=Wire(WebSearchProvider.PARALLEL,{_,_->modelReply("""{"answer":"Ответ [1]","files":[]}""")})
            val complete=runWork(repo,durable,resumed)
            check(complete.status==WorkStatus.COMPLETE&&complete.modelCalls==2&&resumed.events==listOf("search","model"))
            check(resumed.queriesSent==listOf(Q1));resumed.verifyPrivacy()
            // Same initial failure, but user subsequently changes the authorized topic.
            val second=task(files=emptyList())
            val w=Wire(WebSearchProvider.PARALLEL,{_,_->modelReply(workPlan(null))},webStatus={429})
            val partial=runWork(repo,second,w)
            check(partial.modelCalls==1&&partial.status!=WorkStatus.COMPLETE)
            val modified=checkNotNull(repo.appendAddendum(partial.id,partial.revision,"Погугли клеточный цикл"))
            val changed=Wire(WebSearchProvider.PARALLEL,{n,_->modelReply(if(n==1)JSONObject().put("search_query",Q4).toString() else """{"answer":"Ответ [1]","files":[]}""")})
            val revised=runWork(repo,modified,changed)
            check(revised.status==WorkStatus.COMPLETE&&revised.modelCalls==3&&changed.events==listOf("model","search","model")){revised.error.orEmpty()}
            check(changed.queriesSent==listOf(Q4))
            val replan=wireContent(changed.modelRequests.first())
            check(replan.size==2&&replan.last()==("user" to "клеточный цикл")&&replan.all{ASK !in it.second&&FILE_NAME !in it.second})
            changed.verifyPrivacy()
        }
    } finally {home.deleteRecursively()}
    println("$groups independent actual model/MCP wire and Work query-planning groups passed")
}
