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
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private object NoExternal :ContentResolver(){
    override fun getType(uri:Uri):String?=error("Unexpected external data")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("Unexpected external data")
    override fun openInputStream(uri:Uri):InputStream?=error("Unexpected external data")
}

private const val base="https://team-fixture.invalid/v1"
private const val modelId="fixture-model"
private const val userTask="Создай отчёт в Markdown по выбранным данным, подключи двух агентов high и распредели работу"
private const val a1="Проверь, какие факты прямо следуют из выбранных данных"
private const val a2="Найди ограничения при интерпретации выбранных данных"
private const val hidden="FIXTURE_PRIVATE_REASONING_DO_NOT_KEEP"
private const val fileBody="# Анализ\n\nНаблюдения отделены от ограничений."

private fun composePlan(input:WorkInput,name:String)=JSONObject()
    .put("steps",JSONArray()
        .put(JSONObject().put("tool","read_document").put("file_id",input.id).put("title","Чтение"))
        .put(JSONObject().put("tool","compose").put("title","Итог"))
        .put(JSONObject().put("tool","save_artifact").put("title","Сохранение").put("name",name).put("format","md")))
    .put("helper_assignments",JSONArray(listOf(a1,a2))).toString()

private fun finalFile(p:JSONObject)=JSONObject().put("answer","Анализ завершён.")
    .put("files",JSONArray().put(JSONObject()
        .put("step_id",p.getJSONArray("output_targets").getJSONObject(0).getString("step_id"))
        .put("content",fileBody))).toString()

fun main(){
    val temp=Files.createTempDirectory("spark-team230").toFile()
    try{
        val ctx=Context(File(temp,"nb").apply{mkdirs()},File(temp,"cache").apply{mkdirs()},NoExternal)
        var repo=WorkspaceRepository(ctx)
        val input=WorkInput(newLocalId(),"selected.txt","text/plain","Selected fixture evidence only.")
        fun task()=repo.createWorkTask("Team fixture",userTask,listOf(input),baseUrl=base,model=modelId,
            reasoning="medium",helperAvailableEfforts=listOf("medium","high"),temperature=.4,autoOutputs=true,teamMode=true)
        val attempts=Collections.synchronizedList(mutableListOf<String>())
        fun run(task:WorkTask,parent:ApiCall=ApiCall(),response:(String,JSONObject,ApiCall,(String)->Unit)->Unit):WorkTask =
            checkNotNull(WorkRunner.run(task.id,parent,WorkBackend(get=repo::getWorkTask,checkpoint=repo::checkpoint,
                writeArtifact=repo::writeArtifact,model={_,_,_,_->error("Unexpected legacy model path")},
                modelInfo={ frozen,messages,api,onInfo,delta->
                    api.check();check(frozen.baseUrl==base&&frozen.model==modelId&&frozen.temperature==.4)
                    val p=JSONObject(messages.last().text)
                    val route=when{
                        p.has("team_worker")->"worker"+p.getInt("team_worker")
                        p.has("output_targets")->"synthesis"
                        else->"plan"
                    }
                    val worker=route.startsWith("worker")
                    check(frozen.reasoning==if(worker)"high" else "medium")
                    if(worker){
                        check(p.getString("helper_assignment")==if(route=="worker1")a1 else a2)
                        check(userTask !in p.toString()&&p.getJSONArray("selected_document_evidence").length()==1)
                        check(input.text in p.toString())
                    }
                    attempts.add(route)
                    onInfo(ApiResponseInfo(sentReasoning=frozen.reasoning,reasoningObserved=worker))
                    response(route,p,api,delta);api.check();null
                })))

        val gate=CountDownLatch(2)
        val clean=run(task()){phase,p,_,delta->
            when(phase){
                "plan"->{
                    check(p.getInt("authorized_team_size")==2&&p.getString("authorized_helper_effort")=="high")
                    delta(composePlan(input,"analysis.md"))
                }
                "worker1","worker2"->{
                    gate.countDown()
                    check(gate.await(5,TimeUnit.SECONDS)){"Delegations did not overlap"}
                    if(phase=="worker1"){
                        delta("<ana");delta("lysis frame=\"fixture\">"+hidden+"</analysis>\nФакты подтверждены.")
                    }else delta("Ограничения описаны.")
                }
                "synthesis"->{
                    val data=p.getJSONArray("team_results")
                    check(data.length()==2&&"Факты подтверждены." in data.toString()&&"Ограничения описаны." in data.toString())
                    check(hidden !in p.toString()&&"<analysis" !in p.toString())
                    delta(finalFile(p))
                }
            }
        }
        check(clean.status==WorkStatus.COMPLETE&&clean.modelCalls==4&&attempts.size==4)
        val beforeReopen=workTeamPresence(clean)
        val successful=listOf(WorkHelperStatus.RUNNING,WorkHelperStatus.THINKING,WorkHelperStatus.WRITING,WorkHelperStatus.COMPLETE)
        check(beforeReopen.map{it.assignment}==listOf(a1,a2)&&beforeReopen.all{it.timeline.map{m->m.state}==successful})
        check(clean.teamPlan!!.results.all{hidden !in it.notes})
        val artifact=clean.artifacts.single()
        fun readFirst()=repo.openArtifact(clean.id,artifact.id)!!.use{String(it.readBytes(),Charsets.UTF_8)}
        check(artifact.name=="analysis.md"&&readFirst()==fileBody)
        check(workTeamPresence(checkNotNull(WorkspaceRepository(ctx).getWorkTask(clean.id)))==beforeReopen)
        println("PASS: real parallel WorkRunner delegation, clean durable notes and timelines, exact synthesis and openable artifact")

        attempts.clear()
        val second=run(task()){phase,p,_,delta->
            when(phase){
                "plan"->{check(p.has("authorized_team_size"));delta(composePlan(input,"limits.md"))}
                "worker1"->delta("Useful completed worker result.")
                "worker2"->delta("<think>"+hidden+"</think>")
                else->error("Final call made with a hidden-only helper reply")
            }
        }
        check(second.status==WorkStatus.FAILED&&second.modelCalls==3&&second.artifacts.isEmpty())
        check(second.teamPlan!!.results.single().worker==1)
        val failed=workTeamPresence(second)
        check(failed[0].status==WorkHelperStatus.COMPLETE&&failed[1].status==WorkHelperStatus.FAILED&&failed[1].result==null)
        check(failed[1].timeline.last().state==WorkHelperStatus.FAILED)
        check(attempts.toSet()==setOf("plan","worker1","worker2")&&attempts.size==3&&readFirst()==fileBody)

        repo=WorkspaceRepository(ctx);attempts.clear()
        val stop=ApiCall()
        val canceled=run(repo.getWorkTask(second.id)!!,stop){phase,_,api,delta->
            check(phase=="worker2")
            delta("Incomplete provider fragment")
            stop.cancel()
            check(api.isCanceled)
        }
        check(canceled.status==WorkStatus.STOPPED&&canceled.modelCalls==4&&canceled.artifacts.isEmpty())
        val stopped=workTeamPresence(canceled)[1]
        check(stopped.status==WorkHelperStatus.STOPPED&&stopped.result==null&&stopped.timeline.last().state==WorkHelperStatus.STOPPED)
        check(stopped.timeline.none{it.state==WorkHelperStatus.FAILED}&&attempts==listOf("worker2"))

        attempts.clear()
        val done=run(repo.getWorkTask(second.id)!!){phase,p,_,delta->
            when(phase){
                "worker2"->delta("Completed on explicit resume.")
                "synthesis"->{
                    check(p.getJSONArray("team_results").length()==2&&hidden !in p.toString())
                    delta(finalFile(p))
                }
                else->error("Unexpected replay")
            }
        }
        check(done.status==WorkStatus.COMPLETE&&done.modelCalls==6&&attempts==listOf("worker2","synthesis"))
        check(workTeamPresence(done).all{it.status==WorkHelperStatus.COMPLETE&&it.timeline.map{m->m.state}==successful})
        check(done.artifacts.single().name=="limits.md"&&readFirst()==fileBody)
        println("PASS: hidden-only worker fails honestly; cancel and explicit resume retry only unfinished worker, with durable sibling and files preserved")
    }finally{temp.deleteRecursively()}
}
