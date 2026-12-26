package dev.lumen.chat

import java.io.File
import java.net.Proxy
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import org.json.JSONObject
import org.jsoup.Jsoup

private const val ENDPOINT="https://lachuga.shop/api/llm/v1"
private const val MODEL="deepseek-v4.1-flash-1214"
private const val EFFORT="max"
private const val MAX_WALL_MS=9L*60_000L+30_000L
private val deliverables=listOf("index.html","style.css","app.js","selftest.js")
private const val MARK="FIELDLAB_SELFTEST_OK"
private const val HOST_MARK="FIELDLAB_HOST_ASSERTIONS_OK"
private val taskPrompt="""
Создай полноценный локальный интерактивный рабочий прототип FieldLab для учёта экологических наблюдений. Адаптивный удобный интерфейс на русском языке: список наблюдений с видом, местообитанием, датой, температурой и числом особей. Добавление наблюдения, фильтр по местообитанию, сводка количества наблюдений/уникальных видов/средней температуры, скачивание CSV; демонстрационные синтетические данные и локальное сохранение в браузере. Стиль чистый и современный, подходящий для телефона и компьютера. Сайт полностью локальный, без CDN, внешней сети, установки пакетов или платных сервисов.
Создай четыре реальных файла в корне: index.html, style.css, app.js, selftest.js. Подключи style.css и app.js относительными ссылками. JS должен быть классическим скриптом, а не модулем.
Чтобы независимая проверка могла запустить именно app.js без браузера, предоставь публичный минимальный контракт globalThis.FieldLab с функциями filterObservations(rows, habitat), stats(rows), toCsv(rows); DOM-часть не должна выполняться, когда document отсутствует. Записи: date (ISO-строка), species, habitat (строки), temperature (число), count (число). Фильтр возвращает массив выбранного местообитания или все записи при пустом фильтре; stats возвращает объект count (число наблюдений), speciesCount (число уникальных видов), meanTemperature (средняя температура); CSV использует заголовок date,species,habitat,temperature,count и корректное CSV-экранирование запятых/кавычек. Реализацию и дизайн выбери сам. Размер app.js должен позволять запуск в локальном QuickJS (до 24 КиБ).
Отдельный selftest.js должен быть самостоятельно исполняемым тестом логики фильтра, статистики и CSV (QuickJS не предоставляет import, require, файловую систему и DOM). Напечатай FIELDLAB_SELFTEST_OK только если проверки реально прошли; затем запусти именно selftest.js командой qjs selftest.js, дождись настоящей квитанции, и кратко сообщи фактический итог. Не утверждай, что визуал проверен в браузере, если это не так. Не повторяй исходники в ответе, они должны быть записаны в рабочей папке. Одна задача, без дополнительных агентов и сети; уложись примерно в семь-восемь запросов, избегай лишних повторных действий.
""".trimIndent()
private fun transport():OpenAiTransport{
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
        check(url.protocol=="https"&&url.host=="lachuga.shop"&&url.path=="/api/llm/v1/chat/completions")
        (url.openConnection(proxy) as HttpsURLConnection).apply{if(factory!=null)sslSocketFactory=factory}
    }
}
private fun elapsed(start:Long)=((System.nanoTime()-start)/1_000_000)/1000.0

/** Exercise the real selected app.js source with independent deterministic values,
 * not simply the model's selftest marker. DOM/visual interactions need Android
 * or browser verification; this tests only the published pure data API. */
private val hostAssertions="""
;(function(){
 const rows=[
  {date:"2026-01-01",species:"Лягушка",habitat:"река",temperature:12,count:2},
  {date:"2026-01-02",species:'Утка, "серая"',habitat:"река",temperature:18,count:4},
  {date:"2026-01-03",species:"Лягушка",habitat:"лес",temperature:9,count:1},
  {date:"2026-01-04",species:"Лягушка",habitat:"река",temperature:15,count:3}
 ];
 const app=globalThis.FieldLab;
 function check(c,name){if(!c)throw new Error("host assertion: "+name);}
 check(app&&typeof app.filterObservations==="function"&&typeof app.stats==="function"&&typeof app.toCsv==="function","contract");
 const before=JSON.stringify(rows);
 const filtered=app.filterObservations(rows,"река");
 check(Array.isArray(filtered)&&filtered.length===3&&filtered.every(x=>x.habitat==="река"),"filter");
 check(app.filterObservations(rows,"").length===4&&app.filterObservations(rows,"нет места").length===0,"all/empty filter");
 const s=app.stats(filtered);
 check(s.count===3&&s.speciesCount===2&&Math.abs(s.meanTemperature-15)<1e-8,"stats");
 const csv=app.toCsv(filtered);
 check(typeof csv==="string"&&csv.trim().split(/\r?\n/)[0]==="date,species,habitat,temperature,count","CSV header");
 const quote=String.fromCharCode(34);
 check(csv.includes(quote+'Утка, '+quote+quote+'серая'+quote+quote+quote)&&csv.includes("2026-01-02")&&csv.includes("2026-01-04")&&!csv.includes("2026-01-03"),"CSV quoting and selected rows");
 check(JSON.stringify(rows)===before,"immutable input");
 console.log("$HOST_MARK");
})();
""".trimIndent()

private fun safeOutputFile(dir:File):File {
    val out=dir.canonicalFile
    require(out.isAbsolute&&out.path.startsWith("/tmp/") || out.path.contains("/spark_micro/qa/"))
    require(!out.exists()||out.isDirectory&&out.list().orEmpty().isEmpty()){"Use a new empty QA directory"}
    check(out.mkdirs()||out.isDirectory)
    return out
}
private fun containsSecret(content:String,key:String)=key in content||
    Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/-]{8,}=?|\bsk-[A-Za-z0-9_-]{8,}\b""").containsMatchIn(content)

fun main(args:Array<String>){
    require(args.size==2){"Usage: MaxPrototypeStressKt <host-qjs-worker> <new-qa-output-directory>"}
    val worker=File(args[0]).canonicalFile;require(worker.canExecute())
    val output=safeOutputFile(File(args[1]))
    // Credential is provided only by the authorized root via stdin. Never log,
    // persist, take from flags/env, or supply it to the model/workspace.
    val key=readln().trim().also{require(it.isNotBlank())}
    val config=ApiConfig(ENDPOINT,key)
    val api=transport()
    val started=System.nanoTime()
    val success=SmokeHost(quickJsWorker=worker).use{h->
        val task=h.repo.createWorkTask("FieldLab",taskPrompt,baseUrl=ENDPOINT,model=MODEL,reasoning=EFFORT,
            autoOutputs=true,teamMode=true,parallelHelper=false)
        var requests=0;var maxWire=0;var wireErrors=0;var modelConflict=false
        var outputTruncated=false;var selftestProof=false
        val manifest=mutableListOf<String>()
        val ranHashes=mutableSetOf<String>()
        val limit=WorkRunner.MAX_CODING_CALLS_PER_RUN
        fun space(current:WorkTask)=checkNotNull(h.repo.openCodingWorkspace(current.id))
        fun invoke(current:WorkTask,m:List<RequestMessage>,call:ApiCall,info:(ApiResponseInfo)->Unit,emit:(String)->Unit):ApiUsage? {
            check(current.model==MODEL&&current.reasoning==EFFORT&&requests<limit)
            val index=++requests;val start=System.nanoTime()
            var firstVisible:Double?=null;var chunks=0;var chars=0;var wire=ApiResponseInfo();var hasInfo=false
            println("ROUND_START round=$index model=$MODEL selected_effort=$EFFORT message_count=${m.size} system_bytes=${m.filter{it.role=="system"}.sumOf{it.text.toByteArray().size}}")
            return try{
                val usage=api.streamWorkWithInfo(config,MODEL,m,EFFORT,current.temperature,call,{},{v->wire=v;hasInfo=true;info(v)},{v->
                    if(firstVisible==null) firstVisible=elapsed(start)
                    chunks++;chars+=v.length;emit(v)
                })
                println("ROUND_END round=$index sent_effort=${wire.sentReasoning.takeIf{it==EFFORT}?:"not_confirmed"} seconds=${elapsed(start)} first_visible_s=$firstVisible chunks=$chunks chars=$chars input=${usage?.inputTokens} output=${usage?.outputTokens} cached=${usage?.cachedTokens} model_conflict=${wire.modelConflict} output_truncated=${wire.outputTruncated}")
                usage
            }catch(e:Exception){
                wireErrors++
                println("ROUND_ERROR round=$index type=${e.javaClass.simpleName} status=${(e as? ApiException)?.statusCode} seconds=${elapsed(start)} sent_effort=${wire.sentReasoning.takeIf{it==EFFORT}?:"not_confirmed"} first_visible_s=$firstVisible")
                throw e
            }finally{
                if(hasInfo&&wire.sentReasoning==EFFORT)maxWire++
                modelConflict=modelConflict||wire.modelConflict
                outputTruncated=outputTruncated||wire.outputTruncated
            }
        }
        val call=ApiCall()
        val result=call.bounded(MAX_WALL_MS).use{scope->
            WorkRunner.run(task.id,scope.call,WorkBackend(get=h.repo::get,checkpoint=h.repo::checkpoint,
                writeArtifact=h.repo::writeArtifact,model={current,m,apiCall,emit->invoke(current,m,apiCall,{},emit)},modelInfo=::invoke,
                codingResultAllowed={value->!containsSecret(value,key)},
                codingFileRevision={current,path,apiCall->
                    try{CodingWorkspace.sha256(space(current).readBytes(path,apiCall::check))}catch(_:CodingWorkspaceException){null}},
                codingPrepare={current,action,apiCall->CodingToolProtocol.prepareMutation(space(current),action,apiCall::check)},
                codingObservation={current,path,apiCall->CodingToolProtocol.observeMutation(space(current),path,apiCall::check)},
                codingTool={current,action,apiCall->
                    val actual=if(action is CodingToolProtocol.Call.Terminal)
                        CodingToolProtocol.executeTerminal(space(current),action.command,h::qjs,apiCall::check)
                    else CodingToolProtocol.execute(space(current),action,apiCall::check)
                    if(action is CodingToolProtocol.Call.Terminal&&actual.ok){
                        val data=JSONObject(actual.modelData)
                        val hash=data.optString("executedSha256")
                        if(data.optString("executedScript")=="selftest.js"&&hash.matches(Regex("[0-9a-f]{64}"))&&
                            data.optInt("exitCode",-1)==0&&data.optString("stdout").lineSequence().any{it.trim()==MARK})ranHashes+=hash
                    }
                    println("TOOL type=${action.javaClass.simpleName} ok=${actual.ok}")
                    actual
                }))
        }
        val final=result?:h.repo.get(task.id)
        val persisted=WorkspaceRepository(h.ctx).get(task.id)
        var found=0
        val files=linkedMapOf<String,ByteArray>()
        final?.let{t->
            val ws=runCatching{space(t)}.getOrNull()
            for(path in deliverables){
                val bytes=runCatching{ws?.readBytes(path)}.getOrNull()?:continue
                if(bytes.isEmpty()||containsSecret(bytes.toString(Charsets.UTF_8),key))continue
                val hash=CodingWorkspace.sha256(bytes)
                files[path]=bytes
                File(output,path).writeBytes(bytes)
                manifest.add("$hash  $path")
                found++
                println("FILE path=$path bytes=${bytes.size} sha256=$hash")
            }
        }
        var htmlRefs=false;var hostLogic=false
        val html=files["index.html"]?.toString(Charsets.UTF_8)
        if(html!=null)htmlRefs=runCatching{
            val doc=Jsoup.parse(html)
            doc.select("meta[name=viewport]").isNotEmpty() &&
                doc.select("link[rel=stylesheet]").any{it.attr("href").removePrefix("./")=="style.css"} &&
                doc.select("script[src]").any{it.attr("src").removePrefix("./")=="app.js"&&it.attr("type")!="module"} &&
                doc.select("script[src],link[rel=stylesheet]").all{e->(e.attr("src")+e.attr("href")).let{it.isNotBlank()&&!it.contains(':')&&!it.startsWith("//")}}
        }.getOrDefault(false)
        val js=files["app.js"]?.toString(Charsets.UTF_8)
        if(js!=null){
            val checked=h.qjs(js+"\n"+hostAssertions)
            hostLogic=checked.exitCode==0&&checked.stdout.lineSequence().any{it.trim()==HOST_MARK}&&!checked.truncated
            println("INDEPENDENT_QJS exit=${checked.exitCode} marker=$hostLogic truncated=${checked.truncated}")
        }
        val selfHash=files["selftest.js"]?.let{CodingWorkspace.sha256(it)}
        selftestProof=selfHash!=null&&selfHash in ranHashes&&persisted?.codingReceipts?.any{r->
            r.tool=="terminal"&&r.success==true&&r.result?.let{raw->runCatching{
                val data=JSONObject(raw)
                data.optString("executedScript")=="selftest.js"&&data.optString("executedSha256")==selfHash&&
                    data.optInt("exitCode",-1)==0&&data.optString("stdout").lineSequence().any{it.trim()==MARK}
            }.getOrDefault(false)}==true
        }==true
        val completed=final?.status==WorkStatus.COMPLETE
        val allSentMax=requests>0&&maxWire==requests
        val verified=completed&&found==deliverables.size&&htmlRefs&&hostLogic&&selftestProof&&allSentMax&&!modelConflict&&!outputTruncated&&persisted?.codingReceipts==final?.codingReceipts
        val report="status=${final?.status} calls=$requests sent_max=$maxWire errors=$wireErrors seconds=${elapsed(started)} files=$found html_references=$htmlRefs host_data_logic=$hostLogic verified_selftest=$selftestProof model_conflict=$modelConflict output_truncated=$outputTruncated success=$verified"
        manifest.add(report)
        File(output,"validation.txt").writeText(manifest.joinToString("\n")+"\n")
        println("RESULT $report qa_directory=${output.absolutePath}")
        verified
    }
    if(!success)kotlin.system.exitProcess(1)
}
