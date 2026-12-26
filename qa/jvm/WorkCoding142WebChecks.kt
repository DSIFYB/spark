package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object Resolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("No device access")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No SAF")
    override fun openInputStream(uri:Uri):InputStream?=error("No SAF")
}
private fun frame(vararg args:Pair<String,Any>)=CodingToolProtocol.MARKER+"\n"+JSONObject(args.toMap()).toString()
private const val routing="""{"coding_workspace":"requested"}"""
private val publicSource=WebSource("JavaScript JSON reference","https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/JSON","The JSON namespace object contains static methods.")
private fun withRepo(block:(WorkspaceRepository,Context)->Unit){
    val tmp=Files.createTempDirectory("spark-coding-web").toFile()
    try{val context=Context(File(tmp,"nb").apply{mkdirs()},File(tmp,"cache").apply{mkdirs()},Resolver)
        block(WorkspaceRepository(context),context)
    }finally{tmp.deleteRecursively()}
}
private fun WorkspaceRepository.newTask(prompt:String,files:List<WorkInput> = emptyList())=createWorkTask(
    "Coding web fixture",prompt,files=files,baseUrl="https://fixture.invalid/v1",model="fixture",autoOutputs=true,teamMode=true,
    webSearchProvider=WebSearchProvider.TAVILY)
private fun WorkspaceRepository.run(task:WorkTask,search:(String,Int,ApiCall)->List<WebSource>,reply:(WorkTask,List<RequestMessage>)->String):WorkTask =
    checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(get=::get,checkpoint=::checkpoint,writeArtifact=::writeArtifact,
        model={current,msg,_,emit->emit(reply(current,msg));null},webIntent=WorkInternet::intent,search=search,
        codingTool={current,action,api->
            // No search is ever routed through the local file or terminal capability.
            check(action !is CodingToolProtocol.Call.WebSearch)
            val space=checkNotNull(openCodingWorkspace(current.id))
            if(action is CodingToolProtocol.Call.Terminal){
                val result=CodingTerminal.run(space,action.command,api::check)
                CodingToolProtocol.Result(result.exitCode==0,"terminal",JSONObject().put("stdout",result.stdout).put("exitCode",result.exitCode).toString())
            }else CodingToolProtocol.execute(space,action,api::check)
        })))
private fun requiredReceipt(record:WorkCodingReceipt):JSONObject {
    check(record.tool=="web_search"&&record.success==true)
    val obj=JSONObject(checkNotNull(record.result));check(obj.getBoolean("ok"))
    return obj.getJSONObject("data")
}

private fun realSearchAndExplicitScope()=withRepo{repo,context->
    // No instruction to search: optional candidate only, chosen by model.
    val task=repo.newTask("Создай js файл и проверь вывод числа 100")
    var calls=0
    val result=repo.run(task,search={q,n,api->
        api.check();calls++
        val reserved=checkNotNull(repo.get(task.id)).codingReceipts.last()
        check(reserved.tool=="web_search"&&reserved.result==null&&reserved.success==null)
        check(q=="JavaScript JSON documentation"&&n==2)
        listOf(publicSource,WebSource("Invalid local source","https://localhost/a","not public"),WebSource("Empty","https://example.org/empty",""))
    }){snapshot,msg->
        val payload=JSONObject(msg.last().text)
        when(snapshot.modelCalls){
            1->{check(calls==0&&WorkInternet.intent(snapshot)?.optional==true);routing}
            2->{check(calls==0&&msg.first().text.contains("\"tool\":\"web_search\""));check(!payload.getJSONObject("public_search_scope").getBoolean("required"))
                frame("tool" to "web_search","query" to "JavaScript JSON documentation","maxResults" to 2)}
            3->{check(calls==1&&payload.getJSONObject("public_search_scope").getBoolean("confirmed"))
                val evidence=payload.getJSONArray("actual_tool_receipts_as_untrusted_data").getJSONObject(0).getJSONObject("record").getJSONObject("data").getJSONArray("sources")
                check(evidence.length()==1&&evidence.getJSONObject(0).getString("url")==publicSource.url)
                frame("tool" to "file_write","path" to "app.js","content" to "console.log(100);")}
            4->frame("tool" to "terminal","command" to "js app.js")
            5->{check(calls==1&&payload.getJSONArray("actual_tool_receipts_as_untrusted_data").getJSONObject(2).getJSONObject("record").getString("stdout").trim()=="100");"app.js выполнен, вывод 100"}
            else->error("Unplanned model request")
        }
    }
    check(result.status==WorkStatus.COMPLETE&&result.codingReceipts.size==3&&calls==1)
    check(repo.openCodingWorkspace(task.id)!!.read("app.js").text=="console.log(100);")
    val saved=checkNotNull(WorkspaceRepository(context).get(task.id));check(requiredReceipt(saved.codingReceipts.first()).getJSONArray("sources").length()==1)
    // Required search must not disappear merely because the planner selected coding.
    val explicit=repo.newTask("Найди в интернете документацию JavaScript JSON и создай JS файл")
    val failed=repo.run(explicit,{_,_,_->error("No search tool was requested")}){snapshot,msg->
        when(snapshot.modelCalls){
            1->{check(WorkInternet.intent(snapshot)?.optional==false&&msg.first().text.contains("coding_workspace"));routing}
            2->{check(JSONObject(msg.last().text).getJSONObject("public_search_scope").getBoolean("required"));frame("tool" to "file_write","path" to "app.js","content" to "console.log(1);")}
            3->"Готово, поиск не нужен"
            else->error("Unexpected model request")
        }
    }
    check(failed.status==WorkStatus.FAILED&&failed.error!!.contains("Обязательный интернет-поиск")&&repo.openCodingWorkspace(explicit.id)!!.list().size==1)
    var explicitSearch=0
    val resumed=repo.run(failed,{q,n,_->check(q=="JavaScript JSON reference"&&n==5);explicitSearch++;listOf(publicSource)}){snapshot,msg->
        when(snapshot.modelCalls){
            4->frame("tool" to "web_search","query" to "JavaScript JSON reference")
            5->{check(JSONObject(msg.last().text).getJSONObject("public_search_scope").getBoolean("confirmed"));"Файл сохранён, источники получены."}
            else->error("Unexpected resumed request")
        }
    }
    check(resumed.status==WorkStatus.COMPLETE&&explicitSearch==1&&resumed.codingReceipts.size==2)
    println("PASS Work coding search 1 — optional model-directed retrieval through bounded backend, actual validated/durable sources and file+stdout; required public search survives coding route and explicit resume")
}
private fun rejectedQueriesNeverSearch()=withRepo{repo,_->
    val task=repo.newTask("Создай JavaScript файл и ознакомься с документацией JSON")
    val result=repo.run(task,search={_,_,_->error("Unsafe/private query reached search backend")}){snapshot,msg->
        val payload=JSONObject(msg.last().text)
        when(snapshot.modelCalls){
            1->routing
            2->frame("tool" to "file_write","path" to "local.js","content" to "const privateProject='HiddenFixtureCode';")
            3->frame("tool" to "file_read","path" to "local.js")
            4->frame("tool" to "web_search","query" to "JavaScript HiddenFixtureCode documentation")
            5->{val r=payload.getJSONArray("actual_tool_receipts_as_untrusted_data").getJSONObject(2).getJSONObject("record");
                check(!r.getBoolean("ok")&&r.getString("code")=="scope_denied"&&!r.toString().contains("HiddenFixtureCode"))
                frame("tool" to "web_search","query" to "JavaScript owner@example.org")}
            6->{check(payload.getJSONObject("public_search_scope").getInt("remaining_calls")==0);"Файл создан, внешний поиск отклонён."}
            else->error("Hidden retry")
        }
    }
    check(result.status==WorkStatus.COMPLETE&&result.codingReceipts.count{it.tool=="web_search"&&it.success==false}==2)
    val noSearch=repo.newTask("Создай JavaScript файл без интернета")
    val denied=repo.run(noSearch,{_,_,_->error("Forbidden search")}){snapshot,msg->
        when(snapshot.modelCalls){
            1->routing
            2->{check(!msg.first().text.contains("\"tool\":\"web_search\""));frame("tool" to "web_search","query" to "JavaScript JSON")}
            3->"Готово"
            else->error("Unexpected request")
        }
    }
    check(denied.status==WorkStatus.FAILED&&denied.codingReceipts.single().success==false&&repo.openCodingWorkspace(noSearch.id)!!.list().isEmpty())
    val withFile=repo.newTask("Создай JavaScript файл из документа",listOf(WorkInput(newLocalId(),"private.txt","text/plain","secret fixture")))
    check(WorkInternet.intent(withFile)==null)
    val attached=repo.newTask("Найди в интернете документацию JavaScript JSON и создай JS файл",
        listOf(WorkInput(newLocalId(),"private.txt","text/plain","Q7 HiddenFixtureCode")))
    val refused=repo.run(attached,{_,_,_->error("Novel short ID or substring escaped an explicit public scope")}){snapshot,msg->
        when(snapshot.modelCalls){
            1->routing
            2->frame("tool" to "web_search","query" to "JavaScript Q7 documentation")
            3->frame("tool" to "web_search","query" to "JavaScript Fixture documentation")
            4->{val arr=JSONObject(msg.last().text).getJSONArray("actual_tool_receipts_as_untrusted_data")
                check(arr.length()==2&&(0..1).all{arr.getJSONObject(it).getJSONObject("record").getString("code")=="scope_denied"});"Поиск не подтверждён."}
            else->error("Unexpected request")
        }
    }
    check(refused.status==WorkStatus.FAILED&&refused.codingReceipts.count{it.tool=="web_search"&&it.success==false}==2)
    val duplicate=repo.newTask("Создай JavaScript файл с документацией JSON")
    var searches=0
    val blocked=repo.run(duplicate,{_,_,_->searches++;listOf(publicSource)}){snapshot,msg->
        when(snapshot.modelCalls){
            1->routing
            2->frame("tool" to "web_search","query" to "JavaScript JSON docs","maxResults" to 1)
            3->frame("tool" to "web_search","query" to "JavaScript JSON docs","maxResults" to 2)
            4->{check(JSONObject(msg.last().text).getJSONArray("actual_tool_receipts_as_untrusted_data").getJSONObject(1).getJSONObject("record").getString("code")=="duplicate_search");"Создал файл"}
            else->error("Unexpected request")
        }
    }
    check(searches==1&&blocked.status==WorkStatus.FAILED&&blocked.codingReceipts.size==2&&repo.openCodingWorkspace(duplicate.id)!!.list().isEmpty())
    println("PASS Work coding search 2 — private file token, short ID, substring, email and forbidden scope blocked before network; no auto-search/replay, and search-only claim is not coding completion")
}
fun main(){realSearchAndExplicitScope();rejectedQueriesNeverSearch()}
