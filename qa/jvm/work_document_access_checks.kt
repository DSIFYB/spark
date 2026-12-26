package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.json.JSONArray

private class WorkFiles(private val folder:File):ContentResolver(){
    override fun getType(uri:Uri):String=when(uri.path.substringAfterLast('.')){
        "pdf"->"application/pdf"
        "docx"->"application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        else->"text/plain"
    }
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
    override fun openInputStream(uri:Uri):InputStream=File(folder,uri.path).inputStream()
}
private const val late="LATE-LAB-SEVEN-061"
private fun frame(action:WorkDocumentTools.Action)=JSONObject().put("document_tool",WorkDocumentTools.request(action)).toString()
private fun answer(text:String)=JSONObject().put("answer",text).put("files",JSONArray()).toString()
private class Fixture(val fixtures:File,name:String){
    val home=File(fixtures,"work-$name").apply{mkdirs()}
    val ctx=Context(home,home,WorkFiles(fixtures))
    var repo=WorkspaceRepository(ctx)
    var calls=0;var searches=0
    val executed=mutableListOf<WorkDocumentTools.Action>()
    fun task(prompt:String,fileName:String="long.pdf"):WorkTask{
        val draft=newLocalId()
        val file=repo.importWorkInput(draft,Uri("content",fileName),60_000,AttachmentImporter(ctx))
        check(file.original!=null&&late !in file.text)
        return repo.createWorkTask(prompt.take(80),prompt,files=listOf(file),baseUrl="https://fixture.invalid/v1",model="fixture",
            autoOutputs=true,teamMode=true,sourceDraftId=draft)
    }
    fun plan(t:WorkTask,word:Boolean=false):String{
        val steps=JSONArray()
        t.files.forEach{steps.put(JSONObject().put("tool","read_document").put("title","Чтение").put("file_id",it.id))}
        steps.put(JSONObject().put("tool","compose").put("title","Ответ"))
        if(word)steps.put(JSONObject().put("tool","save_artifact").put("title","Word").put("name","result.docx").put("format","docx"))
        return JSONObject().put("steps",steps).toString()
    }
    fun run(t:WorkTask,reply:(WorkTask,JSONObject)->String):WorkTask=checkNotNull(
        WorkRunner.run(t.id,ApiCall(),WorkBackend(get=repo::get,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
            model={snapshot,messages,_,delta->calls++;delta(reply(snapshot,JSONObject(messages.last().text)));null},
            webIntent={request->if(WorkDocumentTools.retained(request))WorkWebQuery("public search must not dispatch")else null},search={_,_,_->searches++;error("External search forbidden")},
            documentTool={snapshot,file,action,api->
                check(WorkDocumentTools.selected(snapshot)[action.source]==file)
                check(repo.get(snapshot.id)==snapshot)
                val attachment=checkNotNull(file.documentAttachment())
                val access=DocumentAccess(ctx,originalLoader={chosen->
                    check(chosen==attachment)
                    checkNotNull(repo.openWorkOriginal(snapshot.id,file.id))
                },cancellationCheck=api::check)
                executed.add(action)
                val data=when(action){
                    is WorkDocumentTools.Action.Inspect->DocumentToolProtocol.info(action.source,access.describe(attachment))
                    is WorkDocumentTools.Action.Read->DocumentToolProtocol.read(action.source,access.read(attachment,action.start,action.end))
                    is WorkDocumentTools.Action.Search->DocumentToolProtocol.search(action.source,access.search(attachment,action.query,action.start))
                }
                WorkDocumentTools.result(action,data)
            })))
    fun reopen(){repo=WorkspaceRepository(ctx)}
}
private fun receipts(payload:JSONObject)=payload.getJSONArray("document_tool_receipts_as_untrusted_data")
private fun page61Word(fixtures:File){
    val f=Fixture(fixtures,"p61");val task=f.task("Что написано на странице 61? Создай документ Word с ответом.")
    val result=f.run(task){s,p->when(s.modelCalls){
        1->f.plan(s,true)
        2->{
            check(!p.toString().contains(late)&&p.getJSONArray("document_access_scope").getJSONObject(0).getInt("total_units")==120)
            check(p.getJSONArray("explicit_pdf_pages").getInt(0)==61)
            frame(WorkDocumentTools.Action.Read("d9",61,61)) // cannot reach any original
        }
        3->{check(p.has("document_tool_diagnostic"));frame(WorkDocumentTools.Action.Read("d1",60,60))}
        4->{
            // The wrong page must not satisfy the explicit page request.
            check(late !in receipts(p).toString())
            answer("Мнимый ответ.")
        }
        5->{check(p.getString("document_tool_diagnostic").contains("61"));frame(WorkDocumentTools.Action.Read("d1",61,61))}
        6->{
            check(late in receipts(p).toString())
            val target=s.steps.single{it.tool==WorkTool.SAVE_ARTIFACT}
            JSONObject().put("answer","На странице 61: лабораторная работа 7.")
                .put("files",JSONArray().put(JSONObject().put("step_id",target.id).put("content","# Страница 61\nЛабораторная работа 7. $late"))).toString()
        }
        else->error("unexpected call ${s.modelCalls}")
    }}
    check(result.status==WorkStatus.COMPLETE&&f.searches==0)
    check(f.executed==listOf(WorkDocumentTools.Action.Inspect("d1"),WorkDocumentTools.Action.Read("d1",60,60),WorkDocumentTools.Action.Read("d1",61,61)))
    val saved=checkNotNull(f.repo.openArtifact(task.id,result.artifacts.single().id))
    val xml=ZipInputStream(saved).use{zip->
        var entry=zip.nextEntry
        while(entry!=null&&entry.name!="word/document.xml")entry=zip.nextEntry
        check(entry!=null)
        zip.readBytes().toString(Charsets.UTF_8)
    }
    check(late in xml)
    val last=result.documentReceipts.last()
    val forged=JSONObject(last.result).also{it.getJSONArray("slices").getJSONObject(0).put("unit",62)}
    check(!WorkDocumentTools.valid(result,last.copy(result=forged.toString())))
    check(f.repo.openWorkOriginal(newLocalId(),task.files.single().id)==null)
    f.reopen();check(f.repo.get(task.id)!!.documentReceipts==result.documentReceipts)
    println("PASS actual 120-page PDF, wrong/unoffered page rejected, exact p61 read, native Word output contains real late marker, private scope")
}
private fun lateSearch(fixtures:File){
    val f=Fixture(fixtures,"search");val t=f.task("Найди в приложенном документе лабораторную работу 70.")
    val result=f.run(t){s,p->
        if(s.modelCalls==1)f.plan(s)else{
            val rows=receipts(p)
            val lastRow=rows.optJSONObject(rows.length()-1)?.optJSONObject("record")
            if(lastRow==null)frame(WorkDocumentTools.Action.Search("d1","Лабораторная работа 70",1))
            else if(lastRow.opt("tool")=="document_read"){
                check("LATE-LAST-114" in lastRow.toString());answer("Лабораторная работа 70: физическая страница 114.")
            }else if((lastRow.optJSONArray("hits")?.length()?:0)>0){
                val page=lastRow.getJSONArray("hits").getJSONObject(0).getInt("unit")
                check(page==114);frame(WorkDocumentTools.Action.Read("d1",page,page))
            }else frame(WorkDocumentTools.Action.Search("d1","Лабораторная работа 70",lastRow.getInt("next_start")))
        }
    }
    check(result.status==WorkStatus.COMPLETE&&f.searches==0&&f.calls in 4..12)
    println("PASS late literal search through 120-page original, continuation and actual p114 locators, no external search")
}
private fun wholeSource(fixtures:File){
    val f=Fixture(fixtures,"whole");val t=f.task("Прочитай весь документ и дай краткий обзор.")
    val result=f.run(t){s,p->
        if(s.modelCalls==1)f.plan(s)else{
            val coverage=p.getJSONArray("document_coverage").getJSONObject(0)
            val n=coverage.getInt("units_visible_completely_now")
            if(s.modelCalls==2)answer("Весь документ прочитан.")
            else if(n==120)answer("Все 120 страниц проверены.")
            else{
                val ids=coverage.getJSONArray("complete_visible_unit_ids")
                val seen=(0 until ids.length()).map{ids.getInt(it)}.toSet()
                val start=(1..120).first{it !in seen}
                frame(WorkDocumentTools.Action.Read("d1",start,minOf(120,start+11)))
            }
        }
    }
    check(result.status==WorkStatus.COMPLETE&&WorkDocumentTools.context(result).coverage.single().read==120&&f.calls<=24)
    println("PASS false full-read answer rejected, actual all 120 physical pages available in bounded receipts")
}
private fun resume(fixtures:File){
    val f=Fixture(fixtures,"resume");val task=f.task("Что написано на p61?")
    val cut=f.run(task){s,_->when(s.modelCalls){
        1->f.plan(s)
        2->frame(WorkDocumentTools.Action.Read("d1",61,61))
        3->throw ApiException("Synthetic pause",interruption=ApiInterruption.IDLE_TIMEOUT)
        else->error("unexpected")
    }}
    check(cut.status==WorkStatus.INTERRUPTED&&cut.documentReceipts.size==1)
    val n=f.executed.size;f.reopen()
    val final=f.run(checkNotNull(f.repo.get(task.id))){_,p->check(late in receipts(p).toString());answer("На p61 запрашиваемая лабораторная.")}
    check(final.status==WorkStatus.COMPLETE&&f.executed.size==n)
    val explicit="Сделай 7 работу из файла"
    check(runCatching{f.repo.createWorkTask("Другой API",explicit,files=task.files,baseUrl="https://other.invalid/v1",model=task.model,
        autoOutputs=true,continueFromTaskId=task.id)}.isFailure)
    val follow=f.repo.createWorkTask("Работа 7",explicit,files=task.files,baseUrl=task.baseUrl,model=task.model,
        autoOutputs=true,continueFromTaskId=task.id)
    check(follow.documentReceipts.isEmpty())
    val carried=f.run(follow){s,p->when(s.modelCalls){
        1->f.plan(s)
        2->{check(!p.toString().contains(late));frame(WorkDocumentTools.Action.Search("d1","Лабораторная работа 7",1))}
        3->{
            check(late in receipts(p).toString())
            // The search excerpt alone cannot close a numbered exercise.
            answer("Мнимое решение.")
        }
        4->{check(p.has("document_tool_diagnostic"));frame(WorkDocumentTools.Action.Read("d1",61,61))}
        5->{check(late in receipts(p).toString());answer("Фактический источник работы 7 расположен на странице 61.")}
        else->error("unexpected call ${s.modelCalls}")
    }}
    check(carried.status==WorkStatus.COMPLETE&&carried.documentReceipts.size==2)
    val next=f.repo.createWorkTask("Новый вопрос","Объясни митоз.",baseUrl=task.baseUrl,model=task.model,autoOutputs=true,continueFromTaskId=carried.id)
    check(next.files.isEmpty()&&next.documentReceipts.isEmpty())
    check(f.repo.openWorkOriginal(next.id,task.files.single().id)==null)
    val newAnswer=f.run(next){s,p->
        check(!p.has("document_access_scope")&&!p.toString().contains(late))
        if(s.modelCalls==1)f.plan(s)else answer("Митоз.")
    }
    check(newAnswer.status==WorkStatus.COMPLETE){"Independent new turn: ${newAnswer.status}: ${newAnswer.error}; calls=${newAnswer.modelCalls}"}
    println("PASS persisted exact receipt resumes without local replay; explicit file reference reuses exact original but not old receipts; unrelated follow-up has no document scope")
}
private fun oldPreview(fixtures:File){
    val f=Fixture(fixtures,"legacy")
    val file=WorkInput(newLocalId(),"old.pdf","application/pdf","Только первые страницы. ".repeat(100),true)
    val task=f.repo.createWorkTask("Старая выписка","Ответь по странице 61.",files=listOf(file),
        baseUrl="https://fixture.invalid/v1",model="fixture",autoOutputs=true,teamMode=true)
    val denied=f.run(task){_,_->error("A missing original must not dispatch the model")}
    check(denied.status==WorkStatus.FAILED&&denied.modelCalls==0&&denied.error?.contains("Прикрепи")==true)
    val ordinary=f.repo.createWorkTask("Обзор","Кратко опиши доступный фрагмент.",files=listOf(file),
        baseUrl="https://fixture.invalid/v1",model="fixture",autoOutputs=true,teamMode=true)
    val partial=f.run(ordinary){s,p->
        check(!p.has("document_access_scope"))
        if(s.modelCalls==1)f.plan(s)else answer("Доступный фрагмент.")
    }
    check(partial.status==WorkStatus.COMPLETE&&partial.steps.last().output.contains("только ранее извлечённая часть текста"))
    println("PASS legacy partial attachment asks reattachment for p61, honest extract-only overview remains available")
}
fun main(args:Array<String>){
    val fixtures=File(args.single())
    page61Word(fixtures);lateSearch(fixtures);wholeSource(fixtures);resume(fixtures);oldPreview(fixtures)
}
