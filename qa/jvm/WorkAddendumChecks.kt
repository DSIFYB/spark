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

private object NoAmendResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
private const val POINT="ADDENDUM_POINT: include limitations in final document"
private const val INITIAL="ORIGINAL_TASK: create a report"
private fun plan(f:WorkInput,review:Boolean=true):String {
    val steps=JSONArray().put(JSONObject().put("tool","read_document").put("file_id",f.id).put("title","Read"))
        .put(JSONObject().put("tool","compose").put("title","Compose").put("instruction","Draft report"))
    if(review)steps.put(JSONObject().put("tool","review").put("title","Review").put("instruction","Review draft"))
    steps.put(JSONObject().put("tool","save_artifact").put("title","Save"))
    return JSONObject().put("steps",steps).toString()
}
private fun content(s:String)=JSONObject().put("content",s).toString()
fun main(){
    val home=Files.createTempDirectory("spark-work-addenda-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoAmendResolver)
    val repo=WorkspaceRepository(ctx)
    var groups=0
    fun test(label:String, action:()->Unit){action();groups++;println("PASS: $label")}
    val f=WorkInput(newLocalId(),"selected.txt","text/plain","DOCUMENT_SELECTED_SENTINEL")
    fun task()=repo.createWorkTask("Amend test",INITIAL,listOf(f),ArtifactFormat.TXT,"report","https://amend.invalid/v1","fixture")
    fun run(t:WorkTask,call:ApiCall=ApiCall(),afterCheckpoint:(WorkTask)->Unit={},model:(WorkTask,List<RequestMessage>,ApiCall,(String)->Unit)->Unit):WorkTask =
        checkNotNull(WorkRunner.run(t.id,call,WorkBackend(
            get=repo::getWorkTask,
            checkpoint={id,rev,transform->repo.checkpoint(id,rev,transform)?.also(afterCheckpoint)},
            writeArtifact=repo::writeArtifact,
            model={current,messages,api,delta->model(current,messages,api,delta);null}
        )))
    try{
        test("legacy default empty addenda; append-only durable CAS, stable retry ID, limits and immutable original request"){
            val t=task()
            val path=File(File(File(ctx.noBackupFilesDir,"spark_workspace_v1"),"tasks"),"${t.id}.json")
            val old=JSONObject(path.readText());old.remove("addenda");old.remove("appliedAddenda");path.writeText(old.toString())
            val legacy=repo.getWorkTask(t.id)!!
            check(legacy.addenda.isEmpty()&&legacy.appliedAddenda==0&&legacy.prompt==INITIAL)
            val aid=newLocalId()
            val amended=repo.appendAddendum(t.id,legacy.revision,"  $POINT  ",aid)!!
            check(amended.id==t.id&&amended.revision==legacy.revision+1&&amended.addenda.single().id==aid&&amended.addenda.single().text==POINT)
            check(amended.prompt==legacy.prompt&&amended.files==legacy.files&&amended.baseUrl==legacy.baseUrl&&amended.modelCalls==0&&amended.appliedAddenda==0)
            check(repo.appendAddendum(t.id,legacy.revision,POINT,aid)==amended)
            check(repo.appendAddendum(t.id,legacy.revision,"stale unrelated addition")==null)
            check(runCatching{repo.appendAddendum(t.id,legacy.revision,"different text same ID",aid)}.isFailure)
            check(runCatching{repo.checkpoint(t.id,amended.revision){it.copy(addenda=emptyList())}}.isFailure)
            check(runCatching{repo.appendAddendum(t.id,amended.revision," ")}.isFailure)
            check(runCatching{repo.appendAddendum(t.id,amended.revision,"a".repeat(4_001))}.isFailure)
            val second=repo.appendAddendum(t.id,amended.revision,"Second requirement")!!
            check(WorkspaceRepository(ctx).getWorkTask(t.id)==second&&second.addenda.map{it.text}==listOf(POINT,"Second requirement"))
            val active=repo.checkpoint(t.id,second.revision){it.copy(status=WorkStatus.PLANNING)}!!
            check(repo.appendAddendum(t.id,active.revision,"Not during active planning")==null)
            val count=task()
            var n=count
            repeat(8){n=repo.appendAddendum(n.id,n.revision,"requirement $it")!!}
            check(runCatching{repo.appendAddendum(n.id,n.revision,"ninth")}.isFailure)
            val size=task()
            var sz=size
            repeat(4){sz=repo.appendAddendum(sz.id,sz.revision,"a".repeat(4_000))!!}
            check(runCatching{repo.appendAddendum(sz.id,sz.revision,"over total")}.isFailure)
        }
        test("stop during review, append requirement, explicitly resume same task; completed prefix/model-call count preserved and amended requirement included in actual artifact"){
            val t=task();val call=ApiCall();var calls=0
            val stopped=run(t,call){_,_,api,delta->
                calls++
                when(calls){
                    1->delta(plan(f))
                    2->delta(content("ORIGINAL_COMPLETED_DRAFT"))
                    3->{delta("{\"content\":\"partial");api.cancel();api.check()}
                    else->error("unexpected call")
                }
            }
            check(calls==3&&stopped.status==WorkStatus.STOPPED&&stopped.modelCalls==3&&stopped.artifacts.isEmpty())
            val prefix=stopped.steps.takeWhile{it.status==WorkStepStatus.COMPLETED}
            check(prefix.size==2&&prefix.last().output=="ORIGINAL_COMPLETED_DRAFT")
            val added=repo.appendAddendum(t.id,stopped.revision,POINT)!!
            check(added.steps==stopped.steps&&added.prompt==INITIAL&&added.modelCalls==3&&added.appliedAddenda==0)
            check(repo.getWorkTask(t.id)==added&&repo.listWorkTasks().count{it.id==t.id}==1)
            check(runCatching{repo.checkpoint(t.id,added.revision){it.copy(steps=it.steps.map{s->if(s.id==prefix.last().id)s.copy(output="lost prior work")else s})}}.isFailure)
            var continuedCalls=0
            val done=run(checkNotNull(WorkspaceRepository(ctx).getWorkTask(t.id))){_,messages,_,delta->
                continuedCalls++
                val wire=messages.joinToString("\n"){it.text}
                check(INITIAL in wire&&POINT in wire&&f.text in wire&&"ORIGINAL_COMPLETED_DRAFT" in wire)
                delta(content("FINAL_WITH_LIMITATIONS: $POINT"))
            }
            check(continuedCalls==1&&done.status==WorkStatus.COMPLETE&&done.id==t.id&&done.modelCalls==4)
            check(done.steps.take(prefix.size)==prefix&&done.addenda==added.addenda&&done.appliedAddenda==1)
            check(repo.openArtifact(done.id,done.artifacts.single().id)!!.use{String(it.readBytes(),Charsets.UTF_8)}=="FINAL_WITH_LIMITATIONS: $POINT")
            check(repo.appendAddendum(done.id,done.revision,"Completed task cannot be changed")==null)
        }
        test("amend after completed review but before save: old reviewed text remains history; resume cannot save stale output"){
            val t=task();val call=ApiCall();var calls=0
            val stopped=run(t,call,afterCheckpoint={now->
                if(now.status==WorkStatus.RUNNING&&now.steps.any{it.tool==WorkTool.REVIEW&&it.status==WorkStepStatus.COMPLETED})call.cancel()
            }){_,_,_,delta->
                calls++
                when(calls){
                    1->delta(plan(f))
                    2->delta(content("ORIGINAL_DRAFT"))
                    3->delta(content("ORIGINAL_REVIEWED"))
                    else->error("unexpected call")
                }
            }
            check(calls==3&&stopped.status==WorkStatus.STOPPED&&stopped.steps.takeWhile{it.status==WorkStepStatus.COMPLETED}.size==3)
            check(stopped.artifacts.isEmpty())
            val prefix=stopped.steps.takeWhile{it.status==WorkStepStatus.COMPLETED}
            val added=repo.appendAddendum(t.id,stopped.revision,POINT)!!
            check(added.steps==stopped.steps&&added.modelCalls==3)
            var continued=0
            val done=run(added){_,messages,_,delta->
                continued++
                val wire=messages.joinToString("\n"){it.text}
                check(POINT in wire&&"ORIGINAL_REVIEWED" in wire&&INITIAL in wire&&f.text in wire)
                delta(content("AMENDED_REVIEWED: $POINT"))
            }
            check(continued==1&&done.status==WorkStatus.COMPLETE&&done.modelCalls==4&&done.appliedAddenda==1)
            check(done.steps.take(prefix.size)==prefix)
            check(repo.openArtifact(done.id,done.artifacts.single().id)!!.use{String(it.readBytes(),Charsets.UTF_8)}=="AMENDED_REVIEWED: $POINT")
        }
        println("$groups Work amendment scenario groups passed (production runner and repository; synthetic provider; real text artifact)")
    }finally{home.deleteRecursively()}
}
