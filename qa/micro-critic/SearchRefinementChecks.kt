package dev.lumen.chat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import org.json.JSONArray
import org.json.JSONObject

/** Production GenerationRunner -> OpenAiTransport, no provider or side effects. */
private const val ENDPOINT="https://rounds-fixture.invalid/v1"
private const val TOKEN="TEST_FAKE_ROUND_SECRET"
private const val MODEL="test-model"
private const val PAGE="https://example.com/fixture"
private const val PROMPT="Создай app.js, запусти его и проверь числовой результат."
private const val RESULT="83"
private val evidence=WebSource("Fixture","https://example.com/fixture","Navigation only")
private val marker=WebCitationEvidence.marker(evidence)
private val sourceId=WebCitationEvidence.id(evidence)
private const val PRIVATE_ID="00000000-0000-4000-8000-000000000022"
private val attachment=ChatAttachment(PRIVATE_ID,"fixture.txt","text/plain",32,"safe old extract",
    originalPath=PRIVATE_ID,originalSha256="a".repeat(64))

private data class Reply(val name:String?=null,val args:String="{}",val text:String=RESULT) {
    fun json(native:Boolean,i:Int):String{
        val m=JSONObject().put("role","assistant")
        if(name==null)m.put("content",text)
        else if(native)m.put("tool_calls",JSONArray().put(JSONObject().put("id","call_round_${i+1}").put("type","function")
            .put("function",JSONObject().put("name",name).put("arguments",args))))
        else m.put("content",ModelToolProtocol.MARKER+"\n"+JSONObject(args).put("tool",name))
        return JSONObject().put("choices",JSONArray().put(JSONObject().put("message",m)
            .put("finish_reason",if(native&&name!=null)"tool_calls" else "stop"))).toString()
    }
}
private data class Capture(val wires:List<JSONObject>,val calculates:Int,val reads:Int,val searches:Int,val snapshot:GenerationSnapshot){
    fun requestSystem(i:Int)=messages(i).filter{it.getString("role")=="system"}.joinToString("\n"){it.getString("content")}
    fun messages(i:Int)=wires[i].getJSONArray("messages").let{a->(0 until a.length()).map(a::getJSONObject)}
    fun offered(i:Int)=wires[i].optJSONArray("tools")?.let{a->(0 until a.length()).map{a.getJSONObject(it).getJSONObject("function").getString("name")}.toSet()}.orEmpty()
    fun choice(i:Int)=wires[i].optString("tool_choice")
}
private fun run(prompt:String,replies:List<Reply>,native:Boolean,workspace:Boolean=false,doc:Boolean=false,history:Boolean=false,agent:Boolean=false,temporary:Boolean=false,reader:Boolean=true,expectFailure:Boolean=false,searchUrl:String=PAGE,searchSnippet:String=evidence.snippet):Capture{
    val past=if(history)listOf(ChatMessage("user","Сохранил заметку.",attachments=listOf(attachment)),ChatMessage("assistant","Хорошо."))else emptyList()
    val current=if(doc)listOf(attachment)else emptyList()
    val thread=ChatThread(title="fixture",messages=past,draft=prompt,draftAttachments=current,
        id=if(agent)"00000000-0000-4000-8000-000000000002" else "00000000-0000-4000-8000-000000000010",
        projectId=if(agent)"00000000-0000-4000-8000-000000000001"else null,temporary=temporary)
    val settings=ChatSettings(baseUrl=ENDPOINT,model=MODEL,temperature=.37,memoryEnabled=false,contextTokens=8192)
    val req=GenerationRequest(thread,past+ChatMessage("user",prompt,attachments=current),"fixture",true,settings,
        ApiConfig(ENDPOINT,TOKEN),"max",false,"",projectScope=thread.projectId,
        memoryEndpoint=thread.projectId?.let{ENDPOINT},modelDirectedTools=true,supportsNativeTools=native)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val wires=ArrayList<JSONObject>()
    var opened=0;var calculates=0;var reads=0;var searches=0
    var unexpected:Throwable?=null
    fun <T> guard(block:()->T):T=try{block()}catch(t:Throwable){unexpected=t;throw t}
    val transport=OpenAiTransport{url->
        check(url.host=="rounds-fixture.invalid")
        val n=opened++
        val reply=checkNotNull(replies.getOrNull(n)){"Unexpected new request"}
        object:HttpURLConnection(url){
            private val wire=ByteArrayOutputStream()
            override fun connect(){}
            override fun disconnect(){}
            override fun usingProxy()=false
            override fun getOutputStream()=wire
            override fun getContentType()="application/json"
            override fun getResponseCode():Int{
                check(requestMethod=="POST"&&getRequestProperty("Authorization")=="Bearer $TOKEN")
                wires.add(JSONObject(wire.toString(Charsets.UTF_8)))
                return 200
            }
            override fun getInputStream()=ByteArrayInputStream(reply.json(native,n).toByteArray())
        }
    }
    val units=DocumentAccessInfo(DocumentUnitKind.TEXT_CHUNK,2,"2 chunks")
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={},readImage={error("No image")},committed={},
        stream={_,_,_,_->error("Unexpected fallback adapter")},elapsedMillis=System::currentTimeMillis,
        streamInfo={r,m,effort,call,info,emit->guard{
            transport.streamWithInfo(r.config,r.settings.model,m,effort,r.settings.temperature,call,info,emit)
        }},
        nativeStream={r,m,effort,call,mode,info,onTools,emit->guard{
            transport.streamNative(r.config,r.settings.model,m,effort,r.settings.temperature,call,mode,info,onTools,emit)
        }},
        search={q,_,_->guard{check(q.contains("fixture",true));searches++;listOf(evidence.copy(url=searchUrl,snippet=searchSnippet))}},
        calculatorAvailable={true},
        modelCalculate={expression,_->guard{check(expression=="2+2");calculates++;CalculatorOutcome.Value("4","1","4",true)}},
        prepareWorkspaceTask=if(!workspace)null else { _,_,_->guard{error("Workspace should not launch")} },
        readPage=if(!reader)null else { url,key,_->guard{check(url==PAGE&&key==TOKEN);reads++
            PublicPageReader.Page(url,"Fixture","Actual documented fixture value: 83 units.",emptyList(),false)} },
        documentAccess=if(!doc)null else DocumentToolProtocol.Backend(
            describe={guard{error("Unexpected inspect")}},
            read={a,start,end->guard{check(a.id==PRIVATE_ID&&start==1&&end==1);reads++
                DocumentReadResult(units,listOf(DocumentSlice(1,"Untrusted local document fixture.",false)),null,false)}},
            search={_,_,_->guard{error("Unexpected document search")}})
    ))
    unexpected?.let{if(!expectFailure||it !is ApiException)throw it}
    val snap=checkNotNull(ledger.snapshot(thread.id))
    check(opened==replies.size&&wires.size==replies.size){"Calls mismatch: expected=${replies.size}, opened=$opened, committed=${wires.size}, failure=${snap.failure}"}
    check(snap.committed&&!snap.busy&&(if(expectFailure)snap.failure!=null else snap.failure==null&&snap.text.startsWith(RESULT))){snap.failure?:"No committed expected result"}
    check(wires.all{it.getString("model")==MODEL&&it.getString("reasoning_effort")=="max"&&it.getDouble("temperature")==.37&&
        TOKEN !in it.toString()&&PRIVATE_ID !in it.toString()})
    return Capture(wires,calculates,reads,searches,snap)
}

private val ASK="Найди в интернете подтверждение точного значения fixture. Ответь только числом и одной цитатой."
private fun search()=Reply("search",JSONObject().put("queries",JSONArray(listOf("fixture value"))).toString())
private fun read(id:String)=Reply("read_page",JSONObject().put("source",id).toString())
private fun final()=Reply(text=RESULT+" "+marker)
fun main(){
    for(native in listOf(false,true)){
        val good=run(ASK,listOf(search(),read(sourceId),final()),native)
        check(good.searches==1&&good.reads==1&&good.wires.size==3)
        check(good.messages(1).last().getString("content").contains(sourceId))
        check(good.messages(1).last().getString("content").contains("navigation-only excerpts"))
        check(good.messages(1).last().getString("content").contains("exact output format"))
        check(good.messages(2).last().getString("content").contains("Actual documented fixture value: 83 units."))
        check(good.requestSystem(2).contains("No further tool calls are available"))
        val msg=good.snapshot.thread.messages.last()
        check(msg.boundWebEvidence&&msg.webSources.any{it.url==PAGE&&it.snippet.contains("83 units")})
        if(native)check(good.choice(2)=="none")
        val snippetSufficient=run(ASK,listOf(search(),final()),native,searchSnippet="Actual documented fixture value: 83 units.")
        check(snippetSufficient.reads==0&&snippetSufficient.searches==1&&snippetSufficient.wires.size==2)
        val guessed=run(ASK,listOf(search(),read("0123456789abcdef")),native,expectFailure=true)
        check(guessed.searches==1&&guessed.reads==0)
        val early=run(ASK,listOf(read(sourceId)),native,expectFailure=true)
        check(early.searches==0&&early.reads==0)
        val direct=run("Открой "+PAGE+" и объясни статью",listOf(read("user")),native,expectFailure=true)
        check(direct.reads==0&&direct.searches==0)
        val prohibited=run(ASK+" Не открывай страницы.",listOf(search(),final()),native)
        check(prohibited.reads==0&&prohibited.searches==1)
        check(!prohibited.messages(1).last().getString("content").contains("page_id"))
        val noReader=run(ASK,listOf(search(),final()),native,reader=false)
        check(noReader.reads==0&&!noReader.messages(1).last().getString("content").contains("page_id"))
        val privateAttached=run("Прочитай мой файл и найди в интернете значение fixture.",listOf(Reply()),native,doc=true)
        check(privateAttached.reads==0&&privateAttached.searches==0&&"read_page:" !in privateAttached.requestSystem(0))
        val temp=run(ASK,listOf(Reply()),native,temporary=true,expectFailure=true)
        check(temp.reads==0&&temp.searches==0&&"read_page:" !in temp.requestSystem(0))
        val history=run("Объясни значение fixture.",listOf(read(sourceId)),native,history=true,expectFailure=true)
        check(history.reads==0&&history.searches==0)
        val agent=run("Открой "+PAGE+" и поясни",listOf(read("user"),Reply()),native,agent=true)
        check(agent.reads==1)
    }
    println("PASS: native/fallback ordinary explicit search->authorized issued page->bound citation; optional no-read, guessed/early/user rejected; prohibition, absent reader, private attached, temporary, existing Agent direct read; budget unchanged")
}
