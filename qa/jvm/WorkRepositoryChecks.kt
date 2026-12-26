package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private object NoWorkResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
private fun inp(name:String,text:String,truncated:Boolean=false)=WorkInput(newLocalId(),name,"text/plain",text,truncated)
private fun WorkspaceRepository.change(t:WorkTask, f:(WorkTask)->WorkTask)=checkNotNull(checkpoint(t.id,t.revision,f))
private fun WorkspaceRepository.running(t:WorkTask,steps:List<WorkStep>)=
    change(change(t){it.copy(status=WorkStatus.PLANNING)}){it.copy(status=WorkStatus.RUNNING,steps=steps)}
private const val ENDPOINT="https://work-qa.invalid/v1"
fun main(){
    val home=Files.createTempDirectory("spark-work-repo-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoWorkResolver)
    val root=File(ctx.noBackupFilesDir,"spark_workspace_v1")
    var repo=WorkspaceRepository(ctx)
    var groups=0
    fun pass(s:String){groups++;println("PASS: $s")}
    try {
        check(repo.listWorkHistory() == WorkHistoryResult(emptyList(),0))
        check(repo.listReadableWorkTasks() == ReadableWorkTasks(emptyList(),0))
        val a=inp("甲.txt","ALPHA_SOURCE 🌙")
        val b=inp("β.txt","BETA_SOURCE",true)
        val t=repo.createWorkTask("  QA task ","Explicit user prompt",listOf(a,b),ArtifactFormat.TXT,"../example:report",ENDPOINT,"fixture-model","high",0.5)
        check(t.status==WorkStatus.DRAFT&&t.revision==0L&&t.modelCalls==0&&t.files==listOf(a,b))
        repo=WorkspaceRepository(ctx)
        check(repo.getWorkTask(t.id)==t&&repo.listWorkTasks().single()==t)
        val json=File(File(root,"tasks"),"${t.id}.json").readText()
        check("ALPHA_SOURCE" in json&&"BETA_SOURCE" in json&&"Explicit user prompt" in json)
        check(!JSONObject(json).has("apiKey")&&!JSONObject(json).has("key")&&!JSONObject(json).has("credential"))
        check(repo.getWorkTask("../outside")==null&&repo.getWorkTask(newLocalId())==null)
        val invalids=listOf<()->WorkTask>(
            {repo.createWorkTask("x"," ")},
            {repo.createWorkTask("x","a".repeat(32_001))},
            {repo.createWorkTask("x","prompt",List(5){inp("n","a")})},
            {repo.createWorkTask("x","prompt",listOf(a,a))},
            {repo.createWorkTask("x","prompt",listOf(a.copy(id="../../secret")))},
            {repo.createWorkTask("x","prompt",listOf(a.copy(text="")))},
            {repo.createWorkTask("x","prompt",listOf(a.copy(text="a".repeat(WorkspaceRepository.MAX_INPUT_CHARS+1))))},
            {repo.createWorkTask("x","prompt",List(3){inp("n","a".repeat(50_000))})},
            {repo.createWorkTask("x","prompt",baseUrl="http://work-qa.invalid/v1")},
            {repo.createWorkTask("x","prompt",baseUrl="https://user:pass@work-qa.invalid/v1")},
            {repo.createWorkTask("x","prompt",baseUrl="https://work-qa.invalid/v1?secret=1")},
            {repo.createWorkTask("x","prompt",temperature=Double.POSITIVE_INFINITY)}
        )
        invalids.forEach{check(runCatching{it()}.isFailure)}
        check(repo.listWorkTasks().single()==t)
        pass("immutable local Work request roundtrip; selected text snapshots/truncation preserved; no key field; malformed IDs, empty/oversize/duplicate/non-HTTPS input rejected")

        check(runCatching{repo.checkpoint(t.id,0L){it.copy(status=WorkStatus.RUNNING)}}.isFailure)
        check(runCatching{repo.checkpoint(t.id,0L){it.copy(prompt="injected replacement")}}.isFailure)
        check(runCatching{repo.checkpoint(t.id,0L){it.copy(files=listOf(inp("not-selected","SHOULD NOT SEND")))}}.isFailure)
        check(runCatching{repo.checkpoint(t.id,0L){it.copy(baseUrl="https://other.invalid/v1")}}.isFailure)
        check(runCatching{repo.checkpoint(t.id,0L){it.copy(modelCalls=2)}}.isFailure)
        check(repo.getWorkTask(t.id)==t)
        val pool=Executors.newFixedThreadPool(2);val go=CountDownLatch(1)
        val winners=try {
            val attempts=List(2){pool.submit<WorkTask?>{
                check(go.await(10,TimeUnit.SECONDS))
                WorkspaceRepository(ctx).checkpoint(t.id,t.revision){it.copy(status=WorkStatus.PLANNING,modelCalls=1)}
            }}
            go.countDown()
            attempts.mapNotNull{it.get(10,TimeUnit.SECONDS)}
        }finally{go.countDown();pool.shutdownNow()}
        val planned=winners.single()
        check(planned.revision==1L&&planned.modelCalls==1&&repo.getWorkTask(t.id)==planned)
        check(repo.checkpoint(t.id,0L){error("stale transform must not be evaluated")}==null)
        var budget=planned
        repeat(5){budget=repo.change(budget){it.copy(modelCalls=it.modelCalls+1)}}
        check(budget.modelCalls==6&&repo.getWorkTask(t.id)!!.modelCalls==6)
        check(runCatching{repo.checkpoint(t.id,budget.revision){it.copy(modelCalls=7)}}.isFailure)
        check(runCatching{repo.checkpoint(t.id,budget.revision){it.copy(modelCalls=0)}}.isFailure)
        pass("atomic CAS has one winner, immutable request/selected files/settings, legal state transitions and persisted monotonic ≤6 model call budget")

        val u=repo.createWorkTask("cancel","User request",listOf(a),ArtifactFormat.TXT,"result")
        val read=WorkStep(title="Read",tool=WorkTool.READ_DOCUMENT,fileId=a.id,status=WorkStepStatus.COMPLETED,output=a.text)
        val compose=WorkStep(title="Compose",tool=WorkTool.COMPOSE,status=WorkStepStatus.RUNNING)
        val save=WorkStep(title="Save",tool=WorkTool.SAVE_ARTIFACT)
        val running=repo.running(u,listOf(read,compose,save))
        check(runCatching{repo.checkpoint(u.id,running.revision){it.copy(steps=listOf(read.copy(fileId=newLocalId()),compose,save))}}.isFailure)
        val stopped=checkNotNull(repo.requestCancellation(u.id,running.revision))
        check(stopped.status==WorkStatus.STOPPED&&stopped.steps[0]==read&&stopped.steps[1].status==WorkStepStatus.STOPPED)
        check(repo.checkpoint(u.id,running.revision){error("late provider completion must not overwrite cancellation")}==null)
        val resumed=repo.change(stopped){it.copy(status=WorkStatus.RUNNING)}
        val cold=WorkspaceRepository(ctx)
        check(cold.getWorkTask(u.id)==resumed&&cold.getWorkTask(t.id)!!.status==WorkStatus.PLANNING)
        check(cold.recoverInterrupted()==2)
        val interrupted=cold.getWorkTask(u.id)!!
        check(interrupted.status==WorkStatus.INTERRUPTED&&interrupted.steps.first()==read&&interrupted.modelCalls==resumed.modelCalls)
        check(cold.getWorkTask(t.id)!!.modelCalls==6&&cold.recoverInterrupted()==0)
        check(cold.getWorkTask(t.id)!!.status==WorkStatus.INTERRUPTED)
        pass("cancel checkpoint wins over late result; explicit resume only; fresh repository construction does not interrupt live work; explicit cold recovery marks two tasks interrupted, preserving completed step/budget")

        val v=repo.createWorkTask("artifact","Create",outputFormat=ArtifactFormat.TXT,artifactName="../unsafe:report",baseUrl=ENDPOINT,model="fixture")
        val output="Готовый результат 🌙\n中文"
        val cm=WorkStep(title="Compose",tool=WorkTool.COMPOSE,status=WorkStepStatus.COMPLETED,output=output)
        val sv=WorkStep(title="Save",tool=WorkTool.SAVE_ARTIFACT,status=WorkStepStatus.RUNNING)
        val rv=repo.running(v,listOf(cm,sv))
        check(runCatching{repo.writeArtifact(rv.id,cm.id,"wrong",ArtifactFormat.TXT,output)}.isFailure)
        check(runCatching{repo.writeArtifact(rv.id,sv.id,"wrong",ArtifactFormat.MD,output)}.isFailure)
        val art=repo.writeArtifact(rv.id,sv.id,rv.artifactName,rv.outputFormat,output)
        check(art.id==sv.id&&art.storageKey=="${sv.id}.txt"&&art.name.endsWith(".txt")&&art.name.none{it in "/\\:"})
        check(repo.openArtifact(rv.id,art.id)==null) // not visible before durable checkpoint
        check(runCatching{repo.checkpoint(rv.id,rv.revision){it.copy(artifacts=listOf(art.copy(storageKey="../../escape")))}}.isFailure)
        check(runCatching{repo.checkpoint(rv.id,rv.revision){it.copy(artifacts=listOf(art.copy(sizeBytes=art.sizeBytes+1)))}}.isFailure)
        val recorded=repo.change(rv){it.copy(artifacts=listOf(art))}
        check(repo.writeArtifact(rv.id,sv.id,"different",ArtifactFormat.TXT,"Must not overwrite")==art)
        check(repo.openArtifact(rv.id,art.id)!!.use{String(it.readBytes(),Charsets.UTF_8)}==output)
        val saved=repo.change(recorded){it.copy(status=WorkStatus.COMPLETE,steps=listOf(cm,sv.copy(status=WorkStepStatus.COMPLETED,artifactId=art.id)))}
        repo=WorkspaceRepository(ctx)
        check(repo.getWorkTask(v.id)==saved&&repo.openArtifact(v.id,art.id)!!.use{String(it.readBytes(),Charsets.UTF_8)}==output)
        check(repo.openArtifact(t.id,art.id)==null&&repo.openArtifact(v.id,"../../escape")==null)
        check(runCatching{repo.checkpoint(v.id,saved.revision){it.copy(status=WorkStatus.RUNNING)}}.isFailure)
        val stored=File(File(File(root,"outputs"),v.id),art.storageKey)
        check(stored.isFile&&stored.canonicalPath.startsWith(root.canonicalPath+File.separator))
        stored.delete()
        check(repo.getWorkTask(v.id)==saved&&repo.listWorkTasks().any{it.id==saved.id})
        check(repo.openArtifact(v.id,art.id)==null)
        pass("real UTF-8 artifact privately encoded by selected tool/format; no traversal/forged metadata/cross-task read/overwrite; explicit durable visibility, complete immutable; missing artifact preserves task history")

        val sy=repo.createWorkTask("symlink","test",outputFormat=ArtifactFormat.TXT)
        val sx=WorkStep(title="Save",tool=WorkTool.SAVE_ARTIFACT,status=WorkStepStatus.RUNNING)
        val syRun=repo.running(sy,listOf(cm,sx))
        val outside=File(home,"outside").apply{mkdirs()}
        val folder=File(File(root,"outputs"),sy.id)
        Files.createSymbolicLink(folder.toPath(),outside.toPath())
        check(runCatching{repo.writeArtifact(syRun.id,sx.id,"safe",ArtifactFormat.TXT,"not outside")}.isFailure)
        check(outside.listFiles().orEmpty().isEmpty())
        folder.delete()
        pass("symlinked artifact task folder cannot redirect writes outside private workspace")

        val s1=AgentSchedule(title="Check plan",tool="read-only review",nextRunAt=1_900_000_000_000L,zoneId="Asia/Yekaterinburg")
        val s2=AgentSchedule(title="Later",tool="review",nextRunAt=1_900_000_001_000L,zoneId="UTC",permission=AgentSchedulePermission.READ_ONLY_APPROVED)
        check(repo.saveAgentSchedule(s2)==s2&&repo.saveAgentSchedule(s1)==s1)
        check(WorkspaceRepository(ctx).listAgentSchedules()==listOf(s1,s2)&&repo.listAgentSchedules().none{it.enabled})
        check(runCatching{repo.saveAgentSchedule(s2.copy(enabled=true))}.isFailure)
        check(runCatching{repo.saveAgentSchedule(s1.copy(zoneId="Not/A_Zone"))}.isFailure)
        check(runCatching{repo.saveAgentSchedule(s1.copy(id="../../bad"))}.isFailure)
        check(repo.listAgentSchedules()==listOf(s1,s2))
        val file=File(root,"schedules.json")
        val raw=JSONObject(file.readText())
        val array=raw.getJSONArray("items");for(i in 0 until array.length())array.getJSONObject(i).put("enabled",true)
        file.writeText(raw.toString())
        check(WorkspaceRepository(ctx).listAgentSchedules().none{it.enabled})
        check(repo.deleteAgentSchedule(s1.id)&&!repo.deleteAgentSchedule(s1.id))
        check(repo.listAgentSchedules()==listOf(s2))
        pass("Agent schedule metadata persists timezone/permission, never auto-enabled even after forged stored flag; explicit delete and invalid zone/enable rejected")

        val valid=repo.createWorkTask("Visible Work", "query_start "+"p".repeat(5000), listOf(a))
        val alive=repo.change(valid){it.copy(status=WorkStatus.PLANNING)}
        val good=repo.createWorkTask("Новый чат Work", "second readable task")
        val withNote=checkNotNull(repo.appendAddendum(good.id,good.revision,"Find this addendum"))
        val bad=File(File(root,"tasks"),"${newLocalId()}.json").apply{writeText("{broken-json\n")}
        val badRaw=bad.readBytes()
        val unreadableCount=repo.listReadableWorkTasks()
        check(unreadableCount.unreadable==1 && unreadableCount.tasks.any{it==alive} && unreadableCount.tasks.any{it==withNote})
        val index=repo.listWorkHistory()
        val first=index.rows.single{it.id==valid.id}
        val second=index.rows.single{it.id==good.id}
        check(index.unreadable==1&&first.searchable.startsWith("query_start")&&first.searchable.length<=4000)
        check(second.title=="Новый чат Work"&&"Find this addendum" in second.searchable)
        check(index.rows.none{"ALPHA_SOURCE" in it.searchable}&&index.rows.zipWithNext().all{(x,y)->x.updatedAt>=y.updatedAt})
        check(runCatching{repo.listWorkTasks()}.isFailure)
        check(runCatching{repo.getWorkTask(bad.nameWithoutExtension)}.isFailure)
        check(repo.recoverInterrupted()==2) // prior symlink test's running task and this planning task
        check(repo.getWorkTask(valid.id)!!.status==WorkStatus.INTERRUPTED&&bad.readBytes().contentEquals(badRaw))
        check(repo.listWorkHistory().rows.single{it.id==valid.id}.status==WorkStatus.INTERRUPTED)
        pass("one malformed record does not hide readable Work history, selected text remains local, strict per-task read fails, cold recovery keeps corrupt bytes intact")
        println("$groups Work repository / Agent schedule scenario groups passed (production store, actual TXT encoding, JVM shims; no Android runtime or API)")
    }finally{home.deleteRecursively()}
}
