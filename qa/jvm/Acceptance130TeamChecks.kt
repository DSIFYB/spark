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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** One representative Work workflow: primary chooses actual assignments,
 * two workers overlap at a deterministic barrier, one fails, explicit resume
 * executes just that worker and final sees both actual independent results. */
private object Acceptance130TeamResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external read")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external read")
    override fun openInputStream(uri:Uri):InputStream?=error("no external read")
}
fun main(){
    val home=Files.createTempDirectory("spark130-acceptance-team-").toFile()
    try{
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},Acceptance130TeamResolver)
        val repo=WorkspaceRepository(ctx)
        val prompt="Объясни строение клетки, подключи двух агентов high и распределяй работу"
        val assignment=listOf("Составь перечень органоидов клетки и их функций","Проверь функции мембраны клетки и распространённые ошибки")
        val notes=listOf("Органоиды: митохондрии, рибосомы, ядро; независимый результат A.","Мембрана: избирательная проницаемость; независимый результат B.")
        val task=repo.createWorkTask("Клетка",prompt,baseUrl="https://qa-team.invalid/v1",model="selected-team-model",reasoning="medium",autoOutputs=true,
            helperAvailableEfforts=listOf("medium","high"),teamMode=true)
        val oldRoot=repo.createWorkTask("Не относящийся чат","PRIVATE_UNRELATED_WORK")
        val parent=ApiCall();val childHandles=ConcurrentHashMap.newKeySet<ApiCall>();val threads=ConcurrentHashMap.newKeySet<Long>()
        val calls=CopyOnWriteArrayList<String>();val entered=CountDownLatch(2);val active=AtomicInteger();val peak=AtomicInteger()
        fun run(parent:ApiCall,resume:Boolean):WorkTask=checkNotNull(WorkRunner.run(task.id,parent,WorkBackend(
            get=repo::getWorkTask,checkpoint=repo::checkpoint,writeArtifact={_,_,_,_,_->error("no files requested")},
            model={frozen,msgs,api,delta->
                check(frozen.id==task.id&&frozen.model==task.model&&frozen.baseUrl==task.baseUrl)
                val q=JSONObject(msgs.last().text);check("PRIVATE_UNRELATED_WORK" !in q.toString())
                if(q.has("authorized_team_size")){
                    check(!resume&&api===parent&&q.getInt("authorized_team_size")==2&&q.getString("authorized_helper_effort")=="high")
                    check(q.getString("user_task")==prompt&&frozen.reasoning=="medium")
                    calls.add("plan")
                    delta(JSONObject().put("steps",JSONArray().put(JSONObject().put("tool","compose").put("title","Объединить результаты")
                        .put("instruction","Подготовь полезное объяснение строения клетки")))
                        .put("helper_assignments",JSONArray(assignment)).toString())
                }else if(q.has("team_worker")){
                    val worker=q.getInt("team_worker");check(worker in 1..2&&q.getInt("team_round")==1&&frozen.reasoning=="high")
                    check(q.getString("helper_assignment")==assignment[worker-1]&&!q.has("user_task")&&prompt !in q.toString())
                    check(api!==parent&&childHandles.add(api))
                    calls.add("worker-$worker")
                    if(!resume){
                        threads.add(Thread.currentThread().id)
                        val count=active.incrementAndGet();peak.updateAndGet{maxOf(it,count)}
                        try{entered.countDown();check(entered.await(10,TimeUnit.SECONDS)){"helpers did not overlap"}
                            check(repo.getWorkTask(task.id)?.modelCalls==3) // all attempts durably reserved
                            if(worker==2)throw ApiException("synthetic helper network interruption")
                            delta(notes[0])
                        }finally{active.decrementAndGet()}
                    }else{check(worker==2);delta(notes[1])}
                }else{
                    check(resume&&api===parent&&frozen.reasoning=="medium")
                    calls.add("final")
                    val r=q.getJSONArray("team_results")
                    val received=(0 until r.length()).associate{idx->r.getJSONObject(idx).let{it.getInt("worker") to it.getString("notes")}}
                    check(received==mapOf(1 to notes[0],2 to notes[1]))
                    check(repo.getWorkTask(task.id)?.teamPlan?.results?.size==2)
                    delta(JSONObject().put("answer",notes.joinToString("\n")+"\nОбщий вывод.").put("files",JSONArray()).toString())
                }
                null
            })))
        val failed=run(parent,false)
        check(failed.status==WorkStatus.FAILED&&failed.modelCalls==3&&peak.get()==2&&threads.size==2&&active.get()==0)
        check(calls.size==3&&calls.first()=="plan"&&calls.drop(1).toSet()==setOf("worker-1","worker-2"))
        val preserved=failed.teamPlan?.results?.single()?:error("successful worker result not durable")
        check(preserved.worker==1&&preserved.notes==notes[0]&&repo.getWorkTask(task.id)==failed)
        check(failed.artifacts.isEmpty()&&repo.getWorkTask(oldRoot.id)?.status==WorkStatus.DRAFT)
        val done=run(ApiCall(),true)
        check(done.status==WorkStatus.COMPLETE&&done.modelCalls==5&&calls.drop(3)==listOf("worker-2","final"))
        check(done.teamPlan?.results?.single{it.worker==1}==preserved)
        val final=done.steps.last{it.tool==WorkTool.COMPOSE}.output
        check(notes.all{it in final}&&done.artifacts.isEmpty()&&WorkspaceRepository(ctx).getWorkTask(task.id)==done)
        check(repo.listWorkHistory().rows.count{it.id==task.id}==1)
        println("PASS primary model concretely delegates; two true overlapping workers, one interrupted, completed result preserved; manual resume only missing worker, final receives both, same Work conversation and 5 counted calls")
    } finally {home.deleteRecursively()}
}
