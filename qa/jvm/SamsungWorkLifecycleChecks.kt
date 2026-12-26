package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object NoWorkLifecycleResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external read")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external read")
    override fun openInputStream(uri:Uri):InputStream?=error("no external read")
}

/** Independent real store/artifact lifecycle fixture, no portal, paid API or content resolver. */
fun main(){
    val home=Files.createTempDirectory("spark-work-life-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoWorkLifecycleResolver)
    val repo=WorkspaceRepository(ctx)
    fun change(t:WorkTask,f:(WorkTask)->WorkTask)=checkNotNull(repo.checkpoint(t.id,t.revision,f))
    fun create(title:String)=repo.createWorkTask(title,"Сделай результат $title",outputFormat=ArtifactFormat.TXT,artifactName=title)
    fun prepare(title:String,text:String):Pair<WorkTask,WorkArtifact>{
        val t=create(title)
        val compose=WorkStep(title="Compose",tool=WorkTool.COMPOSE,status=WorkStepStatus.COMPLETED,output=text)
        val save=WorkStep(title="Save",tool=WorkTool.SAVE_ARTIFACT,status=WorkStepStatus.RUNNING)
        val planning=change(t){it.copy(status=WorkStatus.PLANNING)}
        val running=change(planning){it.copy(status=WorkStatus.RUNNING,steps=listOf(compose,save))}
        val art=repo.writeArtifact(running.id,save.id,running.artifactName,running.outputFormat,text)
        val local=change(running){it.copy(artifacts=listOf(art))}
        val complete=change(local){it.copy(status=WorkStatus.COMPLETE,steps=listOf(compose,save.copy(status=WorkStepStatus.COMPLETED,artifactId=art.id)))}
        return complete to art
    }
    try {
        val chatStore=ChatStore(ctx)
        val chat=chatStore.newChat().copy(title="Обычный чат",draft="KEEP THIS DRAFT",messages=listOf(ChatMessage("user","KEEP THIS CHAT")))
        chatStore.saveChat(chat)
        val savedChat=checkNotNull(chatStore.getChat(chat.id))
        val (obsolete,oldArtifact)=prepare("Delete me","OLD_WORK_OUTPUT")
        val (keep,keepArtifact)=prepare("Keep me","UNRELATED_WORK_OUTPUT")
        val exported=File(home,"already exported.txt").apply{repo.openArtifact(obsolete.id,oldArtifact.id)!!.use{input->outputStream().use{input.copyTo(it)}}}
        val activeDraft=create("Active elsewhere")
        val active=change(activeDraft){it.copy(status=WorkStatus.PLANNING)}
        check(repo.renameWorkTask(active.id,"Still running")&&repo.setWorkPinned(active.id,true))
        check(repo.getWorkTask(active.id)==active) // display edit is metadata, no stale runner revision
        val row=WorkspaceRepository(ctx).listWorkHistory().rows.single{it.id==active.id}
        check(row.title=="Still running"&&row.pinned)
        check(repo.renameWorkTask(obsolete.id,"Delete this completed result")&&repo.setWorkPinned(obsolete.id,true))
        check(repo.getWorkTask(obsolete.id)==obsolete&&repo.openArtifact(obsolete.id,oldArtifact.id)!!.use{String(it.readBytes())}=="OLD_WORK_OUTPUT")
        println("PASS rename/pin exact Work row survive reopen without changing active or completed task/result revision")

        check(repo.deleteWorkTask(active.id)==WorkDeleteResult.BLOCKED_ACTIVE)
        check(repo.getWorkTask(active.id)==active)
        // The completed other task may still be independently deleted, without cancellation/global busy gate.
        check(repo.deleteWorkTask(obsolete.id)==WorkDeleteResult.DELETED)
        val reopened=WorkspaceRepository(ctx)
        check(reopened.getWorkTask(obsolete.id)==null&&reopened.listWorkHistory().rows.none{it.id==obsolete.id})
        check(reopened.openArtifact(obsolete.id,oldArtifact.id)==null)
        check(reopened.getWorkTask(active.id)==active)
        check(reopened.openArtifact(keep.id,keepArtifact.id)!!.use{String(it.readBytes())}=="UNRELATED_WORK_OUTPUT")
        check(exported.readText()=="OLD_WORK_OUTPUT"&&chatStore.getChat(chat.id)==savedChat)
        check(!reopened.renameWorkTask(obsolete.id,"Reanimated")&&!reopened.setWorkPinned(obsolete.id,true))
        check(reopened.checkpoint(obsolete.id,obsolete.revision){error("stale callback should not run") }==null)
        check(reopened.deleteWorkTask(obsolete.id)==WorkDeleteResult.NOT_FOUND)
        println("PASS terminal Work deletion while another task exists active, no resurrected checkpoint/metadata, unrelated artifacts/chat and exported copy intact")

        val stopped=checkNotNull(reopened.requestCancellation(active.id,active.revision))
        check(stopped.status==WorkStatus.STOPPED)
        check(reopened.deleteWorkTask(active.id)==WorkDeleteResult.DELETED)
        check(reopened.getWorkTask(active.id)==null&&reopened.listWorkHistory().rows.single().id==keep.id)
        println("PASS explicit persisted stop then delete, no global Work or ordinary-chat deletion")

        val pending=reopened.createWorkTask("Interrupted delete", "Do not reanimate")
        check(reopened.deleteWorkTask(pending.id){false}==WorkDeleteResult.CLEANUP_PENDING)
        val afterCrash=WorkspaceRepository(ctx)
        check(afterCrash.getWorkTask(pending.id)==null&&afterCrash.listWorkHistory().rows.none{it.id==pending.id})
        check(!afterCrash.hasWorkTaskRecord(pending.id)&&afterCrash.checkpoint(pending.id,pending.revision){error("no resurrection") }==null)
        val cleaned=mutableListOf<String>()
        afterCrash.finishDeletedWork{cleaned+=it;true}
        check(cleaned==listOf(pending.id)&&afterCrash.deleteWorkTask(pending.id)==WorkDeleteResult.NOT_FOUND)
        check(afterCrash.openArtifact(keep.id,keepArtifact.id)!!.use{String(it.readBytes())}=="UNRELATED_WORK_OUTPUT")
        println("PASS durable user-authorized tombstone survives pending cleanup and rejects stale start; retry only exact authorized ID")
    } finally {home.deleteRecursively()}
}
