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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private object ChainIsolationResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external read")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external read")
    override fun openInputStream(uri:Uri):InputStream?=error("no external read")
}
fun main(){
    val home=Files.createTempDirectory("spark1100-work-chain-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},ChainIsolationResolver)
    val repo=WorkspaceRepository(ctx)
    fun create(prompt:String,parent:String?=null,files:List<WorkInput> = emptyList())=repo.createWorkTask(
        title="Synthetic Work",prompt=prompt,files=files,autoOutputs=true,baseUrl="https://synthetic-work.invalid/v1",
        model="fixture-model",reasoning="high",continueFromTaskId=parent)
    fun complete(t:WorkTask,result:String,filename:String?=null):WorkTask{
        var calls=0
        val out=checkNotNull(WorkRunner.run(t.id,ApiCall(),WorkBackend(
            get=repo::getWorkTask,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
            model={current,messages,_,delta->
                calls++
                check(current.id==t.id&&current.prompt==t.prompt&&messages.size==2)
                val payload=JSONObject(messages.last().text)
                check(payload.getString("user_task")==t.prompt)
                if(calls==1){
                    val steps=JSONArray()
                    t.files.forEach{steps.put(JSONObject().put("tool","read_document").put("title","Read selected").put("file_id",it.id))}
                    steps.put(JSONObject().put("tool","compose").put("title","Compose result").put("instruction","Produce requested answer"))
                    if(filename!=null)steps.put(JSONObject().put("tool","save_artifact").put("title","Save text").put("name",filename).put("format","txt"))
                    delta(JSONObject().put("steps",steps).toString())
                }else {
                    check(calls==2)
                    val evidence=payload.getJSONArray("selected_document_evidence")
                    check(evidence.length()==t.files.size)
                    if(t.files.isNotEmpty())check(evidence.getJSONObject(0).getString("text")==t.files.first().text)
                    val arr=payload.getJSONArray("output_targets")
                    val files=JSONArray()
                    if(filename!=null)files.put(JSONObject().put("step_id",arr.getJSONObject(0).getString("step_id")).put("content",result))
                    delta(JSONObject().put("answer",result).put("files",files).toString())
                }
                null
            }
        )))
        check(out.status==WorkStatus.COMPLETE&&calls==2&&out.modelCalls==2){out.error.orEmpty()}
        return out
    }
    try{
        val privateFile=WorkInput(newLocalId(),"old-private.txt","text/plain","ORIGINAL_FILE_DO_NOT_INHERIT")
        val p=complete(create("Создай файл old.txt",files=listOf(privateFile)),"VISIBLE_PARENT_RESULT","old.txt")
        val material=checkNotNull(WorkFollowupContext.material(p))
        val child=create("Объясни подробнее этот ответ",p.id,listOf(material))
        check(child.conversationId==p.id&&child.previousTaskId==p.id&&child.turnIndex==1)
        check(child.modelCalls==0&&child.steps.isEmpty()&&child.events.isEmpty()&&child.artifacts.isEmpty())
        check(child.files.single().text=="VISIBLE_PARENT_RESULT"&&child.files.none{privateFile.text in it.text})
        val finished=complete(child,"SECOND_RESULT")
        check(repo.getWorkTask(p.id)==p)
        // A follow-up without the selected answer must not inherit any input.
        val next=create("Новый вопрос без контекста",finished.id)
        check(next.files.isEmpty()&&next.turnIndex==2&&next.previousTaskId==finished.id)
        check(repo.renameWorkTask(next.id,"Renamed whole conversation")&&repo.setWorkPinned(finished.id,true))
        val reopened=WorkspaceRepository(ctx)
        val row=reopened.listWorkHistory().rows.single()
        check(row.id==p.id&&row.latestTaskId==next.id&&row.title=="Renamed whole conversation"&&row.pinned)
        check(row.searchable.contains(p.prompt)&&row.searchable.contains(finished.prompt)&&row.searchable.contains(next.prompt))
        check(reopened.listReadableWorkTasks().presentation[next.id]?.title==row.title)
        check(reopened.getWorkTask(p.id)==p&&reopened.getWorkTask(finished.id)==finished)
        check(reopened.getWorkTask(next.id)==next)
        println("PASS actual WorkRunner creates independent real sequential turns/budgets, selected previous answer only, one reopened drawer row and root metadata")

        check(runCatching{create("Stale fork",p.id)}.isFailure)
        check(runCatching{create("Not complete",next.id)}.isFailure)
        check(repo.deleteWorkConversation(p.id,next.id)==WorkDeleteResult.BLOCKED_ACTIVE)
        check(repo.getWorkTask(p.id)==p&&repo.getWorkTask(next.id)==next)
        val parallel=complete(create("Создай файл keep.txt"),"UNRELATED","keep.txt")
        val export=File(home,"exported old.txt").apply{repo.openArtifact(p.id,p.artifacts.single().id)!!.use{v->outputStream().use{v.copyTo(it)}}}
        val draft=complete(next,"THIRD_RESULT")
        // Simulate two simultaneous successor creations from the same complete
        // task. Repository lock must choose exactly one child.
        val pool=Executors.newFixedThreadPool(2);val go=CountDownLatch(1)
        val winners=try{
            val attempts=(1..2).map{n->pool.submit<WorkTask?>{
                check(go.await(10,TimeUnit.SECONDS))
                runCatching{create("Concurrent turn $n",draft.id)}.getOrNull()
            }}
            go.countDown()
            attempts.mapNotNull{it.get(12,TimeUnit.SECONDS)}
        }finally{pool.shutdownNow()}
        val winner=winners.single()
        check(repo.listWorkHistory().rows.single{it.id==p.id}.latestTaskId==winner.id)
        check(runCatching{repo.deleteWorkTask(p.id)}.isFailure)
        check(repo.deleteWorkConversation(p.id,winner.id)==WorkDeleteResult.BLOCKED_ACTIVE)
        println("PASS stale and concurrent branching blocked; exact active descendant prevents whole-chain deletion without affecting unrelated conversation")

        // Actual committed deletion marker hides every member even while
        // callback cleanup fails. Resume cleans only exact authorized IDs.
        val members=setOf(p.id,finished.id,draft.id,winner.id)
        check(repo.deleteWorkConversation(winner.id,parallel.id){false}==WorkDeleteResult.CLEANUP_PENDING)
        val crash=WorkspaceRepository(ctx)
        for(id in members){
            check(crash.getWorkTask(id)==null&&!crash.hasWorkTaskRecord(id))
            check(crash.checkpoint(id,0){error("stale worker resurrected task")}==null)
        }
        check(crash.listWorkHistory().rows.single().id==parallel.id)
        val cleaned=mutableSetOf<String>()
        crash.finishDeletedWork{cleaned+=it;true}
        check(cleaned==members&&crash.deleteWorkConversation(p.id)==WorkDeleteResult.NOT_FOUND)
        check(export.readText()=="VISIBLE_PARENT_RESULT")
        check(crash.openArtifact(parallel.id,parallel.artifacts.single().id)!!.use{String(it.readBytes())}=="UNRELATED")
        println("PASS exact group tombstone survives pending cleanup, no stale checkpoint, external export and unrelated artifact preserved")

        val root=complete(create("Создай файл safe.txt"),"KEEP_ROOT","safe.txt")
        val broken=create("Second record",root.id)
        val brokenFile=File(ctx.noBackupFilesDir,"spark_workspace_v1/tasks/${broken.id}.json")
        check(brokenFile.isFile)
        brokenFile.writeText("{corrupted")
        check(repo.listReadableWorkTasks().unreadable==1)
        val continuation=runCatching{create("Unsafe fork",root.id)}
        val deletion=runCatching{repo.deleteWorkConversation(root.id)}
        val standalone=runCatching{repo.deleteWorkTask(root.id)}
        check(continuation.isFailure&&deletion.isFailure&&standalone.isFailure)
        check(repo.getWorkTask(root.id)==root&&brokenFile.exists())
        check(repo.openArtifact(root.id,root.artifacts.single().id)!!.use{String(it.readBytes())}=="KEEP_ROOT")
        println("PASS unreadable child cannot cause fork, orphan root/by-ID deletion or artifact loss")
    } finally {home.deleteRecursively()}
}
