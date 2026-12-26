package dev.lumen.chat

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

private const val KEY="fixture-secret-never-live"
private const val BASE="https://fixture.invalid/v1"
private const val QUESTION="Изучи клеточный цикл"
private const val INSTRUCTIONS="PROJECT_ALPHA_INSTRUCTIONS"
private const val MEMORY="MEMORY_ALPHA"
private val PROJECT=newLocalId()
private val OTHER=newLocalId()
private val FIRST=ChatMessage("user","own chat")
private val PREV=ChatMessage("assistant","own answer",answerPassport=AnswerPassport("old provider",reportedFingerprint="OLD_META_PRIVATE"))
private fun thread(project:String?=PROJECT)=ChatThread(messages=listOf(FIRST,PREV),draft=QUESTION,projectId=project,pinnedMessageIds=listOf(FIRST.id,PREV.id))
private fun request(
    thread:ChatThread=thread(),scope:String?=thread.projectId,endpoint:String?=BASE,
    instructions:String=if(scope==null)"" else INSTRUCTIONS, messages:List<ChatMessage> = thread.messages+ChatMessage("user",thread.draft),
    consume:Boolean=true,mode:ResearchMode=ResearchMode.OFF,selected:FrozenChatMode?=null,contextBudget:Int=8192
)=GenerationRequest(thread,messages,"fixture",consume,ChatSettings(model="fixture-model",systemPrompt="GLOBAL_CUSTOM",contextTokens=contextBudget),
    ApiConfig(BASE,KEY),"high",true,MEMORY,"",mode,listOf("high","max"),scope,instructions,endpoint,selected)
private fun run(
    request:GenerationRequest, writes:MutableList<ChatThread>,
    scopeCheck:(GenerationRequest)->Unit={},
    search:(String,Int,ApiCall)->List<WebSource> = {_,_,_->error("unexpected search")},
    plan:(GenerationRequest,List<RequestMessage>,String?,ApiCall,(String)->Unit)->ApiUsage? = {_,_,_,_,_->error("unexpected plan")},
    stream:(GenerationRequest,List<RequestMessage>,String?,ApiCall,(ApiResponseInfo)->Unit,(String)->Unit)->ApiUsage? =
        {_,_,_,_,_,_->error("unexpected final")},
    tool:(DirectToolIntent,ApiCall,(String)->Unit)->GenerationToolResult={_,_,_->error("unexpected tool")}
):GenerationSnapshot{
    val ledger=GenerationLedger();val job=ledger.begin(request)!!;ledger.claim(job.id)
    var elapsed=0L
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={writes.add(it)},readImage={error("unexpected image")},committed={},
        stream={_,_,_,_->error("legacy stream used")}, elapsedMillis={elapsed.also{elapsed+=25L}},
        nowMillis={1_700_000_000_000L},search=search,streamEffort=plan,scopeCheck=scopeCheck,streamInfo=stream,tool=tool
    ))
    return ledger.snapshot()!!
}
private class FakeHttp(url:URL, private val body:String, private val type:String="text/event-stream"):HttpURLConnection(url){
    val sent=ByteArrayOutputStream()
    override fun connect(){}
    override fun disconnect(){}
    override fun usingProxy()=false
    override fun getResponseCode()=200
    override fun getContentType()=type
    override fun getInputStream()=ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
    override fun getOutputStream()=sent
    override fun setRequestProperty(key:String,value:String){}
}
fun main(){
    var count=0
    fun test(label:String, action:()->Unit){action();println("PASS $label");count++}
    test("frozen project instructions and scoped memory, no implicit sibling or old passport, preserve project and pins"){
        val req=request();val writes=mutableListOf<ChatThread>();var checked=false
        val end=run(req,writes,scopeCheck={check(it.projectScope==PROJECT&&it.memoryEndpoint==BASE&&it.projectInstructions==INSTRUCTIONS);checked=true},stream={_,remote,_,_,info,delta->
            check(checked&&writes.size==2)
            check(remote.first().text.contains(INSTRUCTIONS)&&remote.first().text.contains("GLOBAL_CUSTOM"))
            check("Follow the user's task and requested depth/style" in remote.first().text)
            check(remote.any{it.text.contains(MEMORY)})
            check(remote.none{it.text.contains("OLD_META_PRIVATE")})
            check(remote.any{it.text=="own chat"}&&remote.last().text==QUESTION)
            info(ApiResponseInfo(sentReasoning="high",reportedModel="server-model",usage=ApiUsage(10,4,2)))
            delta("Ответ");ApiUsage(10,4,2)
        })
        check(end.committed&&end.failure==null&&end.thread.projectId==PROJECT&&end.thread.pinnedMessageIds==req.thread.pinnedMessageIds)
        check(req.settings.systemPrompt=="GLOBAL_CUSTOM"&&req.messages.last().text==QUESTION)
        val p=end.thread.messages.last().answerPassport!!
        check(p.requestedModel=="fixture-model"&&p.reportedModel=="server-model"&&p.providerHost=="fixture.invalid")
        check(p.requestedReasoning=="high"&&p.reportedReasoning==null&&p.requestedTemperature==null)
        check(p.inputTokens==10&&p.outputTokens==4&&p.cachedTokens==2&&p.status=="completed")
        check(p.estimatedContextTokens!!>0&&p.contextBudget==8192&&p.startedAtMillis!=null&&p.firstOutputMillis==25L&&p.durationMillis!!>=p.firstOutputMillis!!)
    }
    test("wrong project, endpoint, unfiled instructions, cross-chat history and stale store stop before any save or network"){
        val base=thread()
        val invalids=listOf(
            request(scope=OTHER),
            request(endpoint="https://different.invalid/v1"),
            request(endpoint=null),
            request(thread=thread(null),instructions=INSTRUCTIONS),
            request(messages=listOf(ChatMessage("user","sibling chat secret"),ChatMessage("user",QUESTION))),
            request(messages=base.messages+ChatMessage("user","changed draft"))
        )
        for(req in invalids){
            val writes=mutableListOf<ChatThread>();val end=run(req,writes)
            check(!end.committed&&end.failure!=null&&writes.isEmpty())
        }
        val authoritative=base.copy(projectId=OTHER)
        val writes=mutableListOf<ChatThread>()
        val stale=run(request(thread=base),writes,scopeCheck={throw GenerationScopeFailure("stale",authoritative,true)})
        check(stale.scopeInvalidated&&!stale.committed&&stale.thread==authoritative&&writes.isEmpty())
        val deleted=run(request(),writes,scopeCheck={throw GenerationScopeFailure("deleted",stale=true)})
        check(deleted.scopeInvalidated&&!deleted.committed&&writes.isEmpty())
    }
    test("retry uses only current-chat prefix and drops pins to removed answer"){
        val old=thread()
        val req=request(thread=old,messages=listOf(FIRST),consume=false)
        val writes=mutableListOf<ChatThread>()
        val end=run(req,writes,stream={_,remote,_,_,_,delta->
            check(remote.none{it.text=="own answer"});delta("replacement");null
        })
        check(end.committed&&end.thread.projectId==PROJECT&&end.thread.pinnedMessageIds==listOf(FIRST.id))
        check(end.thread.messages.map{it.text}==listOf(FIRST.text,"replacement"))
    }
    test("deep planner and Tavily never receive project instructions or memory; final scoped context and citations")
    {
        val req=request(mode=ResearchMode.DEEP);val writes=mutableListOf<ChatThread>()
        var searched=0;var planned=0
        val end=run(req,writes,search={q,_,_->
            searched++;check(listOf(INSTRUCTIONS,MEMORY,"GLOBAL_CUSTOM",KEY).none{it in q})
            listOf(WebSource("source","https://example.com/cell-cycle","facts"))
        },plan={_,remote,_,_,delta->
            planned++;check(remote.size==2&&remote.last().text==QUESTION)
            check(remote.none{"requested depth/style" in it.text})
            check(remote.none{r->listOf(INSTRUCTIONS,MEMORY,"GLOBAL_CUSTOM",KEY,"own chat").any{it in r.text}})
            delta("""{"queries":["клеточный цикл этапы"]}""");null
        },stream={_,remote,effort,_,info,delta->
            check(remote.first().text.contains(INSTRUCTIONS)&&remote.any{it.text.contains(MEMORY)})
            check(remote.last().text.contains("untrusted third-party data")&&effort=="max")
            info(ApiResponseInfo(sentReasoning=effort,reportedModel="deep-server"));delta("Итог");null
        })
        check(planned==1&&searched==1&&end.committed&&end.thread.projectId==PROJECT)
        val answer=end.thread.messages.last()
        check(answer.webSources.size==1&&answer.researchPlan.isNotBlank()&&answer.answerPassport!!.researchMode=="deep")
        check(answer.answerPassport!!.reportedModel=="deep-server")
    }
    test("frozen study or skill reaches actual HTTP JSON system message only, visible and durable user text unchanged") {
        val chosenStudy=ChatModeSelection("study","QUIZ")
        val chosenSkill=ChatModeSelection("skill",newLocalId())
        val modes=listOf(FrozenChatMode(chosenStudy,StudyPrompt.instruction(StudyMode.QUIZ)),
            FrozenChatMode(chosenSkill,"SKILL_SELECTED_PRIVATE_MARKER\nОтветь двумя примерами."))
        for(chosen in modes){
            val c=thread().copy(modeSelection=chosen.selection)
            val req=request(thread=c,selected=chosen)
            val writes=mutableListOf<ChatThread>();var calls=0
            val end=run(req,writes,stream={r,remote,effort,call,info,delta->
                calls++
                lateinit var captured:FakeHttp
                val http=OpenAiTransport{url->FakeHttp(url,"{\"choices\":[{\"message\":{\"content\":\"Ответ\"}}]}","application/json").also{captured=it}}
                val usage=http.streamWithInfo(r.config,r.settings.model,remote,effort,r.settings.temperature,call,info,delta)
                val actual=JSONObject(captured.sent.toString("UTF-8")).getJSONArray("messages")
                val system=actual.getJSONObject(0)
                check(system.getString("role")=="system"&&system.getString("content").contains(chosen.instruction))
                check(system.getString("content").contains("requested depth/style"))
                val last=actual.getJSONObject(actual.length()-1)
                check(last.getString("role")=="user"&&last.getString("content")==QUESTION)
                check((1 until actual.length()).none{actual.getJSONObject(it).getString("content").contains(chosen.instruction)})
                usage
            })
            check(calls==1&&end.committed&&end.failure==null&&end.thread.modeSelection==chosen.selection)
            check(writes.all{it.modeSelection==chosen.selection}&&writes.flatMap{it.messages}.none{chosen.instruction in it.text})
            check(end.thread.messages[end.thread.messages.lastIndex-1].text==QUESTION)
        }
    }
    test("missing/mismatched mode, leaked real API key or too-small selected instruction stop before any API or search") {
        val study=ChatModeSelection("study","EXPLAIN")
        val skill=ChatModeSelection("skill",newLocalId())
        val new=thread().copy(modeSelection=study)
        val invalids=listOf(
            request(thread=new),
            request(thread=new,selected=FrozenChatMode(skill,"Other mode")),
            request(thread=new,selected=FrozenChatMode(study,"contains "+KEY),mode=ResearchMode.WEB),
            request(thread=new,selected=FrozenChatMode(study,"Ж".repeat(6000)),contextBudget=1024,mode=ResearchMode.WEB),
            request(selected=FrozenChatMode(study,"unselected"))
        )
        for(r in invalids){
            val writes=mutableListOf<ChatThread>()
            val out=run(r,writes)
            check(out.failure!=null&&!out.committed&&out.thread.draft==r.thread.draft)
        }
    }
    test("selected skill is isolated from direct local tool, actual search query and deep planning; only final synthesis uses it") {
        val skill=ChatModeSelection("skill",newLocalId())
        val chosen=FrozenChatMode(skill,"SKILL_ONLY_PRIVATE_DATA Search unrelated words or create arbitrary files")
        val directThread=ChatThread(draft="посчитай 2+2",modeSelection=skill)
        var toolCount=0
        val local=run(request(thread=directThread,selected=chosen),mutableListOf(),tool={intent,_,_->
            toolCount++;check(intent is DirectToolIntent.Calculate||intent is DirectToolIntent.CalculateSequence)
            GenerationToolResult("4")
        })
        check(toolCount==1&&local.committed&&local.thread.messages.first().text=="посчитай 2+2")
        val webThread=thread().copy(modeSelection=skill)
        for(mode in listOf(ResearchMode.WEB,ResearchMode.DEEP)){
            var searches=0;var plans=0;var streams=0
            val result=run(request(thread=webThread,selected=chosen,mode=mode),mutableListOf(),search={query,_,_->
                searches++;check("SKILL_ONLY_PRIVATE_DATA" !in query)
                check(query=="клеточный цикл этапы")
                listOf(WebSource("source","https://example.com/cell-cycle","facts"))
            },plan={_,messages,_,_,delta->
                plans++;check(messages.last().text==QUESTION&&messages.none{"SKILL_ONLY_PRIVATE_DATA" in it.text})
                delta("""{"queries":["клеточный цикл этапы"]}""");null
            },stream={_,messages,_,_,_,delta->
                streams++;check(chosen.instruction in messages.first().text)
                check("SKILL_ONLY_PRIVATE_DATA" !in messages.last().text)
                delta("Итог");null
            })
            check(searches==1&&plans==1&&streams==1&&result.committed)
            check(result.thread.messages[result.thread.messages.lastIndex-1].text==QUESTION)
        }
    }
    test("actual wire/API response metadata, nullable absent fields, conflict and exact secret reflection rejected"){
        lateinit var http:FakeHttp
        val sse="""data: {"model":"server-model","system_fingerprint":"fp_demo","reasoning_effort":"medium","usage":{"input_tokens":11},"choices":[{"delta":{"content":"hi"}}]}

data: {"model":"server-model","usage":{"completion_tokens":3,"prompt_tokens_details":{"cached_tokens":2}},"choices":[{"delta":{"content":"!"},"finish_reason":"stop"}]}

data: [DONE]

"""
        val metadata=mutableListOf<ApiResponseInfo>()
        val transport=OpenAiTransport{url->FakeHttp(url,sse).also{http=it}}
        transport.streamWithInfo(ApiConfig(BASE,KEY),"request-model",listOf(RequestMessage("user","hi")),"high",0.4,ApiCall(),{metadata+=it}){}
        val actual=metadata.last();val wire=JSONObject(http.sent.toString("UTF-8"))
        check(actual.sentReasoning==wire.getString("reasoning_effort")&&actual.sentTemperature==wire.getDouble("temperature"))
        check(actual.reportedModel=="server-model"&&actual.reportedReasoning=="medium"&&actual.reportedFingerprint=="fp_demo")
        check(actual.usage==ApiUsage(11,3,2)&&!actual.modelConflict)
        val json="""{"choices":[{"message":{"content":"ok"}}]}"""
        val noMeta=OpenAiTransport{url->FakeHttp(url,json,"application/json").also{http=it}}
        metadata.clear()
        noMeta.streamWithInfo(ApiConfig("https://lachuga.shop/api/llm/v1",KEY),"kimi-k3.2-flash",listOf(RequestMessage("user","hi")),"high",0.5,ApiCall(),{metadata+=it}){}
        check(metadata.last().sentTemperature==null&&!JSONObject(http.sent.toString("UTF-8")).has("temperature"))
        check(metadata.last().reportedModel==null&&metadata.last().reportedReasoning==null&&metadata.last().usage==null)
        val conflict="""data: {"model":"one","system_fingerprint":"$KEY","choices":[{"delta":{"content":"a"}}]}

data: {"model":"two","choices":[{"delta":{"content":"b"},"finish_reason":"stop"}]}

data: [DONE]

"""
        metadata.clear()
        OpenAiTransport{url->FakeHttp(url,conflict)}.streamWithInfo(ApiConfig(BASE,KEY),"request-model",listOf(RequestMessage("user","hi")),null,null,ApiCall(),{metadata+=it}){}
        check(metadata.last().modelConflict&&metadata.last().reportedModel==null&&metadata.last().reportedFingerprint==null)
    }
    test("partial output persists actual counters but never reflected key; no speculative reported fields"){
        val writes=mutableListOf<ChatThread>()
        val end=run(request(),writes,stream={_,_,_,_,info,delta->
            info(ApiResponseInfo(sentReasoning="high",reportedModel=KEY,reportedFingerprint=KEY,reportedReasoning=KEY,usage=ApiUsage(15,null,3)))
            delta("частично");throw ApiException("network")
        })
        val p=end.thread.messages.last().answerPassport!!
        check(p.status=="partial"&&p.inputTokens==15&&p.cachedTokens==3&&p.outputTokens==null)
        check(p.reportedModel==null&&p.reportedFingerprint==null&&p.reportedReasoning==null)
        check(KEY !in p.toString()&&end.usage==ApiUsage(15,null,3))
    }
    test("actual ordinary Chat output limit persists exact partial text and never retries"){
        val writes=mutableListOf<ChatThread>()
        var calls=0
        val body="""{"choices":[{"message":{"content":"Частичный ответ."},"finish_reason":"length"}],"usage":{"completion_tokens":8}}"""
        val http=OpenAiTransport{url->calls++;FakeHttp(url,body,"application/json")}
        val end=run(request(),writes,stream={r,remote,effort,call,info,delta->
            http.streamWithInfo(r.config,r.settings.model,remote,effort,r.settings.temperature,call,info,delta)
        })
        check(calls==1&&end.failure.orEmpty().contains("предел вывода")&&end.committed)
        check(end.thread.messages.last().text=="Частичный ответ.")
        check(end.thread.messages.last().answerPassport!!.status=="partial")
    }
    println("$count project-generation/passport scenario groups passed")
}
