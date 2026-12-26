package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.ZoneId
import kotlin.random.Random

private const val MODEL="deepseek-v4.1-flash-1214"
private const val EFFORT="high"
private const val ANSWER="The synthetic response is complete."
private val sentence="Тестовая реплика: A café, 한글, π, 🧪 и знак №. "
private fun message(role:String,text:String,i:Int,attachments:List<ChatAttachment> = emptyList())=
    ChatMessage(role,text,"fixture-$i",1L,attachments)
private fun history(size:Int,width:Int)=List(size){i->
    message(if(i%2==0)"user" else "assistant","#$i "+sentence.repeat(width),i)
}
private fun note(i:Int)=ChatAttachment("fixture-file-$i","sample-$i.txt","text/plain",128000,text=sentence.repeat(1200),truncated=true)
private fun image(i:Int)=ChatAttachment("fixture-img-id-$i","sample-$i.jpg","image/jpeg",1024,imagePath="fixture-image-$i")
private class Signature {
    private val d=MessageDigest.getInstance("SHA-256")
    // Length + exact UTF-16 code units, including unpaired surrogates.
    fun int(n:Int){for(shift in 24 downTo 0 step 8)d.update((n ushr shift).toByte())}
    fun text(s:String){int(s.length);for(c in s){d.update((c.code ushr 8).toByte());d.update(c.code.toByte())}}
    fun prepared(p:PreparedContext){
        int(p.estimatedTokens);int(p.droppedCount);int(if(p.latestTruncated)1 else 0);text(p.summary)
        int(p.messages.size)
        for(m in p.messages){
            text(m.role);text(m.text);text(m.id)
            int(m.attachments.size);for(a in m.attachments){text(a.id);text(a.imagePath);text(a.text)}
            int(m.webSources.size);int(m.generationProgress.size);text(m.researchPlan)
        }
    }
    fun result()=d.digest().joinToString(""){"%02x".format(it)}
}

private fun corpusDigest():String {
    val digest=Signature()
    val random=Random(370)
    val formats=listOf("abc ","ы№🧪é","${'\uD83D'}x${'\uDE00'} ","\u0080\u0800"," \t\n ","z")
    for(i in 0 until 360){
        val h=List(i%17){j->
            val role=listOf("user","assistant","user","assistant","system")[random.nextInt(5)]
            val mix=formats[random.nextInt(formats.size)]
            val attach=when((i+j)%9){1->listOf(image(j));4->List(5){image(j*5+it)};6->listOf(note(j));else->emptyList()}
            message(role,mix.repeat(random.nextInt(0,2000)),j,attach).copy(
                boundWebEvidence=j%3==0,researchPlan=if(j%7==0)"private control" else "")
        }
        val s=ChatSettings(model=MODEL,contextTokens=listOf(1,1024,1261,2048,4096,8192,65536,1_000_000,1_500_000)[i%9],
            systemPrompt=formats[i%formats.size].repeat(i*15),memoryEnabled=i%3!=0)
        val p=ContextBuilder.build(h,s,formats[(i+2)%formats.size].repeat(i*3))
        check(p.estimatedTokens==p.messages.sumOf(ContextBuilder::estimate))
        digest.prepared(p)
    }
    return digest.result()
}

private data class Case(val name:String,val messages:List<ChatMessage>,val settings:ChatSettings,val memory:String="",val mode:FrozenChatMode?=null)
private fun case(name:String,history:List<ChatMessage>,budget:Int,current:String="Reply in one sentence.",memory:String="",sys:String="Answer the current user." )=
    Case(name,history+message("user",current,history.size),ChatSettings(model=MODEL,contextTokens=budget,systemPrompt=sys,memoryEnabled=memory.isNotEmpty()),memory)
private fun percentiles(ns:List<Long>):JSONObject {
    val sorted=ns.sorted()
    fun at(percent:Int)=sorted[((sorted.size*percent+99)/100-1).coerceIn(sorted.indices)]/1000.0
    return JSONObject().put("p50_us",at(50)).put("p95_us",at(95)).put("samples",sorted.size)
}
private class FixtureHttp(url:URL):HttpURLConnection(url){
    val body=ByteArrayOutputStream()
    override fun connect(){}
    override fun disconnect(){}
    override fun usingProxy()=false
    override fun getResponseCode()=HTTP_OK
    override fun getContentType()="text/event-stream"
    override fun getOutputStream()=body
    override fun getInputStream()=ByteArrayInputStream((
        "data: {\"choices\":[{\"delta\":{\"content\":\""+ANSWER.substring(0,12)+"\"}}]}\n\n"+
        "data: {\"choices\":[{\"delta\":{\"content\":\""+ANSWER.substring(12)+"\"},\"finish_reason\":\"stop\"}],"+
        "\"usage\":{\"prompt_tokens\":123,\"completion_tokens\":7,\"prompt_tokens_details\":{\"cached_tokens\":0}}}\n\n"+
        "data: [DONE]\n\n").toByteArray())
}
private data class Run(val beforeTransport:Long,val visible:Long,val total:Long,val invariant:JSONObject)
private fun run(c:Case,probeWire:Boolean):Run{
    val user=c.messages.last()
    val chat=ChatThread(title="fixture",messages=c.messages.dropLast(1),draft=user.text,modeSelection=c.mode?.selection)
    val cfg=ApiConfig(ModelProvider.LACHUGA.baseUrl,"fixture-not-live")
    val req=GenerationRequest(chat,c.messages,chat.title,true,c.settings,cfg,EFFORT,false,c.memory,modeInstruction=c.mode,modelDirectedTools=false)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    var bodySha=""
    var bodyBytes=0
    var beforeTransport=0L;var visible=0L;var calls=0;var inBytes=0;var estimate=0;var saves=0
    val start=System.nanoTime()
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={saves++},committed={},readImage={error("unexpected image I/O")},
        localZone={ZoneId.of("UTC")},nowMillis={1760000000000L},elapsedMillis={System.nanoTime()/1_000_000},
        stream={_,_,_,_->error("unexpected fallback")},
        streamInfo={r,wire,sentEffort,call,onInfo,reply->
            beforeTransport=System.nanoTime()-start
            check(sentEffort==EFFORT&&r.settings.model==MODEL&&r.settings.contextTokens==c.settings.contextTokens)
            call.check();calls++
            c.mode?.let{mode->check(wire.first().role=="system"&&wire.first().text.startsWith(mode.prompt()))}
            fun consume(chunk:String){
                reply(chunk)
                if(visible==0L){
                    check(ledger.snapshot(chat.id)?.text==ANSWER.substring(0,12))
                    visible=System.nanoTime()-start
                }
            }
            if(probeWire){
                for(item in wire){
                    check(item.images.isEmpty()&&item.nativeCalls.isEmpty()&&item.toolCallId==null)
                    inBytes+=item.text.toByteArray().size
                    estimate+=ContextBuilder.estimate(message(item.role,item.text,0))
                }
                var connection:FixtureHttp?=null
                // Actual JSON serialization and SSE parsing, injected connection only.
                val usage=OpenAiTransport{url->check(connection==null);FixtureHttp(url).also{connection=it}}
                    .streamWithInfo(cfg,MODEL,wire,sentEffort,null,call,onInfo,::consume)
                val body=checkNotNull(connection).body.toByteArray()
                val encoded=JSONObject(String(body,Charsets.UTF_8))
                check(encoded.getString("model")==MODEL&&encoded.getString("reasoning_effort")==EFFORT)
                bodyBytes=body.size
                bodySha=MessageDigest.getInstance("SHA-256").digest(body).joinToString(""){"%02x".format(it)}
                usage
            }else{
                consume(ANSWER.substring(0,12))
                consume(ANSWER.substring(12))
                ApiUsage(123,7,0)
            }
        },generateImage={_,_,_->error("unexpected generation")}))
    val total=System.nanoTime()-start
    val state=checkNotNull(ledger.snapshot(chat.id))
    check(!state.busy&&state.failure==null&&state.text==ANSWER&&state.thread.messages.last().text==ANSWER)
    check(calls==1&&beforeTransport>0&&visible>=beforeTransport&&state.usage==ApiUsage(123,7,0))
    return Run(beforeTransport,visible,total,JSONObject().put("wire_sha256",bodySha).put("wire_json_bytes",bodyBytes).put("calls",calls)
        .put("input_utf8_bytes",inBytes).put("input_context_estimate",estimate).put("output_utf8_bytes",ANSWER.toByteArray().size)
        .put("mock_prompt_tokens",123).put("mock_output_tokens",7).put("saves",saves))
}
fun main(args:Array<String>){
    val skillSelection=ChatModeSelection("skill","8db28454-a280-4060-9649-e33554595eef")
    val skill=(1..120).map{FrozenChatMode(skillSelection, "Точный локальный навык 🧪 "+"a".repeat(it)+" — конец.")}
        .last{ContextBuilder.selectedInstructionFits(it.prompt(),1024)}
    val core=listOf(
        case("short",emptyList(),8192),
        case("long_kept",history(192,35),262144,memory="A bounded synthetic note."),
        case("near_budget_skill",history(12,5),1024,sys=sentence.repeat(20)).copy(mode=skill),
        case("low_budget_history",history(40,24)+message("assistant","older "+sentence.repeat(6400),40),4096,
            memory="A bounded synthetic note.",sys=sentence.repeat(3200)),
    )
    val heavy=core.last().copy(name="large_latest_truncated",messages=core.last().messages.dropLast(1)+
        message("user",sentence.repeat(7000),70,listOf(note(1),note(2),image(3))))
    val digest=corpusDigest()
    if(args.contains("--verify-only")){
        println(digest)
        return
    }
    val fixtures=core+heavy
    val cpu=java.lang.management.ManagementFactory.getThreadMXBean()
    check(cpu.isCurrentThreadCpuTimeSupported&&cpu.isThreadCpuTimeEnabled)
    val rows=JSONArray()
    for(c in fixtures){
        val useRunner=c!==heavy
        val prepResult=ContextBuilder.build(c.messages,c.settings,c.memory)
        val state=Signature().apply{prepared(prepResult)}.result()
        check(prepResult.latestTruncated!=useRunner)
        val wire=if(useRunner)run(c,true).invariant else JSONObject()
        repeat(if(useRunner)180 else 60){
            ContextBuilder.build(c.messages,c.settings,c.memory)
            if(useRunner)run(c,false)
        }
        val prep=ArrayList<Long>()
        val prepCpu=ArrayList<Long>()
        val send=ArrayList<Long>()
        val visible=ArrayList<Long>()
        val total=ArrayList<Long>()
        // Do not hash/copy wire or text in the timed path. The probe above checks it.
        repeat(121){
            val cpuStart=cpu.currentThreadCpuTime
            val start=System.nanoTime()
            val p=ContextBuilder.build(c.messages,c.settings,c.memory)
            prep+=System.nanoTime()-start
            prepCpu+=cpu.currentThreadCpuTime-cpuStart
            check(p.estimatedTokens==prepResult.estimatedTokens&&p.latestTruncated==prepResult.latestTruncated)
            if(useRunner){val r=run(c,false);send+=r.beforeTransport;visible+=r.visible;total+=r.total}
        }
        val row=JSONObject().put("case",c.name).put("context_sha256",state).put("wire",wire)
            .put("context_budget",c.settings.contextTokens).put("estimated_tokens",prepResult.estimatedTokens)
            .put("latest_truncated",prepResult.latestTruncated).put("dropped_count",prepResult.droppedCount)
            .put("context_build",percentiles(prep)).put("context_thread_cpu",percentiles(prepCpu))
        if(useRunner)row.put("to_transport",percentiles(send)).put("first_visible",percentiles(visible)).put("total",percentiles(total))
        rows.put(row)
    }
    println(JSONObject().put("corpus_sha256",digest).put("rows",rows))
}
