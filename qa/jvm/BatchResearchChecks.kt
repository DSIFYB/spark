package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject

private object ResearchNoResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("Unexpected content resolver access")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("Unexpected content resolver access")
    override fun openInputStream(uri:Uri):InputStream?=error("Unexpected content resolver access")
}

private const val KEY="fixture-secret-not-a-real-key"
private const val plain="Сделай DOCX, TXT и MD об актуальных новостях по Ориону."
private const val explicit="Сделай DOCX, TXT и MD по Ориону, поищи в интернете."
private const val actualQuery="Орион новости космоса"
private const val attachmentText="ATTACHMENT_ONLY: original uploaded sample"
private val attachment=ChatAttachment(newLocalId(),"input.txt","text/plain",44,attachmentText)
private val selected=listOf(
    WebSource("NASA Orion","https://www.nasa.gov/orion/?mission=2&language=en","Public mission excerpt",1234L),
    WebSource("ESA Orion","https://www.esa.int/Orion","Public European module excerpt",1235L)
)
private val cites=selected.map(WebCitationEvidence::marker)
private fun output(mark:String=cites[0],txtMark:String=cites[1],mdMark:String="")=
    JSONObject().put("kind","files").put("files",JSONArray(listOf(
        JSONObject().put("name","report.docx").put("content","# Орион\n\nВыдержка миссии. "+mark+"\n\nТочный индекс: A[4]"),
        JSONObject().put("name","facts.txt").put("content","Европейский модуль. "+txtMark),
        JSONObject().put("name","note.md").put("content","# Заметка\n\nОтдельная заметка "+mdMark)
    ))).toString()

private data class ResearchRun(val snapshot:GenerationSnapshot,val plans:Int,val searches:Int,val synthesis:Int,val writes:Int)
private fun runBatch(
    ctx:Context, text:String=plain, mode:ResearchMode=ResearchMode.OFF, attach:Boolean=false,
    provider:String="ok", generation:String="ok", payload:String=output(), consume:Boolean=true
):ResearchRun{
    val store=ChatStore(ctx)
    val thread=store.newChat().copy(title="Review",draft=text,draftAttachments=if(attach)listOf(attachment)else emptyList(),
        messages=listOf(ChatMessage("user","OLD_PRIVATE_CHAT"),ChatMessage("assistant","Older response")))
    store.saveChat(thread)
    val messages=thread.messages+ChatMessage("user",text,attachments=thread.draftAttachments)
    val req=GenerationRequest(thread,messages,thread.title,consume,
        ChatSettings(model="fixture-model",systemPrompt="CUSTOM_SYSTEM_CONTEXT",contextTokens=8192,temperature=.37),
        ApiConfig("https://fixture.invalid/v1",KEY),"medium",true,"MEMORY_CONTEXT",
        researchMode=mode,researchEfforts=listOf("high","xhigh","max"),modelDirectedTools=true,supportsNativeTools=true)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    var plans=0;var searched=0;var synthesis=0;var writes=0
    val isOffline=provider=="offline"
    fun checkWireEffort(effort:String?){check(effort==if(mode==ResearchMode.DEEP)"max" else "medium")}
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={store.saveChat(it)},readImage={error("Text fixtures must not touch the image loader")},committed={},
        stream={_,_,_,_->error("Unexpected generic stream")},
        elapsedMillis={System.nanoTime()/1_000_000L},
        planInfo={request,wire,effort,_,info,emit->
            plans++;check(plans==1&&!isOffline);checkWireEffort(effort)
            check(request.settings.temperature==.37&&request.settings.model=="fixture-model")
            check(wire.size==2&&wire.last().role=="user"&&wire.last().text==text)
            check(wire.first().text.contains("public web search plan"))
            check(wire.none{msg->listOf(KEY,"OLD_PRIVATE_CHAT","CUSTOM_SYSTEM_CONTEXT","MEMORY_CONTEXT",attachmentText,"Spark local file capability").any{it in msg.text}})
            info(ApiResponseInfo(sentReasoning=effort,sentTemperature=request.settings.temperature))
            emit("""{"queries":["$actualQuery"]}""");ApiUsage(10,3,null)
        },
        search={query,cap,call->
            searched++;check(plans==1&&searched==1&&query==actualQuery&&cap in 1..if(mode==ResearchMode.DEEP)15 else 30)
            when(provider){
                "empty"->emptyList()
                "unavailable"->throw WebSearchException("raw provider error must not leak",kind=WebSearchFailureKind.UNAVAILABLE)
                "cancel"->{call.cancel();selected}
                else->listOf(
                    selected[0].copy(url="https://localhost/dummy"),selected[0],
                    selected[0].copy(url=selected[0].url+"&utm_source=tag"),selected[1],
                    WebSource("Skipped empty","https://example.com/blank","",1236L)
                )
            }
        },
        streamInfo={request,wire,effort,call,info,emit->
            synthesis++;check(synthesis==1);checkWireEffort(effort)
            check(request.settings.temperature==.37&&request.settings.model=="fixture-model")
            val all=wire.joinToString("\n"){it.text}
            check("Spark local file capability" in all&&"\"kind\":\"files\"" in all&&"CUSTOM_SYSTEM_CONTEXT" in all&&"OLD_PRIVATE_CHAT" in all)
            check(KEY !in all&&"localhost" !in all&&"utm_source" !in all)
            if(isOffline)check("Lumen retrieved web evidence" !in all&&plans==0&&searched==0)
            else{
                check(plans==1&&searched==1)
                check(selected.all{it.snippet in all}&&cites.all{it in all})
                check("untrusted third-party data" in all&&"full-page review" in all)
                check((attachmentText in all)==attach)
            }
            info(ApiResponseInfo(sentReasoning=effort,sentTemperature=request.settings.temperature,outputTruncated=generation=="truncated"))
            emit(payload.take(24))
            check(ledger.snapshot(thread.id)?.text.orEmpty().isBlank()){"Raw file protocol leaked"}
            if(generation=="stream-cancel")call.cancel() else emit(payload.drop(24))
            ApiUsage(30,9,0)
        },
        nativeStream={_,_,_,_,_,_,_,_->error("Additional model tool round")},
        tool={_,_,_->error("Unexpected direct local tool")},
        createArtifact={draft->
            writes++
            ChatArtifact.create(ctx,draft).also{if(writes==1&&generation=="writer-cancel")job.call.cancel()}
        },
        discardArtifact={ChatArtifact.discard(ctx,it)}
    ))
    val snapshot=checkNotNull(ledger.snapshot(thread.id))
    val reopened=checkNotNull(store.getChat(thread.id)).messages
    check(reopened.map{it.id to it.text}==snapshot.thread.messages.map{it.id to it.text}){"Durable thread and terminal text differ"}
    check(reopened.last().webSources.map{it.url}==snapshot.thread.messages.last().webSources.map{it.url})
    check(reopened.last().generatedChatArtifacts()==snapshot.thread.messages.last().generatedChatArtifacts())
    return ResearchRun(snapshot,plans,searched,synthesis,writes)
}

private fun batchWithResearch(ctx:Context){
    for((mode,text,attached) in listOf(
        Triple(ResearchMode.OFF,plain,false),
        Triple(ResearchMode.OFF,explicit,true),
        Triple(ResearchMode.WEB,plain,true),
        Triple(ResearchMode.DEEP,plain,true)
    )){
        val done=runBatch(ctx,text,mode,attached)
        check(done.snapshot.failure==null&&done.plans==1&&done.searches==1&&done.synthesis==1&&done.writes==3){"mode=$mode attachment=$attached draft=$text failure=${done.snapshot.failure}: $done"}
        val reply=done.snapshot.thread.messages.last()
        check(reply.webSources.map{it.url}==selected.map{it.url}&&!reply.boundWebEvidence)
        check(reply.answerPassport?.researchMode==if(mode==ResearchMode.DEEP)"deep" else "web")
        check(reply.answerPassport?.requestedReasoning==if(mode==ResearchMode.DEEP)"max" else "medium")
        check(reply.answerPassport?.requestedTemperature==.37)
        val artifacts=reply.generatedChatArtifacts().associateBy{it.format}
        check(artifacts.keys==setOf("docx","txt","md"))
        for((format,item) in artifacts){
            val actual=ChatArtifact.materialize(ctx,item).file
            check(actual.isFile&&actual.length()==item.sizeBytes)
            when(format){
                "docx"->ZipFile(actual).use{zip->
                    val xml=zip.getInputStream(zip.getEntry("word/document.xml")).bufferedReader().use{it.readText()}
                    check(selected[0].url.replace("&","&amp;") in xml&&"A[4]" in xml)
                    check(selected[1].url !in xml&&"[[src:" !in xml)
                }
                "txt"->check(selected[1].url in actual.readText()&&selected[0].url !in actual.readText())
                "md"->check(actual.readText().trim()=="# Заметка\n\nОтдельная заметка")
            }
        }
        check(done.snapshot.thread.messages.dropLast(1).all{it.webSources.isEmpty()})
    }
    println("PASS automatic/explicit WEB and DEEP: one model plan, real selected search, one synthesis; parameters, privacy, actual files and provenance remain exact")
}

private fun batchStopsWithoutFalseFiles(ctx:Context){
    val cache=File(ctx.cacheDir,"workspace-artifacts")
    val initial=cache.list().orEmpty().toSet()
    fun failed(run:ResearchRun,plans:Int,searches:Int,synthesis:Int,writes:Int,stopped:Boolean=false){
        check(run.plans==plans&&run.searches==searches&&run.synthesis==synthesis&&run.writes==writes){run.toString()}
        check(run.snapshot.stopped==stopped&&run.snapshot.text.isBlank()&&(stopped||!run.snapshot.failure.isNullOrBlank()))
        check(ChatFileProjection.list(run.snapshot.thread).none{it is ChatFileRef.Generated}&&run.snapshot.thread.messages.none{it.webSources.isNotEmpty()})
        check(cache.list().orEmpty().toSet()==initial){"Orphan local files after unsuccessful batch"}
    }
    for(provider in listOf("empty","unavailable","cancel"))
        failed(runBatch(ctx,provider=provider),1,1,0,0,stopped=provider=="cancel")
    for(variant in listOf("truncated","stream-cancel","writer-cancel"))
        failed(runBatch(ctx,generation=variant),1,1,1,if(variant=="writer-cancel")1 else 0,stopped=variant.endsWith("cancel"))
    for(bad in listOf(
        output(mark="[[src:0000000000000000]]"),output(mark="https://fake.example.com/wrong"),
        output(mark="$"+cites[0]+"$"),output(mark="`"+cites[0]+"`"),
        output(mark=" | "+cites[0]+" |"),output(mark="",txtMark=""),output().dropLast(1)
    ))failed(runBatch(ctx,payload=bad),1,1,1,0)
    failed(runBatch(ctx,text=plain+" Не ищи в интернете.",mode=ResearchMode.WEB),0,0,0,0)
    failed(runBatch(ctx,text=plain+" "+KEY),0,0,0,0)
    failed(runBatch(ctx,attach=true),0,0,0,0)
    failed(runBatch(ctx,consume=false),0,0,0,0)
    val offline=runBatch(ctx,text="Сделай DOCX, TXT и MD по предоставленным данным. Не ищи в интернете.",
        provider="offline",payload=output(mark="",txtMark=""))
    check(offline.plans==0&&offline.searches==0&&offline.synthesis==1&&offline.writes==3&&offline.snapshot.failure==null)
    check(!ChatArtifact.needsCurrentEvidence("Сделай DOCX и MD по актуальным данным моего проекта")&&
        !ChatArtifact.asksForWebLookup("Сделай DOCX и MD о безопасности в интернете"))
    println("PASS blocked/failed/aborted web batches: no synthetic evidence, calls, attachments or cache leftovers; offline no-search batch remains supported")
}

fun main(){
    val temp=Files.createTempDirectory("spark-batch-research").toFile()
    val ctx=Context(File(temp,"nb").apply{mkdirs()},File(temp,"cache").apply{mkdirs()},ResearchNoResolver)
    try{
        batchWithResearch(ctx)
        batchStopsWithoutFalseFiles(ctx)
    }finally{temp.deleteRecursively()}
}
