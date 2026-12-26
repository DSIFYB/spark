package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object RefactorWorkResolver : ContentResolver() {
    override fun getType(uri:Uri):String?=error("Only app-private workspace")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No SAF")
    override fun openInputStream(uri:Uri):InputStream?=error("No SAF")
}

private fun frame(tool:String,vararg fields:Pair<String,String>)=
    CodingToolProtocol.MARKER+"\n"+JSONObject(fields.toMap()).put("tool",tool).toString()
private fun write(path:String,content:String,revision:String?=null)=
    if(revision==null)frame("file_write","path" to path,"content" to content)
    else frame("file_write","path" to path,"content" to content,"expectedSha256" to revision)
private fun terminal(command:String)=frame("terminal","command" to command)
private const val routing="""{"coding_workspace":"requested"}"""
private const val v1="console.log(71);"
private const val v2="console.log(82);"

private class RunFixture(val repo:WorkspaceRepository) {
    val dispatched = mutableListOf<CodingToolProtocol.Call>()
    fun task(prompt:String)=repo.createWorkTask(prompt.take(80),prompt,baseUrl="https://fixture.invalid/v1",model="fixture",autoOutputs=true,teamMode=true)
    fun run(task:WorkTask,response:(WorkTask,List<RequestMessage>)->String):WorkTask=checkNotNull(
        WorkRunner.run(task.id,ApiCall(),WorkBackend(get=repo::get,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
            model={snapshot,requests,_,delta->delta(response(snapshot,requests));null},
            codingTool={snapshot,action,api->
                dispatched += action
                val workspace=space(snapshot)
                if(action is CodingToolProtocol.Call.Terminal)CodingToolProtocol.executeTerminal(workspace,action.command,check=api::check)
                else CodingToolProtocol.execute(workspace,action,api::check)
            },
            codingFileRevision={snapshot,path,api->
                try{WorkResultProjection.sha256(space(snapshot).readBytes(path,api::check))}catch(_:CodingWorkspaceException){null}
            })))

    fun space(task:WorkTask)=checkNotNull(repo.openCodingWorkspace(task.id))
}

private fun staleRun(f:RunFixture) {
    val task=f.task("Создай файл «app.js», затем запусти «app.js»")
    val first=f.run(task){s,_->when(s.modelCalls){
        1->routing
        2->write("app.js",v1)
        3->terminal("js app.js")
        4->write("app.js",v2,f.space(s).list().single().sha256)
        5->"Сохранено, результат проверен."
        else->error("unexpected call")
    }}
    check(f.space(first).readText("app.js")==v2)
    check(WorkResultProjection.terminals(first.codingReceipts).single().result.stdout.trim()=="71")
    check(first.status==WorkStatus.FAILED&&first.error?.contains("запуск JavaScript")==true){"stale run incorrectly ${first.status}"}
    val resumed=f.run(first){s,_->when(s.modelCalls){
        6->terminal("js app.js")
        7->"Проверенный вывод: 82."
        else->error("unexpected call on resume")
    }}
    check(resumed.status==WorkStatus.COMPLETE)
    val tested=WorkResultProjection.terminals(resumed.codingReceipts).last()
    check(tested.result.stdout.trim()=="82")
    val proof=JSONObject(tested.receipt.result!!)
    check(proof.getString("executedScript")=="app.js"&&proof.getString("executedSha256")==f.space(resumed).list().single().sha256)
}

private fun editWhileStopped(f:RunFixture) {
    val task=f.task("Создай файл app.js, затем запусти app.js")
    val first=f.run(task){s,_->when(s.modelCalls){
        1->routing
        2->write("app.js",v1)
        3->terminal("js app.js")
        4->throw ApiException("Synthetic pause",interruption=ApiInterruption.IDLE_TIMEOUT)
        else->error("unexpected call")
    }}
    check(first.status==WorkStatus.INTERRUPTED)
    val ws=f.space(first)
    ws.write("app.js",v2,ws.list().single().sha256)
    val resumed=f.run(first){s,_->
        check(s.modelCalls==5)
        "Сохранено, результат проверен."
    }
    check(resumed.status==WorkStatus.FAILED&&ws.readText("app.js")==v2){"manual edit left stale Work as ${resumed.status}"}
}

private fun unrelatedRun(f:RunFixture) {
    val task=f.task("Создай файлы app.js и example.js, затем запусти app.js")
    val result=f.run(task){s,_->when(s.modelCalls){
        1->routing
        2->write("app.js",v2)
        3->write("example.js",v1)
        4->terminal("js example.js")
        5->"Сохранено, результат проверен."
        else->error("unexpected call")
    }}
    check(f.space(result).listPaths()==listOf("app.js","example.js"))
    check(result.status==WorkStatus.FAILED&&result.error?.contains("запуск JavaScript")==true){"unrelated run incorrectly ${result.status}"}
}

private fun onlyNamedScript(f:RunFixture) {
    val size=f.dispatched.size
    val task=f.task("Создай файлы app.js и example.js, но запусти только app.js")
    val result=f.run(task){s,_->when(s.modelCalls){
        1->routing
        2->write("app.js",v2)
        3->write("example.js",v1)
        4->terminal("js example.js")
        else->error("unexpected call")
    }}
    check(result.status==WorkStatus.FAILED&&f.dispatched.size==size+2&&WorkResultProjection.terminals(result.codingReceipts).isEmpty())
    check(result.error?.contains("только указанных")==true)
}

private fun priorSourceRevision(f:RunFixture) {
    val task=f.task("Запусти app.js")
    val first=f.run(task){s,_->when(s.modelCalls){
        1->routing
        2->{f.space(s).write("app.js",v1);terminal("js app.js")}
        3->throw ApiException("Synthetic pause",interruption=ApiInterruption.IDLE_TIMEOUT)
        else->error("unexpected call")
    }}
    check(first.status==WorkStatus.INTERRUPTED)
    val ws=f.space(first)
    ws.write("app.js",v2,ws.list().single().sha256)
    val stale=f.run(first){s,_->check(s.modelCalls==4);"Проверенный вывод: 71."}
    check(stale.status==WorkStatus.FAILED&&stale.error?.contains("запуск JavaScript")==true)
    val fresh=f.run(stale){s,_->when(s.modelCalls){
        5->terminal("js app.js")
        6->"Проверенный вывод: 82."
        else->error("unexpected call")
    }}
    check(fresh.status==WorkStatus.COMPLETE)
    check(WorkResultProjection.terminals(fresh.codingReceipts).last().result.stdout.trim()=="82")
}

private fun quotedAndRevisedIntent(f:RunFixture) {
    val task=f.task("Создай app.js без запуска.")
    val failed=f.run(task){s,_->when(s.modelCalls){
        1->routing
        2->write("app.js",v1)
        3->throw ApiException("Synthetic pause",interruption=ApiInterruption.IDLE_TIMEOUT)
        else->error("unexpected call")
    }}
    val amended=checkNotNull(f.repo.appendAddendum(failed.id,failed.revision,"Теперь запусти app.js. В комментарии процитируй «не запускай»."))
    val finished=f.run(amended){s,_->when(s.modelCalls){
        4->terminal("js app.js")
        5->"Проверенный вывод: 71."
        else->error("unexpected call")
    }}
    check(finished.status==WorkStatus.COMPLETE)
    check(WorkResultProjection.terminals(finished.codingReceipts).single().result.stdout.trim()=="71")
}

private fun quotedReview(f:RunFixture) {
    val task=f.task("Объясни фразу «создай файл app.js и запусти». Проверь список файлов.")
    val result=f.run(task){s,_->when(s.modelCalls){
        1->routing
        2->frame("files_list")
        3->"Фраза просит создать файл и запустить программу. Папка пуста."
        else->error("unexpected call")
    }}
    check(result.status==WorkStatus.COMPLETE&&result.codingReceipts.single().tool=="files_list"){"quoted example required a real action"}
}

private fun forbiddenWrite(f:RunFixture) {
    val size=f.dispatched.size
    val task=f.task("Расскажи о console.log. Не создавай и не меняй файлы.")
    val result=f.run(task){s,_->when(s.modelCalls){
        1->routing
        2->write("app.js",v1)
        else->"Готово."
    }}
    check(result.status==WorkStatus.FAILED&&f.dispatched.size==size&&f.space(result).listPaths().isEmpty()){"prohibited write was dispatched"}
}

private fun forbiddenRun(f:RunFixture) {
    val size=f.dispatched.size
    val task=f.task("Создай app.js без запуска.")
    val result=f.run(task){s,_->when(s.modelCalls){
        1->routing
        2->write("app.js",v1)
        3->terminal("ls")
        4->terminal("js app.js")
        else->"Готово."
    }}
    check(f.space(result).readText("app.js")==v1)
    check(result.status==WorkStatus.FAILED&&f.dispatched.size==size+2&&WorkResultProjection.terminals(result.codingReceipts).single().result.stdout.trim()=="app.js"){
        "prohibited script was dispatched or safe read-only command was blocked"
    }
}

fun main(){
    val home=Files.createTempDirectory("spark-refactor-work").toFile()
    try {
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},RefactorWorkResolver)
        val f=RunFixture(WorkspaceRepository(ctx))
        val checks=listOf("stale run plus explicit resume" to ::staleRun, "exact target" to ::unrelatedRun,
            "explicit write prohibition" to ::forbiddenWrite, "explicit script prohibition" to ::forbiddenRun,
            "manual edit while paused" to ::editWhileStopped, "existing file proof plus explicit re-run" to ::priorSourceRevision,
            "only explicitly selected script" to ::onlyNamedScript, "later authorization plus quoted non-command" to ::quotedAndRevisedIntent,
            "quoted action does not become a completion requirement" to ::quotedReview)
        var failures=0
        for((name,run) in checks){
            try{ run(f);println("PASS $name") }
            catch(e:AssertionError){failures++;println("FAIL $name: ${e.message}")}
            catch(e:IllegalStateException){failures++;println("FAIL $name: ${e.message}")}
        }
        check(failures==0){"$failures of ${checks.size} regressions failed"}
    } finally { home.deleteRecursively() }
}
