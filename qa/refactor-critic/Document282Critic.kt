package dev.lumen.chat

import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import java.io.FileOutputStream

private const val ASK="сделай лабораторные 3 и 6 в word"
private const val LAB3="LAB03_QUARTZ_731"
private const val LAB6="LAB06_COBALT_419"
private const val KEY="synthetic_critic_not_live_key"
private val body="# Лабораторные работы 3 и 6\n\n## Лабораторная работа 3\n\nЦель: изучить контрольное измерение. $LAB3, значение 0.731.\n\n| Показатель | Значение | Примечание |\n| --- | ---: | --- |\n| Кварц | 0.731 | Контрольное измерение |\n\n## Лабораторная работа 6\n\nРезультат: $LAB6, значение 0.419.\n\n\\[\\frac{a}{b}\\]\n\nВывод: измерения записаны по источнику."
private fun env(name:String="Лабораторные_3_и_6.docx",content:String=body)=JSONObject().put("kind","file").put("name",name).put("content",content).toString()
private enum class Fault { NONE, MALFORMED, UNSAFE_NAME, NO_EVIDENCE, TRUNCATED, CANCELLED, ALWAYS_BAD, MISSING_SOURCE, SECRET, ESCAPED_SECRET, MALFORMED_SECRET, MULTI_ENVELOPE, REPEATED_MALFORMED }
private data class Run(val final:GenerationSnapshot,val modelCalls:Int,val readCalls:Int,val writes:Int,val publicCalls:Int)
private fun run(fixture:CriticDocumentFixture,doc:ChatAttachment?,fault:Fault,native:Boolean=false):Run{
    val access=DocumentAccess(fixture.context)
    val hit3=doc?.let{access.search(it,LAB3,1).hits.firstOrNull{h->LAB3 in h.snippet}?.unit}
    val hit6=doc?.let{access.search(it,LAB6,1).hits.firstOrNull{h->LAB6 in h.snippet}?.unit}
    if(doc!=null)check(hit3!=null&&hit6!=null&&hit3<hit6&&LAB3 !in doc.text&&LAB6 !in doc.text)
    val thread=ChatThread(title="Labs",draft=if(fault==Fault.MISSING_SOURCE)"Сделай лабораторные 3 и 6 в Word из файла" else ASK,draftAttachments=listOfNotNull(doc))
    val req=GenerationRequest(thread,listOf(ChatMessage("user",thread.draft,attachments=thread.draftAttachments)),"Fixture",true,
        ChatSettings(model="deepseek-v4.1-flash-1214",contextTokens=1_000_000,memoryEnabled=false),ApiConfig("https://fixture.invalid/v1",KEY),
        "max",true,"",modelDirectedTools=true,supportsNativeTools=native)
    val ledger=GenerationLedger(); val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val store=ChatStore(fixture.context)
    var calls=0;var reads=0;var writes=0;var web=0
    fun stage(msg:List<RequestMessage>,info:(ApiResponseInfo)->Unit,tools:((List<NativeToolCall>)->Unit)?,delta:(String)->Unit):ApiUsage? {
        calls++
        val wire=msg.joinToString("\n"){it.text}
        check(KEY !in wire && (doc==null||doc.originalSha256 !in wire&&doc.id !in wire))
        if(fault==Fault.MISSING_SOURCE)error("Missing explicit local source caused a provider call")
        if(calls==1&&doc!=null){
            check("Current local document catalog" in wire&&"retained_original_readable_on_demand" in wire)
            check(LAB3 !in wire&&LAB6 !in wire)
            check("Spark local file capability" in wire&&"DOCX" in wire)
            if(System.getenv("CRITIC_BASELINE")!="1"){
                val instruction=wire.lowercase()
                check("template" in instruction&&"scientific" in instruction&&"units" in instruction&&"never invent" in instruction){"Scientific document default or template priority missing from actual Chat prompt"}
            }
        }
        if(fault==Fault.NO_EVIDENCE){delta(env());return null}
        if(calls<=2){
            val target=checkNotNull(if(calls==1)hit3 else hit6)
            if(calls==2)check(LAB3 in wire&&LAB6 !in wire)
            val requested=ModelToolProtocol.Tool.DocumentRead("d1",target,target)
            if(tools==null)delta(ModelToolProtocol.fallbackText(requested))
            else tools(listOf(NativeToolCall("critic-$calls","document_read",JSONObject().put("source","d1").put("start",target).put("end",target).toString())))
            return null
        }
        check(LAB3 in wire&&LAB6 in wire)
        if(calls==4){check("Previous model output was not a valid complete file envelope" in wire);check("формула" !in wire);check("spark-document" in wire)}
        if(fault==Fault.CANCELLED){
            delta(env().take(17));job.call.cancel();job.call.check()
        }
        val payload=when(fault){
            Fault.NONE -> env()
            Fault.UNSAFE_NAME -> env("../escaped.docx")
            Fault.TRUNCATED -> env().take(80)
            Fault.MALFORMED -> if(calls==3) "{\"kind\":\"file\",\"name\":\"Лабораторные.docx\",\"content\":\"формула \\(a/b\\)\"}" else "```spark-document Лабораторные_3_и_6.docx\n$body\n```"
            Fault.SECRET -> env(content=body+"\n"+KEY)
            Fault.ESCAPED_SECRET -> env(content=body+"\n"+KEY).replace(KEY,KEY.map{"\\u%04x".format(it.code)}.joinToString(""))
            Fault.MALFORMED_SECRET -> "{\"kind\":\"file\",\"name\":\"safe.docx\",\"content\":\"bad \\( and "+KEY.map{"\\u%04x".format(it.code)}.joinToString("")+"\"}"
            Fault.MULTI_ENVELOPE -> if(calls==3)JSONObject().put("kind","files").put("files",org.json.JSONArray()
                .put(JSONObject().put("name","lab3.docx").put("content","# Лабораторная работа 3\n$LAB3"))
                .put(JSONObject().put("name","lab6.docx").put("content","# Лабораторная работа 6\n$LAB6"))).toString()
                else "```spark-document Лабораторные_3_и_6.docx\n$body\n```"
            Fault.REPEATED_MALFORMED -> "{\"kind\":\"file\",\"name\":\"safe.docx\",\"content\":\"bad \\(a/b\\)\"}"
            Fault.ALWAYS_BAD -> "Файл создан." 
            else -> error("unexpected")
        }
        if(fault==Fault.TRUNCATED) info(ApiResponseInfo(outputTruncated=true))
        delta(payload.take(17))
        check(ledger.snapshot(thread.id)?.text.orEmpty().isEmpty()){"Raw file envelope visible during generation"}
        delta(payload.drop(17))
        return null
    }
    GenerationRunner.run(ledger,job,GenerationBackend(
        save=store::saveChat,readImage={error("No image")},committed={},
        stream={_,_,_,_->error("No metadata seam")},
        streamInfo={_,msg,effort,_,info,delta->check(effort=="max");stage(msg,info,null,delta)},
        nativeStream={_,msg,effort,_,mode,info,tools,delta->check(effort=="max");if(calls==3)check(!mode.allowCalls);stage(msg,info,tools,delta)},
        elapsedMillis={System.nanoTime()/1_000_000L},
        search={_,_,_->web++;error("Private content may not be searched publicly")},
        createArtifact={draft->writes++;ChatArtifact.create(fixture.context,draft)},
        discardArtifact={record->ChatArtifact.discard(fixture.context,record)},
        documentAccess=DocumentToolProtocol.Backend(access::describe,{attachment,first,last->
            reads++;check(attachment.id==doc?.id&&first==last&&first in listOf(hit3,hit6));access.read(attachment,first,last)
        },access::search)
    ))
    val final=checkNotNull(ledger.snapshot(thread.id))
    check(web==0)
    if(final.failure==null&&writes>0){
        val saved=checkNotNull(store.getChat(thread.id))
        val output=checkNotNull(saved.messages.last().chatArtifact)
        val file=ChatArtifact.materialize(fixture.context,output).file
        check(file.exists()&&file.length()==output.sizeBytes)
        ZipFile(file).use{archive->
            val xml=archive.getInputStream(checkNotNull(archive.getEntry("word/document.xml"))).bufferedReader().use{it.readText()}
            check(LAB3 in xml&&LAB6 in xml&&"0.731" in xml&&"0.419" in xml&&"<w:tbl>" in xml&&"<m:f>" in xml)
        }
    }
    return Run(final,calls,reads,writes,web)
}
private fun workStyle(fixture:CriticDocumentFixture){
    val repo=WorkspaceRepository(fixture.context)
    val prompt="Создай короткий specimen.docx с инструкцией. Мой шаблон: разделы Цель и Итог, без таблиц."
    val task=repo.createWorkTask("Study",prompt,baseUrl="https://fixture.invalid/v1",model="fixture",autoOutputs=true)
    val source="# Инструкция\n\n## Цель\n\nПроверить образец.\n\n## Итог\n\nРезультат записан."
    var calls=0
    val result=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(
        get=repo::getWorkTask,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
        model={current,msgs,_,emit->
            calls++
            val packet=JSONObject(msgs.last().text)
            check(current.id==task.id&&packet.getString("user_task")==prompt)
            val target=packet.getJSONArray("output_targets").getJSONObject(0)
            val guidance=target.getString("guidance").lowercase()
            check("template" in guidance&&"formatting requirements" in guidance&&"where supported" in guidance&&"scientific" in guidance&&"never invent" in guidance)
            check(target.getString("name")=="specimen.docx")
            emit(JSONObject().put("answer","Текст подготовлен.").put("files",org.json.JSONArray().put(
                JSONObject().put("step_id",target.getString("step_id")).put("content",source))).toString());null
        }
    )))
    check(result.status==WorkStatus.COMPLETE&&calls==1&&result.artifacts.size==1){result.error.orEmpty()}
    repo.openArtifact(result.id,result.artifacts.single().id)!!.use { input ->
        java.util.zip.ZipInputStream(input).use { zip ->
            var found=false
            while(true){val entry=zip.nextEntry?:break
                if(entry.name=="word/document.xml"){
                    val xml=zip.readBytes().toString(Charsets.UTF_8)
                    check("Цель" in xml&&"Итог" in xml&&"<w:tbl>" !in xml);found=true;break
                }
            };check(found)
        }
    }
    println("PASS actual Work quick compose sees template priority and restrained scientific default; user's explicit no-table source materializes unchanged, not forced into template")
}

fun main(args:Array<String>){
    val dir=File(args[0]);val home=Files.createTempDirectory("spark-282-independent").toFile()
    try{
        val fixture=CriticDocumentFixture(dir,home)
        val doc=fixture.import("microbiology.docx")
        check(doc.truncated)
        for(native in listOf(false,true)){
            val good=run(fixture,doc,Fault.NONE,native)
            check(good.final.failure==null&&good.modelCalls==3&&good.readCalls==2&&good.writes==1){"control failed: $good"}
            println("PASS exact screenshot wording, native=$native, two real retained source reads and one actual DOCX with both measurements")
            val bad=run(fixture,doc,Fault.ALWAYS_BAD,native)
            check(bad.final.failure!=null&&bad.writes==0&&bad.modelCalls in 3..4)
            val forged=run(fixture,doc,Fault.NO_EVIDENCE,native)
            check(forged.final.failure!=null&&forged.writes==0&&forged.readCalls==0)
            val unsafe=run(fixture,doc,Fault.UNSAFE_NAME,native)
            check(unsafe.final.failure!=null&&unsafe.writes==0&&unsafe.modelCalls==3)
            val trunc=run(fixture,doc,Fault.TRUNCATED,native)
            check(trunc.final.failure!=null&&trunc.writes==0&&trunc.modelCalls==3)
            val cancelled=run(fixture,doc,Fault.CANCELLED,native)
            check(cancelled.final.stopped&&cancelled.writes==0&&cancelled.modelCalls==3)
            println("PASS fail closed on missing source receipt, unsafe path, truncation, repeated malformed response, cancellation; native=$native")
        }
        val missing=run(fixture,null,Fault.MISSING_SOURCE)
        check(missing.final.failure!=null&&missing.modelCalls==0&&missing.writes==0)
        println("PASS missing explicit source never sent to provider")
        // Real writer -> externally rendered Word document. Many rows span pages.
        val tables=buildString{
            append("# Научный отчёт\n\n## Результаты\n\nИзмерения контрольных образцов.\n\n")
            append("| ОБРАЗЕЦ | ИЗМЕРЕНИЕ | НАБЛЮДЕНИЕ |\n| :---: | ---: | --- |\n")
            for(i in 1..80)append("| ROWMARK%03d | %d.731 | Изучен контрольный образец, отмечена устойчивость результата и приведены результаты наблюдений. |\n".format(java.util.Locale.ROOT,i,i))
            append("\n## Вывод\n\nENDMARK282. Все строки включены.\n")
        }
        FileOutputStream(File(dir,"scientific-table.docx")).use{ArtifactEncoding.write(ArtifactFormat.DOCX,tables,it)}
        println("PASS production Word encoder generated 80-row fixture for external rendering")
        if(System.getenv("CRITIC_BASELINE")!="1")workStyle(fixture)
        for(native in listOf(false,true)){
            val corrected=run(fixture,doc,Fault.MALFORMED,native)
            if(System.getenv("CRITIC_BASELINE")=="1"){
                check(corrected.final.failure!=null&&corrected.writes==0&&corrected.modelCalls==3)
                println("BASELINE BUG REPRODUCED: malformed provider file response after both source receipts fails, native=$native")
            }else{
                check(corrected.final.failure==null&&corrected.writes==1&&corrected.readCalls==2&&corrected.modelCalls in 3..4){"malformed recovery failed: $corrected"}
                check(visibleGenerationProgress(corrected.final.progress).any{it.label=="Исправляю формат документа"})
                println("PASS malformed provider document response recovered, native=$native, calls=${corrected.modelCalls}; no duplicate reads or file writes")
                val repeated=run(fixture,doc,Fault.REPEATED_MALFORMED,native)
                check(repeated.final.failure!=null&&repeated.writes==0&&repeated.modelCalls==4)
                val multi=run(fixture,doc,Fault.MULTI_ENVELOPE,native)
                check(multi.final.failure==null&&multi.writes==1&&multi.readCalls==2&&multi.modelCalls==4)
                for(credential in listOf(Fault.SECRET,Fault.ESCAPED_SECRET,Fault.MALFORMED_SECRET)){
                    val secret=run(fixture,doc,credential,native)
                    check(secret.final.failure!=null&&secret.writes==0&&secret.modelCalls==3)
                    check(secret.final.thread.messages.none{it.text.contains(KEY)})
                }
                println("PASS same-format bounded multi-envelope correction creates one requested doc; credential echo rejected without retry")
            }
        }
    }finally{home.deleteRecursively()}
}
