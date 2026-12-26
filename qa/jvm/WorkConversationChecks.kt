package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object ConversationResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external source access")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external source access")
    override fun openInputStream(uri:Uri):InputStream?=error("no external source access")
}
private fun WorkspaceRepository.change(t:WorkTask,f:(WorkTask)->WorkTask)=checkNotNull(checkpoint(t.id,t.revision,f))
private fun WorkspaceRepository.complete(t:WorkTask,text:String):WorkTask{
    val answer=WorkStep(title="Compose",tool=WorkTool.COMPOSE,status=WorkStepStatus.COMPLETED,output=text)
    val save=WorkStep(title="Save",tool=WorkTool.SAVE_ARTIFACT,status=WorkStepStatus.RUNNING)
    val planning=change(t){it.copy(status=WorkStatus.PLANNING,modelCalls=1)}
    val running=change(planning){it.copy(status=WorkStatus.RUNNING,steps=listOf(answer,save))}
    val artifact=writeArtifact(t.id,save.id,"answer",ArtifactFormat.TXT,text)
    return change(running){it.copy(status=WorkStatus.COMPLETE,
        steps=listOf(answer,save.copy(status=WorkStepStatus.COMPLETED,artifactId=artifact.id)),artifacts=listOf(artifact))}
}
fun main(){
    val home=Files.createTempDirectory("spark-work-conversation-").toFile()
    try{
        val context=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},ConversationResolver)
        val workspace=File(context.noBackupFilesDir,"spark_workspace_v1")
        var repo=WorkspaceRepository(context)
        fun record(id:String)=File(File(workspace,"tasks"),"$id.json")
        fun output(t:WorkTask)=File(File(File(workspace,"outputs"),t.id),t.artifacts.single().storageKey)
        fun successor(t:WorkTask,prompt:String)=repo.createWorkTask(t.title,prompt,outputFormat=ArtifactFormat.TXT,continueFromTaskId=t.id)
        val original=File(home,"original.txt").apply{writeText("ORIGINAL SOURCE")}
        val source=WorkInput(newLocalId(),original.name,"text/plain",original.readText())
        val a=repo.complete(repo.createWorkTask("original title","first request",listOf(source),ArtifactFormat.TXT),"first result")
        // Simulate pre-1.1.0 record: missing additive identity fields.
        val legacy=JSONObject(record(a.id).readText()).apply{
            remove("conversationRootId");remove("previousTaskId");remove("turnIndex")
        }
        record(a.id).writeText(legacy.toString())
        val oldBytes=record(a.id).readBytes()
        val b=repo.complete(successor(a,"second request"),"second result")
        val c=successor(b,"third request")
        repo=WorkspaceRepository(context)
        val row=repo.listWorkHistory().rows.single()
        check(row.id==a.id&&row.latestTaskId==c.id&&row.status==WorkStatus.DRAFT)
        check(row.searchable.contains("first request")&&row.searchable.contains("third request"))
        val turns=workConversations(repo.listReadableWorkTasks().tasks).single().turns
        check(turns.map{it.id}==listOf(a.id,b.id,c.id)&&turns.map{it.turnIndex}==listOf(0,1,2))
        check(turns.all{it.conversationId==a.id})
        check(b.files.isEmpty()&&c.files.isEmpty()&&c.modelCalls==0&&c.revision==0L&&c.steps.isEmpty()&&c.artifacts.isEmpty())
        check(repo.get(a.id)==a&&record(a.id).readBytes().contentEquals(oldBytes))
        check(repo.openArtifact(a.id,a.artifacts.single().id)!!.use{String(it.readBytes())}=="first result")
        check(repo.openArtifact(b.id,b.artifacts.single().id)!!.use{String(it.readBytes())}=="second result")
        check(runCatching{successor(a,"stale fork")}.isFailure&&runCatching{successor(c,"unfinished")}.isFailure)
        check(runCatching{repo.checkpoint(c.id,c.revision){it.copy(previousTaskId=a.id)}}.isFailure)
        println("PASS: additive legacy reopen; one root history row, chronological exact turns and files, independent budgets, no fork or immutable link rewrite")

        check(repo.renameWorkTask(c.id,"Renamed chat")&&repo.setWorkPinned(b.id,true))
        val unrelated=repo.complete(repo.createWorkTask("other","other request",outputFormat=ArtifactFormat.TXT),"other result")
        check(repo.listWorkHistory().rows.first().let{it.id==a.id&&it.title=="Renamed chat"&&it.pinned&&it.latestTaskId==c.id})
        check(repo.listReadableWorkTasks().presentation[c.id]==WorkPresentation("Renamed chat",true))
        check(repo.deleteWorkConversation(a.id,c.id)==WorkDeleteResult.BLOCKED_ACTIVE)
        val planning=repo.change(c){it.copy(status=WorkStatus.PLANNING)}
        check(repo.deleteWorkConversation(a.id)==WorkDeleteResult.BLOCKED_ACTIVE)
        check(repo.requestCancellation(c.id,planning.revision)!=null)
        println("PASS: root rename/pin from any turn, active reservation and persisted planning block only exact group")

        val external=File(home,"exported_copy.txt").apply{writeBytes(output(a).readBytes())}
        val unknown=File(output(b).parentFile,"unknown.txt").apply{writeText("PRESERVE")}
        val marker=File(File(workspace,"work_chat_deleted"),"${a.id}.json")
        val cleaned=mutableSetOf<String>()
        check(repo.deleteWorkConversation(a.id,unrelated.id){cleaned.add(it);true}==WorkDeleteResult.CLEANUP_PENDING)
        check(marker.isFile&&cleaned==setOf(a.id,b.id,c.id))
        repo=WorkspaceRepository(context)
        check(listOf(a,b,c).all{repo.get(it.id)==null&&!repo.hasWorkTaskRecord(it.id)})
        check(repo.listWorkHistory().rows.single().id==unrelated.id)
        check(unknown.readText()=="PRESERVE"&&external.readText()=="first result"&&original.readText()=="ORIGINAL SOURCE")
        check(output(unrelated).readText()=="other result"&&!output(a).exists()&&!output(b).exists())
        repo.finishDeletedWork{true};check(marker.isFile&&unknown.isFile)
        unknown.delete();repo.finishDeletedWork{true};check(!marker.exists())
        println("PASS: one durable group tombstone; partial cleanup hides exact members, retries local only, external/original/unrelated/unknown files preserved")

        val d=repo.complete(repo.createWorkTask("root with corrupt child","d",outputFormat=ArtifactFormat.TXT),"d result")
        val e=successor(d,"e")
        val ebytes=record(e.id).readBytes()
        record(e.id).writeText("{damaged")
        check(repo.listWorkHistory().unreadable==1)
        check(runCatching{successor(d,"fork hidden child")}.isFailure)
        check(runCatching{repo.deleteWorkConversation(d.id)}.isFailure)
        check(repo.get(d.id)==d&&output(d).readText()=="d result"&&record(e.id).readText()=="{damaged")
        record(e.id).writeBytes(ebytes)
        check(repo.listWorkHistory().rows.first{it.id==d.id}.latestTaskId==e.id)
        println("PASS: unreadable child cannot cause fork or orphan deletion; readable root/files and corrupt bytes remain")

        var last=repo.complete(repo.createWorkTask("limit","0",outputFormat=ArtifactFormat.TXT),"0")
        for(i in 1 until MAX_WORK_TURNS)last=repo.complete(successor(last,"$i"),"$i")
        check(runCatching{successor(last,"one over limit")}.isFailure)
        check(workConversations(repo.listReadableWorkTasks().tasks).single{it.id==last.conversationId}.turns.size==MAX_WORK_TURNS)
        println("PASS: exact bounded conversation turn limit, no pruning of completed results")
    }finally{home.deleteRecursively()}
}
