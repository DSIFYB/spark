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

private object NoResolver: ContentResolver() {
    override fun getType(uri:Uri): String? = error("No external IO")
    override fun query(uri:Uri, projection:Array<String>?, selection:String?, selectionArgs:Array<String>?, sortOrder:String?):Cursor? = error("No external IO")
    override fun openInputStream(uri:Uri): InputStream? = error("No external IO")
}
private const val request = "Подготовь файлы DOCX, TXT и заметку в MD о круговороте воды."
private const val md = "# Заметка\n\nЗаметка о круговороте воды"
private const val docx = "# Круговорот воды\n\nВода испаряется и выпадает осадками."
private const val txt = "Короткое объяснение: осадки возвращают воду."
private val outputs = linkedMapOf("water.docx" to docx, "facts.txt" to txt, "note.md" to md)

private fun envelope(files: Map<String,String> = outputs) = JSONObject().put("kind","files")
    .put("files", JSONArray(files.entries.map { JSONObject().put("name",it.key).put("content",it.value) })).toString()
private fun record(ctx:Context, fmt:ArtifactFormat, name:String, data:String) =
    ChatArtifact.create(ctx,ChatArtifactReply.Draft(fmt,name,data))

private data class Run(val snap:GenerationSnapshot,val calls:Int,val writes:Int)
private fun run(
    ctx:Context, thread:ChatThread, payload:String,
    historyFailure:Boolean = false, failWriteAt:Int = 0, cancelWriteAt:Int = 0,
    planWithoutEvidence:Boolean = false, onStream:(String)->Unit = {}
):Run {
    val store=ChatStore(ctx)
    val req=GenerationRequest(thread,thread.messages+ChatMessage("user",thread.draft),thread.title,true,
        ChatSettings(model="critic-fixture",contextTokens=8192),ApiConfig("https://critic-fixture.invalid/v1","test-only-no-network"),
        null,true,"",modelDirectedTools=true,supportsNativeTools=true)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req)); check(ledger.claim(job.id)===job)
    var calls=0
    var writes=0
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={ value->
            if(value.messages.lastOrNull()?.role=="assistant"&&value.messages.last().generatedChatArtifacts().size>1){
                check(ledger.snapshot(thread.id)?.text.orEmpty().isEmpty()){"Success visible before durable history"}
                if(historyFailure)error("Injected disk failure")
            }
            store.saveChat(value)
        },
        readImage={ error("No image expected") },
        committed={},
        stream={ _,msgs,_,delta->
            calls++
            check(calls==1){"Additional paid request"}
            onStream(msgs.last().text)
            val split=payload.length.coerceAtMost(24)
            delta(payload.substring(0,split))
            check(ledger.snapshot(thread.id)?.text.orEmpty().isEmpty()){"Raw file protocol leaked in streaming"}
            delta(payload.substring(split))
            check(ledger.snapshot(thread.id)?.text.orEmpty().isEmpty()){"Raw file protocol leaked in streaming"}
            null
        },
        elapsedMillis={ System.nanoTime()/1_000_000L },
        search={ query,_,_->
            check(planWithoutEvidence&&query=="актуальные новости"){"Unexpected search"}
            emptyList()
        },
        planInfo={ _,_,_,_,_,emit->
            check(planWithoutEvidence){"Unexpected extra planning model call"}
            emit("""{"queries":["актуальные новости"]}""");null
        },
        tool={ _,_,_->error("Unexpected utility override") },
        nativeStream={ _,_,_,_,_,_,_,_->error("Unexpected native/tool round") },
        createArtifact={ draft->
            writes++
            if(writes==failWriteAt)error("Injected file writer failure")
            ChatArtifact.create(ctx,draft).also{if(writes==cancelWriteAt)job.call.cancel()}
        },
        discardArtifact={ ChatArtifact.discard(ctx,it) }
    ))
    return Run(checkNotNull(ledger.snapshot(thread.id)),calls,writes)
}

private fun batchDelivery(ctx:Context) {
    val store=ChatStore(ctx)
    check(ChatArtifactIntent.resolve(listOf(ChatMessage("user","Сделай DOCX, PDF и заметку в MD")))?.formats
        ?.toSet()==setOf(ArtifactFormat.DOCX,ArtifactFormat.PDF,ArtifactFormat.MD)){"Exact user request did not resolve"}
    for (quote in listOf("Расскажи, как создать DOCX, PDF и заметку в MD", "Объясни разницу между DOCX, PDF и MD", "Напиши сравнение DOCX, PDF и MD")) {
        check(ChatArtifactIntent.resolve(listOf(ChatMessage("user",quote)))==null){"Non-file request captured: $quote"}
    }
    val legacy = record(ctx,ArtifactFormat.MD,"earlier.md","Earlier chat attachment")
    val legacyMsg=ChatMessage("assistant","Создан один старый файл.",chatArtifact=legacy)
    val thread=store.newChat().copy(title="Review",messages=listOf(ChatMessage("user","Сделай MD файл"),legacyMsg),draft=request)
    store.saveChat(thread)
    val outcome=run(ctx,thread,envelope()){ wire->
        check(listOf("DOCX","TXT","MD").all{wire.contains(it,ignoreCase=true)}&&"files" in wire){"No batch envelope instruction on the actual model request"}
    }
    check(outcome.calls==1&&outcome.writes==3&&outcome.snap.committed&&outcome.snap.failure==null)
    val actual=checkNotNull(store.getChat(thread.id))
    val answer=actual.messages.last()
    check(visibleGenerationProgress(answer.generationProgress).map{it.label}.containsAll(listOf("Готовлю содержимое файлов","Создаю файлы")))
    check(answer.role=="assistant"&&outputs.keys.all{it in answer.text}){"No complete batch summary in history"}
    check(actual.messages[1].chatArtifact==legacy){"Legacy singleton failed to round-trip"}
    val refs=ChatFileProjection.list(actual).filterIsInstance<ChatFileRef.Generated>()
    check(refs.size==4&&refs.map{it.name}.toSet()==outputs.keys+legacy.name)
    check(refs.filter{it.messageId==answer.id}.map{it.record.cacheId}.distinct().size==3){"Batch instance identity not unique"}
    for (ref in refs) {
        check(ChatFileProjection.resolve(actual,ref)==ref)
        check(ChatFileProjection.resolve(store.newChat(),ref)==null)
        val neighbor=refs.firstOrNull{it.messageId==ref.messageId&&it.record!=ref.record}
        if(neighbor!=null){
            check(ChatFileProjection.resolve(actual,ref.copy(record=ref.record.copy(cacheId=neighbor.record.cacheId)))==null)
            check(ChatFileProjection.resolve(actual.copy(messages=actual.messages.dropLast(1)),ref)==null)
        }
        val file=ChatArtifact.materialize(ctx,ref.record).file
        check(file.exists()&&file.length()==ref.record.sizeBytes){"Referenced real bytes missing"}
        if(ref.name.endsWith(".docx")){
            val source=checkNotNull(DocumentSourceResolver.chat(actual,ref.messageId,ref.record.cacheId))
            check(source.name==ref.name&&source.text==docx)
            check(DocumentSourceResolver.resolve(ctx,source.origin)==source)
            check(DocumentSourceResolver.chat(actual,ref.messageId)==null){"Old open route ambiguously selected a batch document"}
            ZipFile(file).use{zip->
                val xml=zip.getInputStream(zip.getEntry("word/document.xml")).bufferedReader().use{it.readText()}
                check("Вода испаряется и выпадает осадками." in xml)
            }
        } else check(file.readText()==(outputs[ref.name]?:legacy.content))
    }
    val effective=ContextBuilder.build(actual.messages,ChatSettings(model="critic-fixture",contextTokens=8192)).messages
    val serialized=effective.joinToString("\n"){it.text}
    check(outputs.values.all{it in serialized}&&legacy.content in serialized)
    check(refs.none{it.record.cacheId in serialized||it.record.sourceSha256 in serialized||it.record.fileSha256 in serialized})
    check(effective.none{it.chatArtifact!=null||it.generatedChatArtifacts().isNotEmpty()})
    val q=run(ctx,store.newChat().copy(draft="Можешь подготовить файлы DOCX, TXT и MD?"),"")
    check(q.calls==0&&q.writes==0&&q.snap.failure==null)
    val persistedClarifier=checkNotNull(store.getChat(q.snap.chatId))
    check(persistedClarifier.messages.last().awaitingArtifactFormats.toSet()==setOf("docx","txt","md"))
    val continuation=run(ctx,persistedClarifier.copy(draft="Круговорот воды"),envelope())
    check(continuation.calls==1&&continuation.writes==3&&continuation.snap.failure==null)
    check(continuation.snap.thread.messages.last().generatedChatArtifacts().size==3)
    println("PASS accepted batch: exact DOCX/PDF/MD request routes; one model stream gives three verified DOCX/TXT/MD files, legacy and clarification survive reopen; per-file current-chat identity and context checked")
}

private fun batchRejection(ctx:Context) {
    val store=ChatStore(ctx)
    val cache=File(ctx.cacheDir,"workspace-artifacts")
    val initialFiles=cache.list().orEmpty().toSet()
    val invalids=listOf(
        envelope(outputs.filterKeys{it!="note.md"}),
        envelope(linkedMapOf("water.docx" to docx,"NOTE.MD" to md,"note.md" to "duplicate")),
        envelope(linkedMapOf("../water.docx" to docx,"facts.txt" to txt,"note.md" to md)),
        envelope(linkedMapOf("water.docx" to "x".repeat(100_001),"facts.txt" to txt,"note.md" to md)),
        envelope(linkedMapOf("water.docx" to "x".repeat(50_001),"facts.txt" to "x".repeat(50_000),"note.md" to md)),
        envelope(linkedMapOf("water.docx" to "漢".repeat(85_340),"facts.txt" to txt,"note.md" to md)),
        envelope()+" trailing"
    )
    for(payload in invalids){
        val invalid=run(ctx,store.newChat().copy(draft=request),payload)
        check(invalid.calls==1&&invalid.writes==0&&!invalid.snap.failure.isNullOrBlank()&&invalid.snap.text.isBlank())
        check(ChatFileProjection.list(invalid.snap.thread).isEmpty()&&invalid.snap.thread.messages.none{it.role=="assistant"})
    }
    fun fails(run:Run, stopped:Boolean=false) {
        check(run.calls==1&&run.snap.stopped==stopped&&run.snap.text.isBlank()&&(stopped||!run.snap.failure.isNullOrBlank())) {
            "Failure/cancel exposed a success reply: ${run.snap}"
        }
        check(ChatFileProjection.list(run.snap.thread).isEmpty()&&ChatFileProjection.list(checkNotNull(store.getChat(run.snap.chatId))).isEmpty())
        check(store.getChat(run.snap.chatId)?.messages?.map{it.role}==listOf("user")){"Prior user request disappeared or false assistant added"}
    }
    val writer=run(ctx,store.newChat().copy(draft=request),envelope(),failWriteAt=2)
    check(writer.writes==2);fails(writer)
    val cancelled=run(ctx,store.newChat().copy(draft=request),envelope(),cancelWriteAt=1)
    check(cancelled.writes==1);fails(cancelled,true)
    val disk=run(ctx,store.newChat().copy(draft=request),envelope(),historyFailure=true)
    check(disk.writes==3);fails(disk)
    val recentRequest="Сделай DOCX и PDF по актуальным новостям"
    val currentEvidence=run(ctx,store.newChat().copy(draft=recentRequest),envelope(),planWithoutEvidence=true)
    check(currentEvidence.calls==0&&currentEvidence.writes==0&&currentEvidence.snap.failure.orEmpty().contains("источник"))
    val recentChat=checkNotNull(store.getChat(currentEvidence.snap.chatId))
    check(recentChat.draft==recentRequest||recentChat.messages.singleOrNull()?.let{it.role=="user"&&it.text==recentRequest}==true){"Declined network batch lost the request"}
    check(recentChat.messages.none{it.role=="assistant"}&&ChatFileProjection.list(recentChat).isEmpty())
    val temporary=run(ctx,store.newTemporaryChat().copy(draft=request),envelope())
    check(temporary.calls==0&&temporary.writes==0&&!temporary.snap.failure.isNullOrBlank()&&ChatFileProjection.list(temporary.snap.thread).isEmpty())
    check(cache.list().orEmpty().toSet()==initialFiles){"Rollback left staged files or removed prior files"}
    println("PASS rejected batch: missing/duplicate/path/oversize/trailing, cancellation/local-write/commit errors and temporary-chat exclusion expose no attachment or false success")
}

fun main(){
    val home=Files.createTempDirectory("spark-independent-multi").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoResolver)
    try{
        batchDelivery(ctx)
        batchRejection(ctx)
    }finally{home.deleteRecursively()}
}
