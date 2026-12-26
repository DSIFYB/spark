package dev.lumen.chat

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

private const val PDF_LAB="TARGET_LAB07_P061_QUARTZ"
private const val PDF_LATE="TARGET_LATE_P114_IRIDIUM"
private const val DOCX_LAB="TARGET_LAB07_SECTION061_QUARTZ"
private const val DOCX_LATE="TARGET_LATE_SECTION114_IRIDIUM"
private const val REQ="Лабораторная работа 7: прочитай страницу 61 из документа."
private const val KEY="synthetic-document-scope-key"

private fun seek(access:DocumentAccess,file:ChatAttachment,needle:String,evidence:String=needle):DocumentHit {
    var start=1
    val total=access.describe(file).totalUnits
    while(start<=total){
        val result=access.search(file,needle,start)
        check(result.scannedThrough>=start&&result.scannedThrough<=total)
        if(needle.contains("№"))check(result.hits.none{"DECOY_LAB70_NOT_TARGET" in it.snippet}){"Lab 70 matched lab 7"}
        result.hits.firstOrNull{evidence in it.snippet}?.let{return it}
        val next=result.nextStart?:break
        check(next>start&&next==result.scannedThrough+1){"Non-advancing search continuation"}
        start=next
    }
    error("Could not locate exact retained-source marker")
}
private data class DocRun(val snapshot:GenerationSnapshot,val calls:Int,val reads:Int,val searched:Int,val created:Int)

/** Uses actual persisted attachment metadata, actual local DocumentAccess,
 * actual model/runner protocol dispatch; only the AI and public network are
 * controlled. The wrapper asserts the exact scoped attachment in each call. */
private fun ask(store:ChatStore,access:DocumentAccess,selected:ChatAttachment?,expectedMarker:String?,
                native:Boolean=false,prompt:String=REQ,start:Int=61,
                requireReceipt:Boolean=true,artifactContext:android.content.Context?=null,skipRead:Boolean=false,
                legacyChain:Boolean=false):DocRun {
    val history=if(selected==null)emptyList()else listOf(
        ChatMessage("user","Учебный файл",attachments=listOf(selected)),
        ChatMessage("assistant","Готов к разбору.")
    )+if(legacyChain)listOf(ChatMessage("user","Сделай лабораторную работу 3."),
        ChatMessage("assistant","Предыдущий документ готов."))else emptyList()
    val stored=store.newChat().copy(messages=history,draft=prompt).also(store::saveChat)
    val thread=checkNotNull(store.getChat(stored.id))
    val settings=ChatSettings(model="fixture",contextTokens=1_000_000,memoryEnabled=false)
    val request=GenerationRequest(thread,thread.messages+ChatMessage("user",prompt),"Fixture",true,settings,
        ApiConfig("https://doc-scope-fixture.invalid/v1",KEY),null,true,"",
        modelDirectedTools=true,supportsNativeTools=native)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
    var calls=0;var reads=0;var searched=0;var created=0
    val args=org.json.JSONObject().put("source","d1").put("start",start).put("end",start).toString()
    val frame=ModelToolProtocol.MARKER+"\n"+org.json.JSONObject(args).put("tool","document_read")
    fun answer()=if(artifactContext==null) "Результат по локальному источнику: "+(expectedMarker?:"FABRICATED_SCAN_FACT")
        else org.json.JSONObject().put("kind","file").put("name","Лабораторная_7.docx")
            .put("content","# Лабораторная работа 7\n\nИсточник: PDF, физическая страница 61.\n\nКонтрольное измерение: 0.731. Подтверждённый фрагмент: "+expectedMarker).toString()
    fun checkWire(messages:List<RequestMessage>) {
        val wire=messages.joinToString("\n"){it.text}
        if(calls==1&&selected!=null&&requireReceipt){
            check(wire.contains("Current local document catalog")&&wire.contains("retained_original_readable_on_demand"))
            check(!wire.contains(selected.id)&&!wire.contains(selected.originalSha256)&&wire.length<15_000)
            if(expectedMarker!=null)check(!wire.contains(expectedMarker)){"Late evidence appeared before local read"}
        }
        if(calls>1&&expectedMarker!=null){
            check(wire.contains(expectedMarker)&&wire.contains("\"unit\":$start")&&wire.contains("Actual local document evidence"))
            check(!wire.contains(checkNotNull(selected).originalSha256)&&!wire.contains(selected.id))
        }
    }
    GenerationRunner.run(ledger,job,GenerationBackend(
        save=store::saveChat,readImage={error("No image")},committed={},
        stream={_,messages,_,emit->
            calls++;checkWire(messages)
            emit(if(calls==1&&!skipRead)frame else answer());null
        },
        nativeStream={_,messages,_,_,mode,_,tools,emit->
            calls++;checkWire(messages)
            if(calls==1){
                if(selected!=null&&requireReceipt)check(mode.allowCalls&&mode.definitions.toString().contains("document_read")&&!mode.definitions.toString().contains("\"name\":\"search\""))
                tools(listOf(NativeToolCall("fixture-local","document_read",args)))
            }else emit(answer())
            null
        },
        elapsedMillis={System.nanoTime()/1_000_000L},
        search={_,_,_->searched++;error("Unplanned public search")},
        createArtifact={draft->created++;try{ChatArtifact.create(checkNotNull(artifactContext),draft)}catch(e:Throwable){e.printStackTrace();throw e}},
        discardArtifact={record->ChatArtifact.discard(checkNotNull(artifactContext),record)},
        documentAccess=DocumentToolProtocol.Backend(
            describe=access::describe,
            read={attachment,first,last->
                reads++;check(selected!=null&&attachment.id==selected.id&&attachment.originalSha256==selected.originalSha256)
                check(first==start&&last==start)
                access.read(attachment,first,last)
            },
            search=access::search
        )
    ))
    return DocRun(checkNotNull(ledger.snapshot(thread.id)),calls,reads,searched,created)
}

fun main(args:Array<String>){
    val dir=File(args[0])
    val home=Files.createTempDirectory("spark-actual-large-reader-critic").toFile()
    try {
        val fixture=CriticDocumentFixture(dir,home)
        val pdf=fixture.import("manual.pdf")
        val docx=fixture.import("manual.docx")
        val access=DocumentAccess(fixture.context)
        val pdfInfo=access.describe(pdf)
        check(pdfInfo.kind==DocumentUnitKind.PDF_PAGE&&pdfInfo.totalUnits==120)
        check(access.read(pdf,61,61).slices.single().let{it.unit==61&&PDF_LAB in it.text&&"0.731" in it.text&&!it.truncated})
        check(access.read(pdf,114,114).slices.single().let{it.unit==114&&PDF_LATE in it.text&&"0.419" in it.text&&!it.truncated})
        check(seek(access,pdf,"Лабораторная работа № 7",PDF_LAB).unit==61)
        check(seek(access,pdf,PDF_LATE).unit==114)
        val firstRead=access.read(pdf,1,120)
        check(firstRead.nextStart!=null&&firstRead.nextStart==firstRead.slices.last().unit+1&&firstRead.truncated)
        check(firstRead.slices.sumOf{it.text.length}<=32_000&&firstRead.slices.size<=12)
        val docInfo=access.describe(docx)
        check(docInfo.kind==DocumentUnitKind.DOCX_PARAGRAPH&&docInfo.totalUnits>120)
        val lab=seek(access,docx,"Лабораторная работа № 7",DOCX_LAB)
        val late=seek(access,docx,DOCX_LATE)
        check(lab.unit>61&&late.unit>lab.unit&&DOCX_LAB in access.read(docx,lab.unit,lab.unit).slices.single().text)
        check(DOCX_LATE in access.read(docx,late.unit,late.unit).slices.single().text)
        println("PASS exact retained PDF p61/p114, real physical 120 pages and bounded read/search continuations; DOCX late evidence in logical paragraphs (not fabricated Word pages), 96 MiB heap")
        val store=ChatStore(fixture.context)
        val fallback=ask(store,access,pdf,PDF_LAB,prompt="Реши лабораторную работу 7.",legacyChain=true)
        check(fallback.reads==1&&fallback.searched==0&&fallback.calls==2&&fallback.snapshot.failure==null)
        check(PDF_LAB in fallback.snapshot.thread.messages.last().text&&"стр. 61" in fallback.snapshot.thread.messages.last().text)
        val artifactPrompt=if(System.getenv("CRITIC_ARTIFACT_DIRECT")=="1"){
            println("Diagnostic direct output wording (compound command stays default acceptance probe)")
            "Создай файл DOCX с решением лабораторной работы 7 со страницы 61 прикреплённого документа."
        }else "Реши лабораторную работу 7 со страницы 61 прикреплённого документа и создай файл DOCX с решением."
        val made=ask(store,access,pdf,PDF_LAB,prompt=artifactPrompt,artifactContext=fixture.context)
        check(made.calls==2&&made.reads==1&&made.created==1&&made.searched==0&&made.snapshot.failure==null){"Artifact after p61: calls=${made.calls}, reads=${made.reads}, created=${made.created}, web=${made.searched}, failure=${made.snapshot.failure}, text=${made.snapshot.thread.messages.lastOrNull()?.text}"}
        val output=checkNotNull(made.snapshot.thread.messages.last().chatArtifact)
        val outputFile=File(fixture.context.cacheDir,"workspace-artifacts/${output.cacheId}.docx")
        check(outputFile.isFile&&outputFile.length()==output.sizeBytes)
        ZipFile(outputFile).use{archive->
            val xml=archive.getInputStream(checkNotNull(archive.getEntry("word/document.xml"))).bufferedReader().use{it.readText()}
            check(PDF_LAB in xml&&"0.731" in xml&&"страница 61" in xml)
        }
        val ungrounded=ask(store,access,pdf,PDF_LAB,prompt=artifactPrompt,artifactContext=fixture.context,skipRead=true)
        check(ungrounded.created==0&&ungrounded.reads==0&&ungrounded.snapshot.failure!=null)
        check(ungrounded.snapshot.thread.messages.none{it.hasGeneratedChatArtifacts()})
        println("PASS actual DOCX created only after local p61 receipt; independently read back XML with source marker and exact value; premature envelope did not create a file")
        val neighbor=fixture.import("neighbor.pdf")
        val native=ask(store,access,neighbor,"NEIGHBOR_LAB07_P061_COBALT",native=true)
        check(native.reads==1&&native.searched==0&&native.calls==2&&native.snapshot.failure==null)
        val unscoped=ask(store,access,null,null,requireReceipt=false)
        check(unscoped.reads==0&&unscoped.searched==0&&unscoped.snapshot.thread.messages.none{it.role=="assistant"&&PDF_LAB in it.text})
        val legacy=pdf.copy(originalPath="",originalSha256="")
        check(!DocumentAccess.supports(legacy)&&runCatching{access.read(legacy,61,61)}.isFailure)
        val legacyRun=ask(store,access,legacy,null,requireReceipt=false)
        check(legacyRun.reads==0&&legacyRun.searched==0)
        println("PASS persisted same-chat fallback/native local receipt scoped to selected file, different chat cannot use stale d1, old preview-only cannot reopen retained source via same UUID")

        val mixed=fixture.import("mixed.pdf")
        val scanOnly=fixture.import("scan.pdf")
        check(scanOnly.text.isBlank()&&scanOnly.truncated&&fixture.importer.hasOriginal(scanOnly))
        val scanOnlyRead=access.read(scanOnly,1,1)
        check(scanOnlyRead.slices.single().text.isBlank()&&1 in scanOnlyRead.incompleteUnits&&scanOnlyRead.truncated)
        val scan=access.read(mixed,2,2)
        check(scan.slices.single().text.isBlank()&&2 in scan.incompleteUnits&&scan.truncated)
        check(access.read(mixed,1,1).slices.single().text.contains("FIRST_PAGE_TEXT_ONLY"))
        val blank=ask(store,access,mixed,null,prompt="Прочитай страницу 2 из прикреплённого документа.",start=2)
        check(blank.reads==1&&blank.searched==0)
        check(blank.snapshot.thread.messages.none{it.role=="assistant"&&"FABRICATED_SCAN_FACT" in it.text}){"Provider's unsupported claim escaped scan/no-text guard"}
        println("PASS real image-only page distinctly incomplete, controlled model's unsupported scan claim rejected, no OCR or public lookup invented")

        val raw=File(home,"lumen_local_v1/originals/${pdf.id}")
        val changed=raw.readBytes();changed[changed.lastIndex]=(changed.last().toInt() xor 1).toByte();raw.writeBytes(changed)
        check(runCatching{access.read(pdf,61,61)}.isFailure)
        println("PASS same-size original-byte corruption rejected by retained hash")
    } finally {home.deleteRecursively()}
}
