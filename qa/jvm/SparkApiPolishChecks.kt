package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.file.Files

private val CONFIG=ApiConfig("https://fixture.invalid/v1","fixture-not-a-key")
private val one=WebSource("Огромный заголовок о результатах соревнования", "https://www.championat.com/news/a","Выдержка первого источника",1234)
private val two=WebSource("Другой длинный заголовок", "https://championat.com/news/b","Выдержка второго источника",1234)
private val three=WebSource("Long", "https://very.long.subdomain-with-extra-letters.example.com/facts","Long source",1234)
private val mark=WebCitationEvidence.marker(one)
private val missing="[[src:ffffffffffffffff]]"
private val tick=0x60.toChar().toString()

private fun citationsCompactAnchored(){
    val sources=WebCitationEvidence.bindings(listOf(one,two,three))
    val labels=sources.mapValues{WebCitationEvidence.label(it.value,sources)}
    check(labels[WebCitationEvidence.id(one)]=="championat.com·1")
    check(labels[WebCitationEvidence.id(two)]=="championat.com·2")
    check(labels[WebCitationEvidence.id(three)]!!.length<=26)
    val raw="🙂 Факт $mark и **второй "+WebCitationEvidence.marker(two)+"**.\n\n"+
        tick+mark+tick+"\n\n"+tick.repeat(3)+"txt\n"+mark+"\n"+tick.repeat(3)+"\n\nКонец $mark. Неизвестен $missing. Буквально ‹championat.com·1›."
    val p=CitationPresentation.markdown(raw,labels,false)
    check(p.used.toList()==listOf(WebCitationEvidence.id(one),WebCitationEvidence.id(two)))
    check(p.links.map{it.id}==listOf(WebCitationEvidence.id(one),WebCitationEvidence.id(two),WebCitationEvidence.id(one)))
    for(link in p.links)check(p.text.substring(link.start,link.end)=="‹"+labels.getValue(link.id)+"›")
    check((tick+mark+tick) in p.text&&(tick.repeat(3)+"txt\n"+mark+"\n"+tick.repeat(3)) in p.text&&"‹источник недоступен›" in p.text)
    check(p.links.none{it.start==p.text.lastIndexOf("‹championat.com·1›")})
    check(CitationPresentation.prose(raw,emptyMap()).text==raw)
    val orphan=CitationPresentation.prose("Указан $mark, код "+tick+mark+tick,emptyMap(),projectUnknown=true)
    check(orphan.links.isEmpty()&&orphan.used.isEmpty()&&orphan.text=="Указан ‹источник недоступен›, код "+tick+mark+tick)
    val streaming=CitationPresentation.prose("Часть $mark и "+mark.take(11),labels,streaming=true)
    check(streaming.links.single().id==WebCitationEvidence.id(one)&&!streaming.text.contains(mark.take(11)))
    val noBinding=StreamPresentation.parse("Факт $mark и [1]").text
    check("‹источник недоступен›" in noBinding&&"[1]" in noBinding)
    check(StreamPresentation.parse("Факт "+mark.take(11)).text=="Факт ")
    check(mark in StreamPresentation.parse(mark,sourceOnly=true).text)
    check(CitationPresentation.prose("Факт "+mark.take(11),emptyMap(),projectUnknown=true).text=="Факт ‹источник недоступен›")
    check(CitationPresentation.prose("Факт [[",emptyMap(),projectUnknown=true).text=="Факт [[")
    val literal="https://example.org/"+mark.take(11)
    check(CitationPresentation.prose(literal,emptyMap(),projectUnknown=true).text==literal)
    println("PASS 1 compact labels, exact links, preserved literal/code/fence text, orphan and partial tags")
}

private class MockHttp(url:URL,private val body:()->InputStream,private val mime:String):HttpURLConnection(url){
    val posted=ByteArrayOutputStream()
    var detached=false
    override fun connect(){}
    override fun disconnect(){detached=true}
    override fun usingProxy()=false
    override fun getResponseCode()=200
    override fun getContentType()=mime
    override fun getInputStream()=body()
    override fun getOutputStream()=posted
    override fun setRequestProperty(key:String,value:String){}
}

private fun transportTimeoutAndNoReplay(){
    var calls=0
    lateinit var http:MockHttp
    var body:()->InputStream={ByteArrayInputStream("""{"choices":[{"message":{"content":"ok"},"finish_reason":"stop"}]}""".toByteArray())}
    val transport=OpenAiTransport{url->calls++;MockHttp(url,body,"application/json").also{http=it}}
    transport.streamWithInfo(CONFIG,"fixture",listOf(RequestMessage("user","task")),null,null,ApiCall(),{}){}
    check(http.readTimeout==180_000&&http.detached&&calls==1)
    transport.streamWithInfo(CONFIG,"fixture",listOf(RequestMessage("user","task")),"high",null,ApiCall(),{}){}
    check(http.readTimeout==540_000&&http.detached&&calls==2)
    val defs=ModelToolProtocol.definitions(true,true,false,false)
    transport.streamNative(CONFIG,"fixture",listOf(RequestMessage("user","task")),"xhigh",null,ApiCall(),NativeToolMode(defs),{},{}){}
    check(http.readTimeout==540_000&&http.detached&&calls==3)
    body={throw SocketTimeoutException("fixture timeout")}
    val e=runCatching{transport.streamWithInfo(CONFIG,"fixture",listOf(RequestMessage("user","task")),"high",null,ApiCall(),{}){}}.exceptionOrNull()
    check(e is ApiException&&e.interruption==ApiInterruption.IDLE_TIMEOUT&&calls==4&&http.detached)
    println("PASS 2 high/native idle budget extends; default stays responsive; timeout never replays")
    body={ByteArrayInputStream("""{"choices":[{"message":{"content":"partial"},"finish_reason":" LENGTH "}]}""".toByteArray())}
    val seen=mutableListOf<ApiResponseInfo>()
    transport.streamWithInfo(CONFIG,"fixture",listOf(RequestMessage("user","task")),"high",null,ApiCall(),{seen.add(it)}){}
    check(seen.last().outputTruncated)
    println("PASS 3 normalized provider output truncation")
}

private fun selectedModeFits(){
    val selection=ChatModeSelection("skill",newLocalId())
    val chosen=(1..500).map{FrozenChatMode(selection,"Mode-"+"a".repeat(it)+"-must-not-cut")}
        .filter{ContextBuilder.selectedInstructionFits(it.prompt(),1024)}.last()
    val thread=ChatThread(draft="Объясни материал без инструментов",modeSelection=selection)
    val request=GenerationRequest(thread,listOf(ChatMessage("user",thread.draft)),thread.title,true,
        ChatSettings(model="fixture",contextTokens=1024),CONFIG,"high",true,"",
        modeInstruction=chosen,modelDirectedTools=true)
    var calls=0
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={},readImage={error("image")},committed={},
        stream={_,_,_,_->error("legacy")},elapsedMillis={0L},
        streamInfo={_,wire,_,_,_,delta->
            calls++
            check(wire.first().role=="system"&&wire.first().text.startsWith(chosen.prompt())){
                "Selected mode was clipped before wire"
            }
            delta("Ответ");null
        }
    ))
    check(calls==1&&ledger.snapshot()?.failure==null)
    println("PASS 4 selected skill reaches wire completely under a near-boundary context budget")
}

private data class FileRun(val snapshot:GenerationSnapshot,val plans:Int,val searches:Int,val writes:Int,val rounds:Int,val cleaned:Int)
private fun fileRun(ctx:Context,mode:ResearchMode=ResearchMode.WEB,text:String="Создай TXT файл о клеточном цикле",response:String="Проверяемый факт $mark",cancel:Boolean=false,history:List<ChatMessage> = emptyList()):FileRun{
    val store=ChatStore(ctx)
    val thread=ChatThread(draft=text,messages=history)
    val req=GenerationRequest(thread,history+ChatMessage("user",text),thread.title,true,
        ChatSettings(model="fixture",contextTokens=8192),CONFIG,"high",true,"",researchMode=mode,modelDirectedTools=true,supportsNativeTools=true)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    var plans=0;var searches=0;var writes=0;var rounds=0;var cleaned=0
    GenerationRunner.run(ledger,job,GenerationBackend(
        save=store::saveChat,readImage={error("image")},committed={},
        stream={_,_,_,_->error("legacy")},elapsedMillis={0L},
        planInfo={_,wire,_,_,_,delta->
            plans++;check(wire.size==2&&wire.last().text==text)
            delta("""{"queries":["клеточный цикл этапы"]}""");null
        },
        search={q,_,_->searches++;check(q=="клеточный цикл этапы");listOf(one)},
        streamInfo={_,wire,_,_,_,delta->
            rounds++;val wireText=wire.joinToString("\n"){it.text}
            if(mode==ResearchMode.WEB||"интернете" in text){
                check("untrusted third-party data" in wireText&&mark in wireText)
                check("Spark adds the validated source URLs locally" in wireText)
                check("\"citation\":\"$mark\"" in wireText)
            }else check("untrusted third-party data" !in wireText)
            delta(JSONObject().put("kind","file").put("name","facts.txt").put("content",response).toString());null
        },
        nativeStream={_,_,_,_,_,_,_,_->error("unexpected native extra call")},
        createArtifact={draft->
            writes++
            ChatArtifact.create(ctx,draft).also{if(cancel)job.call.cancel()}
        },
        discardArtifact={artifact->cleaned++;ChatArtifact.discard(ctx,artifact)}
    ))
    val end=checkNotNull(ledger.snapshot(thread.id))
    val reopened=store.getChat(thread.id) ?: error("No user turn")
    check(reopened.messages.map{it.id to it.text}==end.thread.messages.map{it.id to it.text}){"Durable turn differs, failure="+end.failure}
    check(reopened.messages.last().webSources.map{it.url}==end.thread.messages.last().webSources.map{it.url})
    check(reopened.messages.last().generatedChatArtifacts()==end.thread.messages.last().generatedChatArtifacts())
    return FileRun(end,plans,searches,writes,rounds,cleaned)
}
private fun files(){
    val dir=Files.createTempDirectory("spark-api-polish").toFile()
    try{
        val ctx=Context(File(dir,"files").apply{mkdirs()},File(dir,"cache").apply{mkdirs()},object:ContentResolver(){
            override fun getType(uri:Uri):String?=null
            override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
            override fun openInputStream(uri:Uri):InputStream?=null
        })
        val web=fileRun(ctx)
        check(web.plans==1&&web.searches==1&&web.rounds==1&&web.writes==1&&web.snapshot.failure==null){"Single WEB failed: "+web.snapshot.failure+"; "+listOf(web.plans,web.searches,web.rounds,web.writes)}
        val reply=web.snapshot.thread.messages.last()
        val record=reply.generatedChatArtifacts().single()
        check(reply.webSources.map{it.url}==listOf(one.url)&&!reply.boundWebEvidence)
        check(one.url in record.content&&"‹1›" in record.content&&mark !in record.content)
        check(ChatArtifact.materialize(ctx,record).file.readText().contains(one.url))
        println("PASS 5 one file with WEB gets exact selected evidence appendix, durable source, two model calls")
        val fake=fileRun(ctx,response="Ложный $missing https://not-retrieved.example.org/article")
        check(fake.writes==0&&fake.snapshot.failure!=null&&fake.snapshot.thread.messages.none{it.hasGeneratedChatArtifacts()})
        println("PASS 6 fabricated URLs or tags never reach single-file writer")
        val auto=fileRun(ctx,mode=ResearchMode.OFF,text="Создай TXT файл о клеточном цикле, поищи в интернете")
        check(auto.plans==1&&auto.searches==1&&auto.rounds==1&&auto.writes==1&&auto.snapshot.failure==null)
        val offline=fileRun(ctx,mode=ResearchMode.OFF,response="Нормальный локальный документ")
        check(offline.plans==0&&offline.searches==0&&offline.rounds==1&&offline.writes==1&&offline.snapshot.failure==null)
        val bibUrl="https://example.org/my-bibliography"
        val bib=fileRun(ctx,mode=ResearchMode.OFF,text="Создай TXT файл со ссылкой $bibUrl",response="Литература: $bibUrl")
        check(bib.plans==0&&bib.searches==0&&bib.writes==1&&bib.snapshot.failure==null)
        check(bibUrl in bib.snapshot.thread.messages.last().generatedChatArtifacts().single().content)
        val pending=listOf(
            ChatMessage("user","Сделай TXT из моего документа",attachments=listOf(ChatAttachment(newLocalId(),"notes.txt","text/plain",44,"PRIVATE MATERIAL"))),
            ChatMessage("assistant","Уточни тему?",awaitingArtifactFormat="txt",answerPassport=AnswerPassport("fixture",researchMode="web"))
        )
        val resume=fileRun(ctx,mode=ResearchMode.OFF,text="Клеточный цикл",history=pending)
        check(resume.plans==0&&resume.searches==0&&resume.rounds==0&&resume.writes==0&&resume.snapshot.failure!=null)
        val localPending=pending.dropLast(1)+pending.last().copy(answerPassport=AnswerPassport("fixture",researchMode="off"))
        val localResume=fileRun(ctx,mode=ResearchMode.OFF,text="Клеточный цикл",history=localPending,response="Локальный текст.")
        check(localResume.plans==0&&localResume.searches==0&&localResume.rounds==1&&localResume.writes==1)
        println("PASS 7 explicit web file auto-plans; ordinary file preserves user bibliography, private inherited request never auto-searches")
        val cancelled=fileRun(ctx,cancel=true)
        check(cancelled.writes==1&&cancelled.cleaned==1&&cancelled.snapshot.stopped&&cancelled.snapshot.thread.messages.none{it.hasGeneratedChatArtifacts()})
        println("PASS 8 cancelled writer stages and rolls back a single uncommitted file")
    }finally{dir.deleteRecursively()}
}

private fun alarmContextGuard(){
    val dir=Files.createTempDirectory("spark-alarm-context").toFile()
    val profile=try{
        val ctx=Context(dir,dir,object:ContentResolver(){
            override fun getType(uri:Uri):String?=null
            override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
            override fun openInputStream(uri:Uri):InputStream?=null
        })
        ChatStore(ctx).getOrCreateAgentProfile()
    }finally{dir.deleteRecursively()}
    val original=ChatMessage("user","Поставь будильник в 11:00")
    val receipt=SparkAlarmReceipt(newLocalId(),11,0,emptyList(),1_800_000_000_000L,"UTC")
    val answer=ChatMessage("assistant","Будильник включён",alarmReceipt=receipt)
    val latest=ChatMessage("user","Отмени его")
    val history=listOf(original,answer)
    val chain=history+latest
    fun run(consume:Boolean,authorize:Boolean):Triple<GenerationSnapshot,Int,Int>{
        val thread=ChatThread(id=profile.chatId,projectId=profile.projectId,
            messages=if(consume)history else chain+ChatMessage("assistant","Старый ответ"),
            draft=if(consume)latest.text else "")
        val req=GenerationRequest(thread,chain,thread.title,consume,
            ChatSettings(model="fixture",contextTokens=8192),CONFIG,"high",true,"",
            projectScope=profile.projectId,memoryEndpoint=CONFIG.baseUrl,modelDirectedTools=true)
        val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        var saves=0;var actions=0
        GenerationRunner.run(ledger,job,GenerationBackend(
            save={saves++},readImage={error("image")},committed={},
            stream={_,_,_,_->error("Unexpected provider replay")},elapsedMillis={0L},
            localActionAuthorization={if(authorize)"alarm" else null},
            localAuthorizedAction={name,r,_,_->
                actions++
                val cmd=AgentAlarmIntent.resolve(r.thread,r.messages) as AgentAlarmIntent.Command.CancelReceipt
                check(name=="alarm"&&cmd.receipt==receipt&&cmd.registrationTurnId==original.id)
                GenerationToolResult("Будильник выключен.")
            }
        ))
        return Triple(checkNotNull(ledger.snapshot(thread.id)),saves,actions)
    }
    val actual=run(true,true)
    check(actual.third==1&&actual.first.failure==null&&actual.first.thread.messages.last().alarmReceipt==null)
    val historical=run(false,true)
    check(historical.second==0&&historical.third==0&&historical.first.failure!=null)
    val unauthorized=run(true,false)
    check(unauthorized.third==0&&unauthorized.first.failure!=null)
    println("PASS 8b contextual alarm is local-only; historical replay and failed authorization do not execute")
}

fun main(){
    citationsCompactAnchored()
    transportTimeoutAndNoReplay()
    selectedModeFits()
    files()
    alarmContextGuard()
}
