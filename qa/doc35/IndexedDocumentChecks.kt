package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

private fun row(root:File)=JSONArray(File(root,"cases.json").readText()).let{a->(0 until a.length()).map{a.getJSONObject(it)}.single{it.getString("id")=="D07"}}
private fun plan(f:WorkInput)=JSONObject().put("steps",JSONArray()
    .put(JSONObject().put("tool","read_document").put("title","Чтение задания").put("file_id",f.id))
    .put(JSONObject().put("tool","compose").put("title","Текст отчёта").put("instruction","Подготовить все разделы по оригиналу"))
    .put(JSONObject().put("tool","review").put("title","Проверить").put("instruction","Проверить структуру"))
    .put(JSONObject().put("tool","save_artifact").put("title","Записать DOCX").put("name","report.docx").put("format","docx"))).toString()
private fun answer(target:String,content:String)=JSONObject().put("answer","Текст подготовлен.")
    .put("files",JSONArray().put(JSONObject().put("step_id",target).put("content",content))).toString()
private fun read(start:Int,end:Int)=JSONObject().put("document_tool",JSONObject().put("tool","document_read").put("source","d1")
    .put("start",start.toString()).put("end",end.toString())).toString()
private val lexical=Regex("[А-Яа-яЁё]+")
private val ord=listOf("первый","второй","третий","четвёртый","пятый","шестой","седьмой","восьмой","девятый","десятый","одиннадцатый","двенадцатый","тринадцатый","четырнадцатый","пятнадцатый","шестнадцатый")
private val exampleParagraph="Учебная синтетическая серия позволяет описать процедуру наблюдения в контролируемых условиях. Каждое измерение относится к конкретному участку, поэтому его нельзя автоматически переносить на соседнюю серию. Интерпретация учитывает наблюдаемый разброс, точность записи и последовательность действий. Метод требует единообразного протокола, контроля качества и отдельной проверки вычисленного среднего значения. Ограничения результатов следует сопоставить с исходной задачей и доступными данными."
/** Synthetic transport fixture for structure only; not a new factual/model result. */
private fun section(i:Int):String{
    val code="HZ-"+i.toString().padStart(2,'0')
    val body=(1..4).map{j->"Участок $code, ${ord[i-1]} раздел, абзац ${ord[j-1]}. Измерения: ${i+10}; ${i+12}; ${i+14}. Среднее: ${i+12}. $exampleParagraph"}.joinToString("\n\n")
    return "## Раздел ${i.toString().padStart(2,'0')}. Участок $code\n\n"+body
}
private fun part(r:IntRange)=r.joinToString("\n\n",prefix=""){section(it)}
private fun outputXml(file:File)=ZipFile(file).use{z->z.getInputStream(z.getEntry("word/document.xml")).bufferedReader().readText()}

fun main(args:Array<String>){
    val root=File(args[0]);val out=File(args[1]);out.mkdirs()
    val benchmark=row(root);val user=benchmark.getString("prompt")
    val spec=checkNotNull(IndexedDocumentSections.parse(user))
    check(spec.sections==16&&spec.words==220..300&&spec.pageRange==12..20&&spec.russian)
    check(spec.range("first")==1..8&&spec.range("second")==9..16&&spec.sectionPages(ArtifactFormat.DOCX))
    val first="# Учебный отчёт\n\n"+part(1..8)
    val second=part(9..16)
    check(IndexedDocumentSections.issue(spec,first,1..8,ArtifactFormat.DOCX)==null){
        IndexedDocumentSections.issue(spec,first,1..8,ArtifactFormat.DOCX).toString()
    }
    check(IndexedDocumentSections.issue(spec,second,9..16,ArtifactFormat.DOCX)==null)
    check(IndexedDocumentSections.issue(spec,second,1..8,ArtifactFormat.DOCX)!=null)
    check(IndexedDocumentSections.issue(spec,part(1..7),1..8,ArtifactFormat.DOCX)!=null)
    check(IndexedDocumentSections.issue(spec,first.replace("Раздел 03.","Раздел 02."),1..8,ArtifactFormat.DOCX)!=null)
    check(IndexedDocumentSections.issue(spec,"## Раздел 01. Коротко\nМало слов.",1..1,ArtifactFormat.DOCX)!=null)
    check(IndexedDocumentSections.issue(spec,first.replace("Учебная синтетическая серия", "Учебная синтетическая серия "+"слово ".repeat(120)),1..8,ArtifactFormat.DOCX)!=null)
    check(IndexedDocumentSections.issue(spec,first.replace("## Раздел 02.","[PAGE_BREAK]\n\n## Раздел 02."),1..8,ArtifactFormat.DOCX)!=null)
    check(IndexedDocumentSections.issue(spec,first.replace("# Учебный отчёт","Вводные сведения"),1..8,ArtifactFormat.DOCX)!=null)
    val duplicate=second.replace("девятый раздел, абзац первый.","восьмой раздел, абзац первый.")
        .replace("HZ-09, восьмой раздел, абзац первый. Измерения: 19; 21; 23. Среднее: 21.","HZ-08, восьмой раздел, абзац первый. Измерения: 18; 20; 22. Среднее: 20.")
    // Duplicate from another part is caught only in final combined validation.
    val laidFirst=IndexedDocumentSections.layoutPart(spec,first,ArtifactFormat.DOCX)
    val laidSecond=IndexedDocumentSections.layoutPart(spec,second,ArtifactFormat.DOCX)
    val expected=laidFirst+"\n\n[PAGE_BREAK]\n\n"+laidSecond
    check(IndexedDocumentSections.issue(spec,expected,1..16,ArtifactFormat.DOCX,laidOut=true)==null)
    fun titleIssue(label:String)=IndexedDocumentSections.issue(spec,
        expected.replace("Учебный отчёт",label).replace("HZ-","ЛАБ-"),1..16,ArtifactFormat.DOCX,laidOut=true)
    check(titleIssue("Серии ЛАБ-01–ЛАБ-08")?.contains("Диапазон")==true)
    check(titleIssue("Серии ЛАБ-01 — ЛАБ-16")==null)
    check(titleIssue("Отчёт 2020–2024")==null)
    check(titleIssue("Проект ПР-01–ПР-08")==null)
    check(IndexedDocumentSections.guidance(spec,"first",ArtifactFormat.DOCX,true).contains("all 16 sections"))
    println("PASS full title range, partial series, unrelated dates and independent project identifiers")
    val duplicateCombined=laidFirst+"\n\n[PAGE_BREAK]\n\n"+IndexedDocumentSections.layoutPart(spec,duplicate,ArtifactFormat.DOCX)
    check(IndexedDocumentSections.issue(spec,duplicateCombined,1..16,ArtifactFormat.DOCX,laidOut=true)?.contains("повтор")==true)
    check(expected.replace("[PAGE_BREAK]\n\n","").replace("\n\n\n\n","\n\n")==first+"\n\n"+second)
    check(IndexedDocumentSections.parse("Создай отчёт DOCX на 12 страниц, 600 слов.")==null)
    check(IndexedDocumentSections.parse("16 разделов и 220–300 слов всего.")==null)
    check(IndexedDocumentSections.parse("Создай DOCX с текстом «16 разделов, в каждом 220–300 русских слов»")==null)
    check(!IndexedDocumentSections.guidance(spec,"first",ArtifactFormat.DOCX,false).contains("Read the actual retained assignment"))
    check(IndexedDocumentSections.parse("Create report DOCX, 8 sections, 150–220 words per section.")?.range("second")==5..8)
    val short2="## Раздел 02. Участок HZ-02\n\nКороткое наблюдение участка."
    val short6="## Раздел 06. Участок HZ-06\n\nКраткая проверка серии."
    val short10="## Раздел 10. Участок HZ-10\n\nКороткий вывод серии."
    val badFirst=first.replace(section(2),short2).replace(section(6),short6)
    val fixed=section(2)+"\n\n"+section(6)
    val badSecond=second.replace(section(10),short10)
    val deficits=IndexedDocumentSections.wordDeficits(spec,badFirst,1..8,ArtifactFormat.DOCX)
    check(deficits.map{it.index}==listOf(2,6)&&deficits.all{it.actual<220})
    check(IndexedDocumentSections.corrected(spec,badFirst,fixed,1..8,ArtifactFormat.DOCX)==first)
    check(IndexedDocumentSections.corrected(spec,badFirst,first,1..8,ArtifactFormat.DOCX)==null)
    check(IndexedDocumentSections.corrected(spec,badFirst,short2+"\n\n"+section(6),1..8,ArtifactFormat.DOCX)==null)
    check(IndexedDocumentSections.corrected(spec,badFirst,section(6)+"\n\n"+section(2),1..8,ArtifactFormat.DOCX)==null)
    check(IndexedDocumentSections.corrected(spec,badFirst,"# Лишний титул\n\n"+fixed,1..8,ArtifactFormat.DOCX)==null)
    check(IndexedDocumentSections.wordDeficits(spec,part(1..7),1..8,ArtifactFormat.DOCX).isEmpty())
    check(IndexedDocumentSections.targetWords(spec)==280&&"Count only Russian Cyrillic lexical words" in IndexedDocumentSections.guidance(spec,"first",ArtifactFormat.DOCX,true))
    println("PASS volume correction contract: invalid subset only, exact original and valid section bytes, wrong/reordered/missing/short/extra title rejected; no repair for malformed structure")
    println("PASS 1: generic explicit count/range, exact D07 spec and both ordered parts, no gaps/duplicates/length violations/extra markers; local page boundaries preserve all original text")

    val secret="SYNTH_PRIVATE_MARK"
    for(mode in listOf("partial-title","legacy-solo","legacy-helper","repair-solo","repair-helper","repair-invalid","repair-transport","repair-tool","repair-second-invalid","repair-secret-input","repair-secret-output","repair-cancel")){
        val draft=if(mode=="partial-title")first.replace("Учебный отчёт","Серии HZ-01–HZ-08") else first
        val savedDraft=IndexedDocumentSections.layoutPart(spec,draft,ArtifactFormat.DOCX)
        val helper=mode.endsWith("helper")
        SmokeHost().use{h->
            val owner=newLocalId();val importer=AttachmentImporter(h.ctx)
            val attachment=h.imported(File(root,"fixtures/D07/section-spec.txt"),"text/plain")
            val input=h.repo.stageChatAttachment(owner,attachment,importer)
            val assignment=benchmark.getString("paired_helper_assignment").trimEnd('.').replace(". ",", ")
            val prompt=if(helper)user+"\nПодключи одного помощника на high, задача: "+assignment else user
            var repo=h.repo
            val task=repo.createWorkTask("Indexed fixture",prompt,files=listOf(input),outputFormat=ArtifactFormat.DOCX,artifactName="Результат",
                baseUrl="https://fixture.invalid/v1",model="fixture-test",reasoning="high",autoOutputs=true,teamMode=false,codingMode=false,
                parallelHelper=helper,helperAvailableEfforts=listOf("high"),sourceDraftId=owner)
            val before=checkNotNull(repo.openWorkOriginal(task.id,input.id))
            check(WorkDeliverables.requested(task).required==setOf(ArtifactFormat.DOCX))
            check((WorkHelperIntent.resolve(task)!=null)==helper)
            var writes=0;var reads=0;var inspections=0
            val calls=mutableListOf<String>()
            fun run(start:WorkTask,failSecond:Boolean):WorkTask{
                val call=ApiCall()
                val reader=DocumentAccess(h.ctx,originalLoader={candidate->check(candidate==input.documentAttachment());checkNotNull(repo.openWorkOriginal(task.id,input.id))},cancellationCheck=call::check)
                return checkNotNull(WorkRunner.run(start.id,call,WorkBackend(get=repo::get,checkpoint=repo::checkpoint,
                    writeArtifact={id,step,name,fmt,text->writes++;check(text==expected);repo.writeArtifact(id,step,name,fmt,text)},
                    model={_,_,_,_->error("Use fixture modelInfo")},codingResultAllowed={secret !in it},
                    modelInfo={current,messages,api,onInfo,emit->
                        api.check();check(current.reasoning=="high"&&current.model=="fixture-test")
                        val p=JSONObject(messages.last().text);val system=messages.first().text
                        val reply=when {
                            "explicitly requested auxiliary analyst" in system->{calls+="helper";"Компактная проверочная рубрика: структура, точные данные, ограничения."}
                            !p.has("output_targets")->{calls+="plan";plan(input)}
                            p.has("indexed_word_correction")->{
                                calls+="repair"
                                val correction=p.getJSONObject("indexed_word_correction")
                                check(correction.getInt("target_words")==280&&correction.getInt("min_words")==220&&correction.getInt("max_words")==300)
                                val bad=correction.getJSONArray("replace_only")
                                val expect=if(mode=="repair-second-invalid")listOf(10)else listOf(2,6)
                                check((0 until bad.length()).map{bad.getJSONObject(it).getInt("index")}==expect)
                                check((0 until bad.length()).all{bad.getJSONObject(it).getInt("actual_words")<220})
                                check(!p.has("document_section_range")&&"Return ONLY the exact numbered H2 sections" in system&&"Exception to the final-result/no-tool-calls schema" !in system)
                                check(p.getJSONArray("document_coverage").getJSONObject(0).let{it.getInt("units_visible_completely_now")==it.getInt("total_units")})
                                if(helper)check(p.getString("auxiliary_agent_evidence").contains("Компактная проверочная рубрика"))
                                if(mode=="repair-second-invalid")check(p.getJSONArray("previous_file_drafts").getJSONObject(0).getString("content")==savedDraft)
                                val target=p.getJSONArray("output_targets").getJSONObject(0).getString("step_id")
                                when(mode){
                                    "repair-transport"->throw java.io.IOException("synthetic transport abort")
                                    "repair-cancel"->{api.cancel();api.check();error("not reached")}
                                    "repair-secret-output"->answer(target,fixed+" "+secret).replace(secret,"\\u0053YNTH_PRIVATE_MARK")
                                    "repair-tool"->read(1,1)
                                    "repair-invalid"->answer(target,short2+"\n\n"+section(6))
                                    "repair-second-invalid"->answer(target,short10)
                                    else->answer(target,fixed)
                                }
                            }
                            else->{
                                val phase=p.getString("document_section")
                                val range=p.getJSONObject("document_section_range")
                                check(range.getInt("first")==spec.range(phase).first&&range.getInt("last")==spec.range(phase).last)
                                check(range.getInt("min_words_per_section")==220&&range.getInt("max_words_per_section")==300)
                                check("Indexed document contract" in system&&"12–20" in system&&"No other heading levels" in system)
                                if(helper)check(p.getString("auxiliary_agent_evidence").contains("Компактная проверочная рубрика"))
                                val complete=p.getJSONArray("document_coverage").getJSONObject(0)
                                val total=complete.getInt("total_units");val visible=complete.getInt("units_visible_completely_now")
                                if(visible<total){
                                    calls+="read"
                                    check(phase=="first"&&total>0&&visible==0)
                                    read(1,64)
                                }else{
                                    check(total>0&&visible==total)
                                    calls+=phase
                                    val target=p.getJSONArray("output_targets").getJSONObject(0).getString("step_id")
                                    if(phase=="first")answer(target,if(mode=="repair-secret-input")badFirst.replace(short2,short2+" "+secret)
                                        else if(mode.startsWith("repair")&&mode!="repair-second-invalid")badFirst else draft) else {
                                        check(p.getJSONArray("previous_file_drafts").getJSONObject(0).getString("content")==savedDraft)
                                        answer(target,if(failSecond)first else if(mode=="repair-second-invalid")badSecond else second)
                                    }
                                }
                            }
                        }
                        onInfo(ApiResponseInfo(sentReasoning="high"));reply.chunked(997).forEach(emit);null
                    },documentTool={current,file,action,apiCall->
                        apiCall.check();check(current==repo.get(current.id)&&file==input&&action.source=="d1")
                        val at=checkNotNull(file.documentAttachment())
                        val v=when(action){
                            is WorkDocumentTools.Action.Inspect->{inspections++;DocumentToolProtocol.info(action.source,reader.describe(at))}
                            is WorkDocumentTools.Action.Read->{reads++;DocumentToolProtocol.read(action.source,reader.read(at,action.start,action.end))}
                            is WorkDocumentTools.Action.Search->error("unexpected search")
                        }
                        WorkDocumentTools.result(action,v)
                    })))
            }
            val failed=run(task,failSecond=mode=="legacy-solo")
            if(mode=="partial-title"){
                check(failed.status==WorkStatus.FAILED&&failed.artifacts.isEmpty()&&writes==0)
                check(calls==listOf("plan","read","first","second")&&failed.error?.contains("Диапазон")==true)
                check(failed.steps.single{WorkPlan.documentSection(it)=="first"}.outputFiles.single().text==savedDraft)
                println("PASS mismatched title blocks export, preserves first draft and makes no extra call")
            }else if(mode=="legacy-solo"){
                check(failed.status==WorkStatus.FAILED&&failed.artifacts.isEmpty()&&writes==0&&calls==listOf("plan","read","first","second")){failed.error.toString()}
                val saved=failed.steps.single{WorkPlan.documentSection(it)=="first"}
                check(saved.status==WorkStepStatus.COMPLETED&&saved.outputFiles.single().text==laidFirst&&WorkPlan.indexedDocumentSection(saved))
                repo=WorkspaceRepository(h.ctx);calls.clear()
                val resumed=run(checkNotNull(repo.get(failed.id)),failSecond=false)
                check(calls==listOf("second")&&resumed.modelCalls==5&&resumed.status==WorkStatus.COMPLETE&&writes==1)
                val file=File(out,"indexed-layout-fixture.docx")
                file.writeBytes(checkNotNull(repo.openArtifact(resumed.id,resumed.artifacts.single().id)).use{it.readBytes()})
                val xml=outputXml(file);check(Regex("w:type=\"page\"").findAll(xml).count()==15)
                check(resumed.steps.last{WorkPlan.documentSection(it)=="second"}.outputFiles.single().text==expected)
            }else if(mode=="legacy-helper"){
                check(failed.status==WorkStatus.COMPLETE&&failed.modelCalls==5&&writes==1&&failed.artifacts.size==1&&
                    calls==listOf("plan","helper","read","first","second")&&failed.helperMemo?.notes?.contains("Компактная проверочная рубрика")==true){failed.error.toString()}
            }else if(mode in setOf("repair-solo","repair-helper")){
                val expectedCalls=listOf("plan")+(if(helper)listOf("helper")else emptyList())+listOf("read","first","repair","second")
                check(failed.status==WorkStatus.COMPLETE&&failed.modelCalls==expectedCalls.size&&writes==1&&failed.artifacts.size==1&&calls==expectedCalls){failed.error.toString()}
                check(failed.steps.single{WorkPlan.documentSection(it)=="first"}.outputFiles.single().text==laidFirst)
                check(failed.steps.single{WorkPlan.documentSection(it)=="second"}.outputFiles.single().text==expected)
            }else{
                val expectedCalls=when(mode){"repair-second-invalid"->listOf("plan","read","first","second","repair");"repair-secret-input"->listOf("plan","read","first");else->listOf("plan","read","first","repair")}
                val expectedStatus=if(mode=="repair-cancel")WorkStatus.STOPPED else WorkStatus.FAILED
                check(failed.status==expectedStatus&&failed.modelCalls==expectedCalls.size&&writes==0&&failed.artifacts.isEmpty()&&calls==expectedCalls){"$mode: ${failed.error}, $calls"}
                val firstStep=failed.steps.single{WorkPlan.documentSection(it)=="first"}
                if(mode=="repair-second-invalid"){
                    check(firstStep.status==WorkStepStatus.COMPLETED&&firstStep.outputFiles.single().text==laidFirst)
                    check(failed.error?.contains("Первая проверенная часть сохранена")==true)
                }else {
                    check(firstStep.outputFiles.isEmpty()&&firstStep.status!=WorkStepStatus.COMPLETED)
                    if(mode!="repair-transport"&&mode!="repair-cancel")check(failed.error?.contains("Первая часть ещё не прошла проверку")==true)
                }
            }
            check(reads==1&&inspections==1&&checkNotNull(repo.openWorkOriginal(task.id,input.id)).contentEquals(before))
        }
    }
    println("PASS 2: actual WorkRunner + preserved original/repository; legacy solo/helper; bounded corrective success solo/helper; invalid correction, tool frame, transport failure and second-phase failure produce no artifact/no retry; durable first phase and explicit resume; actual DOCX + 15 genuine section breaks")
}
