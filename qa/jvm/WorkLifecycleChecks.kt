package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object LifecycleResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external source access")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external source access")
    override fun openInputStream(uri:Uri):InputStream?=error("no external source access")
}
private fun WorkspaceRepository.changeTask(t:WorkTask,f:(WorkTask)->WorkTask)=checkNotNull(checkpoint(t.id,t.revision,f))
private fun WorkspaceRepository.completeFile(t:WorkTask,answer:String):WorkTask{
    val compose=WorkStep(title="Compose",tool=WorkTool.COMPOSE,status=WorkStepStatus.COMPLETED,output=answer)
    val save=WorkStep(title="Save",tool=WorkTool.SAVE_ARTIFACT,status=WorkStepStatus.RUNNING)
    val planning=changeTask(t){it.copy(status=WorkStatus.PLANNING)}
    val running=changeTask(planning){it.copy(status=WorkStatus.RUNNING,steps=listOf(compose,save))}
    val artifact=writeArtifact(t.id,save.id,"result",ArtifactFormat.TXT,answer)
    return changeTask(running){it.copy(status=WorkStatus.COMPLETE,
        steps=listOf(compose,save.copy(status=WorkStepStatus.COMPLETED,artifactId=artifact.id)),artifacts=listOf(artifact))}
}
fun main(){
    val home=Files.createTempDirectory("spark-work-lifecycle-").toFile()
    val context=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},LifecycleResolver)
    val root=File(context.noBackupFilesDir,"spark_workspace_v1")
    var repo=WorkspaceRepository(context)
    fun record(id:String)=File(File(root,"tasks"),"$id.json")
    fun output(id:String,key:String)=File(File(File(root,"outputs"),id),key)
    fun tombstone(id:String)=File(File(root,"work_deleted"),"$id.json")
    fun info(id:String)=File(File(root,"work_ui"),"$id.json")
    var groups=0
    fun pass(s:String){groups++;println("PASS: $s")}
    try{
        val source=File(home,"original.txt").apply{writeText("ORIGINAL SOURCE")}
        val input=WorkInput(newLocalId(),source.name,"text/plain",source.readText())
        val a=repo.createWorkTask("original title","frozen request",listOf(input),outputFormat=ArtifactFormat.TXT)
        Thread.sleep(2)
        val b=repo.createWorkTask("other chat","different private request",outputFormat=ArtifactFormat.TXT)
        check(repo.listWorkHistory().rows.first().id==b.id)
        val original=record(a.id).readBytes()
        check(repo.renameWorkTask(a.id,"  Новое имя  ")&&repo.setWorkPinned(a.id,true))
        repo=WorkspaceRepository(context)
        val r=repo.listWorkHistory().rows.first()
        check(r.id==a.id&&r.title=="Новое имя"&&r.pinned&&r.searchable=="frozen request")
        check(repo.listReadableWorkTasks().presentation[a.id]==WorkPresentation("Новое имя",true))
        check(repo.get(a.id)==a&&record(a.id).readBytes().contentEquals(original))
        check(repo.setWorkPinned(a.id,false)&&repo.listWorkHistory().rows.first().id==b.id)
        check(!repo.renameWorkTask(a.id," ")&&!repo.renameWorkTask(a.id,"a\nb")&&!repo.renameWorkTask(a.id,"x".repeat(121)))
        check(!repo.renameWorkTask("../other","x")&&!repo.setWorkPinned(newLocalId(),true))
        check(repo.get(b.id)==b&&source.readText()=="ORIGINAL SOURCE")
        pass("atomic per-task rename and pin persisted across recreation, pinned ordering and searchable effective title, no immutable request mutation")

        val p=repo.changeTask(a){it.copy(status=WorkStatus.PLANNING)}
        check(repo.renameWorkTask(a.id,"While running")&&repo.setWorkPinned(a.id,true))
        check(repo.get(a.id)==p)
        val s=repo.changeTask(p){it.copy(modelCalls=1)}
        check(s.revision==p.revision+1&&repo.listWorkHistory().rows.first{it.id==a.id}.title=="While running")
        check(repo.deleteWorkTask(a.id)==WorkDeleteResult.BLOCKED_ACTIVE&&!tombstone(a.id).exists())
        val running=repo.changeTask(s){it.copy(status=WorkStatus.RUNNING,steps=listOf(WorkStep(title="Compose",tool=WorkTool.COMPOSE,status=WorkStepStatus.RUNNING),WorkStep(title="Save",tool=WorkTool.SAVE_ARTIFACT)))}
        check(repo.deleteWorkTask(a.id)==WorkDeleteResult.BLOCKED_ACTIVE)
        val stopped=checkNotNull(repo.requestCancellation(a.id,running.revision))
        check(stopped.status==WorkStatus.STOPPED)
        check(repo.deleteWorkTask(a.id)==WorkDeleteResult.DELETED&&repo.get(a.id)==null&&!info(a.id).exists())
        check(repo.checkpoint(a.id,stopped.revision){error("deleted task must not be transformed")}==null)
        check(!repo.hasWorkTaskRecord(a.id)&&repo.get(b.id)==b)
        pass("active rename/pin does not invalidate worker CAS; active persisted tasks cannot delete; stopped task deletion prevents stale resume/checkpoint")

        val c=repo.completeFile(repo.createWorkTask("file chat","make file",listOf(input),ArtifactFormat.TXT),"Private generated output")
        val d=repo.completeFile(b,"Other generated output")
        val cOutput=output(c.id,c.artifacts.single().storageKey)
        val dOutput=output(d.id,d.artifacts.single().storageKey)
        val exported=File(home,"exported_copy.txt").apply{writeBytes(cOutput.readBytes())}
        check(repo.renameWorkTask(c.id,"Renamed complete")&&repo.setWorkPinned(c.id,true))
        val invalid=record(newLocalId()).apply{writeText("{broken unrelated")}
        val invalidBytes=invalid.readBytes()
        File(cOutput.path+".new").writeText("uncommitted generated variant")
        File(record(c.id).path+".bak").writeBytes(record(c.id).readBytes())
        // A corrupt record could be an unseen continuation of c in 1.1.0.
        // Refuse rather than orphan it. Remove only this synthetic QA fixture
        // after verifying that real records/files and corrupt bytes survived.
        check(runCatching{repo.deleteWorkTask(c.id)}.isFailure)
        check(invalid.readBytes().contentEquals(invalidBytes)&&repo.get(c.id)==c&&cOutput.exists()&&repo.listWorkHistory().unreadable==1)
        check(runCatching{repo.deleteWorkTask(invalid.nameWithoutExtension)}.isFailure&&invalid.readBytes().contentEquals(invalidBytes))
        invalid.delete()
        val cleaned=mutableListOf<String>()
        check(repo.deleteWorkTask(c.id){cleaned.add(it);true}==WorkDeleteResult.DELETED)
        check(cleaned==listOf(c.id)&&repo.get(c.id)==null&&!record(c.id).exists()&&!File(cOutput.path+".new").exists()&&!cOutput.exists()&&!info(c.id).exists())
        check(repo.get(d.id)==d&&dOutput.readText()=="Other generated output"&&exported.readText()=="Private generated output"&&source.readText()=="ORIGINAL SOURCE")
        check(repo.listWorkHistory().unreadable==0)
        check(repo.deleteWorkTask("../outside")==WorkDeleteResult.NOT_FOUND)
        pass("explicit completed delete removes exact local record, metadata, generated output and AtomicFile variants; other task, corrupt bytes, original and exported copy intact")

        val e=repo.completeFile(repo.createWorkTask("pending cleanup","make file",outputFormat=ArtifactFormat.TXT),"Text")
        val eOutput=output(e.id,e.artifacts.single().storageKey)
        val stranger=File(eOutput.parentFile,"never-remove-unknown.txt").apply{writeText("unknown")}
        check(repo.deleteWorkTask(e.id){error("unexpected draft cleanup before folder verified")}==WorkDeleteResult.CLEANUP_PENDING)
        check(repo.get(e.id)==null&&tombstone(e.id).isFile&&stranger.readText()=="unknown"&&!eOutput.exists())
        repo=WorkspaceRepository(context)
        check(repo.listWorkHistory().rows.none{it.id==e.id}&&!repo.hasWorkTaskRecord(e.id))
        repo.finishDeletedWork{true};check(stranger.isFile&&tombstone(e.id).isFile)
        stranger.delete()
        repo.finishDeletedWork{false};check(tombstone(e.id).isFile)
        repo.finishDeletedWork{it==e.id};check(!tombstone(e.id).exists()&&repo.get(e.id)==null)
        pass("durable tombstone survives interrupted cleanup, unknown files never recursively deleted, authorized retry removes only exact task once draft cleanup succeeds")

        val f=repo.createWorkTask("bad path","preserve")
        val outside=File(home,"outside").apply{mkdirs()}
        val guard=File(outside,"guard.txt").apply{writeText("GUARD")}
        val folder=File(File(root,"outputs"),f.id)
        Files.createSymbolicLink(folder.toPath(),outside.toPath())
        check(runCatching{repo.deleteWorkTask(f.id)}.isFailure)
        check(repo.get(f.id)==f&&guard.readText()=="GUARD"&&!tombstone(f.id).exists())
        folder.delete()
        val g=repo.createWorkTask("corrupt metadata","preserve")
        info(g.id).writeText("{bad metadata")
        check(repo.listWorkHistory().rows.any{it.id==g.id&&it.title==g.title})
        check(runCatching{repo.renameWorkTask(g.id,"overwrite unknown")}.isFailure&&info(g.id).readText()=="{bad metadata")
        check(repo.deleteWorkTask(g.id)==WorkDeleteResult.DELETED&&repo.get(g.id)==null)
        pass("symlink preflight rejects deletion before tombstone; corrupt metadata preserves readable original title, no silent metadata overwrite")
        println("$groups Work lifecycle scenario groups passed (production atomic store, real TXT artifacts, JVM shims, no model/network)")
    }finally{home.deleteRecursively()}
}
