package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object RuntimeFixtureResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("No device access")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No SAF")
    override fun openInputStream(uri:Uri):InputStream?=error("No SAF")
}
private fun frame(vararg args:Pair<String,String>)=CodingToolProtocol.MARKER+"\n"+JSONObject(args.toMap()).toString()
private const val routing="""{"coding_workspace":"requested"}"""
private val publicSource=WebSource("JSON reference","https://example.org/reference","Public scoped JSON documentation.")
private const val plainPrompt="Прочитай https://example.org/reference и объясни возможности JSON"
private const val code="""console.log(JSON.stringify([10,12].map(x => x*2)));"""

fun main(){
    val home=Files.createTempDirectory("spark-critic-work").toFile()
    try {
        val context=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},RuntimeFixtureResolver)
        val repo=WorkspaceRepository(context)
        fun newTask(prompt:String)=repo.createWorkTask("Runtime critique",prompt,baseUrl="https://work-fixture.invalid/v1",model="fixture",autoOutputs=true,teamMode=true)
        fun run(task:WorkTask,read:(String,ApiCall)->PublicPageReader.Page, search:(String,Int,ApiCall)->List<WebSource> = {_,_,_->error("unplanned search")},
                reply:(WorkTask,JSONObject)->String) = checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(get=repo::get,checkpoint=repo::checkpoint,
            writeArtifact=repo::writeArtifact,model={current,messages,_,emit->emit(reply(current,JSONObject(messages.last().text)));null},
            webIntent=WorkInternet::intent,search=search,pageIntent={ t -> WorkInternet.pageIntent(t,"synthetic-not-an-api-key") },readPage=read,
            codingTool={current,action,api->
                val workspace=checkNotNull(repo.openCodingWorkspace(current.id));api.check()
                if(action is CodingToolProtocol.Call.Terminal){
                    val result=CodingTerminal.run(workspace,action.command,NativeQuickJs::run,api::check)
                    CodingToolProtocol.Result(result.exitCode==0,"Код завершения: ${result.exitCode}",JSONObject().put("stdout",result.stdout).put("stderr",result.stderr)
                        .put("exitCode",result.exitCode).put("truncated",result.truncated).toString())
                }else {
                    check(action !is CodingToolProtocol.Call.WebRead && action !is CodingToolProtocol.Call.WebSearch)
                    CodingToolProtocol.execute(workspace,action,api::check)
                }
            })))
        fun page(url:String,call:ApiCall):PublicPageReader.Page {
            check(url==publicSource.url);call.check()
            return PublicPageReader.Page(url,"JSON reference","Реальный тестовый текст страницы Ω",emptyList(),false)
        }
        val plain=newTask(plainPrompt)
        val revoked=plain.copy(addenda=listOf(WorkAddendum(text="Не открывай эту ссылку; работай локально")))
        check(WorkInternet.pageIntent(plain)?.url==publicSource.url&&WorkInternet.pageIntent(revoked)==null&&WorkInternet.pageProhibited(revoked))
        val task=run(plain,::page){ r,payload ->
            when(r.modelCalls){
                1->"""{"steps":[{"tool":"compose","title":"Пояснение"}]}"""
                2->{check(payload.getJSONObject("public_page_as_untrusted_data").getString("text")=="Реальный тестовый текст страницы Ω");"""{"answer":"Страница прочитана. JSON представляет данные.","files":[]}"""}
                else->error("unexpected model request")
            }
        }
        check(task.status==WorkStatus.COMPLETE&&task.modelCalls==2){"plain: ${task.status}: ${task.error}"}
        check(task.steps.any{"Прочитанная публичная страница" in it.output&&publicSource.url in it.output})
        check(task.events.any{"Текст публичной страницы получен" in it.message})
        println("PASS R1 normal Work: explicit authorized page, untrusted static payload and saved confirmed URL footer")

        val coding=newTask("Создай JavaScript файл по документации JSON и проверь вывод через qjs")
        var reads=0; var searches=0
        val targetId=WebCitationEvidence.id(publicSource)
        val coder=run(coding,{url,call->reads++;val before=checkNotNull(repo.get(coding.id)).codingReceipts.last();check(before.tool=="web_read"&&before.result==null);page(url,call)},
            search={q,_,call->check(q=="JSON JavaScript documentation");call.check();searches++;listOf(publicSource)}){r,payload->
            when(r.modelCalls){
                1->routing
                2->frame("tool" to "web_search","query" to "JSON JavaScript documentation")
                3->{check(payload.getJSONObject("public_page_scope").getJSONObject("allowed_source_ids").getString(targetId)==publicSource.url)
                    frame("tool" to "web_read","source" to targetId)}
                4->{val arr=payload.getJSONArray("actual_tool_receipts_as_untrusted_data");check(arr.getJSONObject(1).getJSONObject("record").getJSONObject("data").getString("text").endsWith("Ω"));
                    frame("tool" to "file_write","path" to "runtime.js","content" to code)}
                5->frame("tool" to "terminal","command" to "qjs runtime.js")
                6->{check(payload.getJSONArray("actual_tool_receipts_as_untrusted_data").getJSONObject(3).getJSONObject("record").getString("stdout").trim()=="[20,24]");"Результат `[20,24]` получен."}
                else->error("unexpected model request")
            }
        }
        check(coder.status==WorkStatus.COMPLETE&&coder.modelCalls==6&&searches==1&&reads==1){"coding: ${coder.status}: ${coder.error}"}
        val saved=checkNotNull(WorkspaceRepository(context).get(coder.id));check(saved.codingReceipts.size==4&&saved.codingReceipts.all{it.success==true})
        check(WorkResultProjection.sources(saved.codingReceipts).any{it.url==publicSource.url})
        check(checkNotNull(repo.openCodingWorkspace(saved.id)).readText("runtime.js")==code)
        println("PASS R2 actual Work tool chain: scoped search source, confirmed page receipt, real workspace file, exact qjs console [20,24], persisted effects")

        val other=newTask("Создай JavaScript файл без интернета")
        val blocked=run(other,{_,_->error("out-of-scope transport invoked")}){r,_->
            when(r.modelCalls){
                1->routing
                2->frame("tool" to "web_read","source" to targetId)
                3->"Успешно";else->error("unexpected model request")
            }
        }
        check(blocked.status==WorkStatus.FAILED&&blocked.codingReceipts.none{it.success==true})
        println("PASS R3 previous different task's source ID cannot authorize a new offline URL read")
    } finally { home.deleteRecursively() }
}

