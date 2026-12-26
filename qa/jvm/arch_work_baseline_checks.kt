package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object ArchWorkResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("Only app-private workspace")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No SAF")
    override fun openInputStream(uri:Uri):InputStream?=error("No SAF")
}
private fun packet(tool:String,vararg fields:Pair<String,String>)=
    CodingToolProtocol.MARKER+"\n"+JSONObject(fields.toMap()).put("tool",tool).toString()
private const val routing="""{"coding_workspace":"requested"}"""
private class ArchBaseline(val repo:WorkspaceRepository){
    fun task(prompt:String,previous:WorkTask?=null)=repo.createWorkTask(prompt.take(80),prompt,
        baseUrl="https://fixture.invalid/v1",model="fixture",autoOutputs=true,teamMode=true,continueFromTaskId=previous?.id)
    fun space(t:WorkTask)=checkNotNull(repo.openCodingWorkspace(t.id))
    fun run(t:WorkTask,crashAfterPatch:Boolean=false,reply:(WorkTask,List<RequestMessage>)->String)=checkNotNull(
        WorkRunner.run(t.id,ApiCall(),WorkBackend(get=repo::get,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
            model={snapshot,messages,_,delta->delta(reply(snapshot,messages));null},
            codingTool={snapshot,call,api->
                val result=CodingToolProtocol.execute(space(snapshot),call,api::check)
                if(crashAfterPatch&&call is CodingToolProtocol.Call.Patch&&result.ok)
                    throw IllegalStateException("Synthetic stop after committed file, before task receipt")
                result
            },
            codingFileRevision={snapshot,path,api->
                try{CodingWorkspace.sha256(space(snapshot).readBytes(path,api::check))}catch(_:CodingWorkspaceException){null}
            })))
    fun exhausted():WorkTask{
        val task=task("Создай файл app.js и запусти app.js")
        var current=task
        repeat(2){
            current=run(current){s,_->if(s.codingMode)packet("files_list") else routing}
        }
        check(workExhaustedCodingTask(current))
        return current
    }
}
private fun committedPatch(f:ArchBaseline){
    val task=f.task("Исправь app.js")
    val first=f.run(task,true){s,_->when(s.modelCalls){
        1->routing
        2->{f.space(s).write("app.js","console.log(71);");packet("file_read","path" to "app.js")}
        3->packet("file_patch","path" to "app.js","oldText" to "71","newText" to "82","expectedSha256" to f.space(s).list().single().sha256)
        else->error("unexpected call")
    }}
    check(first.status==WorkStatus.FAILED&&first.codingReceipts.last().success==null)
    check(f.space(first).readText("app.js")=="console.log(82);")
    val resumed=f.run(first){s,_->check(s.modelCalls==4);"Правка подтверждена."}
    check(resumed.status==WorkStatus.COMPLETE){"committed patch not recoverable: ${resumed.status}"}
}
private fun independentSuccessor(f:ArchBaseline){
    val parent=f.exhausted()
    val next=f.task("Расскажи о клетке",parent)
    check(next.conversationId==parent.conversationId)
    check(!next.codingMode){"independent task inherited exhausted coding mode"}
}
private fun continuationFalseDone(f:ArchBaseline){
    val parent=f.exhausted()
    val next=f.task("Продолжи",parent)
    val result=f.run(next){_,_->"Готово."}
    check(result.status!=WorkStatus.COMPLETE){"bare continuation incorrectly COMPLETE after only historical lists"}
}
fun main(){
    val home=Files.createTempDirectory("spark-arch-work-baseline").toFile()
    try{
        val f=ArchBaseline(WorkspaceRepository(Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},ArchWorkResolver)))
        val checks=listOf("committed patch recovery" to ::committedPatch,"independent successor" to ::independentSuccessor,"unfulfilled continuation" to ::continuationFalseDone)
        var failures=0
        for((name,check)in checks){
            try{check(f);println("PASS $name")}
            catch(e:Exception){failures++;println("FAIL $name: ${e.message}")}
        }
        check(failures==0){"$failures of ${checks.size} regressions failed"}
    }finally{home.deleteRecursively()}
}
