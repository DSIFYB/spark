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
private fun ms(t:Long)=(System.nanoTime()-t)/1_000_000.0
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

private fun digest(b:ByteArray)=java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString(""){"%02x".format(it.toInt()and 255)}
private fun safe(s:String,key:String)=s.replace(key,"[REDACTED]")
    .replace(Regex("""(?i)Bearer\s+[A-Za-z0-9._~+/-]{8,}=?"""),"Bearer [REDACTED]")
fun main(args:Array<String>){
    require(args.size>=4){"Usage: benchmark-root D05|D06|D07 solo|helper new-output-dir --preflight|--live [--model=...]"}
    val root=File(args[0]);val id=args[1];val mode=args[2];val out=File(args[3]).canonicalFile
    require(id in setOf("D05","D06","D07")&&mode in setOf("solo","helper"))
    require(out.parentFile==File(requireNotNull(System.getProperty("spark.qa.root"))).canonicalFile&&!out.exists())
    val flags=args.drop(4);require(flags.count{it in setOf("--preflight","--live")}==1)
    val model=flags.singleOrNull{it.startsWith("--model=")}?.substringAfter("=")?:"deepseek-v4.1-flash-1214"
    require(model in setOf("deepseek-v4.1-flash-1214","kimi-k3.2-flash","gpt-6.2-sol","gpt-6.3-astra","muse-ember"))
    val cases=JSONArray(File(root,"cases.json").readText());val row=(0 until cases.length()).map{cases.getJSONObject(it)}.single{it.getString("id")==id}
    val originalPrompt=row.getString("prompt")
    // Only the explicit helper authorization is appended; primary deliverable is identical.
    val assignment=row.getString("paired_helper_assignment").trimEnd('.').replace(". ",", ")
    val prompt=if(mode=="helper")originalPrompt+"\nПодключи одного помощника на high, задача: "+assignment else originalPrompt
    val fixture=File(root,"fixtures/$id");val names=row.getJSONArray("files")
    SmokeHost().use{h->
        val owner=newLocalId();val importer=AttachmentImporter(h.ctx)
        val inputs=(0 until names.length()).map{idx->
            val n=names.getString(idx);val mime=when(n.substringAfterLast('.')){
                "docx"->"application/vnd.openxmlformats-officedocument.wordprocessingml.document";"csv"->"text/csv";"txt"->"text/plain";else->error("Unsupported")
            }
            h.repo.stageChatAttachment(owner,h.imported(File(fixture,n),mime),importer)
        }
        val task=h.repo.createWorkTask("Synthetic document benchmark $id",prompt,files=inputs,outputFormat=ArtifactFormat.DOCX,artifactName="Результат",
            baseUrl=ENDPOINT,model=model,reasoning="high",autoOutputs=true,teamMode=false,codingMode=false,parallelHelper=mode=="helper",
            helperAvailableEfforts=listOf("high"),sourceDraftId=owner)
        val actualHelper=WorkHelperIntent.resolve(task)
        check(if(mode=="helper")actualHelper!=null&&actualHelper.effort=="high"&&actualHelper.task==assignment else actualHelper==null){"Helper authorization misparsed: ${actualHelper?.task}"}
        val before=inputs.associate{it.name to digest(checkNotNull(h.repo.openWorkOriginal(task.id,it.id)))}
        check(before.all{(n,v)->v==digest(File(fixture,n).readBytes())})
        if("--preflight" in flags){println("PREFLIGHT id=$id mode=$mode retained=$before helper=${actualHelper!=null} assignment=${actualHelper?.task}");return}
        out.mkdirs()
        val key=readln().trim().also{require(it.length>=8)}
        val cfg=ApiConfig(ENDPOINT,key);val api=transport();val start=System.nanoTime()
        var calls=0;var high=0;var conflict=false;var truncated=false;var helperCalls=0;var timedOut=false
        data class ReaderSlot(val attachment:ChatAttachment,val call:ApiCall,val reader:DocumentAccess)
        var documentReader:ReaderSlot?=null
        val primaryMessages=mutableListOf<String>();val helperRoundIds=mutableSetOf<Int>();val toolResults=mutableListOf<JSONObject>()
        File(out,"config.json").writeText(JSONObject().put("id",id).put("mode",mode).put("model",model).put("effort","high")
            .put("primary_prompt",originalPrompt).put("helper_assignment",if(mode=="helper")assignment else JSONObject.NULL).put("retained_sha256",JSONObject(before)).toString(2))
        fun invoke(current:WorkTask,m:List<RequestMessage>,call:ApiCall,info:(ApiResponseInfo)->Unit,emit:(String)->Unit):ApiUsage?{
            check(current.model==model&&current.reasoning=="high"&&key !in current.prompt&&calls<20)
            val index=++calls;val helper=m.firstOrNull{it.role=="system"}?.text?.contains("explicitly requested auxiliary analyst")==true
            if(helper){helperCalls++;helperRoundIds+=index;check(mode=="helper"&&helperCalls==1)}
            else primaryMessages+=m.filter{it.role=="user"||it.role=="system"}.map{it.text}
            val t=System.nanoTime();var first:Double?=null;var observed=ApiResponseInfo();var usage:ApiUsage?=null;var chars=0;var ok=false
            try{
                return api.streamWorkWithInfo(cfg,model,m,"high",current.temperature,call,{},{x->observed=x;info(x)},{x->if(first==null)first=ms(t);chars+=x.length;emit(x)}).also{usage=it;ok=true}
            }finally{
                if(observed.sentReasoning=="high")high++
                conflict=conflict||observed.modelConflict||observed.reportedModel?.let{it!=model&&!(model=="deepseek-v4.1-flash-1214"&&it=="deepseek-v4.1-flash")}==true;truncated=truncated||observed.outputTruncated;timedOut=timedOut||call.isExpired
                val u=usage?:observed.usage
                File(out,"rounds.jsonl").appendText(JSONObject().put("round",index).put("helper",helper).put("ms",ms(t)).put("first_text_ms",first?:JSONObject.NULL)
                    .put("success",ok).put("sent_effort",observed.sentReasoning?:JSONObject.NULL).put("input_tokens",u?.inputTokens?:JSONObject.NULL).put("output_tokens",u?.outputTokens?:JSONObject.NULL)
                    .put("model_conflict",observed.modelConflict||observed.reportedModel?.let{it!=model&&!(model=="deepseek-v4.1-flash-1214"&&it=="deepseek-v4.1-flash")}==true).put("reported_model",observed.reportedModel?:JSONObject.NULL).put("truncated",observed.outputTruncated).put("visible_chars",chars).toString()+"\n")
            }
        }
        val call=ApiCall()
        val result=call.bounded(900_000L).use{scope->
            WorkRunner.run(task.id,scope.call,WorkBackend(get=h.repo::get,checkpoint=h.repo::checkpoint,writeArtifact=h.repo::writeArtifact,
                model={t,m,c,emit->invoke(t,m,c,{},emit)},modelInfo=::invoke,
                stopReason={if(scope.call.isExpired)"Достигнут предел проверки; готовые этапы сохранены." else "Работа остановлена."},
                stopWasInterrupted={scope.call.isExpired},
                documentTool={current,file,action,apiCall->
                    apiCall.check()
                    check(current==h.repo.get(current.id)&&current.id==task.id&&WorkDocumentTools.selected(current)[action.source]==file&&file.original!=null)
                    val at=checkNotNull(file.documentAttachment())
                    val slot=documentReader
                    val reader=if(slot!=null&&slot.attachment==at&&slot.call===apiCall)slot.reader else {
                        documentReader=null
                        DocumentAccess(h.ctx,originalLoader={candidate->apiCall.check();check(candidate==at);checkNotNull(h.repo.openWorkOriginal(current.id,file.id))},cancellationCheck=apiCall::check)
                            .also{documentReader=ReaderSlot(at,apiCall,it)}
                    }
                    val v=when(action){
                        is WorkDocumentTools.Action.Inspect->DocumentToolProtocol.info(action.source,reader.describe(at))
                        is WorkDocumentTools.Action.Read->DocumentToolProtocol.read(action.source,reader.read(at,action.start,action.end))
                        is WorkDocumentTools.Action.Search->DocumentToolProtocol.search(action.source,reader.search(at,action.query,action.start))
                    }
                    val actual=WorkDocumentTools.result(action,v)
                    check(!DocumentToolProtocol.containsSecret(actual,key))
                    toolResults+=actual
                    File(out,"tools.jsonl").appendText(JSONObject().put("action",WorkDocumentTools.name(action).removePrefix("document_")).put("result",actual).toString()+"\n")
                    actual
                })).also{timedOut=timedOut||scope.call.isExpired}
        }
        val final=result?:h.repo.get(task.id)
        val persisted=h.repo.get(task.id)
        val after=inputs.associate{it.name to digest(checkNotNull(h.repo.openWorkOriginal(task.id,it.id)))}
        val artifacts=final?.artifacts.orEmpty()
        var artifactHash:String?=null
        if(artifacts.size==1&&artifacts.single().format==ArtifactFormat.DOCX){
            val a=artifacts.single();val bytes=checkNotNull(h.repo.openArtifact(task.id,a.id)).use{it.readBytes()}
            check(bytes.size.toLong()==a.sizeBytes)
            val repeated=checkNotNull(h.repo.openArtifact(task.id,a.id)).use{it.readBytes()}
            check(bytes.contentEquals(repeated))
            val saved=File(out,"result.docx");saved.writeBytes(bytes);artifactHash=digest(bytes)
            check(digest(saved.readBytes())==artifactHash)
            java.util.zip.ZipFile(saved).use{check(it.getEntry("word/document.xml")!=null)}
        }
        val memo=final?.helperMemo?.notes.orEmpty()
        fun transmitted(s:String)=s.isNotBlank()&&primaryMessages.any{raw->s in raw||JSONObject.quote(s).removeSurrounding("\"") in raw}
        val contentSent=toolResults.any{v->
            val rows=v.optJSONArray("slices")?:v.optJSONArray("hits")
            rows!=null&&(0 until rows.length()).any{i->val x=rows.getJSONObject(i);transmitted(x.optString("text").ifBlank{x.optString("snippet")})}
        }
        val verified=artifactHash!=null&&File(out,"result.docx").isFile&&persisted?.artifacts==final?.artifacts
        val summary=JSONObject().put("id",id).put("mode",mode).put("model",model).put("effort","high").put("committed",final?.status==WorkStatus.COMPLETE)
            .put("failed",final?.status!=WorkStatus.COMPLETE||final.error!=null||truncated).put("timeout",timedOut).put("model_conflict",conflict).put("rounds",calls)
            .put("confirmed_effort_rounds",high).put("total_ms",ms(start)).put("artifact_verified",verified).put("artifact_sha256",artifactHash?:JSONObject.NULL).put("committed_artifact_count",artifacts.size)
            .put("retained_before_sha256",before.values.single()).put("retained_after_sha256",after.values.single()).put("actual_retained_source_read",contentSent)
            .put("helper_count",helperCalls).put("helper_receipt",JSONObject().put("completed",memo.isNotBlank()&&persisted?.helperMemo==final?.helperMemo)
                .put("count",helperCalls).put("notes_transmitted",transmitted(memo)).put("actual_model_call",helperRoundIds.size==1)
                .put("same_model_effort",helperCalls==1&&high==calls&&!conflict).put("external_or_file_actions",0))
            .put("failure_label",final?.error?.let{safe(it,key)}?:JSONObject.NULL)
        File(out,"result.json").writeText(summary.toString(2));println("RESULT "+summary)
    }
}
