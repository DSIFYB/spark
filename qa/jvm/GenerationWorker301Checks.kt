package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject

private const val ENDPOINT="https://sequential-fixture.invalid/v1"
private const val KEY="fixture-only-sequential-request"
private const val HELLO="привет кто ты"
private const val CHART="нарисуй график роста цены например биткоина"
private const val HELLO_ANSWER="Привет! Я тестовый ассистент."
private const val FICTIONAL_SERIES="Синтетические контрольные значения, не рыночные котировки: 2026-03-01 100 USD; 2026-03-02 110 USD."
private const val EXPLICIT_SEARCH="график цены биткоина исторические значения"
private const val SVG="<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 120 60\"><polyline points=\"5,50 110,10\" fill=\"none\" stroke=\"blue\"/></svg>"
private val graphReply="Контрольный график (не рыночные данные).\n\n```lumen-widget\n$SVG\n```"

private object NoResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("Unexpected attachment inspection")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("Unexpected attachment query")
    override fun openInputStream(uri:Uri):InputStream?=error("Unexpected input read")
}

/** Only loopback. The app builds the actual requests and decodes real HTTP/SSE;
 * no remote provider, price, key, website or Android service is contacted. */
private class ScriptedHttp(private val turns:List<String>):AutoCloseable {
    private val listener=ServerSocket(0,4,InetAddress.getByName("127.0.0.1")).apply{soTimeout=5000}
    private val failure=AtomicReference<Throwable?>()
    private val received=mutableListOf<JSONObject>()
    private val worker=Thread({
        runCatching{
            for(text in turns)listener.accept().use { socket ->
                socket.soTimeout=5000
                val input=socket.getInputStream().buffered()
                fun line():String{
                    val bytes=java.io.ByteArrayOutputStream()
                    while(bytes.size()<16_384){
                        val next=input.read()
                        check(next>=0)
                        if(next==10)return bytes.toString("UTF-8").trimEnd('\r')
                        bytes.write(next)
                    }
                    error("Invalid HTTP header")
                }
                check(line().startsWith("POST "))
                val headers=generateSequence(::line).takeWhile{it.isNotEmpty()}.toList()
                val length=headers.single{it.startsWith("Content-Length:",true)}.substringAfter(':').trim().toInt()
                check(length in 1..1_000_000)
                val bytes=ByteArray(length)
                var n=0
                while(n<length){val got=input.read(bytes,n,length-n);check(got>0);n+=got}
                received.add(JSONObject(String(bytes,Charsets.UTF_8)))
                val delta=JSONObject().put("choices",JSONArray().put(JSONObject()
                    .put("delta",JSONObject().put("content",text)).put("finish_reason","stop")))
                val response="data: $delta\n\ndata: [DONE]\n\n".toByteArray(Charsets.UTF_8)
                socket.getOutputStream().apply{
                    write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nContent-Length: ${response.size}\r\n"+
                        "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII))
                    write(response);flush()
                }
            }
        }.onFailure{failure.set(it)}
    },"spark-worker-fixture").apply{isDaemon=true;start()}
    val transport=OpenAiTransport{URL("http://127.0.0.1:${listener.localPort}/fixture").openConnection(Proxy.NO_PROXY) as HttpURLConnection}
    fun requests():List<JSONObject>{
        worker.join(8000)
        check(!worker.isAlive)
        failure.get()?.let{throw it}
        return received.toList()
    }
    override fun close(){listener.close();worker.join(1000)}
}

private fun storeTest(block:(ChatStore)->Unit){
    val dir=Files.createTempDirectory("spark-worker301-").toFile()
    try{
        val ctx=Context(File(dir,"nb").apply{mkdirs()},File(dir,"cache").apply{mkdirs()},NoResolver)
        block(ChatStore(ctx).apply{saveSettings(ChatSettings(baseUrl=ENDPOINT,model="worker-fixture"))})
    }finally{dir.deleteRecursively()}
}
private fun request(thread:ChatThread,text:String):GenerationRequest{
    val c=thread.copy(draft=text,draftAttachments=emptyList())
    return GenerationRequest(c,c.messages+ChatMessage("user",text),c.title,true,
        ChatSettings(baseUrl=ENDPOINT,model="worker-fixture",memoryEnabled=false),
        ApiConfig(ENDPOINT,KEY),null,false,"",memoryEndpoint=ENDPOINT,modelDirectedTools=true)
}
private fun GenerationLedger.claimRequest(req:GenerationRequest):GenerationLedger.Job =
    checkNotNull(begin(req)).also{check(claim(it.id)===it)}
private fun GenerationLedger.terminal(job:GenerationLedger.Job):GenerationSnapshot=
    checkNotNull(snapshot(job.chatId)).also{check(it.id==job.id&&!it.busy)}

fun main(){
    storeTest{store->
        val searchFrame=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Search(listOf(EXPLICIT_SEARCH)))
        ScriptedHttp(listOf(HELLO_ANSWER,searchFrame,graphReply)).use{fixture->
            val ledger=GenerationLedger()
            var searches=0
            fun send(req:GenerationRequest):GenerationSnapshot{
                val job=ledger.claimRequest(req)
                GenerationWorkerExecution.run(ledger,job,{GenerationWorkerStorage(store)}){storage->
                    GenerationRunner.run(ledger,job,GenerationBackend(
                        save=storage::save,scopeCheck=storage::scopeCheck,readImage={error("No image")},
                        committed={},elapsedMillis=System::currentTimeMillis,
                        stream={r,prompt,call,delta->
                            fixture.transport.stream(r.config,r.settings.model,prompt,r.effort,r.settings.temperature,call,delta)
                        },
                        search={q,_,_->
                            check(q==EXPLICIT_SEARCH);searches++
                            listOf(WebSource("Контрольный источник", "https://example.org/control-series", FICTIONAL_SERIES))
                        },
                        partialSink=ChatGenerationCheckpoint(store,job.request,job.assistantId)))
                }
                return ledger.terminal(job)
            }
            val first=send(request(store.newChat(),HELLO))
            check(first.committed&&first.failure==null&&first.text==HELLO_ANSWER){first.failure.orEmpty()}
            val second=send(request(checkNotNull(store.getChat(first.chatId)),CHART))
            check(second.committed&&second.failure==null&&second.text==graphReply){second.failure.orEmpty()}
            check(searches==1)
            val actual=checkNotNull(store.getChat(first.chatId))
            check(actual.messages.map{it.text}==listOf(HELLO,HELLO_ANSWER,CHART,graphReply))
            check(actual.draft.isEmpty()&&actual.messages.last().webSources.single().snippet.contains("2026-03-02"))
            check(store.partialChatIds().isEmpty())
            val requests=fixture.requests()
            check(requests.size==3&&requests.all{it.getString("model")=="worker-fixture"})
            val secondWire=requests[1].getJSONArray("messages").toString()
            check(HELLO in secondWire&&HELLO_ANSWER in secondWire&&CHART in secondWire)
            check("2026-03-02" in requests[2].getJSONArray("messages").toString())
        }
    }
    println("PASS two exact screenshot turns share checked storage and history, real loopback SSE and one verified chart evidence dispatch")

    storeTest{store->
        val first=store.newChat().copy(messages=listOf(ChatMessage("user",HELLO),ChatMessage("assistant",HELLO_ANSWER))).also(store::saveChat)
        val ledger=GenerationLedger()
        val req=request(first,CHART)
        val blocked=ledger.claimRequest(req)
        check(SparkApiDiagnostics.start())
        try{
            GenerationWorkerExecution.run(ledger,blocked,{throw IOException("secret-test-error: $KEY")}){error("Setup failure wrongly launched runner")}
            val before=ledger.terminal(blocked)
            check(!before.committed&&before.thread.draft==CHART&&before.thread.messages==first.messages)
            check(store.getChat(first.id)?.messages==first.messages)
            val committed=ledger.claimRequest(req)
            GenerationWorkerExecution.run(ledger,committed,{GenerationWorkerStorage(store)}){storage->
                storage.scopeCheck(req)
                storage.save(req.thread)
                storage.save(req.thread.copy(messages=req.messages,draft=""))
                // Commit verified; simulate exception before UI publication.
                throw IOException("secret-test-error: $KEY")
            }
            val after=ledger.terminal(committed)
            check(after.committed&&after.thread.draft.isEmpty()&&after.thread.messages==req.messages)
            check(store.getChat(first.id)?.messages==req.messages)
            check(after.failure?.contains("Message")==false&&after.failure?.contains(KEY)==false)
            check(ledger.activeCount()==0)
            val diagnostic=checkNotNull(SparkApiDiagnostics.stopSnapshot())
            check("worker_setup_failed" in diagnostic&&"worker_io_failed" in diagnostic)
            check(KEY !in diagnostic&&CHART !in diagnostic&&"secret-test-error" !in diagnostic)
        }finally{SparkApiDiagnostics.discard()}
    }
    println("PASS worker failure before setup and after confirmed user write never rolls back, discloses exception, or replays")

    // Reproduce the old service catch's exact ledger operation after a
    // confirmed write, in a disposable record. It presented the pre-Send
    // snapshot even though the current user turn was already on disk.
    storeTest{store->
        val old=store.newChat().copy(messages=listOf(ChatMessage("user",HELLO),ChatMessage("assistant",HELLO_ANSWER))).also(store::saveChat)
        val req=request(old,CHART)
        val ledger=GenerationLedger()
        val job=ledger.claimRequest(req)
        store.saveChat(req.thread.copy(messages=req.messages,draft=""))
        ledger.launchFailed(job,"Не удалось открыть хранилище фоновой задачи. Повтори отправку.")
        val rolledBack=ledger.terminal(job)
        check(!rolledBack.committed&&rolledBack.thread.messages==old.messages&&rolledBack.thread.draft==CHART)
        check(store.getChat(old.id)?.messages==req.messages)
    }
    println("REPRO beta.1 service catch published stale launch state after verified disk append")

    val scopeDir=Files.createTempDirectory("spark-worker301-memory-").toFile()
    try{
        val ctx=Context(File(scopeDir,"nb").apply{mkdirs()},File(scopeDir,"cache").apply{mkdirs()},NoResolver)
        val store=ChatStore(ctx)
        store.saveSettings(ChatSettings(baseUrl=ENDPOINT,model="worker-fixture"))
        val c=store.newChat()
        val damaged=File(ctx.noBackupFilesDir,"lumen_local_v1/profile_memory.json").apply{writeText("{not valid JSON")}
        val frozen=damaged.readBytes()
        // The old unconditional lookup really failed to parse this record.
        check(runCatching{store.requestMemoryFor(ENDPOINT,c.id)}.isFailure)
        val req=request(c,HELLO)
        GenerationWorkerStorage(store).scopeCheck(req)
        check(damaged.readBytes().contentEquals(frozen))
        store.saveSettings(ChatSettings(baseUrl="https://other.invalid/v1",model="worker-fixture"))
        check(runCatching{GenerationWorkerStorage(store).scopeCheck(req)}.exceptionOrNull() is GenerationScopeFailure)
    }finally{scopeDir.deleteRecursively()}
    println("PASS disabled memory never loads its damaged file; changed endpoint still fails closed")

    storeTest{store->
        val c=store.newChat().copy(draft=HELLO).also(store::saveChat)
        val req=request(c,HELLO)
        val gate=GenerationWorkerStorage(store)
        gate.scopeCheck(req)
        val project=store.newProject("Separate")
        store.moveChatToProject(c.id,project.id)
        check(runCatching{gate.save(req.thread)}.exceptionOrNull() is GenerationScopeFailure)
        check(store.getChat(c.id)?.projectId==project.id)
    }
    println("PASS exact worker CAS rejects a moved conversation and preserves the current scope")
}
