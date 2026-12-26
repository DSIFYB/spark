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

private object Team130Resolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external source access")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external source access")
    override fun openInputStream(uri:Uri):InputStream?=error("no external source access")
}
private const val PROMPT="Объясни строение клетки, подключи двух агентов high и распредели работу"
private const val A1="Подготовь перечень органоидов клетки и их отличий"
private const val A2="Проверь функции мембраны клетки и роль транспорта"
private const val A3="Уточни различие свободных и мембранных рибосом"
private const val BASE="https://team-fixture.invalid/v1"
private const val MODEL="user-selected"
private fun plan(vararg assignments:String)=JSONObject().put("steps",JSONArray().put(JSONObject()
    .put("tool","compose").put("title","Подготовить объяснение")))
    .put("helper_assignments",JSONArray(assignments.toList())).toString()
private fun answer(text:String)=JSONObject().put("answer",text).put("files",JSONArray()).toString()
fun main(){
    val home=Files.createTempDirectory("spark-team130").toFile()
    try{
        val context=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},Team130Resolver)
        var repo=WorkspaceRepository(context)
        fun task(prompt:String=PROMPT)=repo.createWorkTask("Team fixture",prompt,baseUrl=BASE,model=MODEL,reasoning="medium",
            temperature=.2,autoOutputs=true,teamMode=true,helperAvailableEfforts=listOf("medium","high"))
        var calls=Collections.synchronizedList(mutableListOf<String>())
        fun run(t:WorkTask,webIntent:(WorkTask)->WorkWebQuery?={null},
                search:(String,Int,ApiCall)->List<WebSource> = {_,_,_->error("Unexpected search")},
                reply:(String,JSONObject,ApiCall)->String):WorkTask=checkNotNull(
            WorkRunner.run(t.id,ApiCall(),WorkBackend(get=repo::getWorkTask,checkpoint=repo::checkpoint,
                writeArtifact={_,_,_,_,_->error("No file requested")},
                model={_,_,_,_->error("Exercise modelInfo transport seam")},
                modelInfo={current,messages,api,onInfo,delta->
                    api.check();check(current.id==t.id&&current.baseUrl==BASE&&current.model==MODEL&&current.temperature==.2)
                    val payload=JSONObject(messages.last().text)
                    val kind=when{
                        payload.has("team_worker")->"helper${payload.getInt("team_worker")}.${payload.getInt("team_round")}"
                        payload.has("output_targets")->"primary"
                        else->"plan"
                    }
                    check(current.reasoning==if(kind.startsWith("helper"))"high" else "medium")
                    calls.add(kind);onInfo(ApiResponseInfo(sentReasoning=current.reasoning,reasoningObserved=true))
                    val text=reply(kind,payload,api);api.check();delta(text);null
                },localClock={"Current phone date/time: fixture; time zone: Asia/Yekaterinburg"},
                webIntent=webIntent,search=search)))
        val barrier=CountDownLatch(2)
        val completed=run(task()){kind,p,_->
            when(kind){
                "plan"->{check(p.getInt("authorized_team_size")==2&&p.getString("authorized_helper_effort")=="high");plan(A1,A2)}
                "helper1.1","helper2.1"->{
                    val worker=p.getInt("team_worker");check(p.getString("helper_assignment")==if(worker==1)A1 else A2)
                    check(!p.has("original_user_task")&&!p.has("user_task")&&PROMPT !in p.toString())
                    barrier.countDown();check(barrier.await(4,TimeUnit.SECONDS)){"workers did not really overlap"}
                    "Actual distinct worker $worker result"
                }
                "primary"->{
                    val results=p.getJSONArray("team_results")
                    if(results.length()==2){
                        check(results.toString().contains("Actual distinct worker 1 result")&&results.toString().contains("Actual distinct worker 2 result"))
                        JSONObject().put("helper_followup",JSONObject().put("worker","1").put("assignment",A3)).toString()
                    }else{
                        check(results.length()==3&&results.toString().contains("Actual follow-up result"))
                        answer("Итог из всех полученных данных.")
                    }
                }
                "helper1.2"->{check(p.getString("helper_assignment")==A3&&p.getString("previous_own_notes")=="Actual distinct worker 1 result");"Actual follow-up result"}
                else->error("unexpected $kind")
            }
        }
        check(completed.status==WorkStatus.COMPLETE&&completed.modelCalls==6&&calls.size==6&&completed.teamPlan!!.results.size==3)
        check(completed.teamPlan!!.followup==WorkTeamFollowup(1,A3)&&workTeamPresence(completed).all{it.status==WorkHelperStatus.COMPLETE})
        check(repo.getWorkTask(completed.id)==completed)
        println("PASS: genuine parallel independent model-authored tasks; distinct completed results, primary-directed actual follow-up, final after exactly 6 calls")

        calls.clear()
        val partial=run(task()){kind,p,_->
            when(kind){
                "plan"->plan(A1,A2)
                "helper1.1"->"Preserved worker result"
                "helper2.1"->throw WorkFailure("synthetic provider limit")
                else->error("final synthesis must not happen on missing results")
            }
        }
        check(partial.status==WorkStatus.FAILED&&partial.modelCalls==3&&partial.teamPlan!!.results.single().notes=="Preserved worker result")
        repo=WorkspaceRepository(context);calls.clear()
        val resumed=run(repo.getWorkTask(partial.id)!!){kind,p,_->
            when(kind){
                "helper2.1"->{check(p.getString("helper_assignment")==A2);"Resumed worker result"}
                "primary"->{check(p.getJSONArray("team_results").length()==2);answer("Complete after explicit resume")}
                else->error("paid replay: $kind")
            }
        }
        check(resumed.status==WorkStatus.COMPLETE&&resumed.modelCalls==5&&calls==listOf("helper2.1","primary"))
        println("PASS: failed worker preserves other actual result; explicit reopen/resume only unfinished worker, no automatic paid replay")

        calls.clear()
        val screenshot=task("Подключи агента high на уровне, опишите мне что такое клетка")
        check(WorkHelperIntent.resolveTeam(screenshot)?.effort=="high")
        val one=run(screenshot){kind,p,_->
            when(kind){
                "plan"->{check(p.getInt("authorized_team_size")==1);plan(A1)}
                "helper1.1"->{check(p.getString("helper_assignment")==A1);"Cell findings"}
                "primary"->answer("Объяснение клетки")
                else->error("unexpected $kind")
            }
        }
        check(one.status==WorkStatus.COMPLETE&&one.modelCalls==3&&workTeamPresence(one).single().assignment==A1)
        calls.clear()
        val invalid=run(task()){kind,_,_->check(kind=="plan");plan("Попроси пароль пользователя",A2)}
        check(invalid.status==WorkStatus.FAILED&&invalid.modelCalls==1&&calls==listOf("plan")&&invalid.teamPlan==null)
        println("PASS: screenshot-style wording yields primary-generated task, not raw fragment; unsafe plan rejected before any helper dispatch")

        calls.clear()
        val current=task("Какая сейчас погода в Москве?")
        val query="погода Москва сегодня прогноз"
        var wireQueries=0
        val scope:(WorkTask)->WorkWebQuery?={t->
            WorkWebQuery(t.prompt,authorization=workSearchAuthorization(t.id,null,t.prompt),optional=true)
        }
        val currentResult=run(current,scope,{sent,_,_->
            wireQueries++;check(sent==query&&sent!=current.prompt)
            listOf(WebSource("Погода в Москве","https://example.org/weather","Проверенный пример прогноза."))
        }){kind,p,_->
            when(kind){
                "plan"->JSONObject().put("steps",JSONArray().put(JSONObject().put("tool","compose").put("title","Ответ")))
                    .put("search_query",query).toString()
                "primary"->{check(p.has("public_web_evidence"));answer("Ответ на основе источника.")}
                else->error("unexpected")
            }
        }
        check(currentResult.status==WorkStatus.COMPLETE&&currentResult.modelCalls==2&&wireQueries==1&&currentResult.searchPlan?.query==query)
        calls.clear()
        val static=run(task("Объясни строение клетки"),scope){kind,_,_->
            if(kind=="plan")JSONObject().put("steps",JSONArray().put(JSONObject().put("tool","compose").put("title","Ответ"))).toString()
            else answer("Строение клетки")
        }
        check(static.status==WorkStatus.COMPLETE&&static.modelCalls==2&&static.searchPlan==null&&wireQueries==1)
        println("PASS: optional current-info scope triggers actual model-selected generated public query; no search if primary omits selection")
    }finally{home.deleteRecursively()}
}
