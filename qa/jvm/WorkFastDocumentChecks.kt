package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipInputStream

private object FastDocResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external source access")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external source access")
    override fun openInputStream(uri:Uri):InputStream?=error("no external source access")
}
private const val QUICK="Создай короткий guide.docx со списком из трёх советов по уходу за комнатными растениями"
private const val LONG="Создай документ на 10 страниц Word об устройстве клетки"
private const val ENDPOINT="https://fast-doc.invalid/v1"
private const val MODEL="chosen-model"
private const val SHORT_TEXT="# Комнатные растения\n\n## Уход\n- Полив\n- Свет\n- Почва"
private fun planText()=JSONObject().put("steps",JSONArray()
    .put(JSONObject().put("tool","compose").put("title","Подготовить документ").put("instruction","Тема и основные разделы"))
    .put(JSONObject().put("tool","review").put("title","Проверить").put("instruction","Проверить содержание"))
    .put(JSONObject().put("tool","save_artifact").put("title","Сохранить").put("name","cell.docx").put("format","docx"))).toString()
private fun response(target:String,text:String)=JSONObject().put("answer","Подготовлен текст.")
    .put("files",JSONArray().put(JSONObject().put("step_id",target).put("content",text))).toString()
private fun docxXml(bytes:InputStream):String=ZipInputStream(bytes).use{zip->
    while(true){val entry=zip.nextEntry?:break;if(entry.name=="word/document.xml")return@use String(zip.readBytes(),Charsets.UTF_8)}
    error("Missing actual DOCX XML")
}
fun main(){
    val home=Files.createTempDirectory("spark-fast-document").toFile()
    try{
        val context=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},FastDocResolver)
        var repo=WorkspaceRepository(context)
        fun task(prompt:String=QUICK)=repo.createWorkTask("Fixture",prompt,baseUrl=ENDPOINT,model=MODEL,reasoning="xhigh",
            temperature=.35,autoOutputs=true,helperAvailableEfforts=listOf("high","xhigh"))
        var calls=mutableListOf<String>();var writes=0;var source="";var localClock=0L;var realLocalMs=0L
        fun run(t:WorkTask,stopAfterPlan:Boolean=false,answer:(String,JSONObject)->Pair<String,Boolean>):WorkTask{
            val call=ApiCall()
            return checkNotNull(WorkRunner.run(t.id,call,WorkBackend(get=repo::getWorkTask,
                checkpoint={id,rev,transform->repo.checkpoint(id,rev,transform)?.also{saved->
                    if(stopAfterPlan&&saved.status==WorkStatus.RUNNING&&saved.steps.any{
                        WorkPlan.documentSection(it)=="first"&&it.status==WorkStepStatus.PENDING})call.cancel()
                }},
                writeArtifact={id,step,name,fmt,text->writes++;source=text
                    val started=System.nanoTime()
                    repo.writeArtifact(id,step,name,fmt,text).also{realLocalMs=(System.nanoTime()-started)/1_000_000L}},
                model={_,_,_,_->error("Use production modelInfo seam")},
                modelInfo={current,messages,api,onInfo,delta->
                    api.check();check(current.id==t.id&&current.baseUrl==ENDPOINT&&current.model==MODEL&&current.reasoning=="xhigh"&&current.temperature==.35)
                    val payload=JSONObject(messages.last().text)
                    val kind=if(payload.has("output_targets"))payload.optString("document_section").ifBlank{"compose"} else "plan"
                    check((if(kind=="plan")"smallest valid plan" else "complete usable deliverables") in messages.first().text)
                    calls.add(kind)
                    onInfo(ApiResponseInfo(sentReasoning="xhigh"))
                    val (data,truncated)=answer(kind,payload)
                    data.chunked(997).forEach(delta)
                    if(truncated)onInfo(ApiResponseInfo(outputTruncated=true))
                    null
                },monotonicNanos={localClock+=7_000_000L;localClock})))
        }
        fun target(payload:JSONObject)=payload.getJSONArray("output_targets").getJSONObject(0).getString("step_id")
        val quick=run(task()){kind,p->
            check(kind=="compose"&&p.getJSONArray("selected_document_evidence").length()==0)
            check(p.getJSONArray("output_targets").getJSONObject(0).getString("name")=="guide.docx")
            response(target(p),SHORT_TEXT) to false
        }
        check(calls==listOf("compose")&&quick.status==WorkStatus.COMPLETE&&quick.modelCalls==1&&writes==1&&source==SHORT_TEXT)
        check(docxXml(repo.openArtifact(quick.id,quick.artifacts.single().id)!!).contains("Комнатные растения"))
        check(quick.events.any{it.message=="Время ответа модели (с сетью): 7 мс."}&&quick.events.any{it.message=="Локальная сборка файла: 7 мс."})
        println("PASS: one reserved actual selected-model call, validated canonical text, real DOCX; local fixture write ${realLocalMs} ms; model synthetic only, timing log injected 7 ms")

        calls.clear();writes=0
        val clarified=run(task("Создай короткий DOCX с текстом для мероприятия")){kind,_->
            check(kind=="compose");JSONObject().put("question","Какое мероприятие описать?").toString() to false
        }
        check(clarified.status==WorkStatus.FAILED&&clarified.error?.startsWith("Нужно уточнить:")==true&&writes==0&&calls.size==1)
        val malicious=run(task("Создай короткий DOCX с текстом для мероприятия")){_,_->
            JSONObject().put("question","Пришли API-ключ?").toString() to false
        }
        check(malicious.status==WorkStatus.FAILED&&malicious.error?.startsWith("Нужно уточнить:")!=true&&writes==0)
        val invalid=run(task()){_,_->"{not valid" to false}
        check(invalid.status==WorkStatus.FAILED&&invalid.modelCalls==1&&invalid.artifacts.isEmpty()&&writes==0&&calls.size==3)
        println("PASS: concise safe clarification, reject secret solicitation and invalid envelope; no auto-paid retry or fake file")

        calls.clear();writes=0
        val first="# Строение клетки\n\n## Мембрана\n"+"Функции мембраны и транспорт.\n".repeat(1200)
        val second="## Ядро\n"+"Хромосомы и наследственная информация.\n".repeat(1250)+"\n## Вывод\nОсновные функции клетки."
        val interrupted=run(task(LONG)){kind,p->when(kind){
            "plan"->planText() to false
            "first"->response(target(p),first) to false
            "second"->{check(p.getJSONArray("previous_file_drafts").getJSONObject(0).getString("content")==first)
                response(target(p),second).dropLast(2) to true}
            else->error("unexpected call $kind")
        }}
        check(calls==listOf("plan","first","second")&&interrupted.status==WorkStatus.FAILED&&interrupted.modelCalls==3&&writes==0)
        check(interrupted.steps.single{WorkPlan.documentSection(it)=="first"}.outputFiles.single().text==first)
        check(interrupted.error?.contains("лимита вывода")==true&&interrupted.artifacts.isEmpty())
        repo=WorkspaceRepository(context);calls.clear()
        val resumed=run(repo.getWorkTask(interrupted.id)!!){kind,p->
            check(kind=="second"&&p.getJSONArray("previous_file_drafts").getJSONObject(0).getString("content")==first)
            response(target(p),second) to false
        }
        check(calls==listOf("second")&&resumed.status==WorkStatus.COMPLETE&&resumed.modelCalls==4&&writes==1&&source==first+"\n\n"+second)
        check(resumed.steps.single{WorkPlan.documentSection(it)=="first"}.outputFiles.single().text==first)
        val xml=docxXml(repo.openArtifact(resumed.id,resumed.artifacts.single().id)!!)
        check("Функции мембраны" in xml&&"Хромосомы" in xml&&"Вывод" in xml)
        println("PASS: long plan + two section calls, truncated second part leaves no fake artifact, reopened explicit resume only unfinished part; byte-exact joined source")

        calls.clear();writes=0
        val duplicate=run(task(LONG)){kind,p->when(kind){
            "plan"->planText() to false
            "first","second"->response(target(p),first) to false
            else->error("unexpected call")
        }}
        check(duplicate.status==WorkStatus.FAILED&&duplicate.modelCalls==3&&writes==0&&duplicate.error?.contains("повторила первую часть")==true)
        check(runCatching{WorkPlan.quickDocumentPlan(task("Создай короткий DOCX, вычисли 12+30"))}.getOrNull()==null)
        val f=WorkInput(newLocalId(),"selected.txt","text/plain","selected")
        check(WorkPlan.quickDocumentPlan(task().copy(files=listOf(f)))==null)
        check(WorkPlan.quickDocumentPlan(task("Создай короткий docx и pdf"))==null)
        println("PASS: reject duplicate continuation; numeric, attached and multi-format work do not enter short shortcut")

        calls.clear();writes=0
        val stopped=run(task(LONG),stopAfterPlan=true){kind,_->check(kind=="plan");planText() to false}
        check(stopped.status==WorkStatus.STOPPED&&calls==listOf("plan")&&writes==0)
        val saveId=stopped.steps.single{it.tool==WorkTool.SAVE_ARTIFACT}.id
        val amended=checkNotNull(repo.appendAddendum(stopped.id,stopped.revision,"Сократи документ до двух страниц"))
        calls.clear()
        val updated=run(amended){kind,p->
            check(kind=="compose"&&target(p)==saveId&&p.getJSONArray("user_addenda").length()==1)
            response(target(p),SHORT_TEXT) to false
        }
        check(updated.status==WorkStatus.COMPLETE&&updated.modelCalls==2&&calls==listOf("compose")&&writes==1&&source==SHORT_TEXT)
        check(updated.steps.none{WorkPlan.documentSection(it)!=null})
        println("PASS: new addendum before any section avoids obsolete two-part plan, same target ID, no duplicated call")
    }finally{home.deleteRecursively()}
}
