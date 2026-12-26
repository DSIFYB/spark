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
import java.time.Instant
import java.time.ZoneId

/** Real production runner, durable ChatStore, OpenAI and Parallel MCP wire;
 * only synthetic HTTP responses and weather lookup data. No live paid calls. */
private object Acceptance130ChatResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external read")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external read")
    override fun openInputStream(uri:Uri):InputStream?=error("no external read")
}
private const val ENDPOINT="https://qa-acceptance.invalid/v1"
private const val KEY="fixture-only-creditless-130"
private const val ASK="Какие сейчас результаты турнира CS2 BLAST Bounty?"
private const val QUERY="CS2 BLAST Bounty результаты турнира"
private const val SOURCE="https://example.org/cs2-fixture"
private const val PRIVATE="PRIVATE_PROFILE_SENTINEL_130"
private const val QUOTED="Цитата из сообщения:\n> Бузулук, Оренбургская Область, Россия"
private data class WireReply(val body:String,val type:String="application/json",val status:Int=200)
private class AcceptanceHttp(url:URL,private val reply:(JSONObject,Map<String,String>)->WireReply):HttpURLConnection(url){
    val sent=ByteArrayOutputStream(); val headers=HashMap<String,String>();var closed=false
    val value by lazy{reply(JSONObject(sent.toString("UTF-8")),headers.toMap())}
    override fun connect(){}
    override fun disconnect(){closed=true}
    override fun usingProxy()=false
    override fun getResponseCode()=value.status
    override fun getContentType()=value.type
    override fun getContentLengthLong()=value.body.toByteArray().size.toLong()
    override fun getInputStream()=ByteArrayInputStream(value.body.toByteArray(Charsets.UTF_8))
    override fun getErrorStream()=getInputStream()
    override fun getOutputStream()=sent
    override fun setRequestProperty(key:String,value:String){headers[key]=value}
}
private fun text(s:String)=WireReply(JSONObject().put("choices",JSONArray().put(JSONObject()
    .put("message",JSONObject().put("content",s)).put("finish_reason","stop"))).toString())
private fun frame(value:JSONObject)=text("[[SPARK_TOOL]]\n"+value.toString())
private fun nativeSearch()=WireReply(JSONObject().put("choices",JSONArray().put(JSONObject()
    .put("message",JSONObject().put("content",JSONObject.NULL).put("tool_calls",JSONArray().put(JSONObject()
        .put("id","call_fixture_130").put("type","function").put("function",JSONObject().put("name","search")
            .put("arguments",JSONObject().put("queries",JSONArray(listOf(QUERY))).toString())))))
    .put("finish_reason","tool_calls"))).toString())
private fun partial(s:String)=WireReply("data: "+JSONObject().put("choices",JSONArray().put(JSONObject()
    .put("delta",JSONObject().put("content",s)))).toString()+"\n\n","text/event-stream")
private fun rpc(q:JSONObject,result:JSONObject)=WireReply(JSONObject().put("jsonrpc","2.0").put("id",q.get("id")).put("result",result).toString())

fun main(){
    val home=Files.createTempDirectory("spark130-acceptance-chat-").toFile()
    try{
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},Acceptance130ChatResolver)
        val store=ChatStore(ctx)
        val settings=ChatSettings(baseUrl=ENDPOINT,model="qa-selected-model",contextTokens=32768,webSearchProvider=WebSearchProvider.PARALLEL)
        store.saveSettings(settings)
        val sockets=mutableListOf<AcceptanceHttp>()
        val requests=mutableListOf<JSONObject>();val publicWire=mutableListOf<JSONObject>();val events=mutableListOf<String>()
        val now=Instant.parse("2026-12-23T21:30:00Z").toEpochMilli()
        val zone=ZoneId.of("Asia/Yekaterinburg")
        var current:ChatThread?=null;var latest:ChatMessage?=null;var ledger:GenerationLedger?=null
        var answer:(Int,JSONObject)->WireReply={_,_->error("unexpected model")}
        val model=OpenAiTransport{url->
            check(url.toExternalForm()=="$ENDPOINT/chat/completions")
            AcceptanceHttp(url){wire,headers->
                check(headers.entries.firstOrNull{it.key.equals("Authorization",true)}?.value=="Bearer $KEY")
                check(KEY !in wire.toString()&&wire.getString("model")==settings.model)
                // This boundary is reached before even the first provider response.
                // A new send must already be represented by one durable, cleared turn.
                val durable=checkNotNull(store.getChat(checkNotNull(current).id))
                check(durable.draft.isEmpty()&&durable.messages.count{it.id==latest!!.id}==1&&durable.messages.last()==latest)
                check(ledger?.snapshot(durable.id)?.committed==true)
                requests+=wire;events+="model"
                answer(requests.size,wire)
            }.also{sockets+=it}
        }
        val search=KeylessMcpSearchTransport{url->
            check(url.toExternalForm()=="https://mcp.parallel.ai/mcp?tools=web_search")
            AcceptanceHttp(url){wire,headers->
                check(headers.keys.none{it.equals("Authorization",true)||it.equals("Cookie",true)})
                check(listOf(KEY,PRIVATE,ASK).none{it in wire.toString()})
                publicWire+=wire
                when(wire.getString("method")){
                    "initialize"->rpc(wire,JSONObject().put("protocolVersion","2025-03-26").put("capabilities",JSONObject().put("tools",JSONObject())))
                    "notifications/initialized"->WireReply("",status=202)
                    "tools/list"->{val props=JSONObject().put("objective",JSONObject()).put("search_queries",JSONObject())
                        rpc(wire,JSONObject().put("tools",JSONArray().put(JSONObject().put("name","web_search")
                            .put("inputSchema",JSONObject().put("properties",props).put("required",JSONArray(listOf("objective","search_queries")))))))}
                    "tools/call"->{
                        val args=wire.getJSONObject("params").getJSONObject("arguments")
                        check(args.getJSONArray("search_queries").length()==1&&args.getJSONArray("search_queries").getString(0)==QUERY)
                        check(args.getString("objective")=="Find relevant public sources about: $QUERY")
                        events+="search"
                        val row=JSONObject().put("title","Synthetic tournament evidence").put("url",SOURCE)
                            .put("content","Fixture score 2:1, synthetic not actual tournament data").put("excerpts",JSONArray(listOf("Fixture score 2:1, synthetic not actual tournament data")))
                        rpc(wire,JSONObject().put("structuredContent",JSONObject().put("results",JSONArray().put(row))))
                    }
                    else->error("unexpected search call")
                }
            }.also{sockets+=it}
        }
        fun run(thread:ChatThread,question:String,tool:(DirectToolIntent,ApiCall,(String)->Unit)->GenerationToolResult={_,_,_->error("unexpected tool")},allowSearch:Boolean=false,native:Boolean=false):GenerationSnapshot{
            val draft=thread.copy(draft=question);store.saveChat(draft)
            current=draft;latest=ChatMessage("user",question)
            val req=GenerationRequest(draft,draft.messages+latest!!,draft.title,true,settings,ApiConfig(ENDPOINT,KEY),null,true,PRIVATE,
                projectScope=draft.projectId,memoryEndpoint=if(draft.projectId==null)null else ENDPOINT,modelDirectedTools=true,supportsNativeTools=native)
            val l=GenerationLedger().also{ledger=it};val j=checkNotNull(l.begin(req));check(l.claim(j.id)===j)
            fun stream(r:GenerationRequest,m:List<RequestMessage>,e:String?,c:ApiCall,i:(ApiResponseInfo)->Unit,d:(String)->Unit)=
                model.streamWithInfo(r.config,r.settings.model,m,e,r.settings.temperature,c,i,d)
            GenerationRunner.run(l,j,GenerationBackend(save=store::saveChat,readImage={error("no image")},committed={},
                stream={r,m,c,d->stream(r,m,r.effort,c,{},d)},elapsedMillis={100},nowMillis={now},
                search={q,n,c->check(allowSearch);search.search(q,n,c,settings.webSearchProvider)},
                streamEffort={r,m,e,c,d->stream(r,m,e,c,{},d)},streamInfo=::stream,planInfo=::stream,tool=tool,localZone={zone},
                nativeStream={r,m,e,c,mode,i,onCalls,d->model.streamNative(r.config,r.settings.model,m,e,r.settings.temperature,c,mode,i,onCalls,d)}))
            return checkNotNull(l.snapshot(draft.id)).also{check(!it.busy)}
        }

        // A genuine current-events request with OFF globe; the model, not a
        // preemptive user-string router, selects actual public keyword search.
        for(native in listOf(false,true)){
            requests.clear();events.clear();publicWire.clear()
            answer={n,w->if(n==1){
                val body=w.toString();check("2026-12-24T02:30" in body&&"Asia/Yekaterinburg" in body&&ASK in body)
                if(native){check(w.getJSONArray("tools").length()>0&&w.getString("tool_choice")=="auto");nativeSearch()}
                else{check(!w.has("tools")&&"SPARK_TOOL" in body);frame(JSONObject().put("tool","search").put("queries",JSONArray(listOf(QUERY))))}
            }else{
                check(n==2&&SOURCE in w.toString()&&"Fixture score 2:1" in w.toString())
                if(native){
                    val messages=w.getJSONArray("messages")
                    check((0 until messages.length()).any{i->messages.getJSONObject(i).optJSONArray("tool_calls")?.optJSONObject(0)?.optString("id")=="call_fixture_130"})
                    check((0 until messages.length()).any{i->messages.getJSONObject(i).let{it.optString("role")=="tool"&&it.optString("tool_call_id")=="call_fixture_130"&&SOURCE in it.optString("content")}})
                }
                text("По полученным данным счёт 2:1 [1].")
            }}
            val done=run(store.newChat(),ASK,allowSearch=true,native=native)
            check(done.committed&&done.failure==null&&requests.size==2&&events==listOf("model","search","model")){done.failure.orEmpty()}
            check(done.thread.messages.last().webSources.single().url==SOURCE&&"2:1" in done.thread.messages.last().text)
            check("[[SPARK_TOOL]]" !in done.thread.messages.last().text)
            check(publicWire.count{it.optString("method")=="tools/call"}==1&&sockets.all{it.closed})
        }
        println("PASS ordinary unforced current events: native function and fallback frames, model-authored query, phone date crosses UTC midnight, exact selected MCP wire, actual tool receipt, pre-network durable user and bounded two calls")

        // Exact screenshot: model sees the question, real weather tool reports
        // ambiguous city; app-created quoted candidate becomes the next turn.
        val correct=WeatherCity(80,"Бузулук","Оренбургская область","Россия",52.78,52.26,86000,"PPLA2","RU","город Бузулук")
        val wrong=correct.copy(id=81,region="Орловская область",latitude=55.0,longitude=50.0,population=120000)
        val sample=WeatherForecast(correct,now,"2026-12-24T02:30",1.0,-2.0,3,80.0,10.0,-3.0,2.0,10.0,"Asia/Yekaterinburg")
        val geocodes=mutableListOf<String>();val forecasts=mutableListOf<Long>()
        fun weather(intent:DirectToolIntent,call:ApiCall,progress:(String)->Unit):GenerationToolResult{
            call.check();check(intent is DirectToolIntent.Weather)
            val r=WeatherChatTool.resolve(intent.intent,null,{q->geocodes+=q;check(q=="Бузулук");listOf(wrong,correct)},{place->forecasts+=place.id;sample.copy(city=place)})
            return GenerationToolResult(r.text,weatherCard=r.card,awaitingWeatherCity=r is WeatherChatResult.Clarify)
        }
        val profile=store.getOrCreateAgentProfile();val agent=checkNotNull(store.getChat(profile.chatId))
        requests.clear();events.clear()
        answer={n,_->check(n==1);frame(JSONObject().put("tool","weather").put("city","Бузулук").put("finish",true))}
        val askCity=run(agent,"Какая погода в Бузулуке?",::weather)
        check(askCity.failure==null&&requests.size==1&&geocodes.size==1&&forecasts.isEmpty())
        check(askCity.thread.messages.last().awaitingWeatherCity&&askCity.thread.messages.last().weatherCard==null)
        requests.clear();events.clear()
        // Even when the model omits the qualifier, its validated city cannot
        // lose the selected region encoded in this exact user quotation.
        answer={n,_->check(n==1);frame(JSONObject().put("tool","weather").put("city","Бузулук").put("finish",true))}
        val forecast=run(askCity.thread,QUOTED,::weather)
        check(forecast.failure==null&&forecasts==listOf(correct.id)&&requests.size==1)
        check(forecast.thread.messages.last().weatherCard?.location==correct.label&&!forecast.thread.messages.last().awaitingWeatherCity)
        check(geocodes==listOf("Бузулук","Бузулук"))
        println("PASS weather screenshot replay: actual model call and ambiguity, typed quote continuation, exact Orenburg forecast despite omitted model qualifier, no other-region fallback")

        // Actual unfinished SSE (no terminal event) and an explicit new
        // continuation. The already saved partial answer stays byte-for-byte.
        requests.clear();events.clear()
        answer={n,_->check(n==1);partial("Первая часть ответа.")}
        val q="Объясни строение клетки"
        val cut=run(store.newChat(),q)
        check(cut.committed&&cut.failure!=null&&requests.size==1)
        val saved=checkNotNull(ChatStore(ctx).getChat(cut.chatId));val first=saved.messages.last()
        check(first.text=="Первая часть ответа."&&first.answerPassport?.status=="partial"&&saved.messages.count{it.text==q}==1)
        requests.clear();events.clear()
        answer={n,w->check(n==1&&first.text in w.toString());text("Вторая часть ответа.")}
        val continued=run(saved,"Продолжи с места остановки, не повторяй готовый текст.")
        check(continued.failure==null&&requests.size==1&&continued.thread.messages.count{it.text==q}==1)
        check(continued.thread.messages.single{it.id==first.id}==first&&continued.thread.messages.last().text=="Вторая часть ответа.")
        println("PASS incomplete SSE recovers durable partial exactly once; explicit continuation sees it, no duplicate original turn and no automatic replay")
    } finally {home.deleteRecursively()}
}
