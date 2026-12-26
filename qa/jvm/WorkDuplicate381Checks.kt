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
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private object Delegate381Resolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("Unexpected external data")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("Unexpected external data")
    override fun openInputStream(uri:Uri):InputStream?=error("Unexpected external data")
}
private const val base381="https://delegate-381.invalid/v1"
private const val model381="fixture-model"
private const val topic381="Объясни строение клетки, подключи двух агентов high и распредели работу"
private const val filePrompt381="Создай отчёт в Markdown по выбранным данным, подключи двух агентов high и распредели работу"
private const val first381="Проверь факты о строении клетки"
private const val critic381="Проверь ограничения и противоречия выбранных данных"
private const val follow381="Проверь выводы второго агента и объясни противоречия"
private const val final381="# Проверенный результат\n\nРаздельные ответы собраны."
private fun plan381(duties:List<String>,input:WorkInput?=null):String{
    val steps=JSONArray()
    if(input!=null)steps.put(JSONObject().put("tool","read_document").put("file_id",input.id).put("title","Чтение"))
    steps.put(JSONObject().put("tool","compose").put("title","Итог"))
    if(input!=null)steps.put(JSONObject().put("tool","save_artifact").put("name","result.md").put("format","md").put("title","Сохранение"))
    return JSONObject().put("steps",steps).put("helper_assignments",JSONArray(duties)).toString()
}
private fun follow381(assignment:String)=JSONObject().put("helper_followup",JSONObject().put("worker","1").put("assignment",assignment)).toString()
private fun answer381(payload:JSONObject):String{
    val targets=payload.getJSONArray("output_targets")
    val files=JSONArray()
    if(targets.length()>0)files.put(JSONObject().put("step_id",targets.getJSONObject(0).getString("step_id")).put("content",final381))
    return JSONObject().put("answer","Итог подготовлен.").put("files",files).toString()
}
private data class Trial381(val task:WorkTask,val calls:List<String>)
fun main(args:Array<String>){
    val baseline=args.singleOrNull()=="--baseline"
    val home=Files.createTempDirectory("spark-duplicate381").toFile()
    try{
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},Delegate381Resolver)
        var repo=WorkspaceRepository(ctx)
        val input=WorkInput(newLocalId(),"selected.txt","text/plain","SELECTED DATA ONLY")
        fun make(prompt:String=filePrompt381,withFile:Boolean=true)=repo.createWorkTask("Team fixture",prompt,
            if(withFile)listOf(input) else emptyList(),baseUrl=base381,model=model381,reasoning="medium",
            helperAvailableEfforts=listOf("medium","high"),temperature=.4,autoOutputs=true,teamMode=true)
        fun run(task:WorkTask,api:ApiCall=ApiCall(),response:(String,JSONObject,ApiCall)->String):Trial381{
            val calls=Collections.synchronizedList(mutableListOf<String>())
            val error=Collections.synchronizedList(mutableListOf<Throwable>())
            val result=checkNotNull(WorkRunner.run(task.id,api,WorkBackend(get=repo::getWorkTask,checkpoint=repo::checkpoint,
                writeArtifact=repo::writeArtifact,model={_,_,_,_->error("Unexpected transport")},
                modelInfo={ frozen,messages,call,info,emit->
                    call.check()
                    try {
                        check(frozen.id==task.id&&frozen.baseUrl==base381&&frozen.model==model381&&frozen.temperature==.4)
                        val p=JSONObject(messages.last().text)
                        val role=when{
                            p.has("team_worker")->"worker${p.getInt("team_worker")}.${p.getInt("team_round")}"
                            p.has("output_targets")->"primary"
                            else->"plan"
                        }
                        val worker=role.startsWith("worker")
                        check(frozen.reasoning==if(worker)"high" else "medium");calls.add(role)
                        if(worker){
                            check(!p.has("original_user_task")&&!p.has("user_task")&&task.prompt !in p.toString())
                            check(p.getJSONArray("selected_document_evidence").length()==task.files.size)
                            if(task.files.isNotEmpty())check(input.text in p.toString())
                        }
                        info(ApiResponseInfo(sentReasoning=frozen.reasoning,reasoningObserved=worker))
                        val text=response(role,p,call);call.check();emit(text);null
                    }catch(e:IllegalStateException){if(e !is java.util.concurrent.CancellationException)error+=e;throw e}
                })))
            check(error.isEmpty()){error.joinToString()}
            check(result.modelCalls==task.modelCalls+calls.size)
            return Trial381(result,calls.toList())
        }
        fun complete(trial:Trial381,count:Int,withFile:Boolean=true){
            check(trial.task.status==WorkStatus.COMPLETE&&trial.calls.size==count){"expected complete with $count calls; got ${trial.task.status}, ${trial.calls}, ${trial.task.error}"}
            if(withFile){
                val file=trial.task.artifacts.single()
                check(file.name=="result.md"&&repo.openArtifact(trial.task.id,file.id)!!.use{String(it.readBytes(),Charsets.UTF_8)}==final381)
            }else check(trial.task.artifacts.isEmpty())
        }
        fun attempt(duties:List<String>,follow:String?=null,prompt:String=filePrompt381,
                    withFile:Boolean=true):Trial381 {
            val barrier=CountDownLatch(duties.size)
            return run(make(prompt,withFile)){role,p,_->
                when(role){
                    "plan"->{check(p.getInt("authorized_team_size")==duties.size);plan381(duties,if(withFile)input else null)}
                    "worker1.1","worker2.1"->{
                        val worker=p.getInt("team_worker")
                        check(p.getString("helper_assignment")==duties[worker-1])
                        barrier.countDown();check(barrier.await(4,TimeUnit.SECONDS))
                        "Independent result $worker"
                    }
                    "worker1.2"->{
                        check(p.getString("helper_assignment")==follow&&p.getString("previous_own_notes")=="Independent result 1")
                        "Distinct checking result"
                    }
                    "primary"->{
                        val notes=p.getJSONArray("team_results")
                        check((1..duties.size).all{"Independent result $it" in notes.toString()})
                        if(follow!=null&&notes.length()==duties.size)follow381(follow)
                        else {if(follow!=null)check("Distinct checking result" in notes.toString());answer381(p)}
                    }
                    else->error("unexpected role $role")
                }
            }
        }
        val spaced=first381.replaceFirst(" ","\u00a0  ")
        val initial=attempt(listOf(first381,spaced))
        if(baseline)complete(initial,4)
        else check(initial.task.status==WorkStatus.FAILED&&initial.calls==listOf("plan")&&initial.task.teamPlan==null&&initial.task.artifacts.isEmpty())
        for(duplicate in listOf(critic381,critic381.replaceFirst(" ","\u2003  "),first381.replaceFirst(" ","  "))){
            val trial=attempt(listOf(first381,critic381),duplicate)
            if(baseline)complete(trial,6)
            else{
                check(trial.task.status==WorkStatus.FAILED&&trial.calls.size==4&&trial.calls.last()=="primary"&&trial.task.artifacts.isEmpty())
                val saved=checkNotNull(trial.task.teamPlan)
                check(saved.followup==null&&saved.results.size==2&&saved.results.all{it.round==1})
                check(WorkspaceRepository(ctx).getWorkTask(trial.task.id)?.teamPlan==saved)
                val reopened=checkNotNull(WorkspaceRepository(ctx).getWorkTask(trial.task.id))
                val resumed=run(reopened){role,p,_->
                    check(role=="primary"&&p.getJSONArray("team_results").length()==2)
                    answer381(p)
                }
                complete(resumed,1)
                check(resumed.task.modelCalls==5&&resumed.task.teamPlan==saved)
            }
        }
        val sameWorker=attempt(listOf(first381,critic381),first381.uppercase())
        check(sameWorker.task.status==WorkStatus.FAILED&&sameWorker.calls.size==4&&sameWorker.task.teamPlan!!.results.size==2)
        val exactInitial=attempt(listOf(first381,first381.uppercase()))
        check(exactInitial.task.status==WorkStatus.FAILED&&exactInitial.calls==listOf("plan"))
        println(if(baseline)"BASELINE: whitespace-only initial duplicate uses 4 calls; three duplicate follow-ups use 6 calls each"
            else "PASS: initial duplicate 4→1 calls; three duplicate follow-ups 6→4 calls, original results retained, zero redundant worker dispatches; explicit resume only one primary call and actual final file at 5 total")

        val clean=attempt(listOf(first381,critic381))
        complete(clean,4)
        val critic=attempt(listOf(first381,critic381),follow381)
        complete(critic,6)
        check(critic.task.teamPlan!!.results.size==3&&critic.task.teamPlan!!.followup?.assignment==follow381)
        val caseSensitive=attempt(listOf(first381,"Проверь идентификатор ABC"),"Проверь идентификатор abc")
        complete(caseSensitive,6)
        for((open,close) in listOf("«" to "»","‹" to "›","「" to "」","『" to "』","《" to "》","[" to "]")){
            val quoted=attempt(listOf(first381,"Проверь строку ${open}A B${close}"),"Проверь строку ${open}A  B${close}")
            complete(quoted,6)
        }
        val one=attempt(listOf(first381),prompt="Объясни строение клетки, подключи агента high и распредели работу",withFile=false)
        complete(one,3,false)
        val tooMany=run(make(prompt="Подключи трёх агентов high, объясни строение клетки",withFile=false)){_,_,_->error("Three additional agents unsupported")}
        check(tooMany.calls.isEmpty()&&tooMany.task.status!=WorkStatus.COMPLETE&&tooMany.task.error?.contains("не более двух")==true){"explicit third-agent check: ${tooMany.calls}, ${tooMany.task.status}, ${tooMany.task.error}"}
        println("PASS 1/2 additional helpers, independent critic/follow-up, exact case and quoted whitespace controls; 3 extra workers rejected before any model")

        // Seed the durable state an older version could have recorded just
        // before dispatch. Do not edit its immutable original task or notes.
        fun oldPending(duties:List<String>,pendingFollowup:Boolean,completedFollowup:Boolean=false):WorkTask{
            var t=make(topic381,false)
            val permission=checkNotNull(WorkHelperIntent.resolveTeam(t))
            fun cp(transform:(WorkTask)->WorkTask){t=checkNotNull(repo.checkpoint(t.id,t.revision,transform))}
            cp{it.copy(status=WorkStatus.PLANNING)}
            cp{it.copy(modelCalls=1)}
            cp{it.copy(status=WorkStatus.RUNNING,steps=listOf(WorkStep(title="Итог",tool=WorkTool.COMPOSE,instruction="Подготовь проверенный результат.")),
                teamPlan=WorkTeamPlan(permission.authorization,permission.effort,duties))}
            cp{it.copy(modelCalls=it.modelCalls+1)}
            cp{it.copy(teamPlan=it.teamPlan!!.copy(results=it.teamPlan!!.results+WorkTeamResult(1,1,"Preserved result 1")))}
            if(pendingFollowup){
                cp{it.copy(modelCalls=it.modelCalls+1)}
                cp{it.copy(teamPlan=it.teamPlan!!.copy(results=it.teamPlan!!.results+WorkTeamResult(2,1,"Preserved result 2")))}
                cp{it.copy(modelCalls=it.modelCalls+1)}
                cp{it.copy(teamPlan=it.teamPlan!!.copy(followup=WorkTeamFollowup(1,duties[1])))}
                if(completedFollowup){
                    cp{it.copy(modelCalls=it.modelCalls+1)}
                    cp{it.copy(teamPlan=it.teamPlan!!.copy(results=it.teamPlan!!.results+WorkTeamResult(1,2,"Legacy completed result")))}
                }
            }
            cp{it.copy(status=WorkStatus.INTERRUPTED)};return t
        }
        for(old in listOf(oldPending(listOf(first381,spaced),false),oldPending(listOf(first381,critic381),true))){
            val resumed=run(old){role,p,_->
                if(role=="primary")answer381(p) else "Legacy repeated result"
            }
            if(baseline)complete(resumed,2,false)
            else check(resumed.calls.isEmpty()&&resumed.task.status==WorkStatus.FAILED&&resumed.task.teamPlan==old.teamPlan)
        }
        val historical=oldPending(listOf(first381,critic381),true,true)
        val retained=run(historical){role,p,_->check(role=="primary");check("Legacy completed result" in p.getJSONArray("team_results").toString());answer381(p)}
        complete(retained,1,false);check(retained.task.teamPlan==historical.teamPlan)
        val stale=oldPending(listOf(first381,critic381),false)
        val amended=checkNotNull(repo.appendAddendum(stale.id,stale.revision,"Подключи одного агента high"))
        val rejected=run(amended){_,_,_->error("Changed team cannot run old assignment")}
        check(rejected.calls.isEmpty()&&rejected.task.status!=WorkStatus.COMPLETE&&!rejected.task.error.isNullOrBlank()&&rejected.task.teamPlan==stale.teamPlan)
        println(if(baseline)"BASELINE: interrupted legacy duplicates each spend 2 more calls"
            else "PASS: legacy pending duplicate initial/follow-up 2→0 calls, all completed historic results kept; changed authorization 0 calls")
        val partial=run(make(topic381,false)){role,p,_->
            when(role){
                "plan"->plan381(listOf(first381,critic381))
                "worker1.1"->"Preserved finished analysis"
                "worker2.1"->throw SocketTimeoutException("fixture timeout")
                else->error("No synthesis on incomplete team")
            }
        }
        check(partial.calls.size==3&&partial.task.status==WorkStatus.FAILED&&partial.task.teamPlan!!.results.single().worker==1)
        val stop=ApiCall()
        val cancelled=run(partial.task,stop){role,_,call->check(role=="worker2.1");stop.cancel();check(call.isCanceled);"unfinished"}
        check(cancelled.calls==listOf("worker2.1")&&cancelled.task.status==WorkStatus.STOPPED&&cancelled.task.teamPlan==partial.task.teamPlan)
        val resumed=run(cancelled.task){role,p,_->when(role){"worker2.1"->"Now completed";"primary"->answer381(p);else->error("duplicate retry")}}
        complete(resumed,2,false);check(resumed.calls==listOf("worker2.1","primary"))
        println("PASS timeout, real child cancellation, explicit resume only unfinished worker; exact attempt/model/effort controls")
    }finally{home.deleteRecursively()}
}
