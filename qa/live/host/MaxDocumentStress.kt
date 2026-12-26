package dev.lumen.chat

import java.io.File
import java.net.Proxy
import java.net.InetSocketAddress
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import java.time.ZoneId
import org.json.JSONObject
import org.json.JSONArray
import org.jsoup.Jsoup

// Live QA only: fixed endpoint+model, synthetic inputs, no model substitution,
// no catalogue request, no internet/tools, no key on argv/env/disk.
private const val ENDPOINT="https://lachuga.shop/api/llm/v1"
private const val MODEL="deepseek-v4.1-flash-1214"
private const val EFFORT="max"
private val pdfPrompt="""Создай файл PDF на тему технической документации проекта FieldLab — мобильного приложения для экологических полевых наблюдений.
Целевой объём 8–12 физических страниц, примерно 3500–4000 содержательных русских слов; без пустых или искусственно растянутых страниц. Документ должен быть завершённым, пригодным для защиты проекта, а не тезисным планом.
Освети назначение и требования, методику наблюдений и контроля качества, модель данных, синтетический эксперимент, архитектуру офлайн-приложения и хранение, интерфейс и основные сценарии, проверки и критерии приёмки, ограничения, приватность и план развития.
Демонстрационные измерения вымышлены: четыре значения pH 6,8; 7,2; 7,4; 6,6 (среднее 7,0). Приведи таблицу наблюдений с единицами, подробно объясни проверку данных и расчёт, не выдавай данные за настоящие. Укажи пример состояния интерфейса при отсутствии сети и конкретные позитивные и негативные проверки. Каждый раздел развивай самостоятельными аргументами и примерами. Стиль сдержанный технический, нормальная иерархия, без украшательств и недоказанных ссылок. Никаких внешних данных или запросов. Верни целиком один готовый файл."""
private val slidesPrompt="""Создай файл HTML на тему презентации проекта FieldLab — приложения экологических полевых наблюдений. Это самодостаточная статическая слайдовая презентация, не PowerPoint.
Ровно восемь последовательных слайдов, каждый в отдельном элементе section с class="slide" и собственным заголовком: 1) назначение и проблема; 2) пользователи и ключевые сценарии; 3) методика наблюдений; 4) синтетические данные и контроль качества; 5) модель данных и архитектура офлайн; 6) UX и доступность; 7) тесты и критерии приёмки; 8) ограничения и дальнейшее развитие.
На каждом слайде 35–80 русских слов содержательного материала, осмысленные таблицы либо списки, ясная визуальная иерархия. Демонстрационные измерения вымышлены: pH 6,8; 7,2; 7,4; 6,6; среднее 7,0. Не выдавай их за реальные. Сдержанная экологическая тема, высокий контраст, аккуратная сетка, адаптивная раскладка; каждый слайд отделён визуально и при печати. Только статическая разметка и встроенный style: без JavaScript, внешних ссылок, изображений, шрифтов, сетевых запросов, форм и интерактивного кода. Верни один полный самодостаточный файл."""

private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt()and 255)}
private fun File.exclusiveBytes(bytes:ByteArray){check(createNewFile()){"Output already exists"};writeBytes(bytes)}
private fun File.exclusiveText(text:String)=exclusiveBytes(text.toByteArray(Charsets.UTF_8))
private fun verifyPrompts(){
    check(ChatArtifactIntent.parse(pdfPrompt)?.formats==listOf(ArtifactFormat.PDF))
    check(ChatArtifactIntent.parse(slidesPrompt)?.formats==listOf(ArtifactFormat.HTML))
}
private fun hostPdfProbe(h:SmokeHost):String? {
    return try{
        val d=h.create(ChatArtifactReply.Draft(ArtifactFormat.PDF,"probe.pdf","# PDF probe\n\nSynthetic host-only probe."))
        h.materialize(d)
        null
    }catch(t:Throwable){
        val causes=generateSequence(t){it.cause?.takeUnless{c->c===it}}.take(5).toList()
        if(causes.any{it.message=="Stub!"||it is NoClassDefFoundError||it is UnsatisfiedLinkError})"android_pdf_unavailable"
        else throw IllegalStateException("Unexpected host PDF preflight failure: "+t.javaClass.simpleName)
    }
}
private fun transport():OpenAiTransport {
    val proxyUri=System.getenv("HTTPS_PROXY")?.takeIf{it.isNotBlank()}?.let(URI::create)
    val proxy=proxyUri?.let{Proxy(Proxy.Type.HTTP,InetSocketAddress(it.host,it.port))}?:Proxy.NO_PROXY
    val cert=System.getenv("CODEX_PROXY_CERT")?.let(::File)?.takeIf{it.isFile}
    val factory=cert?.let {
        val store=KeyStore.getInstance(KeyStore.getDefaultType());store.load(null,null)
        it.inputStream().use{input->CertificateFactory.getInstance("X.509").generateCertificates(input).forEachIndexed{i,c->store.setCertificateEntry("proxy-$i",c)}}
        val managers=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply{init(store)}
        SSLContext.getInstance("TLS").apply{init(null,managers.trustManagers,null)}.socketFactory
    }
    return OpenAiTransport{url->
        check(url.protocol=="https"&&url.host=="lachuga.shop"&&url.path=="/api/llm/v1/chat/completions")
        (url.openConnection(proxy) as HttpsURLConnection).apply{if(factory!=null)sslSocketFactory=factory}
    }
}
private fun spans(s:List<DocumentStructure.Span>)=s.joinToString(""){it.math?.let(DocumentStructure::mathText)?:it.text}
private fun parsedPdf(draft:ChatArtifactReply.Draft):JSONObject {
    // Production PDF normalization and Markdown interpretation, then a lossless
    // JSON serialization of the display text/blocks for independent host layout.
    val plan=DocumentExportPlan.parse(ArtifactFormat.PDF,draft.content,false)
    val blocks=JSONArray()
    for(b in plan.blocks)blocks.put(when(b){
        is DocumentStructure.Block.Paragraph->JSONObject().put("kind","paragraph").put("style",b.style)
            .put("text",spans(b.spans)).put("ordinal",b.ordinal?:JSONObject.NULL)
        is DocumentStructure.Block.Table->JSONObject().put("kind","table").put("rows",JSONArray(b.rows.map{row->JSONArray(row.map(::spans))}))
        DocumentStructure.Block.PageBreak->JSONObject().put("kind","page_break")
    })
    return JSONObject().put("source_sha256",hash(draft.content.toByteArray(Charsets.UTF_8))).put("blocks",blocks)
}
private fun words(raw:String)=Regex("""[\p{L}\p{N}]+(?:[-–][\p{L}\p{N}]+)*""").findAll(raw).count()
private fun slides(d:File):JSONObject{
    val document=Jsoup.parse(d.readText())
    val slides=document.select("section.slide")
    val counts=slides.map{words(it.text())}
    val headings=slides.map{it.selectFirst("h1,h2,h3")?.text().orEmpty()}
    val content=document.text().lowercase()
    val keywords=listOf("fieldlab","наблюден","синтет","архитектур","тест","ограничен")
    val covered=keywords.all{it in content}
    val noActive=document.select("script,iframe,frame,object,embed,form,input,button,link,base,img,svg").isEmpty()&&
        !Regex("""(?is)(?:https?://|@import|\burl\s*\(|\bon[a-z]+\s*=|\b(?:src|href)\s*=)""").containsMatchIn(d.readText())
    val valid=slides.size==8&&counts.all{it>=30}&&headings.all{it.isNotBlank()}&&covered&&noActive
    return JSONObject().put("slides",slides.size).put("words_by_slide",JSONArray(counts))
        .put("headings",JSONArray(headings)).put("topics_covered",covered).put("no_active_external_content",noActive)
        .put("verified",valid).put("format","static HTML slide deck; not PPTX")
}

fun main(args:Array<String>){
    verifyPrompts()
    val scenario=args.firstOrNull()?:error("scenario")
    if(scenario=="--preflight"){
        SmokeHost().use{h->println("PREFLIGHT prompts=PDF,HTML pdf_host="+(hostPdfProbe(h)?:"android_pdf_available"))}
        return
    }
    require(scenario in setOf("pdf","slides")&&args.size==2)
    val out=File(args[1]).absoluteFile
    require(out.isDirectory||out.mkdirs())
    val metricFile=File(out,"${scenario}-metrics.json")
    require(!metricFile.exists())
    val prompt=if(scenario=="pdf")pdfPrompt else slidesPrompt
    val format=if(scenario=="pdf")ArtifactFormat.PDF else ArtifactFormat.HTML
    val config=ApiConfig(ENDPOINT,readln().trim().also{require(it.isNotBlank())})
    val api=transport()
    val rounds=JSONArray()
    var draftSeen=false
    var hostFailure:String?=null
    var createFailure:String?=null
    var completed=false
    val metrics=JSONObject().put("scenario",scenario).put("requested_model",MODEL).put("requested_reasoning",EFFORT)
    val started=System.nanoTime()
    fun millis(start:Long)=(System.nanoTime()-start)/1_000_000L
    try{
        SmokeHost().use{h->
            val pdfHost=if(format==ArtifactFormat.PDF)hostPdfProbe(h)else null
            metrics.put("pdf_host_preflight",pdfHost?:JSONObject.NULL)
            val settings=ChatSettings(baseUrl=ENDPOINT,model=MODEL,memoryEnabled=false,contextTokens=65536,temperature=0.3)
            val thread=ChatThread(title="Synthetic FieldLab stress",draft=prompt)
            val req=GenerationRequest(thread,listOf(ChatMessage("user",prompt)),thread.title,true,settings,config,EFFORT,false,"",
                modelDirectedTools=true,supportsNativeTools=false)
            val ledger=GenerationLedger()
            val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
            GenerationRunner.run(ledger,job,GenerationBackend(
                save={},committed={},readImage={error("No image")},elapsedMillis=System::currentTimeMillis,
                localZone={ZoneId.of("Asia/Yekaterinburg")},
                stream={_,_,_,_->error("Unexpected transport adapter")},
                streamInfo={r,m,effort,call,info,emit->
                    check(r.settings.model==MODEL&&effort==EFFORT&&rounds.length()==0){"Unexpected model or additional request"}
                    val begun=System.nanoTime();var first:Long?=null;var chunks=0;var chars=0;var observed=ApiResponseInfo()
                    val row=JSONObject().put("requested_reasoning",effort).put("system_bytes",m.filter{it.role=="system"}.sumOf{it.text.toByteArray().size})
                    rounds.put(row)
                    println("ROUND_START scenario=$scenario model=$MODEL requested_reasoning=$effort")
                    try{
                        val u=api.streamWithInfo(r.config,MODEL,m,effort,r.settings.temperature,call,{i->
                            observed=i;info(i)
                        }){v->if(v.isNotEmpty()){if(first==null)first=millis(begun);chunks++;chars+=v.length};emit(v)}
                        row.put("input_tokens",u?.inputTokens?:JSONObject.NULL).put("output_tokens",u?.outputTokens?:JSONObject.NULL)
                            .put("cached_tokens",u?.cachedTokens?:JSONObject.NULL)
                        u
                    }catch(e:Exception){
                        row.put("error_type",e.javaClass.simpleName).put("http_status",(e as? ApiException)?.statusCode?:JSONObject.NULL)
                        throw e
                    }finally{
                        row.put("duration_ms",millis(begun)).put("first_text_ms",first?:JSONObject.NULL).put("text_chunks",chunks)
                            .put("visible_chars",chars).put("sent_reasoning",observed.sentReasoning?:JSONObject.NULL)
                            .put("reported_reasoning",observed.reportedReasoning?:JSONObject.NULL)
                            .put("reported_model",observed.reportedModel?:JSONObject.NULL)
                            .put("reasoning_observed",observed.reasoningObserved).put("model_conflict",observed.modelConflict)
                            .put("output_truncated",observed.outputTruncated)
                        println("ROUND_END scenario=$scenario metrics=$row")
                    }
                },
                nativeStream={_,_,_,_,_,_,_,_->error("Unexpected native path")},
                createArtifact={draft->
                    check(!draftSeen&&draft.format==format&&config.apiKey !in draft.content&&config.apiKey !in draft.name)
                    draftSeen=true
                    metrics.put("draft_chars",draft.content.length).put("draft_sha256",hash(draft.content.toByteArray(Charsets.UTF_8)))
                    if(format==ArtifactFormat.PDF){
                        // This callback can only be reached after production parser and
                        // secret checks. Keep exact source; also apply actual export plan.
                        val parsed=parsedPdf(draft)
                        File(out,"fieldlab-pdf-draft.md").exclusiveText(draft.content)
                        File(out,"fieldlab-pdf-plan.json").exclusiveText(parsed.toString(2))
                        metrics.put("parsed_pdf_blocks",parsed.getJSONArray("blocks").length())
                    }
                    try{h.create(draft)}catch(t:Throwable){
                        createFailure=t.javaClass.simpleName
                        if(format==ArtifactFormat.PDF&&pdfHost!=null&&
                            generateSequence(t){it.cause?.takeUnless{c->c===it}}.take(5).any{it.message=="Stub!"||it is NoClassDefFoundError||it is UnsatisfiedLinkError})
                            hostFailure=pdfHost
                        throw t
                    }
                },
                discardArtifact={ChatArtifact.discard(h.ctx,it)},documentAccess=h.documentBackend
            ))
            val s=checkNotNull(ledger.snapshot(thread.id))
            val msg=s.thread.messages.lastOrNull{it.role=="assistant"}
            val records=msg?.generatedChatArtifacts().orEmpty()
            metrics.put("committed",s.committed).put("generation_failed",s.failure!=null).put("descriptors",records.size)
            val actual=records.singleOrNull()?.takeIf{it.format==format.extension}
            if(actual!=null){
                val file=h.materialize(actual)
                val bytes=file.readBytes()
                val delivered=File(out,if(format==ArtifactFormat.PDF)"fieldlab-android.pdf" else "fieldlab-slides.html")
                delivered.exclusiveBytes(bytes)
                metrics.put("receipt",JSONObject().put("format",actual.format).put("sha256",actual.fileSha256)
                    .put("bytes",actual.sizeBytes).put("source_sha256",hash(actual.content.toByteArray(Charsets.UTF_8))))
                if(format==ArtifactFormat.PDF){
                    metrics.put("android_pdf_verified",true).put("android_pdf_pages",PdfReadback.verify(delivered))
                    completed=s.committed&&s.failure==null
                }else {
                    val check=slides(delivered)
                    metrics.put("slide_verification",check)
                    completed=s.committed&&s.failure==null&&check.getBoolean("verified")
                }
            }else if(format==ArtifactFormat.PDF&&hostFailure!=null){
                metrics.put("android_pdf_verified",false).put("host_render_required",true)
                // No app descriptor, never call this a successful Android export.
                completed=draftSeen&&s.committed&&s.failure!=null
            }
        }
        check(rounds.length()==1&&rounds.getJSONObject(0).optString("sent_reasoning")==EFFORT)
        check(!rounds.getJSONObject(0).optBoolean("output_truncated"))
        check(!rounds.getJSONObject(0).optBoolean("model_conflict"))
    }catch(t:Throwable){
        metrics.put("harness_error",t.javaClass.simpleName)
        completed=false
    }finally{
        metrics.put("draft_seen",draftSeen).put("create_error_type",createFailure?:JSONObject.NULL)
            .put("host_pdf_failure",hostFailure?:JSONObject.NULL).put("rounds",rounds).put("elapsed_ms",millis(started))
            .put("ready_for_verification",completed)
        metricFile.exclusiveText(metrics.toString(2))
        println("RESULT scenario=$scenario ready_for_verification=$completed android_pdf_verified="+metrics.optBoolean("android_pdf_verified")+" descriptors="+metrics.optInt("descriptors"))
    }
    if(!completed)kotlin.system.exitProcess(1)
}
