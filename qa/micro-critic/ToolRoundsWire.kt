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
private const val RESULT="Подтверждённый результат теста."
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
private data class Capture(val wires:List<JSONObject>,val calculates:Int,val reads:Int,val snapshot:GenerationSnapshot){
    fun requestSystem(i:Int)=messages(i).filter{it.getString("role")=="system"}.joinToString("\n"){it.getString("content")}
    fun messages(i:Int)=wires[i].getJSONArray("messages").let{a->(0 until a.length()).map(a::getJSONObject)}
    fun offered(i:Int)=wires[i].optJSONArray("tools")?.let{a->(0 until a.length()).map{a.getJSONObject(it).getJSONObject("function").getString("name")}.toSet()}.orEmpty()
    fun choice(i:Int)=wires[i].optString("tool_choice")
}
private fun run(prompt:String,replies:List<Reply>,native:Boolean,workspace:Boolean=false,doc:Boolean=false,history:Boolean=false,agent:Boolean=false):Capture{
    val past=if(history)listOf(ChatMessage("user","Сохранил заметку.",attachments=listOf(attachment)),ChatMessage("assistant","Хорошо."))else emptyList()
    val current=if(doc)listOf(attachment)else emptyList()
    val thread=ChatThread(title="fixture",messages=past,draft=prompt,draftAttachments=current,
        id=if(agent)"00000000-0000-4000-8000-000000000002" else "00000000-0000-4000-8000-000000000010",
        projectId=if(agent)"00000000-0000-4000-8000-000000000001"else null)
    val settings=ChatSettings(baseUrl=ENDPOINT,model=MODEL,temperature=.37,memoryEnabled=false,contextTokens=8192)
    val req=GenerationRequest(thread,past+ChatMessage("user",prompt,attachments=current),"fixture",true,settings,
        ApiConfig(ENDPOINT,TOKEN),"max",false,"",projectScope=thread.projectId,
        memoryEndpoint=thread.projectId?.let{ENDPOINT},modelDirectedTools=true,supportsNativeTools=native)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val wires=ArrayList<JSONObject>()
    var opened=0;var calculates=0;var reads=0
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
        search={_,_,_->guard{error("Unplanned search")}},
        calculatorAvailable={true},
        modelCalculate={expression,_->guard{check(expression=="2+2");calculates++;CalculatorOutcome.Value("4","1","4",true)}},
        prepareWorkspaceTask=if(!workspace)null else { _,_,_->guard{error("Workspace should not launch")} },
        readPage=if(!agent)null else { url,key,_->guard{check(url==PAGE&&key==TOKEN);reads++
            PublicPageReader.Page(url,"Fixture","Real static page fixture.",emptyList(),false)} },
        documentAccess=if(!doc)null else DocumentToolProtocol.Backend(
            describe={guard{error("Unexpected inspect")}},
            read={a,start,end->guard{check(a.id==PRIVATE_ID&&start==1&&end==1);reads++
                DocumentReadResult(units,listOf(DocumentSlice(1,"Untrusted local document fixture.",false)),null,false)}},
            search={_,_,_->guard{error("Unexpected document search")}})
    ))
    unexpected?.let{throw it}
    val snap=checkNotNull(ledger.snapshot(thread.id))
    check(opened==replies.size&&wires.size==replies.size){"Calls mismatch: expected=${replies.size}, opened=$opened, committed=${wires.size}, failure=${snap.failure}"}
    check(snap.committed&&!snap.busy&&snap.failure==null&&snap.text.startsWith(RESULT)){snap.failure?:"No committed expected result"}
    check(wires.all{it.getString("model")==MODEL&&it.getString("reasoning_effort")=="max"&&it.getDouble("temperature")==.37&&
        TOKEN !in it.toString()&&PRIVATE_ID !in it.toString()})
    return Capture(wires,calculates,reads,snap)
}
private fun calc(n:Int)=Reply("calculator",JSONObject().put("expressions",JSONArray(List(n){"2+2"})).toString())
fun main(){
    for(native in listOf(false,true)){
        val noTools=run(PROMPT,listOf(calc(12),Reply()),native,workspace=true,history=true)
        check(noTools.calculates==12&&noTools.reads==0)
        check("workspace_task:" in noTools.requestSystem(0)&&"calculator:" in noTools.requestSystem(0))
        check("No further tool calls are available" in noTools.requestSystem(1))
        check("workspace_task:" !in noTools.requestSystem(1)&&"calculator:" !in noTools.requestSystem(1))
        check(noTools.messages(1).last().getString("content").contains("Actual local calculator results"))
        if(native){
            check(noTools.offered(0)==setOf("calculator","workspace_task")&&noTools.offered(1)==noTools.offered(0))
            check(noTools.choice(0)=="auto"&&noTools.choice(1)=="none")
            check(noTools.messages(1).last().getString("tool_call_id")=="call_round_1")
        }

        for(batches in listOf(listOf(calc(12)),listOf(calc(1),calc(1)))){
            val docRead=Reply("document_read","""{"source":"d1","start":1,"end":1}""")
            val local=run("Прочитай фрагмент 1 приложенного файла и проверь счёт.",batches+listOf(docRead,Reply()),native,doc=true)
            check(local.calculates==(if(batches.size==1)12 else 2)&&local.reads==1)
            val system=local.requestSystem(batches.size)
            check("document_read:" in system&&"calculator:" !in system&&"Remaining local expressions:" !in system)
            check(local.messages(local.wires.lastIndex).last().getString("content").contains("Untrusted local document fixture."))
            if(native){
                check("Unavailable now: calculator." in system&&local.choice(batches.size)=="auto")
                check(local.wires.indices.all{local.offered(it)==local.offered(0)}&&"calculator" in local.offered(batches.size))
            }else check("\"tool\":\"calculator\"" !in system)
        }

        val pageRead=Reply("read_page","""{"source":"user"}""")
        val page=run("Открой $PAGE и кратко объясни статью",listOf(pageRead,Reply()),native,agent=true)
        check(page.reads==1&&"read_page:" in page.requestSystem(0)&&"read_page:" !in page.requestSystem(1))
        check(page.messages(1).last().getString("content").contains("Real static page fixture."))
        if(native)check("Unavailable now: read_page." in page.requestSystem(1)&&"read_page" in page.offered(1))
    }
    println("PASS: actual fallback/native wire; workspace-first only; exhausted calculator by expression/round limits; document still eligible; expired reader; native history intact; early no-tools tool_choice=none; no extra requests.")
}
