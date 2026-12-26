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

private object CodingTestResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("Only app-private coding files allowed")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No SAF")
    override fun openInputStream(uri:Uri):InputStream?=error("No SAF")
}
private fun frame(vararg args:Pair<String,String>)=CodingToolProtocol.MARKER+"\n"+JSONObject(args.toMap()).toString()
private fun writeCode()=frame("tool" to "file_write","path" to "src/main.js","content" to "console.log(42);")
private const val routing="""{"coding_workspace":"requested"}"""
private fun fixture(name:String, run:(Context)->Unit){
    val home=Files.createTempDirectory("spark-$name").toFile()
    try{run(Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},CodingTestResolver))}
    finally{home.deleteRecursively()}
}

private class WorkFixture(context:Context){
    var repo=WorkspaceRepository(context)
    fun coding(title:String="Создай файл src/main.js и README.md, затем проверь вывод",prior:WorkTask?=null,
        endpoint:String="https://first.fixture.invalid/v1",model:String="fixture-first")=repo.createWorkTask(
        title,title,baseUrl=endpoint,model=model,autoOutputs=true,teamMode=true,continueFromTaskId=prior?.id)
    fun action(task:WorkTask,call:CodingToolProtocol.Call,api:ApiCall):CodingToolProtocol.Result {
        val scope=checkNotNull(repo.openCodingWorkspace(task.id))
        return when(call){
            is CodingToolProtocol.Call.Terminal->{
                val result=CodingTerminal.run(scope,call.command,NativeQuickJs::run,api::check)
                CodingToolProtocol.Result(result.exitCode==0,"internal",
                    JSONObject().put("stdout",result.stdout).put("stderr",result.stderr).put("exitCode",result.exitCode).put("truncated",result.truncated).toString())
            }
            else->CodingToolProtocol.execute(scope,call,api::check)
        }
    }
    fun run(
        task:WorkTask,serviceCoding:Boolean=true,progress:WorkLiveTracker?=null,
        coding:(WorkTask,CodingToolProtocol.Call,ApiCall)->CodingToolProtocol.Result=::action,
        response:(WorkTask,List<RequestMessage>)->String
    )=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(
        get=repo::get,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
        model={current,msg,_,emit->emit(response(current,msg));null},
        beginProgress={phase,step->progress?.begin(phase,step)},
        codingTool=if(serviceCoding)coding else null)))
}


fun main()=fixture("native-quickjs-model-route"){context ->
    val work = WorkFixture(context)
    val task = work.coding("Создай JS-файл src/runtime.js, запусти его через qjs и покажи вывод")
    val result = work.run(task) { snap, messages ->
        when(snap.modelCalls) {
            1 -> routing
            2 -> {
                check(messages.first().text.contains("qjs path.js"))
                frame("tool" to "file_write", "path" to "src/runtime.js", "content" to
                    "const x = [8,2,5]; console.log(x.toSorted((a,b)=>a-b).join(', '));")
            }
            3 -> frame("tool" to "terminal", "command" to "qjs src/runtime.js")
            4 -> {
                val receipts = JSONObject(messages.last().text).getJSONArray("actual_tool_receipts_as_untrusted_data")
                val r = receipts.getJSONObject(1)
                check(r.getBoolean("ok"))
                val ran = r.getJSONObject("record")
                check(ran.getString("stdout") == "2, 5, 8\n" && ran.getInt("exitCode") == 0)
                "Файл создан. Фактический результат: 2, 5, 8."
            }
            else -> error("Unexpected model request")
        }
    }
    check(result.status == WorkStatus.COMPLETE && result.codingReceipts.count { it.success == true } == 2) { result }
    check(work.repo.openCodingWorkspace(task.id)!!.readText("src/runtime.js").contains("toSorted"))
    val reopened = WorkspaceRepository(context).get(task.id)!!
    check(reopened.codingReceipts == result.codingReceipts)
    println("PASS: real WorkRunner + synthetic provider route, verified write -> qjs through JNI -> exact tool receipt returned to model -> persisted and restored")
}
