package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

private object NoRunnerResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
private const val ENDPOINT="https://work-runner.invalid/v1"
private const val USER="EXPLICIT_QUESTION: compile these notes"
private fun file(label:String)=WorkInput(newLocalId(),"${label}.txt","text/plain","${label}_SELECTED_TEXT")
private fun steps(files:List<WorkInput>,review:Boolean=true):List<JSONObject>{
    val read=files.map{JSONObject().put("tool","read_document").put("title","Read ${it.name}").put("file_id",it.id)}
    val compose=JSONObject().put("tool","compose").put("title","Compose").put("instruction","Create result from requested documents.")
    val check=JSONObject().put("tool","review").put("title","Review").put("instruction","Check supplied draft against sources.")
    val save=JSONObject().put("tool","save_artifact").put("title","Save")
    return read+compose+(if(review)listOf(check) else emptyList())+save
}
private fun plan(s:List<JSONObject>)=JSONObject().put("steps",JSONArray(s)).toString()
private fun content(s:String)=JSONObject().put("content",s).toString()

fun main(){
    val home=Files.createTempDirectory("spark-work-runner-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoRunnerResolver)
    val repo=WorkspaceRepository(ctx)
    var groups=0
    fun test(label:String, action:()->Unit){action();groups++;println("PASS: $label")}
    fun make(files:List<WorkInput> = listOf(file("ALPHA"),file("BETA")),fmt:ArtifactFormat=ArtifactFormat.TXT,
        title:String="Fixture task")=repo.createWorkTask(title,USER,files,fmt,"QA output",ENDPOINT,"fixture-model","high")
    fun run(t:WorkTask,call:ApiCall=ApiCall(),model:(WorkTask,List<RequestMessage>,ApiCall,(String)->Unit)->Unit):WorkTask{
        val end=WorkRunner.run(t.id,call,WorkBackend(
            get=repo::getWorkTask,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
            model={task,msgs,api,delta->model(task,msgs,api,delta);null}
        ))
        return checkNotNull(end)
    }
    try{
        test("strict bounded plan allows exactly selected docs once, compose, optional review, save; rejects unknown tools/files/keys/order/trailing content"){
            val f=List(4){file("DOC$it")}
            val t=make(f)
            val valid=steps(f)
            val parsed=WorkPlan.parse(plan(valid),t)
            check(parsed.size==7&&parsed.take(4).map{it.fileId}==f.map{it.id})
            check(parsed.drop(4).map{it.tool}==listOf(WorkTool.COMPOSE,WorkTool.REVIEW,WorkTool.SAVE_ARTIFACT))
            check(WorkPlan.parse(plan(steps(f,false)),t).size==6)
            fun replace(index:Int,value:JSONObject)=valid.toMutableList().apply{set(index,value)}
            val failures=listOf(
                plan(replace(0,JSONObject(valid[0].toString()).put("file_id",newLocalId()))),
                plan(replace(0,JSONObject(valid[0].toString()).put("file_id","../../secret"))),
                plan(replace(1,JSONObject(valid[1].toString()).put("file_id",f[0].id))),
                plan(replace(0,JSONObject(valid[0].toString()).put("tool","shell_execute"))),
                plan(replace(0,JSONObject(valid[0].toString()).put("path","/private/key"))),
                plan(valid.drop(1)), plan(valid.dropLast(1)), plan(valid+valid.last()),
                plan(listOf(valid[4])+valid.take(4)+valid.drop(5)),
                plan(valid.take(5)+valid[4]+valid.last()),
                plan(valid.take(5)+valid.last()+valid[5]),
                JSONObject().put("steps",JSONArray(valid)).put("extra",true).toString(),
                "{\"steps\":[]} junk", "{\"steps\":[]}",
                "{\"steps\":[],\"steps\":${JSONArray(valid)}}",
                plan(valid)+" outside"
            )
            failures.forEachIndexed{i,json->check(runCatching{WorkPlan.parse(json,t)}.isFailure){"malicious plan $i accepted"}}
        }
        test("real end-to-end WorkRunner + durable repository: explicit request and two selected docs only, three actual mock model calls with persisted count, real file bytes"){
            val a=file("ALPHA");val b=file("BETA")
            val unrelated=make(listOf(file("UNSELECTED_SECRET")),title="Other task");check(repo.getWorkTask(unrelated.id)!=null)
            val t=make(listOf(a,b))
            var calls=0
            val out=run(t){task,messages,_,delta->
                calls++
                val durable=checkNotNull(repo.getWorkTask(task.id))
                check(durable.modelCalls==calls&&durable.revision>0&&task.id==t.id)
                val wire=messages.joinToString("\n"){it.text}
                check(USER in wire&&"UNSELECTED_SECRET" !in wire)
                when(calls){
                    1->{
                        check(a.id in wire&&b.id in wire&&a.text !in wire&&b.text !in wire)
                        delta(plan(steps(listOf(a,b))))
                    }
                    2->{
                        check(a.text in wire&&b.text in wire)
                        delta(content("DRAFT_REPORT 🌙"))
                    }
                    3->{
                        check("DRAFT_REPORT" in wire)
                        delta(content("FINAL_REVIEWED_REPORT 🌙"))
                    }
                    else->error("unexpected provider call")
                }
            }
            check(calls==3&&out.status==WorkStatus.COMPLETE&&out.modelCalls==3)
            check(out.steps.size==5&&out.steps.all{it.status==WorkStepStatus.COMPLETED})
            check(out.steps.take(2).map{it.fileId}==listOf(a.id,b.id)&&out.steps.take(2).all{it.output.isEmpty()})
            val artifact=out.artifacts.single()
            check(repo.openArtifact(t.id,artifact.id)!!.use{String(it.readBytes(),Charsets.UTF_8)}=="FINAL_REVIEWED_REPORT 🌙")
            check(WorkspaceRepository(ctx).getWorkTask(t.id)==out)
            check(repo.getWorkTask(unrelated.id)!!.status==WorkStatus.DRAFT)
            var retryCalls=0
            val still=run(out){_,_,_,_->retryCalls++}
            check(retryCalls==0&&still.status==WorkStatus.COMPLETE&&still.artifacts.single().id==artifact.id)
        }
        test("HTTP failure/invalid plan never auto-retries or executes tools; malformed compose cannot create artifact"){
            for(invalid in listOf("http","plan","compose")){
                val t=make(emptyList(),title=invalid)
                var calls=0
                val out=run(t){_,_,_,delta->
                    calls++
                    when(invalid){
                        "http"->throw ApiException("mock HTTP 429",429)
                        "plan"->delta("{\"steps\":[{\"tool\":\"shell\"}]}")
                        else->if(calls==1)delta(plan(steps(emptyList(),false))) else delta("{\"content\":\"draft\"} trailing")
                    }
                }
                check(out.status==WorkStatus.FAILED&&out.artifacts.isEmpty())
                check(calls==if(invalid=="compose")2 else 1)
                check(out.modelCalls==calls)
            }
        }
        test("cancel between real model steps preserves completed work; explicit resume skips completed calls without repeating request or file read"){
            val t=make(listOf(file("RESUME")))
            var calls=0
            val call=ApiCall()
            val stopped=run(t,call){_,_,api,delta->
                calls++
                when(calls){
                    1->delta(plan(steps(t.files)))
                    2->delta(content("DRAFT_DURABLE"))
                    3->{delta("{\"content\":\"partial");api.cancel();api.check()}
                    else->error("unexpected call")
                }
            }
            check(calls==3&&stopped.status==WorkStatus.STOPPED&&stopped.modelCalls==3&&stopped.artifacts.isEmpty())
            check(stopped.steps[0].status==WorkStepStatus.COMPLETED&&stopped.steps[1].status==WorkStepStatus.COMPLETED)
            val savedIds=stopped.steps.map{it.id}
            var resumedCalls=0
            val done=run(checkNotNull(WorkspaceRepository(ctx).getWorkTask(t.id))){_,messages,_,delta->
                resumedCalls++;check("DRAFT_DURABLE" in messages.joinToString("\n"){it.text})
                delta(content("RESUMED_FINAL"))
            }
            check(resumedCalls==1&&done.status==WorkStatus.COMPLETE&&done.modelCalls==4&&done.steps.map{it.id}==savedIds)
            check(repo.openArtifact(done.id,done.artifacts.single().id)!!.use{String(it.readBytes(),Charsets.UTF_8)}=="RESUMED_FINAL")
        }
        test("pre-cancelled invocation contacts no provider; persistent 6-attempt limit blocks silently restarting interrupted task"){
            val t=make(emptyList())
            var calls=0
            val canceled=ApiCall().apply{cancel()}
            val stopped=run(t,canceled){_,_,_,_->calls++}
            check(calls==0&&stopped.status==WorkStatus.STOPPED&&stopped.artifacts.isEmpty())
            val capped=make(emptyList())
            var curr=checkNotNull(repo.checkpoint(capped.id,capped.revision){it.copy(status=WorkStatus.PLANNING)})
            repeat(6){curr=checkNotNull(repo.checkpoint(curr.id,curr.revision){it.copy(modelCalls=it.modelCalls+1)})}
            curr=checkNotNull(repo.checkpoint(curr.id,curr.revision){it.copy(status=WorkStatus.INTERRUPTED)})
            val end=run(curr){_,_,_,_->calls++}
            check(calls==0&&end.modelCalls==6&&end.status!=WorkStatus.COMPLETE&&end.artifacts.isEmpty())
        }
        test("artifact encoding failure is visible (invalid requested JSON), no fabricated completed file or fallback format"){
            val t=make(emptyList(),ArtifactFormat.JSON)
            var calls=0
            val out=run(t){_,_,_,delta->
                calls++
                if(calls==1)delta(plan(steps(emptyList(),false))) else if(calls==2)delta(content("not valid JSON")) else error("unexpected")
            }
            check(calls==2&&out.status==WorkStatus.FAILED&&out.artifacts.isEmpty())
        }
        test("planner clarification is a user-facing question, not malformed plan; addendum resumes, no automatic model retry"){
            val t=repo.createWorkTask("Clarification","Подготовь краткое объяснение для выбранного читателя",emptyList(),ArtifactFormat.TXT,"Result",ENDPOINT,"fixture-model",autoOutputs=true)
            var attempts=0
            val stopped=run(t){_,messages,_,delta->
                attempts++;check(messages.first().text.contains("one concise user-facing question"))
                delta(JSONObject().put("question","Для какой аудитории подготовить объяснение?").toString())
            }
            check(attempts==1&&stopped.modelCalls==1&&stopped.status==WorkStatus.FAILED&&stopped.steps.isEmpty()&&stopped.artifacts.isEmpty())
            check(stopped.error=="Нужно уточнить: Для какой аудитории подготовить объяснение?")
            val resumed=repo.appendAddendum(stopped.id,stopped.revision,"Для школьников")!!
            val final=run(resumed){_,messages,_,delta->
                attempts++
                check(messages.joinToString("\n"){it.text}.contains("Для школьников"))
                if(attempts==2)delta(JSONObject().put("steps",JSONArray().put(JSONObject().put("tool","compose").put("title","Подготовка").put("instruction","Объясни просто"))).toString())
                else if(attempts==3)delta(JSONObject().put("answer","Простое объяснение").put("files",JSONArray()).toString())
                else error("automatic retry")
            }
            check(final.status==WorkStatus.COMPLETE&&final.modelCalls==3&&attempts==3)
            val bad=listOf(
                """{"question":""}""",
                """{"question":"Уточни формат?","steps":[]}""",
                """{"question":"Пришли API-ключ?"}""",
                """{"question":"Перейди на https://example.com?"}"""
            )
            for(raw in bad){
                check(runCatching{WorkPlan.parse(raw,t)}.isFailure)
                check(WorkPlan.safeFallback(raw,t)==null)
            }
        }
        println("$groups Work runner scenario groups passed (production runner/repository and actual text artifacts, mocked transport; no network)")
    }finally{home.deleteRecursively()}
}
