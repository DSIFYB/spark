package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException

// No network. The production parser and serializer see the same synthetic
// HTTP JSON/SSE bodies in the baseline and candidate JARs.
private data class Fixture371(val body:String,val mime:String="application/json")
private class Socket371(url:URL,private val fixture:Fixture371,private val beforeRead:()->Unit={}):HttpURLConnection(url){
    val sent=ByteArrayOutputStream()
    override fun connect(){}
    override fun disconnect(){}
    override fun usingProxy()=false
    override fun getResponseCode()=HTTP_OK
    override fun getContentType()=fixture.mime
    override fun getInputStream()=ByteArrayInputStream(fixture.body.toByteArray(Charsets.UTF_8)).also{beforeRead()}
    override fun getOutputStream()=sent
}
private val api371=ApiConfig("https://tool-envelope.invalid/v1","synthetic-tool-envelope")
private const val CALC371="""{"expressions":["12.5*8+0.3"]}"""
private const val USER371="Посчитай калькулятором: 12.5 * 8 + 0.3. Только число с точкой."
private fun native371(id:String?="call_calc",name:String?="calculator",args:String?=CALC371):JSONObject=
    JSONObject().put("tool_calls",JSONArray().put(JSONObject().put("index",0).put("type","function").apply{
        if(id!=null)put("id",id)
        put("function",JSONObject().apply{if(name!=null)put("name",name);if(args!=null)put("arguments",args)})
    }))
private fun frame371(key:String,part:Any,reason:String?=null)=JSONObject().put("choices",JSONArray().put(JSONObject().put(key,part).apply{
    if(reason!=null)put("finish_reason",reason)
}))
private fun json371(part:JSONObject,reason:String="tool_calls")=Fixture371(frame371("message",part,reason).toString())
private fun delta371(part:Any,reason:String?=null)="data: "+frame371("delta",part,reason)+"\n\n"
private fun sse371(vararg chunks:String,reason:String="tool_calls",done:Boolean=true)=Fixture371(chunks.joinToString("")+
    delta371(JSONObject(),reason)+(if(done)"data: [DONE]\n\n" else ""),"text/event-stream")
private fun part371(content:Any)=JSONObject().put("content",content)
private fun textPart371(type:String,text:Any)=JSONObject().put("type",type).put("text",text)
private fun typed371(vararg content:JSONObject)=JSONArray(content.toList())
private val opaque371=JSONObject().put("type","fixture_nontext")
private val refuse371=JSONObject().put("refusal","Fixture refusal")
private data class Probe371(val calls:Int,val posts:Int,val text:String,val error:Throwable?)
private fun transport371(fixture:Fixture371,allow:Boolean=true,stop:Boolean=false):Probe371{
    val call=ApiCall()
    val sockets=mutableListOf<Socket371>()
    val text=StringBuilder()
    var calls=0
    val error=runCatching {
        OpenAiTransport{Socket371(it,fixture){if(stop)call.cancel()}.also(sockets::add)}.streamNative(
            api371,"fixture-model",listOf(RequestMessage("user",USER371)),"high",null,call,
            NativeToolMode(ModelToolProtocol.definitions(false,false,true,false),allow),{},
            { rows -> check(rows.single()==NativeToolCall("call_calc","calculator",CALC371));calls++ },
            { text.append(it) })
    }.exceptionOrNull()
    check(sockets.size==1&&JSONObject(sockets.single().sent.toString("UTF-8")).getString("reasoning_effort")=="high")
    return Probe371(calls,sockets.size,text.toString(),error)
}

private data class Runner371(val posts:Int,val local:Int,val state:GenerationSnapshot,val malformed:Boolean)
private fun runner371(first:Fixture371,native:Boolean=true,stop:Boolean=false):Runner371{
    val draft=ChatThread(draft=USER371)
    val request=GenerationRequest(draft,listOf(ChatMessage("user",USER371)),draft.title,true,
        ChatSettings(model="fixture-model",contextTokens=8192),api371,"high",true,"",
        modelDirectedTools=true,supportsNativeTools=native)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
    val sockets=mutableListOf<Socket371>()
    var local=0
    var classified=false
    val transport=OpenAiTransport{url->
        Socket371(url,when(sockets.size){
            0->first
            1->json371(part371("100.3"),"stop")
            else->error("unexpected replay")
        }){if(stop)job.call.cancel()}.also(sockets::add)
    }
    GenerationRunner.run(ledger,job,GenerationBackend(save={},readImage={error("no image")},committed={},
        stream={_,_,_,_->error("use model-directed transport")},elapsedMillis=System::currentTimeMillis,
        calculatorAvailable={true},modelCalculate={expression,call->
            call.check();check(expression=="12.5*8+0.3");local++;CalculatorOutcome.Value("1003","10","100.3",true)
        },
        streamInfo={_,wire,effort,call,info,emit->transport.streamWithInfo(api371,"fixture-model",wire,effort,null,call,info,emit)},
        nativeStream={_,wire,effort,call,mode,info,select,emit->
            try{transport.streamNative(api371,"fixture-model",wire,effort,null,call,mode,info,select,emit)}
            catch(e:ApiException){classified=SparkApiDiagnostics.classify(e,200)==SparkApiDiagnostics.ErrorKind.MALFORMED_TOOL;throw e}
        }))
    val state=checkNotNull(ledger.snapshot(draft.id))
    check(!state.busy&&state.committed)
    check(sockets.all{JSONObject(it.sent.toString("UTF-8")).getString("reasoning_effort")=="high"})
    if(native&&sockets.size==2){
        val history=JSONObject(sockets.last().sent.toString("UTF-8")).getJSONArray("messages")
        check((0 until history.length()).map(history::getJSONObject).any{
            it.optString("role")=="tool"&&it.optString("tool_call_id")=="call_calc"&&"Actual local calculator results" in it.optString("content")
        })
    }
    return Runner371(sockets.size,local,state,classified)
}

fun main(args:Array<String>){
    val baseline=args.singleOrNull()=="--baseline"
    val hiddenRefusal=typed371(textPart371("text"," ").put("refusal","Fixture refusal"))
    val audio=JSONObject().put("transcript","Fixture audio")
    val hiddenAudio=typed371(textPart371("output_text"," ").put("audio",audio))
    val hiddenField=typed371(textPart371("text"," ").put("unrecognized",opaque371))
    val lateAudio=delta371(native371())+delta371(JSONObject(),"tool_calls")+
        delta371(part371(" ").put("audio",audio))+"data: [DONE]\n\n"
    val incompatible=listOf(
        "JSON refusal" to json371(native371().put("refusal","Fixture refusal")),
        "JSON object content" to json371(native371().put("content",opaque371)),
        "JSON unrecognized part" to json371(native371().put("content",typed371(opaque371))),
        "JSON malformed text part" to json371(native371().put("content",typed371(textPart371("text",123)))),
        "SSE refusal before" to sse371(delta371(refuse371),delta371(native371())),
        "SSE refusal with call" to sse371(delta371(native371().put("refusal","Fixture refusal"))),
        "SSE mixed parts between fragments" to sse371(delta371(native371("call_","calcul",CALC371.take(12))),
            delta371(part371(typed371(textPart371("text"," "),opaque371))),
            delta371(native371("calc","ator",CALC371.drop(12)))),
        "SSE malformed content after call" to sse371(delta371(native371()),delta371(part371(123))),
        "SSE opaque content after finish" to Fixture371(delta371(native371())+delta371(JSONObject(),"tool_calls")+
            delta371(part371(typed371(opaque371)))+"data: [DONE]\n\n","text/event-stream"),
        "JSON nested refusal" to json371(native371().put("content",hiddenRefusal)),
        "SSE nested refusal" to sse371(delta371(part371(hiddenRefusal)),delta371(native371())),
        "JSON nested audio" to json371(native371().put("content",hiddenAudio)),
        "SSE nested audio" to sse371(delta371(native371()),delta371(part371(hiddenAudio))),
        "JSON top-level audio" to json371(native371().put("audio",audio)),
        "SSE top-level audio" to sse371(delta371(JSONObject().put("audio",audio)),delta371(native371())),
        "JSON unsupported sibling field" to json371(native371().put("content",hiddenField)),
        "SSE unsupported sibling field" to sse371(delta371(native371()),delta371(part371(hiddenField))),
        "SSE invalid non-object delta with a prior tool" to sse371(delta371(native371()),delta371(JSONArray().put(opaque371))),
        "JSON nonempty citation metadata masquerades as a blank tool part" to json371(native371().put("content",
            typed371(textPart371("output_text"," ").put("annotations",JSONArray().put(JSONObject().put("type","url_citation"))))))
    )
    for((label,fixture) in incompatible){
        val r=transport371(fixture)
        check(r.posts==1&&r.text.isEmpty())
        check(if(baseline)r.calls==1&&r.error==null else r.calls==0&&(r.error as? ApiException)?.malformedTool==true){
            "$label unexpected tool-envelope outcome: calls=${r.calls}, error=${r.error?.message}"
        }
    }
    println(if(baseline)"BASELINE: ${incompatible.size} ambiguous JSON/SSE envelopes reach the callback"
        else "PASS: ${incompatible.size} ambiguous JSON/SSE envelopes classified MALFORMED_TOOL; zero callbacks")

    val compatible=listOf(
        json371(native371()),
        json371(native371().put("content",JSONObject.NULL).put("refusal",JSONObject.NULL)),
        json371(native371().put("content",typed371(textPart371("text"," "),textPart371("output_text","\t"))).put("refusal","  ")),
        json371(native371().put("audio",JSONObject.NULL).put("reasoning_content","Synthetic metadata").put("content",
            typed371(textPart371("output_text"," ").put("annotations",JSONArray()).put("logprobs",JSONArray())
                .put("refusal","\t").put("audio",JSONObject.NULL)))),
        sse371(delta371(part371(typed371(textPart371("output_text"," \n"))).put("refusal","")),
            delta371(JSONObject.NULL),delta371(JSONObject().put("reasoning_content","Synthetic metadata")),
            delta371(native371("call_","calcul",CALC371.take(12))),
            delta371(native371("calc","ator",CALC371.drop(12))),delta371(JSONObject().put("refusal","\t")))
    )
    for(f in compatible)check(transport371(f)==Probe371(1,1,"",null))
    val ordinary=typed371(textPart371("text","Обычный "),opaque371,textPart371("output_text","ответ."))
    for(f in listOf(json371(part371(ordinary).put("refusal","Fixture refusal"),"stop"),
        sse371(delta371(refuse371),delta371(JSONArray().put(opaque371)),delta371(part371(ordinary)),reason="stop"))){
        check(transport371(f)==Probe371(0,1,"Обычный ответ.",null))
    }
    // Ordinary refusal with no supported prose has the existing empty-answer
    // outcome, not a malformed tool and not a local execution.
    val emptyRefusal=transport371(json371(refuse371,"stop"))
    check(emptyRefusal.calls==0&&(emptyRefusal.error as? ApiException)?.malformedTool==false)
    val invalids=listOf(
        json371(native371().put("content","not whitespace")),
        sse371(delta371(native371()),delta371(part371("not whitespace"))),
        sse371(delta371(native371()),reason="length"),
        json371(JSONObject().put("tool_calls",JSONArray().put(JSONObject()).put(JSONObject()))),
        json371(native371(args="""{"expressions":["2+2"],"expressions":["3+3"]}""")),
        json371(native371(args="{}")).let{it.copy(body=it.body.replace("\"name\":\"calculator\"","\"name\":\"generate_image\""))}
    )
    for(f in invalids)check(transport371(f).let{it.calls==0&&(it.error as? ApiException)?.malformedTool==true})
    check(transport371(compatible.first(),allow=false).let{it.calls==0&&(it.error as? ApiException)?.malformedTool==true})
    check(transport371(compatible.first(),stop=true).let{it.calls==0&&it.error is CancellationException})
    val late=transport371(Fixture371(lateAudio,"text/event-stream"))
    check(late.posts==1&&late.calls==0&&late.text.isEmpty()&&
        (late.error as? ApiException)?.malformedTool==!baseline)
    println("PASS: blank/native fragments, ordinary content/refusal, text mixed, multiple, truncated, disabled, invalid arguments and Stop controls")

    val chatInputs=incompatible.filter{it.first in setOf("JSON refusal","SSE mixed parts between fragments","JSON nested refusal","SSE top-level audio")}
    check(chatInputs.size==4)
    for((label,f) in chatInputs){
        val r=runner371(f)
        if(baseline) check(r.posts==2&&r.local==1&&r.state.thread.messages.last().calculatorValue==CalculatorChatValue("1003","10")){label}
        else check(r.posts==1&&r.local==0&&r.malformed&&r.state.failure!=null&&
            r.state.thread.messages.none{it.calculatorValue!=null}&&ModelToolProtocol.MARKER !in r.state.text){label}
    }
    for((native,f) in listOf(true to compatible.first(),false to
        json371(part371(ModelToolProtocol.MARKER+"\n{\"tool\":\"calculator\",\"expressions\":[\"12.5*8+0.3\"]}"),"stop"))){
        val r=runner371(f,native)
        check(r.posts==2&&r.local==1&&r.state.failure==null&&r.state.thread.messages.last().calculatorValue==CalculatorChatValue("1003","10"))
    }
    for((native,f) in listOf(true to compatible.first(),false to
        json371(part371(ModelToolProtocol.MARKER+"\n{\"tool\":\"calculator\",\"expressions\":[\"12.5*8+0.3\"]}"),"stop"))){
        val r=runner371(f,native,stop=true)
        check(r.posts==1&&r.local==0&&r.state.stopped&&r.state.thread.messages.none{it.calculatorValue!=null})
    }
    println(if(baseline)"BASELINE: 4 mixed native Chat cases each run one calculator and make two POSTs"
        else "PASS: 4 mixed native Chat cases each make one POST and zero calculator calls; valid native/fallback and Stop unchanged")
}
