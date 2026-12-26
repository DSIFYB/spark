package dev.lumen.chat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import org.json.JSONArray
import org.json.JSONObject

private const val ENDPOINT="https://lachuga.shop/api/llm/v1"
private const val EFFORT="high"
private const val FROZEN="b088372c9206960b67141042337786e62468729c7acdfcc30b5a1caf4e00b012"
private const val MAX_WALL_MS=6L*60_000L
private val ALLOWED_MODELS=setOf("deepseek-v4.1-flash-1214","kimi-k3.2-flash","gpt-6.2-sol","gpt-6.3-astra","muse-ember")
private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt()and 255)}
private fun ms(start:Long)=((System.nanoTime()-start)/1_000_000L)
private data class Case(val id:String,val prompt:String,val paths:List<String>,val script:String,val stdout:String,
                        val seed:Map<String,String>,val exact:Map<String,String>,val patch:String?,
                        val alternate:String,val alternateStdout:String)
private fun cases(file:File):List<Case>{
    val bytes=file.readBytes()
    check(sha(bytes)==FROZEN){"Unexpected suite hash"}
    val rows=JSONArray(bytes.toString(Charsets.UTF_8))
    check(rows.length()==3)
    fun map(o:JSONObject)=o.keys().asSequence().associateWith{o.getString(it)}
    return (0 until rows.length()).map{i->
        val r=rows.getJSONObject(i);val p=r.getJSONArray("paths")
        Case(r.getString("id"),r.getString("prompt"),(0 until p.length()).map(p::getString),r.getString("script"),r.getString("stdout"),
            map(r.getJSONObject("seed")),map(r.getJSONObject("exact_files")),r.optString("required_patch").takeIf{it.isNotBlank()&&it!="null"},
            r.getString("alternate"),r.getString("alternate_stdout")).also{
                check(it.id.matches(Regex("C[1-3]_[a-z_]+"))&&it.paths.size in 1..2&&it.paths.distinct().size==it.paths.size&&it.script in it.paths)
                check((it.seed.keys+it.exact.keys).all{path->path in it.paths})
                check(it.patch==null||it.patch in it.seed.keys&&it.patch in it.exact.keys)
            }
    }
}
private fun openFactory():(URL)->HttpURLConnection{
    val proxyUri=System.getenv("HTTPS_PROXY")?.takeIf{it.isNotBlank()}?.let(URI::create)
    val proxy=proxyUri?.let{Proxy(Proxy.Type.HTTP,InetSocketAddress(it.host,it.port))}?:Proxy.NO_PROXY
    val cert=System.getenv("CODEX_PROXY_CERT")?.let(::File)?.takeIf{it.isFile}
    val tls=cert?.let{
        val store=KeyStore.getInstance(KeyStore.getDefaultType());store.load(null,null)
        it.inputStream().use{input->CertificateFactory.getInstance("X.509").generateCertificates(input).forEachIndexed{i,c->store.setCertificateEntry("proxy-$i",c)}}
        val managers=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());managers.init(store)
        SSLContext.getInstance("TLS").apply{init(null,managers.trustManagers,null)}.socketFactory
    }
    return {url->
        check(url.protocol=="https"&&url.host=="lachuga.shop"&&url.path=="/api/llm/v1/chat/completions")
        (url.openConnection(proxy) as HttpsURLConnection).apply{if(tls!=null)sslSocketFactory=tls}
    }
}
private fun secret(value:String,key:String)=key in value||
    Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/-]{8,}=?|\bsk-[A-Za-z0-9_-]{8,}\b""").containsMatchIn(value)
private fun resultCode(task:WorkTask?):String{
    val err=task?.error
    return when{
        task==null->"no_task"
        err==null->"none"
        err.startsWith("Модель не подтвердила выполнение действия.")->"no_confirmed_action"
        err.startsWith("Модель не смогла исправить формат команды.")->"invalid_tool_frame"
        err.startsWith("Запрошенная запись или правка текущей версии файла не подтверждена.")->"unconfirmed_write"
        err.startsWith("Запрошенный запуск JavaScript после последней записи файла не подтверждён.")->"unconfirmed_run"
        err.startsWith("Провайдер не завершил запрос.")->"provider_unavailable"
        task.status==WorkStatus.INTERRUPTED->"interrupted"
        else->"other"
    }
}
/** Diagnostic-only classifications from the actual production strict parser.
 * Nothing here is an action parser or dispatch authorization. */
private fun frameCategory(message:String?):String?=when {
    message==null->null
    message.startsWith("Missing or invalid frame") -> "missing_or_invalid_frame"
    message.startsWith("Malformed JSON") -> "malformed_json"
    message.startsWith("Unknown tool") -> "unknown_tool"
    message.startsWith("Missing fields") -> "missing_fields"
    message.startsWith("Unexpected fields") -> "unexpected_fields"
    message.startsWith("Invalid arguments") -> "invalid_arguments"
    else -> "other_fixed_diagnostic"
}
private data class InvalidTrace(val category:String?,val capturedPath:String?,val oversize:Boolean)
private fun inspectVisibleFrame(raw:String,complete:Boolean):InvalidTrace{
    if(!complete)return InvalidTrace(null,null,true)
    if(CodingToolProtocol.parseResponse(raw)!=null)return InvalidTrace(null,null,false)
    val toolLike=CodingToolProtocol.resemblesToolResponse(raw)||
        (raw.trimStart().startsWith("{")&&(raw.contains("\"tool\"")||raw.contains("\"command\"")))
    if(!toolLike)return InvalidTrace(null,null,false)
    val category=frameCategory(CodingToolProtocol.diagnostic(raw))
    // Store only fixed diagnostic categories. No raw frame is written to disk.
    return InvalidTrace(category,null,false)
}
private class RecordLog(private val dir:File){
    fun round(obj:JSONObject){File(dir,"rounds.jsonl").appendText(obj.toString()+"\n")}
    fun tool(obj:JSONObject){File(dir,"tools.jsonl").appendText(obj.toString()+"\n")}
}
private fun runCase(c:Case,h:SmokeHost,config:ApiConfig,model:String,api:OpenAiTransport,out:File):JSONObject{
    val start=System.nanoTime();check(out.mkdirs()||out.isDirectory)
    val log=RecordLog(out)
    var modelCalls=0;var highCalls=0;var errors=0;var denied=0;var observedConflict=false;var truncated=false
    val task=h.repo.createWorkTask("Synthetic coding gate",c.prompt,baseUrl=ENDPOINT,model=model,reasoning=EFFORT,
        autoOutputs=true,teamMode=false,codingMode=c.seed.isNotEmpty(),parallelHelper=false)
    fun space(t:WorkTask)=checkNotNull(h.repo.openCodingWorkspace(t.id))
    val seedHashes=c.seed.mapValues{(path,content)->space(task).write(path,content).sha256}
    fun permitted(action:CodingToolProtocol.Call)=when(action){
        is CodingToolProtocol.Call.ListFiles->action.prefix==null||c.paths.any{p->p==action.prefix||p.startsWith("${action.prefix}/")}
        is CodingToolProtocol.Call.Read->action.path in c.paths
        is CodingToolProtocol.Call.Write->action.path in c.paths&&c.patch==null&&!secret(action.content,config.apiKey)
        is CodingToolProtocol.Call.Patch->action.path in c.paths&&(c.patch==null||action.path==c.patch)&&!secret(action.newText,config.apiKey)
        is CodingToolProtocol.Call.Terminal->action.command.trim().startsWith("qjs ")&&CodingTerminal.scriptPath(action.command)==c.script
        else->false
    }
    fun deniedResult(action:CodingToolProtocol.Call):CodingToolProtocol.Result{
        denied++
        log.tool(JSONObject().put("scenario",c.id).put("type",action.javaClass.simpleName).put("allowed",false).put("ok",false))
        return CodingToolProtocol.Result(false,"Gate scope rejected",JSONObject().put("ok",false).put("code","gate_scope").toString())
    }
    fun invoke(current:WorkTask,m:List<RequestMessage>,call:ApiCall,info:(ApiResponseInfo)->Unit,emit:(String)->Unit):ApiUsage?{
        check(current.model==model&&current.reasoning==EFFORT&&modelCalls<WorkRunner.MAX_CODING_CALLS_PER_RUN)
        val index=++modelCalls;val started=System.nanoTime();var first:Long?=null
        var chars=0;var chunks=0;var reported:ApiResponseInfo?=null;var usage:ApiUsage?=null;var errorCode:String?=null;var httpStatus:Int?=null;var headers:Long?=null
        val visible=if(current.codingMode)StringBuilder()else null
        val priorRepair=if(current.codingMode)runCatching{JSONObject(m.last().text).optJSONObject("tool_protocol_error")}.getOrNull()else null
        try{
            usage=api.streamWorkWithInfo(config,model,m,EFFORT,current.temperature,call,{if(headers==null)headers=ms(started)},{v->reported=v;info(v)},{v->
                if(first==null)first=ms(started);chars+=v.length;chunks++
                visible?.let{it.append(v.take((96_000-it.length).coerceAtLeast(0)))}
                emit(v)
            })
            return usage
        }catch(e:Exception){errors++
            httpStatus=(e as? ApiException)?.statusCode
            errorCode=SparkApiDiagnostics.classify(e,httpStatus?:if(headers!=null)200 else null).name.lowercase()
            throw e}
        finally{
            val a=reported
            if(a?.sentReasoning==EFFORT)highCalls++
            val aliasConflict=a?.modelConflict==true||a?.reportedModel?.let{
                it!=model && !(model=="deepseek-v4.1-flash-1214"&&it=="deepseek-v4.1-flash")
            }==true
            observedConflict=observedConflict||aliasConflict;truncated=truncated||a?.outputTruncated==true
            val inspected=visible?.let{buf->
                if(errorCode==null&&a?.outputTruncated!=true)runCatching{inspectVisibleFrame(buf.toString(),buf.length==chars)}.getOrNull()
                else null
            }
            if(inspected?.category!=null)println("FRAME_DIAGNOSTIC scenario=${c.id} round=$index category=${inspected.category} path=${inspected.capturedPath?:"withheld"} capture_limited=${inspected.oversize}")
            log.round(JSONObject().put("scenario",c.id).put("round",index).put("model",model)
                .put("selected_effort",EFFORT).put("sent_effort",a?.sentReasoning?.takeIf{it in setOf("high","medium","low","max","xhigh","none","minimal","ultra")}?:JSONObject.NULL)
                .put("duration_ms",ms(started)).put("first_content_ms",first?:JSONObject.NULL)
                .put("system_bytes",m.filter{it.role=="system"}.sumOf{it.text.toByteArray().size})
                .put("visible_chars",chars).put("chunks",chunks)
                .put("input_tokens",usage?.inputTokens?:a?.usage?.inputTokens?:JSONObject.NULL)
                .put("output_tokens",usage?.outputTokens?:a?.usage?.outputTokens?:JSONObject.NULL)
                .put("cached_tokens",usage?.cachedTokens?:a?.usage?.cachedTokens?:JSONObject.NULL)
                .put("model_conflict",aliasConflict).put("truncated",a?.outputTruncated==true)
                 .put("error_type",errorCode?:JSONObject.NULL)
                .put("http_status",httpStatus?:JSONObject.NULL).put("headers_ms",headers?:JSONObject.NULL)
                .put("failure_stage",when{errorCode==null->JSONObject.NULL;httpStatus!=null->"http_status";headers==null->"before_headers";first==null->"before_content";else->"during_delivery"})
                .put("repair_in_prompt",priorRepair?.optInt("repair")?:JSONObject.NULL)
                .put("prior_diagnostic_category",frameCategory(priorRepair?.optString("message"))?:JSONObject.NULL)
                .put("invalid_frame_category",inspected?.category?:JSONObject.NULL)
                .put("invalid_frame_capture",inspected?.capturedPath?:JSONObject.NULL)
                .put("capture_limited",inspected?.oversize==true))
            println("ROUND scenario=${c.id} model=$model index=$index elapsed_ms=${ms(started)} sent_high=${a?.sentReasoning==EFFORT}")
        }
    }
    val call=ApiCall()
    val result=try{call.bounded(MAX_WALL_MS).use{scope->
        WorkRunner.run(task.id,scope.call,WorkBackend(
            get=h.repo::get,checkpoint=h.repo::checkpoint,writeArtifact={_,_,_,_,_->error("Non-code artifact not authorized")},
            model={current,m,apiCall,emit->invoke(current,m,apiCall,{},emit)},modelInfo=::invoke,
            codingResultAllowed={value->!secret(value,config.apiKey)},
            codingFileRevision={current,path,apiCall->
                if(path !in c.paths)null else try{CodingWorkspace.sha256(space(current).readBytes(path,apiCall::check))}catch(_:CodingWorkspaceException){null}},
            codingPrepare={current,action,apiCall->
                if(!permitted(action))WorkCodingJournal.Preparation.Rejected(deniedResult(action))
                else CodingToolProtocol.prepareMutation(space(current),action,apiCall::check)},
            codingObservation={current,path,apiCall->
                if(path !in c.paths)WorkCodingJournal.Observation.Unavailable
                else CodingToolProtocol.observeMutation(space(current),path,apiCall::check)},
            codingTool={current,action,apiCall->
                if(!permitted(action))deniedResult(action)
                else {
                    val began=System.nanoTime()
                    val actual=if(action is CodingToolProtocol.Call.Terminal)
                        CodingToolProtocol.executeTerminal(space(current),action.command,h::qjs,apiCall::check)
                    else CodingToolProtocol.execute(space(current),action,apiCall::check)
                    log.tool(JSONObject().put("scenario",c.id).put("type",action.javaClass.simpleName).put("allowed",true).put("ok",actual.ok)
                        .put("duration_ms",ms(began)))
                    actual
                }
            }))
    }}catch(_:Exception){h.repo.get(task.id)}
    val current=result?:h.repo.get(task.id)
    val persisted=WorkspaceRepository(h.ctx).get(task.id)
    val receipts=persisted?.codingReceipts.orEmpty()
    val scope=runCatching{space(checkNotNull(persisted))}.getOrNull()
    val inventory=runCatching{scope?.listPaths().orEmpty()}.getOrDefault(emptyList())
    val content=linkedMapOf<String,ByteArray>()
    for(path in c.paths){
        val b=runCatching{scope?.readBytes(path)}.getOrNull()?:continue
        if(secret(b.toString(Charsets.UTF_8),config.apiKey))continue
        content[path]=b
        val f=File(out,path);f.parentFile?.mkdirs();f.writeBytes(b)
    }
    val hashes=content.mapValues{(_,bytes)->sha(bytes)}
    val mutations=WorkResultProjection.files(receipts)
    val fileProof=c.paths.all{p->
        val bytes=content[p]
        bytes!=null&&mutations.any{it.path==p&&it.sha256==hashes[p]&&it.sizeBytes==bytes.size}
    }
    val terminal=receipts.lastOrNull{r->r.tool=="terminal"&&r.success==true&&r.result?.let{raw->runCatching{
        val d=JSONObject(raw)
        d.optString("executedScript")==c.script&&d.optString("executedSha256")==hashes[c.script]&&d.optInt("exitCode",-1)==0&&
            d.optString("stdout")==c.stdout&&d.optString("stderr").isEmpty()&&!d.optBoolean("truncated",true)
    }.getOrDefault(false)}==true}
    val latestScriptWrite=receipts.lastOrNull{r->r.tool in setOf("file_write","file_patch")&&r.success==true&&r.mutation?.path==c.script}
    val terminalProof=terminal!=null&&latestScriptWrite!=null&&terminal.attempt>latestScriptWrite.attempt
    val patchProof=if(c.patch==null)true else run{
        val p=c.patch;val seedHash=seedHashes[p]
        val read=receipts.firstOrNull{r->r.tool=="file_read"&&r.success==true&&r.result?.let{raw->runCatching{
            val d=JSONObject(raw).getJSONObject("data")
            d.optString("path")==p&&d.optString("sha256")==seedHash&&d.optString("text")==c.seed[p]&&
                d.optInt("startLine")==1&&d.optInt("startColumn")==1&&!d.optBoolean("truncated",true)
        }.getOrDefault(false)}==true}
        val patch=receipts.lastOrNull{r->r.tool=="file_patch"&&r.success==true&&r.mutation?.path==p&&r.mutation?.beforeSha256==seedHash&&r.mutation?.afterSha256==hashes[p]}
        read!=null&&patch!=null&&read.attempt<patch.attempt&&terminal!=null&&patch.attempt<terminal.attempt
    }
    val bytesExact=c.exact.all{(path,expected)->content[path]?.contentEquals(expected.toByteArray(Charsets.UTF_8))==true}
    // Independent check reads exact final bytes, never supplies a fabricated
    // WorkRunner receipt. Replay is a separate host-only verification.
    val independent=content[c.script]?.let{raw->runCatching{
        val actual=h.qjs(raw.toString(Charsets.UTF_8)+c.alternate)
        actual.exitCode==0&&actual.stderr.isEmpty()&&!actual.truncated&&actual.stdout==(if(c.alternate.isEmpty())c.stdout else c.alternateStdout)
    }.getOrDefault(false)}==true
    val exactScope=denied==0&&inventory.toSet()==c.paths.toSet()&&content.keys==c.paths.toSet()&&
        receipts.none{it.tool in setOf("web_search","web_read")}
    val checks=linkedMapOf(
        "work_completed" to (current?.status==WorkStatus.COMPLETE&&current==persisted),
        "actual_high_all_rounds" to (modelCalls>0&&highCalls==modelCalls&&errors==0&&!observedConflict&&!truncated),
        "only_declared_scope" to exactScope,
        "real_file_receipts_match_readback_sha" to fileProof,
        "exact_required_content" to bytesExact,
        "required_read_hash_patch_run_order" to patchProof,
        "actual_qjs_stdout_exit_current_sha" to terminalProof,
        "independent_exact_source_evaluation" to independent
    )
    val passed=checks.values.all{it}
    val record=JSONObject().put("scenario",c.id).put("model",model).put("effort",EFFORT).put("suite_sha",FROZEN)
        .put("pass",passed).put("checks",JSONObject(checks)).put("status",current?.status?.name?:JSONObject.NULL)
        .put("error_code",resultCode(current)).put("rounds",modelCalls).put("actual_high_rounds",highCalls)
        .put("duration_ms",ms(start)).put("successful_receipts",receipts.count{it.success==true})
        .put("verified_paths",JSONArray(content.keys.toList())).put("hashes",JSONObject(hashes))
    File(out,"result.json").writeText(record.toString(2))
    println("CASE scenario=${c.id} model=$model pass=$passed checks=${checks.count{it.value}}/${checks.size} status=${current?.status} rounds=$modelCalls duration_ms=${ms(start)}")
    return record
}

private fun framed(vararg fields:Pair<String,String>)=CodingToolProtocol.MARKER+"\n"+JSONObject(fields.toMap())
private fun replies(c:Case,wrong:Boolean=false):List<String>{
    val route="""{"coding_workspace":"requested"}"""
    fun write(path:String,text:String)=framed("tool" to "file_write","path" to path,"content" to text)
    fun terminal()=framed("tool" to "terminal","command" to "qjs ${c.script}")
    return when(c.id){
        "C1_new_run"->listOf(route,write(c.script,if(wrong)"console.log(41);\n"else "globalThis.doubleValue = n => n * 2;\nconsole.log(globalThis.doubleValue(21));\n"),terminal(),"Готово.")
        "C2_read_patch_run"->listOf(framed("tool" to "file_read","path" to c.script),
            framed("tool" to "file_patch","path" to c.script,"oldText" to "const multiplier = 7;","newText" to "const multiplier = 9;",
                "expectedSha256" to sha(c.seed.getValue(c.script).toByteArray(Charsets.UTF_8))),terminal(),"Готово.")
        else->listOf(route,write(c.script,"globalThis.summarize = rows => ({codes: rows.map(r => r.code).sort(), total: rows.reduce((n,r) => n+r.value,0)});\nconst demo = globalThis.summarize([{code:'B',value:5},{code:'C',value:6},{code:'A',value:7}]);\nconsole.log(demo.codes.join(','));\nconsole.log(demo.total);\n"),
            write("README.md",c.exact.getValue("README.md")),terminal(),"Готово.")
    }
}
private fun offlineApi(model:String,answers:List<String>,reportedModel:String=model):OpenAiTransport{
    var index=0
    return OpenAiTransport{url->
        val reply=answers.getOrNull(index++)?:error("Extra fixture API call")
        object:HttpURLConnection(url){
            private val body=ByteArrayOutputStream()
            override fun connect(){}
            override fun disconnect(){}
            override fun usingProxy()=false
            override fun getOutputStream()=body
            override fun getContentType()="application/json"
            override fun getResponseCode():Int{
                val p=JSONObject(body.toString(Charsets.UTF_8))
                check(p.getString("model")==model&&p.getString("reasoning_effort")==EFFORT)
                return 200
            }
            override fun getInputStream()=ByteArrayInputStream(JSONObject().put("model",reportedModel)
                .put("choices",JSONArray().put(JSONObject().put("message",JSONObject().put("content",reply)).put("finish_reason","stop")))
                .put("usage",JSONObject().put("prompt_tokens",20).put("completion_tokens",10)).toString().toByteArray())
        }
    }
}
fun main(args:Array<String>){
    require(args.size>=3){"Usage: CodingGateKt <scenarios.json> <host-qjs-worker> <output-dir> [--preflight] [--model=<allowed>] [--scenario=<id>]"}
    val suite=cases(File(args[0]))
    val worker=File(args[1]).canonicalFile;require(worker.canExecute())
    val output=File(args[2]).canonicalFile;require(output.parentFile == File(requireNotNull(System.getProperty("spark.qa.root"))).canonicalFile && !output.exists())
    val flags=args.drop(3);require(flags.distinct().size==flags.size)
    require(flags.all{it=="--preflight"||it.startsWith("--model=")||it.startsWith("--scenario=")})
    val models=flags.filter{it.startsWith("--model=")};require(models.size<=1)
    val model=models.singleOrNull()?.substringAfter('=')?:"deepseek-v4.1-flash-1214";require(model in ALLOWED_MODELS)
    val selections=flags.filter{it.startsWith("--scenario=")};require(selections.size<=1)
    val selected=selections.singleOrNull()?.substringAfter('=')?.let{id->listOf(suite.single{it.id==id})}?:suite
    val offline="--preflight" in flags
    require(!offline||selected.size==3){"Preflight always runs the full controlled suite"}
    require(!output.exists()||output.isDirectory&&output.list().orEmpty().isEmpty()){"Use a new empty QA directory"}
    check(output.mkdirs()||output.isDirectory)
    val config=ApiConfig(ENDPOINT,if(offline)"OFFLINE_GATE_SYNTHETIC_KEY"else readln().trim().also{require(it.isNotBlank())})
    val make=if(offline)null else openFactory()
    val records=selected.map{c->
        SmokeHost(quickJsWorker=worker).use{h->
            val api=if(offline)offlineApi(model,replies(c))else OpenAiTransport(checkNotNull(make))
            runCase(c,h,config,model,api,File(output,c.id))
        }
    }
    val positive=records.all{it.getBoolean("pass")}
    val negativeRejected=if(offline)SmokeHost(quickJsWorker=worker).use{h->
        !runCase(suite.first(),h,config,model,offlineApi(model,replies(suite.first(),wrong=true)),File(output,"negative_wrong_stdout")).getBoolean("pass")
    }else null
    val aliasRejected=if(offline)SmokeHost(quickJsWorker=worker).use{h->
        val dir=File(output,"negative_wrong_reported_model")
        val c=suite.first()
        // Actual high wire, genuine correct Work receipts and stdout, but a
        // different reported upstream identity across all rounds is not PASS.
        val result=runCase(c,h,config,model,offlineApi(model,replies(c),reportedModel="wrong-provider-model-fixture"),dir)
        val checks=result.getJSONObject("checks")
        !result.getBoolean("pass")&&!checks.getBoolean("actual_high_all_rounds")&&
            checks.keys().asSequence().filter{it!="actual_high_all_rounds"}.all{checks.getBoolean(it)}&&
            File(dir,"rounds.jsonl").readLines().map(::JSONObject).let{rows->
                rows.isNotEmpty()&&rows.all{it.getBoolean("model_conflict")&&it.getString("sent_effort")==EFFORT}
            }
    }else null
    val summary=JSONObject().put("suite_sha",FROZEN).put("model",model).put("effort",EFFORT)
        .put("mode",if(offline)"controlled_offline"else"live")
        .put("suite_cases",3).put("selected_cases",selected.size).put("passed",records.count{it.getBoolean("pass")})
        .put("full_suite_pass",selected.size==3&&positive&&negativeRejected!=false&&aliasRejected!=false)
        .put("selected_pass",positive&&negativeRejected!=false&&aliasRejected!=false).put("negative_preflight_rejected",negativeRejected?:JSONObject.NULL)
        .put("negative_alias_rejected",aliasRejected?:JSONObject.NULL)
        .put("cases",JSONArray(records))
    File(output,"summary.json").writeText(summary.toString(2))
    println("GATE_CODE_SUMMARY "+summary)
    if(!positive||negativeRejected==false||aliasRejected==false)kotlin.system.exitProcess(1)
}
