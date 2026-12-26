package dev.lumen.chat

import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.*
import org.json.JSONObject
import org.json.JSONArray

private const val HEADER="[SPARK_DOCX_STYLE v=2 paper=A4 font=TNR pt=14 heading_pt=16 line=1.5 margins_mm=30,15,20,20 first_mm=12.5 body=justify title=center footer=center cover=hide]"
private const val OLD="[SPARK_DOCX_STYLE title=center body=justify first_line=1.25cm]"
private const val ENDPOINT="https://fixture.invalid/v1"
private const val EDIT="Создай отдельный файл DOCX из приложенного документа: замени в строке LT-017 значение 0.237 на 0.327. Сохрани остальной текст и оформление. Оригинал не перезаписывай."
private const val INPUT="# Реестр контрольных проб\n\nLT-001 — 0.110\n\nLT-017 — 0.237\n\nLT-039 — повтор"
private fun write(out:File,name:String,raw:String)=File(out,name).also{f->f.outputStream().use{ArtifactEncoding.write(ArtifactFormat.DOCX,raw,it,true)}}
private fun change(input:File,target:File,part:String,from:String,to:String){
    ZipFile(input).use{src->ZipOutputStream(target.outputStream()).use{dst->
        for(e in src.entries()){
            dst.putNextEntry(ZipEntry(e.name))
            val bytes=src.getInputStream(e).use{it.readBytes()}
            if(e.name==part){val text=bytes.toString(Charsets.UTF_8);check(text.contains(from));dst.write(text.replaceFirst(from,to).toByteArray())}else dst.write(bytes)
            dst.closeEntry()
        }
    }}
}
private fun edited(out:File){
    SmokeHost().use{h->
        val input=h.materialize(h.create(ChatArtifactReply.Draft(ArtifactFormat.DOCX,"input.docx",HEADER+"\n"+INPUT)))
        val source=input.readBytes();val attachment=h.imported(input,ArtifactFormat.DOCX.mime)
        val settings=ChatSettings(baseUrl=ENDPOINT,model="fixture",memoryEnabled=false,contextTokens=32768,temperature=null)
        h.store.saveSettings(settings)
        val thread=h.store.newChat().copy(title="DOCX edit",draft=EDIT,draftAttachments=listOf(attachment)).also(h.store::saveChat)
        val req=GenerationRequest(thread,thread.messages+ChatMessage("user",EDIT,attachments=listOf(attachment)),thread.title,true,settings,ApiConfig(ENDPOINT,"synthetic"),null,false,"",memoryEndpoint=ENDPOINT,modelDirectedTools=true,supportsNativeTools=false)
        val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        val storage=GenerationWorkerStorage(h.store)
        var calls=0;var actualRead=false
        val reader=h.documentBackend
        val access=DocumentToolProtocol.Backend(reader.describe,{f,s,e->reader.read(f,s,e).also{r->actualRead=r.slices.any{"LT-017" in it.text&&"0.237" in it.text}}},reader.search)
        GenerationRunner.run(ledger,job,GenerationBackend(save=storage::save,scopeCheck=storage::scopeCheck,committed={},readImage={error("no image")},
            stream={_,_,_,emit->calls++;emit(if(calls==1)ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.DocumentRead("d1",1,16))
                else "```spark-document edited.docx\n"+HEADER+"\n"+INPUT.replace("0.237","0.327")+"\n```");null},
            elapsedMillis=System::currentTimeMillis,documentAccess=access,createArtifact=h::create,discardArtifact={ChatArtifact.discard(h.ctx,it)}))
        val status=checkNotNull(ledger.snapshot(thread.id));check(status.committed&&status.failure==null){status.failure.orEmpty()}
        val record=checkNotNull(ChatStore(h.ctx).getChat(thread.id)).messages.last().generatedChatArtifacts().single()
        val saved=h.materialize(record);check(source.contentEquals(input.readBytes())&&!saved.readBytes().contentEquals(source))
        check(actualRead&&calls==2)
        File(out,"input.docx").writeBytes(source);saved.copyTo(File(out,"edited.docx"))
    }
}
fun main(args:Array<String>){
    val out=File(args[0]);val course=File(out,"course.md").readText().replace("@PAGE@",WorkDocumentText.PAGE_BREAK)
    fun formats(s:String)=WorkDeliverables.requested(WorkTask(title="fixture",prompt=s,model="fixture",baseUrl=ENDPOINT,autoOutputs=true))
    val request="Создай учебный документ DOCX о маятнике с указанными настройками Word: A4, Times New Roman 14, полуторный интервал, поля 30/15/20/20 мм, без номера титула."
    if(args[1]=="base")check(!formats(request).files) else {
        for((s,wanted) in listOf(request to setOf(ArtifactFormat.DOCX),"Создай учебный документ PDF о теме" to setOf(ArtifactFormat.PDF),
            "Создай учебный документ DOCX и PDF о маятнике" to setOf(ArtifactFormat.DOCX,ArtifactFormat.PDF))){
            check(formats(s).let{it.files&&it.required==wanted}){s}
        }
        listOf("Объясни «Создай учебный документ DOCX»","Как создать учебный документ PDF?",
            "Не создай учебный документ DOCX","Создай учебный документ из DOCX","Создай учебный документ о PDF",
            "Создай учебный документ HTML","Только текст, без файлов. Создай учебный документ DOCX").forEach{
            check(!formats(it).files){it}
        }
    }
    val raw=HEADER+"\n"+course
    val legacy=write(out,if(args[1]=="base")"base-v1.docx" else "new-v1.docx",OLD+"\n"+INPUT)
    val plain=write(out,if(args[1]=="base")"base-plain.docx" else "new-plain.docx",INPUT)
    if(args[1]=="base"){
        check(runCatching{ArtifactEncoding.write(ArtifactFormat.DOCX,raw,ByteArrayOutputStream())}.isFailure)
        println("BASELINE rejects v2, emitted plain and old v1 references");return
    }
    check(plain.readBytes().contentEquals(File(out,"base-plain.docx").readBytes()))
    check(legacy.readBytes().contentEquals(File(out,"base-v1.docx").readBytes()))
    listOf("pt=07","pt=25","pt=10 pt=11","font=Remote","footer=middle","v=2","x=5","line=nan","margins_mm=0,30,30,30","margins_mm=40,40,40","cover=no","first_mm=-1","paper=A3","pt=14 "+"x".repeat(240)).forEach{
        val value="[SPARK_DOCX_STYLE v=2 "+it+"]\n"+INPUT
        check(!DocxLayoutDirective.validFor(ArtifactFormat.DOCX,value))
    }
    check(!DocxLayoutDirective.validFor(ArtifactFormat.DOCX,INPUT+"\n"+HEADER))
    check(!DocxLayoutDirective.validFor(ArtifactFormat.DOCX,HEADER+"\n"+HEADER+"\n"+INPUT))
    check(!DocxLayoutDirective.validFor(ArtifactFormat.PDF,raw))
    val parsed=DocumentStructure.parseDocx(HEADER+"\r\n"+INPUT,true)
    check(parsed.ranges.first().start==HEADER.length+2)
    val alternate=write(out,"letter.docx","[SPARK_DOCX_STYLE v=2 paper=Letter pt=9 font=Calibri footer=left margins_mm=10,40,15,30]\n"+INPUT)
    check(alternate.isFile)
    val flow=buildString{
        append(HEADER).append("\n# Естественный поток\n## Проверка переноса\n")
        for(i in 1..96){
            append("Маркер").append(i.toString().padStart(3,'0')).append(". На схеме обозначена линия отсчёта. ")
            append("Подпись связывает обозначение с его смыслом; перенос строк определяется шириной текста, а не вставленным разрывом. ")
            append("Значения остаются в тех единицах, в которых они указаны в описании.\n\n")
        }
    }
    val flowing=write(out,"flow.docx",flow)
    DocumentExportVerification.verify(flowing,ArtifactFormat.DOCX,DocumentExportPlan.parse(ArtifactFormat.DOCX,flow,true))
    SmokeHost().use{h->
        val task=h.repo.createWorkTask("Fixture",request,baseUrl=ENDPOINT,model="fixture",autoOutputs=true,teamMode=true)
        val res=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(get=h.repo::get,checkpoint=h.repo::checkpoint,writeArtifact=h.repo::writeArtifact,model={current,m,_,emit->
            if(current.modelCalls==1) emit("""{"steps":[{"tool":"compose","title":"Compose","instruction":"Подготовь учебный документ"},{"tool":"save_artifact","title":"Save","name":"physics.docx","format":"docx"}]}""")
            else {check(m.any{"heading_pt=16" in it.text});val targets=current.steps.filter{it.tool==WorkTool.SAVE_ARTIFACT}
                emit(JSONObject().put("answer","Подготовлен учебный пример.").put("files",JSONArray(targets.map{JSONObject().put("step_id",it.id).put("content",raw)})).toString())};null
        })))
        check(res.status==WorkStatus.COMPLETE){res.error.orEmpty()}
        val repo=WorkspaceRepository(h.ctx);val end=checkNotNull(repo.getWorkTask(task.id));val result=end.artifacts.single()
        checkNotNull(repo.openArtifact(end.id,result.id)).use{stream->File(out,"course.docx").outputStream().use(stream::copyTo)}
    }
    val actual=File(out,"course.docx")
    val expected=DocumentExportPlan.parse(ArtifactFormat.DOCX,raw,true)
    DocumentExportVerification.verify(actual,ArtifactFormat.DOCX,expected)
    val bad=File(out,"corrupted-layout.docx")
    for((part,from,to) in listOf(
        Triple("word/styles.xml","Times New Roman","Arial"),
        Triple("word/styles.xml","<w:jc w:val=\"center\"/></w:pPr><w:rPr><w:sz", "<w:jc w:val=\"right\"/></w:pPr><w:rPr><w:sz"),
        Triple("word/document.xml","w:left=\"1701\"","w:left=\"1134\""),
        Triple("word/document.xml","<w:titlePg/>",""),Triple("word/document.xml","w:firstLine=\"709\"","w:firstLine=\"600\""),
        Triple("word/footer1.xml"," PAGE "," NUMPAGES "),Triple("word/_rels/document.xml.rels","Target=\"footer1.xml\"","Target=\"other.xml\""))){
        // Footer is targeted explicitly because Equation style is also centered.
        if(part=="word/styles.xml"&&from.startsWith("<w:jc")){
            val x="""w:name w:val="Footer"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:spacing w:before="0" w:after="0" w:line="360" w:lineRule="auto"/><w:jc w:val="center"/>"""
            change(actual,bad,part,x,x.replace("center","right"))
        }else change(actual,bad,part,from,to)
        check(runCatching{DocumentExportVerification.verify(bad,ArtifactFormat.DOCX,expected)}.isFailure){part}
    }
    val xml=ZipFile(actual).use{it.getInputStream(it.getEntry("word/document.xml")).bufferedReader().use{r->r.readText()}}
    for(tag in listOf("gridCol","tcW")){
        val oldWidth=Regex("<w:"+tag+" w:w=\"[0-9]+\"").find(xml)!!.value
        change(actual,bad,"word/document.xml",oldWidth,"<w:"+tag+" w:w=\"32767\"")
        check(runCatching{DocumentExportVerification.verify(bad,ArtifactFormat.DOCX,expected)}.isFailure){tag}
    }
    check(bad.delete())
    edited(out)
    println("PASS exact WorkRunner/GenerationRunner synthetic worker responses; scoped read, edit copy, durable actual DOCX, baseline byte identity, layout mutation refusals")
}
