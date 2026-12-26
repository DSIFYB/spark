package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.ZoneId
import java.util.concurrent.CancellationException

private class NativeSocket(url:URL,val body:String,val typ:String="application/json",val status:Int=200):HttpURLConnection(url){
    val sent=ByteArrayOutputStream()
    override fun connect(){}
    override fun disconnect(){}
    override fun usingProxy()=false
    override fun getResponseCode()=status
    override fun getContentType()=typ
    override fun getInputStream()=ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
    override fun getErrorStream()=getInputStream()
    override fun getOutputStream()=sent
}
private val cfg=ApiConfig("https://synthetic-native.invalid/v1","synthetic-key-not-live")
private fun delta(c:JSONObject,reason:String?=null):String="data: "+JSONObject().put("choices",JSONArray().put(JSONObject().put("delta",c).apply{if(reason!=null)put("finish_reason",reason)})).toString()+"\n\n"
private fun chunk(id:String?=null,name:String?=null,args:String?=null):JSONObject=
    JSONObject().put("tool_calls",JSONArray().put(JSONObject().put("index",0).put("type","function").apply{
        if(id!=null)put("id",id)
        put("function",JSONObject().apply{if(name!=null)put("name",name);if(args!=null)put("arguments",args)})
    }))
fun main(){
    var groups=0
    fun test(label:String,fn:()->Unit){fn();groups++;println("PASS: $label")}
    val defs=ModelToolProtocol.definitions(true,true,true,true)
    test("only explicitly declared native capability; unknown metadata not guessed"){
        val raw="""{"data":[{"id":"native","supports_tools":true},{"id":"disabled","capabilities":{"tool_calling":false}},{"id":"unknown"}]}"""
        val api=OpenAiTransport{NativeSocket(it,raw)}
        check(api.listModels(cfg).map{it.supportsTools}==listOf(true,false,null))
    }
    test("actual fragmented native SSE tool args, real tool ID/result continuation and no visible protocol"){
        val args="""{"city":"Бузулук, Оренбургская область, Россия","finish":true}"""
        val stream=delta(chunk("call_1","wea",args.substring(0,12)))+
            delta(chunk(name="ther",args=args.substring(12)))+delta(JSONObject(),"tool_calls")+"data: [DONE]\n\n"
        val sockets=mutableListOf<NativeSocket>()
        var count=0
        val api=OpenAiTransport{url->NativeSocket(url,if(count++==0)stream else delta(JSONObject().put("content","Фактический результат."),"stop")+"data: [DONE]\n\n","text/event-stream").also{sockets+=it}}
        var actual:List<NativeToolCall> = emptyList();val text=StringBuilder()
        val msgs=listOf(RequestMessage("user","Погода в Бузулуке"))
        api.streamNative(cfg,"native",msgs,"high",null,ApiCall(),NativeToolMode(defs),{},{actual=it}){text.append(it)}
        check(actual.single()==NativeToolCall("call_1","weather",args)&&text.isEmpty())
        check(ModelToolProtocol.native(actual.single().name,actual.single().arguments)==ModelToolProtocol.Tool.Weather("Бузулук, Оренбургская область, Россия",true))
        val first=JSONObject(sockets.first().sent.toString("UTF-8"))
        check(first.getJSONArray("tools").length()==4&&first.getString("tool_choice")=="auto")
        val response=msgs+RequestMessage("assistant","",nativeCalls=actual)+RequestMessage("tool","Actual forecast",toolCallId="call_1")
        api.streamNative(cfg,"native",response,"high",null,ApiCall(),NativeToolMode(defs,false),{},{error("no calls")}){text.append(it)}
        val second=JSONObject(sockets.last().sent.toString("UTF-8"));val arr=second.getJSONArray("messages")
        check(second.getString("tool_choice")=="none"&&arr.getJSONObject(2).getString("tool_call_id")=="call_1")
        check(arr.getJSONObject(2).getString("role")=="tool"&&arr.getJSONObject(2).getString("content")=="Actual forecast")
        check(text.toString()=="Фактический результат.")
    }
    test("native SSE whitespace before and after a complete calculator call is not mixed prose"){
        val args="""{"expressions":["2+2"]}"""
        val end="data: [DONE]\n\n"
        val blank=delta(JSONObject().put("content"," \n"))
        val body=blank+delta(chunk("calc_1","calculator",args))+blank+delta(JSONObject(),"tool_calls")+end
        var actual:List<NativeToolCall> = emptyList();val text=StringBuilder()
        OpenAiTransport{NativeSocket(it,body,"text/event-stream")}.streamNative(cfg,"native",listOf(RequestMessage("user","calculate 2+2")),"high",null,ApiCall(),NativeToolMode(defs),{},{actual=it}){text.append(it)}
        check(actual.single()==NativeToolCall("calc_1","calculator",args)&&text.isEmpty())
        val plain=blank+delta(JSONObject().put("content","Answer"),"stop")+end
        OpenAiTransport{NativeSocket(it,plain,"text/event-stream")}.streamNative(cfg,"native",listOf(RequestMessage("user","hello")),null,null,ApiCall(),NativeToolMode(defs),{},{error("no tool")}){text.append(it)}
        check(text.toString()==" \nAnswer")
        val huge=blank+delta(chunk("calc_3","calculator",args))+delta(JSONObject().put("content"," ".repeat(4096)))+delta(JSONObject(),"tool_calls")+end
        var oversizedCalls=0
        check(runCatching{OpenAiTransport{NativeSocket(it,huge,"text/event-stream")}.streamNative(cfg,"native",listOf(RequestMessage("user","calculate")),null,null,ApiCall(),NativeToolMode(defs),{},{oversizedCalls++}){}}.isFailure&&oversizedCalls==0)
        val mixed=delta(chunk("calc_2","calculator",args))+delta(JSONObject().put("content","not whitespace"))+delta(JSONObject(),"tool_calls")+end
        check(runCatching{OpenAiTransport{NativeSocket(it,mixed,"text/event-stream")}.streamNative(cfg,"native",listOf(RequestMessage("user","calculate")),null,null,ApiCall(),NativeToolMode(defs),{},{error("mixed call must not execute")}){}}.isFailure)
    }
    test("native tool truncation, mixed prose and multiple calls cannot reach executor"){
        val args="""{"city":"Москва","finish":true}"""
        for(stream in listOf(
            delta(chunk("call_1","weather",args))+delta(JSONObject(),"length")+"data: [DONE]\n\n",
            delta(JSONObject().put("content","Mixed"))+delta(chunk("call_1","weather",args))+delta(JSONObject(),"tool_calls")+"data: [DONE]\n\n",
            delta(JSONObject().put("tool_calls",JSONArray().put(JSONObject().put("index",0)).put(JSONObject().put("index",1))))+delta(JSONObject(),"tool_calls")+"data: [DONE]\n\n"
        )){
            val api=OpenAiTransport{NativeSocket(it,stream,"text/event-stream")}
            var calls=0
            check(runCatching{api.streamNative(cfg,"native",listOf(RequestMessage("user","weather")),null,null,ApiCall(),NativeToolMode(defs),{},{calls++}){}}.isFailure)
            check(calls==0)
        }
    }
    test("structured fallback hides split frame; strict unique keys, no late/raw marker, legacy exact calculator"){
        val raw=ModelToolProtocol.MARKER+"\n{\"tool\":\"search\",\"queries\":[\"CS2 турнир декабрь 2026\"]}"
        val gate=ModelToolProtocol.ResponseGate();val visible=StringBuilder()
        raw.forEach{visible.append(gate.accept(it.toString()))}
        check(visible.isEmpty()&&gate.finish()==ModelToolProtocol.Reply.Call(ModelToolProtocol.Tool.Search(listOf("CS2 турнир декабрь 2026"))))
        check(ModelToolProtocol.parseFrame("""{"tool":"weather","city":"one","city":"two","finish":true}""")==null)
        val old=ModelToolProtocol.ResponseGate();old.accept(ModelCalculatorTool.MARKER+"\n{\"expressions\":[\"2+2\"]}")
        check(old.finish()==ModelToolProtocol.Reply.Call(ModelToolProtocol.Tool.Calculator(listOf("2+2"))))
        val late=ModelToolProtocol.ResponseGate();val shown=late.accept("Answer "+raw)
        check("SPARK_TOOL" !in shown&&late.finish() is ModelToolProtocol.Reply.Invalid)
    }
    test("exact quote envelope from real weather clarification retains region and excludes wrong/old generic city"){
        val user=ChatMessage("user","Погода в Бузулуке")
        val prior=ChatMessage("assistant","Уточни город",awaitingWeatherCity=true,
            answerPassport=AnswerPassport(requestedModel="fixture"))
        val chosen=ChatMessage("user","Цитата из сообщения:\n> Бузулук, Оренбургская Область, Россия")
        val messages=listOf(user,prior,chosen)
        val intent=checkNotNull(ModelToolProtocol.weatherIntent(ModelToolProtocol.Tool.Weather("Бузулук",true),messages,""))
        check(intent.cityQuery=="Бузулук"&&intent.qualifiers==listOf("Оренбургская Область","Россия"))
        check(ModelToolProtocol.weatherIntent(ModelToolProtocol.Tool.Weather("Самара",true),messages,"")==null)
        check(ModelToolProtocol.weatherIntent(ModelToolProtocol.Tool.Weather("Бузулук",true),listOf(chosen),"")==null)
        val city=WeatherCity(80,"Бузулук","Оренбургская область","Россия",52.78,52.26,86000,"PPLA2","RU")
        val wrong=city.copy(id=81,region="Волгоградская область",population=120000)
        val forecast=WeatherForecast(city,100L,"2027-01-01T10:00",-1.0,-2.0,3,80.0,10.0,-4.0,1.0,5.0,"Asia/Yekaterinburg")
        var called=false
        val result=WeatherChatTool.resolve(intent,null,{check(it=="Бузулук");listOf(wrong,city)},{check(it.id==city.id);called=true;forecast})
        check(called&&result.card?.location?.contains("Оренбургская область")==true)
    }
    test("latest public query only, private carryover denied, phone time actual zone"){
        val ask="Какой сейчас турнир CS2?"
        val query="CS2 турнир декабрь 2026"
        check(ModelToolProtocol.searchQueries(ModelToolProtocol.Tool.Search(listOf(query)),ask,"")==listOf(query))
        check(ModelToolProtocol.searchQueries(ModelToolProtocol.Tool.Search(listOf("несвязанный предмет")),ask,"")==null)
        check(!ModelToolProtocol.noPrivateCarryover("CS2 PRIVATE_NOTE_ID",ask,listOf("PRIVATE_NOTE_ID")))
        check(ModelToolProtocol.noPrivateCarryover(query,ask,listOf("PRIVATE_NOTE_ID")))
        val clock=ModelToolProtocol.localClock(0,ZoneId.of("Asia/Yekaterinburg"))
        check("1970-01-01T05:00+05:00" in clock&&"Asia/Yekaterinburg" in clock)
    }
    test("explicit Agent local action bypasses paid selection, durable receipt survives Stop"){
        val profile=AgentProfile("00000000-0000-4000-8000-000000000001","00000000-0000-4000-8000-000000000002")
        val raw="Запомни: PRIVATE_NOTE_NEVER_TO_MODEL"
        val thread=ChatThread(id=profile.chatId,projectId=profile.projectId,draft=raw)
        val message=ChatMessage("user",raw)
        fun run(stop:Boolean=false):Pair<GenerationSnapshot,Int>{
            val req=GenerationRequest(thread,listOf(message),thread.title,true,ChatSettings(model="fixture",contextTokens=8192),
                cfg,null,true,"PRIVATE_MEMORY_NEVER_TO_MODEL",projectScope=thread.projectId,
                projectInstructions="PRIVATE_PROJECT_NEVER_TO_MODEL",memoryEndpoint=cfg.baseUrl,modelDirectedTools=true)
            val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
            val writes=mutableListOf<ChatThread>();var effects=0;var calls=0
            GenerationRunner.run(ledger,job,GenerationBackend(save={writes+=it},readImage={error("file")},committed={error("no full history sent")},
                stream={_,_,_,_->error("no ordinary model")},elapsedMillis={100L},
                planInfo={_,_,_,_,_,_->calls++;error("explicit local action cannot contact model")},
                agentAction={command,_,call,_->
                    check(writes.last().draft.isEmpty()&&writes.last().messages.last()==message&&ledger.snapshot(thread.id)?.committed==true)
                    check(command==AgentActionIntent.Remember("PRIVATE_NOTE_NEVER_TO_MODEL"));effects++
                    if(stop)call.cancel()
                    GenerationToolResult("Сохранил заметку.")
                }))
            check(calls==0)
            return checkNotNull(ledger.snapshot(thread.id)) to effects
        }
        val (ok,effects)=run(true)
        check(effects==1&&ok.committed&&ok.stopped&&ok.thread.messages.last().text=="Сохранил заметку.")
        val (normal,normalEffects)=run()
        check(normalEffects==1&&normal.committed&&normal.failure==null)
    }
    println("PASS $groups native/fallback and quote handling groups")
}
