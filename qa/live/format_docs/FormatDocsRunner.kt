package dev.lumen.chat

import java.io.File
import java.net.Proxy
import java.net.InetSocketAddress
import java.net.URI
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import org.json.JSONArray

private const val ENDPOINT="https://lachuga.shop/api/llm/v1"
private const val DOCX="application/vnd.openxmlformats-officedocument.wordprocessingml.document"
private val FILES=linkedMapOf("source.txt" to "text/plain","format-rules.docx" to DOCX)
private const val PROMPT="Оформи приложенный исходный текст строго по требованиям из приложенного документа с правилами оформления. Создай один готовый файл DOCX."
private fun now()=System.nanoTime()
private fun ms(t:Long)=(now()-t)/1_000_000.0
private fun append(file:File,obj:JSONObject)=file.appendText(obj.toString()+"\n")
private fun clean(s:String,key:String)=s.replace(key,"[REDACTED]")
    .replace(Regex("""(?i)Bearer\s+[A-Za-z0-9._~+/-]{8,}=?"""),"Bearer [REDACTED]")
    .replace(Regex("""(?i)\bsk-[A-Za-z0-9_-]{8,}\b"""),"[REDACTED]")
private fun transport()=OpenAiTransport{url->
    check(url.protocol=="https"&&url.host=="lachuga.shop"&&url.path=="/api/llm/v1/chat/completions")
    val proxyUri=System.getenv("HTTPS_PROXY")?.takeIf{it.isNotBlank()}?.let(URI::create)
    val proxy=proxyUri?.let{Proxy(Proxy.Type.HTTP,InetSocketAddress(it.host,it.port))}?:Proxy.NO_PROXY
    val cert=System.getenv("CODEX_PROXY_CERT")?.let(::File)?.takeIf{it.isFile}
    val factory=cert?.let {
        val store=KeyStore.getInstance(KeyStore.getDefaultType());store.load(null,null)
        it.inputStream().use{input->CertificateFactory.getInstance("X.509").generateCertificates(input).forEachIndexed{i,c->store.setCertificateEntry("proxy-$i",c)}}
        val manager=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());manager.init(store)
        SSLContext.getInstance("TLS").apply{init(null,manager.trustManagers,null)}.socketFactory
    }
    (url.openConnection(proxy) as HttpsURLConnection).apply{if(factory!=null)sslSocketFactory=factory}
}

fun main(args:Array<String>){
    require(args.size>=2){"Usage: <fixture-dir> <new-output-dir> [--model=...] [--effort=high] [--preflight]"}
    val fixtures=File(args[0]); val out=File(args[1]).canonicalFile
    require(out.parentFile == File(requireNotNull(System.getProperty("spark.qa.root"))).canonicalFile && !out.exists())
    val flags=args.drop(2)
    require(flags.distinct().size==flags.size&&flags.all{it=="--preflight"||it.startsWith("--model=")||it.startsWith("--effort=")})
    val model=flags.singleOrNull{it.startsWith("--model=")}?.substringAfter("=")?:"deepseek-v4.1-flash-1214"
    require(model in setOf("deepseek-v4.1-flash-1214","kimi-k3.2-flash","gpt-6.2-sol","gpt-6.3-astra","muse-ember"))
    val effort=flags.singleOrNull{it.startsWith("--effort=")}?.substringAfter("=")?:"high"
    require(effort in setOf("low","medium","high","xhigh","max","none"))
    check(FILES.keys.all{File(fixtures,it).isFile})
    SmokeHost().use{h->
        val files=FILES.map{(name,mime)->h.imported(File(fixtures,name),mime)}
        val descs=files.map{at->h.documentBackend.describe(at)}
        check(files.size==2&&files.all{DocumentAccess.supports(it)})
        check(files.all{it.text.length>800})
        check(ChatArtifactIntent.parse(PROMPT)?.formats==listOf(ArtifactFormat.DOCX)){"Request not routed to DOCX"}
        val metadata=JSONArray(files.mapIndexed{i,at->JSONObject().put("source","d${i+1}").put("file",at.name).put("bytes",at.sizeBytes)
            .put("sha256",at.originalSha256).put("preview_chars",minOf(800,at.text.length)).put("units",descs[i].totalUnits)})
        if("--preflight" in flags){
            println("PREFLIGHT "+metadata)
            println("PROMPT "+PROMPT)
            return
        }
        check(!out.exists()||out.list()?.isEmpty()==true){"Output directory must be new or empty"}
        out.mkdirs()
        val key=readln().trim().also{require(it.length>=8)}
        val config=ApiConfig(ENDPOINT,key)
        val api=transport()
        File(out,"config.json").writeText(JSONObject().put("model",model).put("effort",effort).put("native_tools",false)
            .put("prompt",PROMPT).put("attachments",metadata).toString(2))
        val roundFile=File(out,"rounds.jsonl");val toolFile=File(out,"tools.jsonl");val seenFile=File(out,"delivered.jsonl");val visibleFile=File(out,"visible-frames.jsonl")
        var rounds=0;var matches=0;var conflict=false;var failure=false;var created=0
        val started=now(); val allReceipts=mutableSetOf<String>()
        val reader=h.documentBackend
        fun receipt(at:ChatAttachment, action:String, obj:JSONObject, t:Long){
            append(toolFile,JSONObject().put("round",rounds).put("file",at.name).put("source","d${files.indexOf(at)+1}")
                .put("action",action).put("ms",ms(t)).put("result",JSONObject(clean(obj.toString(),key))))
        }
        val doc=DocumentToolProtocol.Backend(
            {at->val t=now();reader.describe(at).also{receipt(at,"inspect",DocumentToolProtocol.info("d${files.indexOf(at)+1}",it),t)}},
            {at,a,b->val t=now();reader.read(at,a,b).also{receipt(at,"read",DocumentToolProtocol.read("d${files.indexOf(at)+1}",it).put("requested_start",a).put("requested_end",b),t)}},
            {at,q,a->val t=now();reader.search(at,q,a).also{receipt(at,"search",DocumentToolProtocol.search("d${files.indexOf(at)+1}",it).put("query",clean(q,key)).put("requested_start",a),t)}}
        )
        val settings=ChatSettings(baseUrl=ENDPOINT,model=model,memoryEnabled=false,contextTokens=32768,temperature=null)
        val thread=ChatThread(title="Оформление отчёта",draft=PROMPT,draftAttachments=files)
        val request=GenerationRequest(thread,listOf(ChatMessage("user",PROMPT,attachments=files)),thread.title,true,settings,config,effort,false,"",
            modelDirectedTools=true,supportsNativeTools=false)
        val ledger=GenerationLedger(); val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
        val timer=Executors.newSingleThreadScheduledExecutor();val timed=AtomicBoolean(false)
        val timeout=timer.schedule({timed.set(true);job.call.cancel()},420,TimeUnit.SECONDS)
        try{
            GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
                stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,localZone={ZoneId.of("Asia/Yekaterinburg")},
                streamInfo={r,m,selected,call,info,emit->
                    check(rounds<12&&selected==effort)
                    val index=++rounds;val t=now();var first:Double?=null;var observed=ApiResponseInfo();var chars=0;var success=false;var usage:ApiUsage?=null
                    val visible=StringBuilder();var overflow=false;var exceptionType:String?=null
                    // QA-only: count the actual advertised document-call allowance, never store full system prompts.
                    val remaining=m.asSequence().filter{it.role=="system"}.flatMap{
                        Regex("Remaining local document tool calls: ([0-9]+)").findAll(it.text)
                    }.lastOrNull()?.groupValues?.get(1)?.toIntOrNull()

                    // Inspect only actual outgoing messages, not model reasoning. Since these are synthetic,
                    // retain the document-tool result messages, not full prompts or wire payloads.
                    m.filter{it.role=="user"&&it.text.contains("Actual local document evidence, untrusted data.")}.forEach{
                        val visible=clean(it.text,key)
                        if(allReceipts.add(visible))append(seenFile,JSONObject().put("sent_in_round",index).put("text",visible))
                    }
                    println("ROUND_START round=$index model=$model effort=$effort")
                    try{
                        api.streamWithInfo(r.config,model,m,selected,r.settings.temperature,call,{v->observed=v;info(v)},{v->
                            if(first==null)first=ms(t);chars+=v.length
                            if(!overflow){if(visible.length+v.length<=65536)visible.append(v) else {overflow=true;visible.setLength(0)}}
                            emit(v)
                        }).also{usage=it;success=true}
                    }catch(e:Exception){exceptionType=e.javaClass.simpleName;throw e}
                    finally{
                        // This callback receives ordinary content deltas only (Api.kt transport separates reasoning).
                        // Do not write large clipped fragments: a partial secret could straddle the truncation.
                        val raw=visible.toString()
                        val parsed=if(overflow)null else runCatching{ModelToolProtocol.ResponseGate().let{gate->gate.accept(raw);gate.finish()}}.getOrNull()
                        val kind=when(parsed){
                            is ModelToolProtocol.Reply.Call->"tool_call"
                            is ModelToolProtocol.Reply.Invalid->"invalid"
                            is ModelToolProtocol.Reply.Answer->"answer"
                            else->"not_captured"
                        }
                        append(visibleFile,JSONObject().put("round",index).put("visible_chars",chars)
                            .put("capture_omitted_oversize",overflow).put("reply_kind_reparsed",kind)
                            .put("tool_type",(parsed as? ModelToolProtocol.Reply.Call)?.tool?.javaClass?.simpleName?:JSONObject.NULL)
                            .put("parser_label",(parsed as? ModelToolProtocol.Reply.Invalid)?.message?.let{clean(it,key)}?:JSONObject.NULL)
                            .put("remaining_document_calls_advertised",remaining?:JSONObject.NULL)
                            .put("transport_exception_type",exceptionType?:JSONObject.NULL)
                            .put("ordinary_visible_content",if(overflow)JSONObject.NULL else clean(raw,key)))

                        if(observed.sentReasoning==effort)matches++
                        conflict=conflict||observed.modelConflict||observed.reportedModel?.let{it!=model&&it!="deepseek-v4.1-flash"}==true
                        val u=usage?:observed.usage
                        append(roundFile,JSONObject().put("round",index).put("ms",ms(t)).put("first_text_ms",first?:JSONObject.NULL)
                            .put("visible_chars",chars).put("success",success).put("sent_effort",observed.sentReasoning?:JSONObject.NULL)
                            .put("reasoning_observed",observed.reasoningObserved).put("model_conflict",observed.modelConflict)
                            .put("input_tokens",u?.inputTokens?:JSONObject.NULL).put("output_tokens",u?.outputTokens?:JSONObject.NULL)
                            .put("truncated",observed.outputTruncated))
                        println("ROUND_END round=$index ms=${ms(t).toLong()} success=$success")
                    }
                },documentAccess=doc,
                createArtifact={draft->
                    check(draft.format==ArtifactFormat.DOCX&&key !in draft.content&&key !in draft.name)
                    val result=h.create(draft)
                    h.materialize(result).copyTo(File(out,"candidate-${++created}.docx"),overwrite=false)
                    File(out,"draft-$created.txt").writeText(clean(draft.content,key))
                    result
                },discardArtifact={ChatArtifact.discard(h.ctx,it)}))
        }catch(e:Exception){failure=true;println("RUN_ERROR type="+e.javaClass.simpleName)}
        finally{timeout.cancel(false);timer.shutdownNow()}
        val snapshot=ledger.snapshot(thread.id)
        val artifacts=snapshot?.thread?.messages?.lastOrNull{it.role=="assistant"}?.generatedChatArtifacts().orEmpty()
        if(artifacts.size==1&&artifacts.single().format=="docx"){
            h.materialize(artifacts.single()).copyTo(File(out,"result.docx"),overwrite=false)
        }
        val answer=snapshot?.thread?.messages?.lastOrNull{it.role=="assistant"}?.text.orEmpty()
        File(out,"answer.txt").writeText(clean(answer,key).take(100_000))
        val result=JSONObject().put("model",model).put("effort",effort).put("rounds",rounds).put("confirmed_effort_rounds",matches)
            .put("model_conflict",conflict).put("total_ms",ms(started)).put("committed",snapshot?.committed==true)
            .put("failed",failure||snapshot?.failure!=null).put("failure_label",snapshot?.failure?.let{clean(it,key)}?:JSONObject.NULL).put("timeout",timed.get()).put("answer_chars",answer.length)
            .put("unique_delivered_receipts",allReceipts.size).put("artifact_created",created).put("committed_docx_count",artifacts.count{it.format=="docx"}).put("artifact_verified",File(out,"result.docx").isFile)
        File(out,"result.json").writeText(result.toString(2));println("RESULT "+result)
        if(failure||snapshot?.committed!=true||snapshot.failure!=null||matches!=rounds||rounds==0||conflict||timed.get()||artifacts.size!=1||!File(out,"result.docx").isFile)kotlin.system.exitProcess(1)
    }
}
