package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object NoHelperResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}

fun main(){
    val home=Files.createTempDirectory("spark-helper-repo-").toFile()
    try {
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoHelperResolver)
        var repo=WorkspaceRepository(ctx)
        val ordinary=repo.createWorkTask("Ordinary","A normal request",autoOutputs=true)
        val helper=repo.createWorkTask("Helper","Two independent files",autoOutputs=true,parallelHelper=true)
        val legacy=repo.createWorkTask("Legacy","Old format task")
        check(!ordinary.parallelHelper&&helper.parallelHelper&&!legacy.parallelHelper)
        check(runCatching{repo.createWorkTask("Invalid","No legacy helper",parallelHelper=true)}.isFailure)
        repo=WorkspaceRepository(ctx)
        check(repo.getWorkTask(helper.id)==helper&&repo.getWorkTask(ordinary.id)==ordinary)
        println("PASS explicit optional helper persists per task; ordinary and legacy creation default off; legacy helper rejected")

        val tasks=File(ctx.noBackupFilesDir,"spark_workspace_v1/tasks")
        fun json(t:WorkTask)=File(tasks,"${t.id}.json")
        val oldJson=JSONObject(json(legacy).readText()).apply{remove("parallelHelper");remove("autoOutputs")}
        json(legacy).writeText(oldJson.toString())
        check(!repo.getWorkTask(legacy.id)!!.parallelHelper)
        val wrongType=JSONObject(json(ordinary).readText()).apply{put("parallelHelper","true")}
        json(ordinary).writeText(wrongType.toString())
        check(!repo.getWorkTask(ordinary.id)!!.parallelHelper)
        val wrongLegacy=JSONObject(json(legacy).readText()).apply{put("parallelHelper",true)}
        json(legacy).writeText(wrongLegacy.toString())
        check(!repo.getWorkTask(legacy.id)!!.parallelHelper)
        println("PASS old absent field, string true, and stray true on a non-auto legacy record never activate helper")

        check(runCatching{repo.checkpoint(ordinary.id,ordinary.revision){it.copy(parallelHelper=true)}}.isFailure)
        check(runCatching{repo.checkpoint(helper.id,helper.revision){it.copy(parallelHelper=false)}}.isFailure)
        var active=checkNotNull(repo.checkpoint(helper.id,helper.revision){it.copy(status=WorkStatus.PLANNING,modelCalls=1)})
        check(active.parallelHelper)
        check(runCatching{repo.checkpoint(active.id,active.revision){it.copy(modelCalls=3)}}.isFailure)
        repeat(5){active=checkNotNull(repo.checkpoint(active.id,active.revision){it.copy(modelCalls=it.modelCalls+1)})}
        check(active.modelCalls==6&&active.parallelHelper)
        check(runCatching{repo.checkpoint(active.id,active.revision){it.copy(modelCalls=7)}}.isFailure)
        val stopped=checkNotNull(repo.requestCancellation(active.id,active.revision))
        check(stopped.parallelHelper&&stopped.modelCalls==6&&stopped.status==WorkStatus.STOPPED)
        check(WorkspaceRepository(ctx).getWorkTask(helper.id)==stopped)
        println("PASS immutable helper opt-in, one attempt per CAS, cumulative six-call cap and stop/reopen preserve original choice/budget")

        fun prepare(enabled:Boolean):WorkTask {
            val t=repo.createWorkTask("Plan","Prepare two independent outputs",autoOutputs=true,parallelHelper=enabled)
            return checkNotNull(repo.checkpoint(t.id,t.revision){it.copy(status=WorkStatus.PLANNING)})
        }
        fun plan(one:Int?,two:Int?,review:Boolean=false):List<WorkStep> = buildList {
            add(WorkStep(title="Compose",tool=WorkTool.COMPOSE,instruction="Prepare outputs"))
            if(review)add(WorkStep(title="Review",tool=WorkTool.REVIEW,instruction="Check outputs"))
            add(WorkStep(title="First",tool=WorkTool.SAVE_ARTIFACT,outputTarget=WorkOutputTarget("first.md",ArtifactFormat.MD,one)))
            add(WorkStep(title="Second",tool=WorkTool.SAVE_ARTIFACT,outputTarget=WorkOutputTarget("second.txt",ArtifactFormat.TXT,two)))
        }
        fun rejects(enabled:Boolean,steps:List<WorkStep>){
            val t=prepare(enabled)
            check(runCatching{repo.checkpoint(t.id,t.revision){it.copy(status=WorkStatus.RUNNING,steps=steps)}}.isFailure)
            check(repo.getWorkTask(t.id)==t)
        }
        rejects(false,plan(1,2))
        rejects(true,plan(1,null))
        rejects(true,plan(1,1))
        rejects(true,plan(1,3))
        rejects(true,plan(1,2,review=true))
        val fallback=prepare(true)
        val serial=checkNotNull(repo.checkpoint(fallback.id,fallback.revision){it.copy(status=WorkStatus.RUNNING,steps=plan(null,null,review=true))})
        check(serial.steps.mapNotNull{it.outputTarget?.parallelGroup}.isEmpty())
        val grouped=prepare(true)
        val groupedPlan=plan(1,2)
        val split=checkNotNull(repo.checkpoint(grouped.id,grouped.revision){it.copy(status=WorkStatus.RUNNING,steps=groupedPlan)})
        check(WorkspaceRepository(ctx).getWorkTask(split.id)==split)
        check(runCatching{repo.checkpoint(split.id,split.revision){it.copy(steps=it.steps.map { step ->
            if(step.outputTarget?.parallelGroup==1)step.copy(outputTarget=step.outputTarget.copy(parallelGroup=2))else step
        })}}.isFailure)
        val splitStopped=checkNotNull(repo.requestCancellation(split.id,split.revision))
        val amended=checkNotNull(repo.appendAddendum(split.id,splitStopped.revision,"Add one detail"))
        val revised=amended.steps.toMutableList().apply{add(1,WorkStep(title="Review addition",tool=WorkTool.REVIEW,instruction="Apply detail"))}
        val resumed=checkNotNull(repo.checkpoint(amended.id,amended.revision){it.copy(status=WorkStatus.RUNNING,steps=revised)})
        check(resumed.steps.mapNotNull{it.outputTarget?.parallelGroup}==listOf(1,2))
        val stored=json(split)
        val exact=stored.readText()
        val forged=JSONObject(exact)
        forged.getJSONArray("steps").getJSONObject(revised.indexOfFirst{it.outputTarget!=null}).getJSONObject("outputTarget").put("parallelGroup","1")
        stored.writeText(forged.toString())
        check(runCatching{repo.getWorkTask(split.id)}.isFailure)
        stored.writeText(exact)
        check(repo.getWorkTask(split.id)==resumed)
        println("PASS durable independent group 1/2 assignment, ordinary fallback, mixed/forged/disabled/single-group and initial review rejected, amendment preserves groups")
    }finally{home.deleteRecursively()}
}
