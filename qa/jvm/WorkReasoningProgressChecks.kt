package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private object NoWorkProgressResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external read")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external read")
    override fun openInputStream(uri:Uri):InputStream?=error("no external read")
}
private class WorkProgressHttp(url:URL,private val body:String):HttpURLConnection(url){
    val sent=ByteArrayOutputStream()
    override fun connect(){}
    override fun disconnect(){}
    override fun usingProxy()=false
    override fun getResponseCode()=200
    override fun getContentType()="text/event-stream"
    override fun getInputStream()=ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
    override fun getOutputStream()=sent
    override fun setRequestProperty(key:String,value:String){}
}
private const val ENDPOINT="https://work-progress-fixture.invalid/v1"
private const val KEY="synthetic-not-live"
private const val MODEL="fixture-progress-model"
private const val HIDDEN="PRIVATE_RAW_REASONING_SENTINEL"
private const val PLAIN="Объясни роль воды в клетке"
private fun compose()=JSONObject().put("tool","compose").put("title","Compose requested result").put("instruction","Prepare answer")
private fun save(n:String,f:String,g:String)=JSONObject().put("tool","save_artifact").put("title","Save requested file").put("name",n).put("format",f).put("parallel_group",g)
private fun plan(vararg steps:JSONObject)=JSONObject().put("steps",JSONArray(steps.toList())).toString()
private fun answer(text:String)=JSONObject().put("answer",text).put("files",JSONArray()).toString()
private fun event(k:String,v:String)="data: "+JSONObject().put("choices",JSONArray().put(JSONObject().put("delta",JSONObject().put(k,v)))).toString()+"\n\n"
private fun sse(output:String?,early:Boolean=false,late:Boolean=false,empty:Boolean=false)=buildString{
    if(empty)append(event("reasoning_content",""))
    if(early){append(event("reasoning_content",HIDDEN));append(event("reasoning","another $HIDDEN"))}
    if(output!=null){
        val at=output.length/2;append(event("content",output.substring(0,at)))
        if(late)append(event("reasoning","LATE_$HIDDEN"))
        append(event("content",output.substring(at)))
    }
    append("data: [DONE]\n\n")
}
fun main(){
    val home=Files.createTempDirectory("spark-work-reasoning-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoWorkProgressResolver)
    val repo=WorkspaceRepository(ctx)
    var groups=0
    fun test(label:String,f:()->Unit){f();groups++;println("PASS: $label")}
    fun task(prompt:String=PLAIN,helper:Boolean=false,effort:String="high")=repo.createWorkTask(
        title="Work reasoning fixture",prompt=prompt,baseUrl=ENDPOINT,model=MODEL,reasoning=effort,temperature=0.4,autoOutputs=true,parallelHelper=helper)
    fun run(t:WorkTask,after:(WorkTask)->Unit={},observing:(WorkLiveModelActivity,WorkLiveProgress)->Unit={_,_->},
        body:(WorkTask,List<RequestMessage>)->String):WorkTask{
        val parent=ApiCall()
        val tracker=WorkLiveTracker { System.nanoTime()/1_000_000L }
        return checkNotNull(WorkRunner.run(t.id,parent,WorkBackend(
            get=repo::getWorkTask,checkpoint={id,rev,transform->repo.checkpoint(id,rev,transform)?.also(after)},
            writeArtifact=repo::writeArtifact,
            model={_,_,_,_->error("legacy model route called despite info-enabled adapter")},
            beginProgress=tracker::begin,
            observeProgress={activity->tracker.observe(activity);observing(activity,tracker.snapshot())},
            modelInfo={current,messages,api,onInfo,delta->
                val payload=body(current,messages)
                lateinit var conn:WorkProgressHttp
                val transport=OpenAiTransport{url->WorkProgressHttp(url,payload).also{conn=it}}
                val res=transport.streamWithInfo(ApiConfig(ENDPOINT,KEY),current.model,messages,
                    ReasoningProfiles.normalize(current.reasoning),current.temperature,api,onInfo,delta)
                val sent=JSONObject(String(conn.sent.toByteArray(),Charsets.UTF_8))
                check(sent.getString("model")==MODEL&&sent.optString("reasoning_effort")==current.reasoning&&sent.getDouble("temperature")==0.4)
                check(current.modelCalls in 1..6&&repo.getWorkTask(current.id)!!.modelCalls>=current.modelCalls)
                res
            }
        )))
    }
    fun labels(t:WorkTask)=visibleWorkEvents(t.events).map{it.text}
    fun noLeak(t:WorkTask){
        val stored=File(File(File(ctx.noBackupFilesDir,"spark_workspace_v1"),"tasks"),"${t.id}.json").readText()
        check(HIDDEN !in stored&&HIDDEN !in t.toString()&&labels(t).none{HIDDEN in it})
    }
    try{
        test("ordinary Work actual SSE content without reasoning signal (requested high effort) shows plan/answer from first actual content only; no synthetic thought or extra model call"){
            var calls=0;val t=task()
            val done=run(t){_,_->calls++;sse(if(calls==1)plan(compose()) else answer("Вода нужна для обмена веществ."),empty=true,late=true)}
            check(done.status==WorkStatus.COMPLETE&&done.modelCalls==2&&calls==2&&done.artifacts.isEmpty())
            val v=labels(done);check(v.none{it.contains("Получен сигнал рассуждения")});check(v.count{it.contains("Готовлю план")}==1&&v.count{it.contains("Готовлю ответ")}==1){v.toString()}
            check(done.steps.single().output=="Вода нужна для обмена веществ."&&workActualRequestEffort(done.events)=="high");noLeak(done)
        }
        test("real pre-content nonempty SSE reasoning delta shows boolean stage once per actual invocation, then plan/answer; raw thought and provider envelopes never user-visible"){
            val t=task();var calls=0;val seen=mutableListOf<List<String>>()
            val activitySignals=mutableListOf<WorkLiveModelActivity>()
            val done=run(t,after={seen+=labels(it)},observing={activity,snapshot->
                check(snapshot.phase==WorkLivePhase.RECEIVING&&snapshot.modelActivity==activity)
                activitySignals+=activity
            }){_,_->calls++;sse(if(calls==1)plan(compose()) else answer("Ответ без внутренней мысли"),early=true)}
            check(activitySignals==List(2){listOf(WorkLiveModelActivity.REASONING,WorkLiveModelActivity.OUTPUT)}.flatten())
            check(done.status==WorkStatus.COMPLETE&&calls==2&&done.modelCalls==2&&done.steps.single().output=="Ответ без внутренней мысли")
            val v=labels(done);check(v.count{it.contains("Получен сигнал рассуждения")}==2){v.toString()}
            check(v.indexOfFirst{it.contains("Получен сигнал рассуждения")}<v.indexOfFirst{it.contains("Готовлю план")})
            check(v.indexOfLast{it.contains("Получен сигнал рассуждения")}<v.indexOfFirst{it.contains("Готовлю ответ")})
            check(seen.any{list->list.any{it.contains("Получен сигнал рассуждения")}&&list.none{it.contains("Готовлю план")}})
            noLeak(done);check(v.none{it.contains("\"steps\"")||it.contains("\"answer\"")||it.contains("Попытка обращения")||it.contains("зарезервирована")||it.contains("Уровень отправленного запроса")})
        }
        test("reasoning-only stream fails truthfully, one counted call, no fabricated plan/answer/file or fallback paid request"){
            val t=task();var calls=0
            val failed=run(t){_,_->calls++;sse(null,early=true)}
            check(failed.status==WorkStatus.FAILED&&failed.steps.isEmpty()&&failed.artifacts.isEmpty()&&failed.modelCalls==1&&calls==1)
            check(labels(failed).count{it.contains("Получен сигнал рассуждения")}==1&&labels(failed).none{it.contains("Готовлю план")||it.contains("Готовлю ответ")})
            noLeak(failed)
        }
        test("two independent actual Work streaming workers retain truthful per-worker progress without raw thought/JSON, one coordinator owns journal and no extra calls"){
            val t=task("Создай report.docx и отдельную заметку note.md",true)
            val calls=AtomicInteger();val entered=CountDownLatch(2)
            val done=run(t){_,messages->
                val n=calls.incrementAndGet()
                if(n==1)sse(plan(compose(),save("report.docx","docx","1"),save("note.md","md","2")),early=true)
                else{
                    val payload=JSONObject(messages.last().text);val targets=payload.getJSONArray("output_targets")
                    check(targets.length()==1);val target=targets.getJSONObject(0);val worker=payload.getInt("parallel_worker")
                    entered.countDown();check(entered.await(12,TimeUnit.SECONDS))
                    val text=if(target.getString("format")=="docx")"Реальный DOCX отчёт" else "# Отдельная Markdown заметка"
                    val content=JSONObject().put("answer","Готово для агента $worker").put("files",JSONArray().put(JSONObject().put("step_id",target.getString("step_id")).put("content",text))).toString()
                    sse(content,early=worker==1,late=worker==2)
                }
            }
            check(done.status==WorkStatus.COMPLETE&&calls.get()==3&&done.modelCalls==3&&done.artifacts.size==2){done.error.orEmpty()}
            val raw=done.events.map{it.text};val v=labels(done)
            check(raw.count{it=="Получен сигнал рассуждения от агента 1"}==1&&raw.none{it=="Получен сигнал рассуждения от агента 2"}){raw.toString()}
            check(raw.count{it=="Агент 1 готовит файлы"}==1&&raw.count{it=="Агент 2 готовит файлы"}==1)
            check(v.none{it.contains("Попытка обращения")||it.contains("зарезервирована")});noLeak(done)
        }
        println("$groups Work reasoning progress groups passed (production WorkRunner + actual SSE parser, fake HTTP transport, no live API)")
    }finally{home.deleteRecursively()}
}
