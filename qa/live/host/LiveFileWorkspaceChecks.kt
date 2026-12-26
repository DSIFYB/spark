package dev.lumen.chat

import java.io.File
import java.nio.file.Files
import java.net.Proxy
import java.net.InetSocketAddress
import java.net.URI
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import java.time.ZoneId
import org.json.JSONObject

private const val ENDPOINT="https://lachuga.shop/api/llm/v1"
private const val DEFAULT_MODEL="muse-ember"
private val ALLOWED_MODELS=setOf(DEFAULT_MODEL,"deepseek-v4.1-flash-1214","kimi-k3.2-flash","gpt-6.2-sol","gpt-6.3-astra")
private const val DOCX="application/vnd.openxmlformats-officedocument.wordprocessingml.document"
private const val MARK="HOST_DOCX_VALUE_271"
private const val READ_MARK="RESEARCH_CODE_5091"
private const val SCRIPT="src/check.js"

private fun liveTransport():OpenAiTransport {
    val proxyUri=System.getenv("HTTPS_PROXY")?.takeIf{it.isNotBlank()}?.let(URI::create)
    val proxy=proxyUri?.let{Proxy(Proxy.Type.HTTP,InetSocketAddress(it.host,it.port))}?:Proxy.NO_PROXY
    val cert=System.getenv("CODEX_PROXY_CERT")?.let(::File)?.takeIf{it.isFile}
    val factory=cert?.let {
        val store=KeyStore.getInstance(KeyStore.getDefaultType());store.load(null,null)
        it.inputStream().use{input->CertificateFactory.getInstance("X.509").generateCertificates(input).forEachIndexed{i,c->store.setCertificateEntry("proxy-$i",c)}}
        val manager=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());manager.init(store)
        SSLContext.getInstance("TLS").apply{init(null,manager.trustManagers,null)}.socketFactory
    }
    return OpenAiTransport{url->
        check(url.protocol=="https"&&url.host=="lachuga.shop" && url.path in listOf("/api/llm/v1/models","/api/llm/v1/chat/completions"))
        (url.openConnection(proxy) as HttpsURLConnection).apply{if(factory!=null)sslSocketFactory=factory}
    }
}
private fun seconds(start:Long)=((System.nanoTime()-start)/1_000_000)/1000.0
private fun syntheticVisibleFile(visible:String,key:String,tag:String,limit:Int){
    if(visible.isBlank())return
    val redacted=visible
        .replace(key,"[REDACTED]")
        .replace(Regex("""(?i)Bearer\s+[A-Za-z0-9._~+/-]{8,}=?"""),"Bearer [REDACTED]")
        .replace(Regex("""(?i)\bsk-[A-Za-z0-9_-]{8,}\b"""),"[REDACTED]")
    val path=Files.createTempFile(File("/tmp").toPath(),"spark-synthetic-visible-",".txt")
    path.toFile().writeText(redacted.take(limit))
    println("SYNTHETIC_VISIBLE tag=$tag path=$path chars=${minOf(redacted.length,limit)}")
}
private class Trace(private val scenario:String,private val limit:Int,val model:String,private val key:String,val effort:String?=null){
    var calls=0;private set
    var errors=0;private set
    var confirmedEffortRounds=0;private set
    fun round(m:List<RequestMessage>,phase:String,body:(onInfo:(ApiResponseInfo)->Unit,onDelta:(String)->Unit)->ApiUsage?,
              info:(ApiResponseInfo)->Unit,delta:(String)->Unit):ApiUsage? {
        check(calls<limit){"Test round limit"}
        val round=++calls;var first:Double?=null;var chunks=0;var chars=0;var observed=ApiResponseInfo()
        val workVisible=if(scenario=="workspace"&&phase=="work")StringBuilder()else null
        val start=System.nanoTime()
        println("ROUND_START scenario=$scenario round=$round phase=$phase message_count=${m.size} system_bytes=${m.filter{it.role=="system"}.sumOf{it.text.toByteArray().size}}")
        return try{
            val usage=body({v->observed=v;info(v)},{v->
                if(first==null)first=seconds(start);chunks++;chars+=v.length
                workVisible?.let{it.append(v.take((16_384-it.length).coerceAtLeast(0)))}
                delta(v)
            })
            println("ROUND_END scenario=$scenario round=$round seconds=${seconds(start)} first_text_s=$first chunks=$chunks chars=$chars input=${usage?.inputTokens} output=${usage?.outputTokens} selected_effort=${effort?:"default"} sent_effort=${observed.sentReasoning?:"default_or_unconfirmed"} reasoning_observed=${observed.reasoningObserved} model_conflict=${observed.modelConflict} truncated=${observed.outputTruncated}")
            usage
        }catch(e:Exception){
            errors++
            println("ROUND_ERROR scenario=$scenario round=$round seconds=${seconds(start)} type=${e.javaClass.simpleName} status=${(e as? ApiException)?.statusCode} first_text_s=$first")
            throw e
        }finally{
            if(effort!=null&&observed.sentReasoning==effort)confirmedEffortRounds++
            workVisible?.let{syntheticVisibleFile(it.toString(),key,"work_round_$round",4096)}
        }
    }
}

private fun generation(h:SmokeHost,config:ApiConfig,api:OpenAiTransport,native:Boolean,trace:Trace,
                       user:String,attachments:List<ChatAttachment> = emptyList(),
                       access:DocumentToolProtocol.Backend=h.documentBackend,
                       capture:((String)->Unit)?=null):GenerationSnapshot {
    val settings=ChatSettings(baseUrl=ENDPOINT,model=trace.model,memoryEnabled=false,contextTokens=32768,temperature=0.3)
    val thread=ChatThread(title="Synthetic smoke",draft=user,draftAttachments=attachments)
    val req=GenerationRequest(thread,listOf(ChatMessage("user",user,attachments=attachments)),thread.title,true,settings,config,trace.effort,false,"",
        modelDirectedTools=true,supportsNativeTools=native)
    val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
        stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,localZone={ZoneId.of("Asia/Yekaterinburg")},
        streamInfo={r,m,effort,call,info,emit->trace.round(m,"plain",{a,b->api.streamWithInfo(r.config,trace.model,m,effort,r.settings.temperature,call,a,b)},info,{v->capture?.invoke(v);emit(v)})},
        nativeStream={r,m,effort,call,mode,info,onTools,emit->trace.round(m,"native",{a,b->api.streamNative(r.config,trace.model,m,effort,r.settings.temperature,call,mode,a,onTools,b)},info,{v->capture?.invoke(v);emit(v)})},
        createArtifact=h::create,discardArtifact={ChatArtifact.discard(h.ctx,it)},documentAccess=access))
    return checkNotNull(ledger.snapshot(thread.id))
}

private fun files(h:SmokeHost,config:ApiConfig,api:OpenAiTransport,native:Boolean,trace:Trace,originalCounted:Boolean):Boolean {
    val user=if(originalCounted)
        "Создай два настоящих файла DOCX и CSV. DOCX: краткий заголовок «Контрольный отчёт», отдельный абзац с точным кодом $MARK и таблица с числами 17 и 42. CSV: заголовок item,value, строки alpha,17 и beta,42. Не меняй контрольные значения."
    else "Создай файлы DOCX и CSV на тему контрольных значений. DOCX: краткий заголовок «Контрольный отчёт», отдельный абзац с точной меткой $MARK и таблица с числами 17 и 42. CSV: заголовок item,value, строки alpha,17 и beta,42. Не меняй контрольные значения."
    val routing=ChatArtifactIntent.parse(user)
    check(routing?.formats==listOf(ArtifactFormat.DOCX,ArtifactFormat.CSV)){"Synthetic prompt is not routed as a batch"}
    println("CHECK files parser_batch=true original_counted=$originalCounted")
    val visible=StringBuilder()
    // Synthetic task only. Capture ordinary visible output, not reasoning or headers.
    val snapshot=generation(h,config,api,native,trace,user,capture={delta->
        val remaining=(100_000-visible.length).coerceAtLeast(0)
        if(remaining>0)visible.append(delta.take(remaining))
    })
    val records=snapshot.thread.messages.lastOrNull{it.role=="assistant"}?.generatedChatArtifacts().orEmpty()
    if(records.isEmpty())syntheticVisibleFile(visible.toString(),config.apiKey,"files_no_descriptors",32_000)
    val verified=runCatching {
        check(records.size==2&&records.map{it.format}.toSet()==setOf("docx","csv"))
        val doc=h.materialize(records.single{it.format=="docx"})
        val csv=h.materialize(records.single{it.format=="csv"})
        val at=h.imported(doc,DOCX)
        val rows=csv.readLines().filter{it.isNotBlank()}.map{it.trim().replace("\"","")}
        check(MARK in at.text && "17" in at.text && "42" in at.text && rows==listOf("item,value","alpha,17","beta,42"))
        true
    }.getOrDefault(false)
    println("CHECK files committed=${snapshot.committed} failed=${snapshot.failure!=null} descriptors=${records.size} verified_content=$verified")
    return snapshot.committed&&snapshot.failure==null&&verified
}

private fun document(h:SmokeHost,config:ApiConfig,api:OpenAiTransport,native:Boolean,trace:Trace):Boolean {
    val content="# Контрольный образец\n\nРаздел первый: значение 13.\n\nРаздел второй: $READ_MARK, значение 731.\n\nРаздел третий: значение 97."
    val doc=h.materialize(h.create(ChatArtifactReply.Draft(ArtifactFormat.DOCX,"input.docx",content)))
    val at=h.imported(doc,DOCX)
    var describes=0;var reads=0;var searches=0;var proof=false
    val reader=h.documentBackend
    val access=DocumentToolProtocol.Backend(
        {x->describes++;reader.describe(x)},
        {x,a,b->reads++;reader.read(x,a,b).also{proof=proof||it.slices.any{s->READ_MARK in s.text&&"731" in s.text}}},
        {x,q,a->searches++;reader.search(x,q,a).also{proof=proof||it.hits.any{s->READ_MARK in s.snippet&&"731" in s.snippet}}}
    )
    val user="Прочитай приложенный оригинал документа: найди строку с меткой $READ_MARK и прочитай соответствующий абзац локальным инструментом. Какое число стоит рядом? Ответь только кодом и числом."
    val snapshot=generation(h,config,api,native,trace,user,listOf(at),access)
    val answer=snapshot.thread.messages.lastOrNull{it.role=="assistant"}?.text.orEmpty()
    val verified=proof&&reads+searches>0&&READ_MARK in answer&&Regex("""(?<!\d)731(?!\d)""").containsMatchIn(answer)
    println("CHECK document committed=${snapshot.committed} failed=${snapshot.failure!=null} describe=$describes read=$reads search=$searches proof=$proof exact_answer=$verified")
    return snapshot.committed&&snapshot.failure==null&&verified
}

private fun workspace(h:SmokeHost,config:ApiConfig,api:OpenAiTransport,trace:Trace):Boolean {
    val user="Создай файл $SCRIPT с JavaScript: отсортируй массив [8,2,5] по числам, затем через console.log выведи точную строку 2, 5, 8. Запусти именно созданный файл командой qjs $SCRIPT в локальном рабочем пространстве и покажи фактическое stdout."
    val task=h.repo.createWorkTask("Fixture",user,baseUrl=ENDPOINT,model=trace.model,reasoning=trace.effort.orEmpty(),autoOutputs=true,teamMode=true)
    var writes=0;var runs=0;var exactStdout=false
    fun space(current:WorkTask)=checkNotNull(h.repo.openCodingWorkspace(current.id))
    fun invoke(current:WorkTask,m:List<RequestMessage>,call:ApiCall,info:(ApiResponseInfo)->Unit,emit:(String)->Unit):ApiUsage? {
        check(trace.effort==null||current.reasoning==trace.effort){"Selected effort changed"}
        return trace.round(m,"work",{a,b->api.streamWorkWithInfo(config,trace.model,m,current.reasoning.takeIf{it.isNotBlank()},current.temperature,call,{},a,b)},info,emit)
    }
    val result=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(get=h.repo::get,checkpoint=h.repo::checkpoint,
        writeArtifact=h.repo::writeArtifact,model={current,m,call,emit->invoke(current,m,call,{},emit)},modelInfo=::invoke,
        codingFileRevision={current,path,call->try{CodingWorkspace.sha256(space(current).readBytes(path,call::check))}catch(_:CodingWorkspaceException){null}},
        codingPrepare={current,action,call->CodingToolProtocol.prepareMutation(space(current),action,call::check)},
        codingObservation={current,path,call->CodingToolProtocol.observeMutation(space(current),path,call::check)},
        codingTool={current,call,apiCall->
            val actual=if(call is CodingToolProtocol.Call.Terminal)
                CodingToolProtocol.executeTerminal(space(current),call.command,h::qjs,apiCall::check)
            else CodingToolProtocol.execute(space(current),call,apiCall::check)
            if(call is CodingToolProtocol.Call.Write&&call.path==SCRIPT&&actual.ok)writes++
            if(call is CodingToolProtocol.Call.Terminal){
                runs++
                if(actual.ok&&call.command.trim()=="qjs $SCRIPT"){
                    val obj=JSONObject(actual.modelData)
                    exactStdout=exactStdout || (obj.getInt("exitCode")==0&&obj.getString("stdout")=="2, 5, 8\n")
                }
            }
            println("TOOL_CHECK scenario=workspace type="+call.javaClass.simpleName+" ok="+actual.ok)
            actual
        })))
    val persisted=WorkspaceRepository(h.ctx).get(task.id)
    val verified=runCatching{
        val actual=h.repo.openCodingWorkspace(task.id)!!.readText(SCRIPT)
        check(actual.contains("console.log")&&persisted?.codingReceipts==result.codingReceipts)
        true
    }.getOrDefault(false)
    val taskError=result.error
    val errorCode=when{
        taskError==null->"none"
        taskError.startsWith("Модель не подтвердила выполнение действия.")->"no_confirmed_action"
        taskError.startsWith("Модель не смогла исправить формат команды.")->"invalid_tool_frame"
        taskError.startsWith("Запрошенная запись или правка текущей версии файла не подтверждена.")->"unconfirmed_write"
        taskError.startsWith("Запрошенный запуск JavaScript после последней записи файла не подтверждён.")->"unconfirmed_run"
        taskError.startsWith("Модель не вернула структурированный результат.")->"empty_model_output"
        taskError.startsWith("Запросы для этой задачи исчерпаны.")->"request_budget"
        taskError.startsWith("Провайдер не завершил запрос.")->"provider_unavailable"
        else->"other"
    }
    println("CHECK workspace status=${result.status} error_code=$errorCode model_calls=${result.modelCalls} coding_mode=${result.codingMode} completed=${result.status==WorkStatus.COMPLETE} writes=$writes runs=$runs exact_stdout=$exactStdout persisted_file=$verified successful_receipts=${result.codingReceipts.count{it.success==true}}")
    return result.status==WorkStatus.COMPLETE&&writes>0&&runs>0&&exactStdout&&verified
}

fun main(args:Array<String>){
    val scenario=args.firstOrNull()?:error("Specify files, document, or workspace")
    require(scenario in setOf("files","document","workspace"))
    val options=args.drop(1)
    val worker=options.singleOrNull{!it.startsWith("--")}?.let(::File)
    val flags=options.filter{it.startsWith("--")}
    val modelOptions=flags.filter{it.startsWith("--model=")}
    require(modelOptions.size<=1)
    val model=modelOptions.singleOrNull()?.substringAfter('=')?:DEFAULT_MODEL
    require(model in ALLOWED_MODELS)
    val effortOptions=flags.filter{it.startsWith("--effort=")}
    require(effortOptions.size<=1)
    val effort=effortOptions.singleOrNull()?.substringAfter('=')
    require(effort==null||effort=="high")
    require(flags.distinct().size==flags.size&&flags.all{it in setOf("--known-muse-fallback","--workspace-direct","--original-counted")||it.startsWith("--model=")||it.startsWith("--effort=")})
    val originalCounted="--original-counted" in flags
    require(!originalCounted||scenario=="files")
    val knownFallback="--known-muse-fallback" in flags
    val workspaceDirect="--workspace-direct" in flags
    require(!knownFallback||model==DEFAULT_MODEL)
    require(!workspaceDirect||scenario=="workspace")
    if(scenario=="workspace")require(worker?.canExecute()==true)
    // Keep credentials out of argv, environment, disk and all test messages.
    val config=ApiConfig(ENDPOINT,readln().trim().also{require(it.isNotBlank())})
    val api=liveTransport()
    val trace=Trace(scenario,if(scenario=="workspace")12 else 10,model,config.apiKey,effort)
    // Catalog establishes declared capability only, not verified model identity.
    val native=if(workspaceDirect){
        // Work uses its exact text-frame protocol, independent of declared
        // native chat tools. Explicit operator choice skips redundant catalog.
        println("CATALOG skipped=true model=$model native=false source=explicit_workspace_direct")
        false
    }else if(knownFallback){
        // Explicit QA-only override after the caller has independently seen
        // the fixed model listed without declared native tool capabilities.
        // Does not assert a new live catalog observation or change endpoint.
        println("CATALOG skipped=true model=$model native=false source=caller_known_fallback")
        false
    }else{
        val catalog=try{api.listModels(config)}catch(e:Exception){
            println("CATALOG failed type=${e.javaClass.simpleName} status=${(e as? ApiException)?.statusCode}"); kotlin.system.exitProcess(1)
        }
        val selected=catalog.singleOrNull{it.id==model}
        if(selected==null){println("CATALOG model_missing=true");kotlin.system.exitProcess(1)}
        println("CATALOG model=$model declared_native=${selected.supportsTools} declared_efforts=${selected.reasoningEfforts}")
        selected.supportsTools==true
    }
    val started=System.nanoTime()
    val resultPass=try{SmokeHost(quickJsWorker=worker).use{h->
        when(scenario){
            "files"->files(h,config,api,native,trace,originalCounted)
            "document"->document(h,config,api,native,trace)
            else->workspace(h,config,api,trace)
        }
    }}catch(e:Exception){println("TEST_ERROR type=${e.javaClass.simpleName} status=${(e as? ApiException)?.statusCode}");false}
    val pass=resultPass&&(effort==null||trace.calls>0&&trace.confirmedEffortRounds==trace.calls)
    println("RESULT scenario=$scenario model=$model selected_effort=${effort?:"default"} confirmed_effort_rounds=${trace.confirmedEffortRounds} calls=${trace.calls} errors=${trace.errors} seconds=${seconds(started)} success=$pass")
    if(!pass)kotlin.system.exitProcess(1)
}
