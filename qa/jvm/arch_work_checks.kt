package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object WorkArchResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("Only app-private workspace")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No SAF")
    override fun openInputStream(uri:Uri):InputStream?=error("No SAF")
}
private fun packet(tool:String,vararg fields:Pair<String,String>)=
    CodingToolProtocol.MARKER+"\n"+JSONObject(fields.toMap()).put("tool",tool).toString()
private fun write(path:String,text:String,sha:String?=null)=if(sha==null)packet("file_write","path" to path,"content" to text)
    else packet("file_write","path" to path,"content" to text,"expectedSha256" to sha)
private fun patch(path:String,from:String,to:String,sha:String)=
    packet("file_patch","path" to path,"oldText" to from,"newText" to to,"expectedSha256" to sha)
private fun terminal(cmd:String)=packet("terminal","command" to cmd)
private const val routing="""{"coding_workspace":"requested"}"""
private const val v1="console.log(71);"
private const val v2="console.log(82);"

private class WorkArch(val context:Context){
    var repo=WorkspaceRepository(context)
    val actions=mutableListOf<CodingToolProtocol.Call>()
    var observations=0
    fun reopen(){repo=WorkspaceRepository(context)}
    fun task(prompt:String,previous:WorkTask?=null,extend:Boolean=false,provider:String="https://fixture.invalid/v1")=
        repo.createWorkTask(prompt.take(80),prompt,baseUrl=provider,model="fixture",autoOutputs=true,teamMode=true,
            continueFromTaskId=previous?.id,continueExhausted=extend)
    fun space(t:WorkTask)=checkNotNull(repo.openCodingWorkspace(t.id))
    fun run(t:WorkTask,fault:String?=null,observationsAvailable:Boolean=true,reply:(WorkTask,List<RequestMessage>)->String)=checkNotNull(
        WorkRunner.run(t.id,ApiCall(),WorkBackend(get=repo::get,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
            model={snapshot,messages,_,delta->delta(reply(snapshot,messages));null},
            codingTool={snapshot,call,api->
                actions.add(call)
                if(fault=="before"&&call is CodingToolProtocol.Call.Patch)throw IllegalStateException("before file commit")
                val result=if(call is CodingToolProtocol.Call.Terminal)CodingToolProtocol.executeTerminal(space(snapshot),call.command,check=api::check)
                    else CodingToolProtocol.execute(space(snapshot),call,api::check)
                if(fault=="after"&&call is CodingToolProtocol.Call.Patch&&result.ok)throw IllegalStateException("after file commit, before receipt")
                result
            },
            codingFileRevision={snapshot,path,api->
                try{space(snapshot).inspect(path,api::check)?.sha256}catch(_:CodingWorkspaceException){null}
            },
            codingPrepare={snapshot,call,api->CodingToolProtocol.prepareMutation(space(snapshot),call,api::check)},
            codingObservation={snapshot,path,api->
                observations++
                if(observationsAvailable)CodingToolProtocol.observeMutation(space(snapshot),path,api::check)else WorkCodingJournal.Observation.Unavailable
            })))
    fun startPatch(fault:String):WorkTask{
        val task=task("Исправь app.js")
        return run(task,fault){s,_->when(s.modelCalls){
            1->routing
            2->{space(s).write("app.js",v1);space(s).write("other.txt","another file");packet("file_read","path" to "app.js")}
            3->patch("app.js","71","82",space(s).inspect("app.js")!!.sha256)
            else->error("unexpected call")
        }}
    }
    fun exhausted(prompt:String="Создай файл app.js и запусти app.js",created:Boolean=false):WorkTask {
        var current=task(prompt)
        repeat(2){
            current=run(current){s,_->
                if(!s.codingMode)routing else if(created&&s.modelCalls==2)write("app.js",v1) else packet("files_list")
            }
        }
        check(workExhaustedCodingTask(current))
        return current
    }
    fun restoreAsLegacy(task:WorkTask):WorkTask{
        val file=File(context.noBackupFilesDir,"spark_workspace_v1/tasks/${task.id}.json")
        val raw=JSONObject(file.readText())
        raw.remove("continuationOfTaskId");raw.remove("continuationFormat")
        file.writeText(raw.toString());reopen()
        return checkNotNull(repo.get(task.id))
    }
}
private fun committedPatch(f:WorkArch){
    val first=f.startPatch("after")
    val intent=checkNotNull(first.codingReceipts.last().mutation)
    check(first.status==WorkStatus.FAILED&&first.codingReceipts.last().success==null)
    check(intent.path=="app.js"&&intent.beforeSha256==CodingWorkspace.sha256(v1.toByteArray())&&intent.afterSha256==CodingWorkspace.sha256(v2.toByteArray()))
    check(f.space(first).readText("app.js")==v2)
    f.reopen();val persisted=checkNotNull(f.repo.get(first.id))
    check(persisted.codingReceipts.last().mutation==intent)
    val count=f.actions.size
    var replies=0
    val final=f.run(persisted){s,m->
        replies++
        check(s.modelCalls==4)
        val recovered=JSONObject(m.last().text).getJSONArray("actual_tool_receipts_as_untrusted_data").getJSONObject(1)
        check(recovered.getBoolean("ok")&&recovered.getJSONObject("record").getString("recovery")=="verified_current")
        "Текущая версия правки подтверждена."
    }
    check(final.status==WorkStatus.COMPLETE&&replies==1&&f.actions.size==count&&f.observations==1)
    f.reopen();check(f.repo.get(final.id)!!.codingReceipts==final.codingReceipts)
}
private fun precommitRetry(f:WorkArch){
    val first=f.startPatch("before")
    check(f.space(first).readText("app.js")==v1&&first.codingReceipts.last().success==null)
    val count=f.actions.size
    f.reopen()
    val result=f.run(checkNotNull(f.repo.get(first.id))){s,m->when(s.modelCalls){
        4->{
            val row=JSONObject(m.last().text).getJSONArray("actual_tool_receipts_as_untrusted_data").getJSONObject(1)
            check(!row.getBoolean("ok")&&row.getJSONObject("record").getString("recovery")=="preimage_current")
            patch("app.js","71","82",f.space(s).inspect("app.js")!!.sha256)
        }
        5->"Правка выполнена."
        else->error("unexpected paid replay")
    }}
    check(result.status==WorkStatus.COMPLETE&&f.actions.size==count+1&&f.space(result).readText("app.js")==v2)
    check(result.codingReceipts[1].success==false&&result.codingReceipts[2].success==true)
}
private fun conflictRequiresTarget(f:WorkArch){
    val first=f.startPatch("after")
    val ws=f.space(first);val v3="console.log(93);"
    ws.write("app.js",v3,ws.inspect("app.js")!!.sha256)
    val count=f.actions.size
    val denied=f.run(first){s,_->when(s.modelCalls){
        4->packet("file_read","path" to "other.txt")
        5->patch("app.js","93","94",ws.inspect("app.js")!!.sha256)
        else->error("unexpected call")
    }}
    check(denied.status==WorkStatus.FAILED&&f.actions.size==count+1&&ws.readText("app.js")==v3)
    check(JSONObject(denied.codingReceipts[1].result!!).getString("recovery")=="revision_conflict")
    val repaired=f.run(denied){s,_->when(s.modelCalls){
        6->packet("file_read","path" to "app.js")
        7->patch("app.js","93","94",ws.inspect("app.js")!!.sha256)
        8->"Правка сохранена."
        else->error("unexpected call")
    }}
    check(repaired.status==WorkStatus.COMPLETE&&ws.readText("app.js")=="console.log(94);")
}
private fun missingTargetCanBeRecreated(f:WorkArch){
    val first=f.startPatch("after")
    val file=File(f.context.noBackupFilesDir,"spark_coding_v1/${first.conversationId}/app.js")
    check(file.delete())
    val amended=checkNotNull(f.repo.appendAddendum(first.id,first.revision,"Создай app.js заново, если файл отсутствует."))
    val result=f.run(amended){s,_->when(s.modelCalls){
        4->packet("file_read","path" to "app.js")
        5->write("app.js",v2)
        6->"Файл восстановлен."
        else->error("unexpected call")
    }}
    check(result.status==WorkStatus.COMPLETE&&f.space(result).readText("app.js")==v2)
    val missing=result.codingReceipts.single{it.tool=="file_read"&&it.success==false}
    check(missing.readTarget=="app.js"&&JSONObject(missing.result!!).getString("code")=="not_found")
}

private fun unchangedNoSuccess(f:WorkArch){
    val task=f.task("Измени app.js")
    val count=f.actions.size
    val result=f.run(task){s,_->when(s.modelCalls){
        1->routing
        2->{f.space(s).write("app.js",v1);packet("file_read","path" to "app.js")}
        3->write("app.js",v1,f.space(s).inspect("app.js")!!.sha256)
        4->"Готово."
        else->error("unexpected call")
    }}
    check(result.status==WorkStatus.FAILED&&f.actions.size==count+1)
    check(result.codingReceipts.last().success==false&&JSONObject(result.codingReceipts.last().result!!).getString("code")=="unchanged")
}
private fun independentSuccessor(f:WorkArch){
    val old=f.exhausted("Создай файл app.js и запусти app.js. private-old-sentinel",created=true)
    val next=f.task("Расскажи о клетке",old)
    check(!next.codingMode&&next.continuationOfTaskId==null&&next.conversationId==old.conversationId)
    f.reopen()
    val result=f.run(checkNotNull(f.repo.get(next.id))){s,m->
        check(m.none{it.text.contains("private-old-sentinel")||it.text.contains("explicit_continuation_of_unfinished_turn")})
        when(s.modelCalls){1->"""{"steps":[{"tool":"compose","title":"Описание клетки"}]}"""
            2->"""{"answer":"Клетка — единица живого.","files":[]}"""
            else->error("unexpected call")}
    }
    check(result.status==WorkStatus.COMPLETE&&f.repo.get(old.id)==old&&f.space(old).readText("app.js")==v1)
}
private fun explicitCompletion(f:WorkArch){
    val old=f.exhausted(created=true)
    check(runCatching{f.task("Продолжи",old,extend=true,provider="https://other.invalid/v1")}.isFailure)
    val next=f.task("Продолжи",old,extend=true)
    f.reopen();val persisted=checkNotNull(f.repo.get(next.id))
    check(persisted.continuationOfTaskId==old.id&&persisted.codingMode)
    val missing=f.run(persisted){_,m->
        check(JSONObject(m.last().text).has("explicit_continuation_of_unfinished_turn"))
        "Готово."
    }
    check(missing.status==WorkStatus.FAILED&&missing.error?.contains("запуск JavaScript")==true)
    val complete=f.run(missing){s,_->when(s.modelCalls){2->terminal("js app.js");3->"Вывод 71.";else->error("unexpected call")}}
    check(complete.status==WorkStatus.COMPLETE&&f.repo.get(old.id)==old)
    check(WorkResultProjection.terminals(complete.codingReceipts).last().result.stdout.trim()=="71")
}
private fun bareContinuation(f:WorkArch){
    val old=f.exhausted()
    val next=f.task("Продолжи",old,true)
    val result=f.run(next){_,_->"Готово."}
    check(result.status==WorkStatus.FAILED&&result.error?.contains("запись или правка")==true)
}
private fun recoveredAcrossExhaustedTurn(f:WorkArch){
    val task=f.task("Исправь app.js")
    val paused=f.run(task){s,_->when(s.modelCalls){
        1->routing
        2->{f.space(s).write("app.js",v1);packet("file_read","path" to "app.js")}
        else->packet("files_list")
    }}
    check(paused.modelCalls==8)
    val unknown=f.run(paused,"after"){s,_->when(s.modelCalls){
        9,10->packet("files_list")
        11->patch("app.js","71","82",f.space(s).inspect("app.js")!!.sha256)
        else->error("unexpected call")
    }}
    check(unknown.modelCalls==11&&unknown.codingReceipts.last().success==null&&f.space(unknown).readText("app.js")==v2)
    val exhausted=f.run(unknown,observationsAvailable=false){s,_->check(s.modelCalls==12);"Готово."}
    check(workExhaustedCodingTask(exhausted)&&exhausted.codingReceipts.last().success==null)
    f.reopen()
    val next=f.task("Продолжи",checkNotNull(f.repo.get(exhausted.id)),true)
    val count=f.actions.size
    val final=f.run(next){s,m->
        check(s.modelCalls==1)
        val rows=JSONObject(m.last().text).getJSONObject("explicit_continuation_of_unfinished_turn")
            .getJSONArray("prior_actual_tool_receipts_as_untrusted_data")
        check(rows.getJSONObject(rows.length()-1).getJSONObject("record").getString("recovery")=="verified_current")
        "Текущая версия правки подтверждена."
    }
    check(final.status==WorkStatus.COMPLETE&&f.actions.size==count)
    val previous=checkNotNull(f.repo.get(exhausted.id))
    check(previous.status==exhausted.status&&previous.modelCalls==12&&previous.codingReceipts.last().success==true)
    check(f.space(final).readText("app.js")==v2)
}

private fun preservedProhibition(f:WorkArch){
    val old=f.exhausted("Создай app.js без запуска",created=true)
    val next=f.task("Продолжи",old,true)
    val count=f.actions.size
    val result=f.run(next){_,_->terminal("js app.js")}
    check(result.status==WorkStatus.FAILED&&result.error?.contains("запрещён запуск")==true&&f.actions.size==count)
}
private fun legacyAmbiguity(f:WorkArch){
    val old=f.exhausted("Создай app.js без запуска",created=true)
    val child=f.task("Продолжи",old,true)
    val legacy=f.restoreAsLegacy(child)
    check(legacy.continuationFormat==0&&legacy.continuationOfTaskId==null)
    val count=f.actions.size
    val result=f.run(legacy){_,_->error("Ambiguous legacy record must not dispatch model")}
    check(workLegacyContinuationRejected(result)&&!WorkRunner.canResume(result)&&result.modelCalls==0&&f.actions.size==count)
    val next=f.task("Новая независимая задача",result)
    check(next.conversationId==old.conversationId&&!next.codingMode)
}
private fun typedInstructionRevision(f:WorkArch){
    val task=f.task("Создай файл app.js")
    val first=f.run(task){s,_->when(s.modelCalls){1->routing;2->write("app.js",v1)
        3->throw ApiException("Synthetic pause",interruption=ApiInterruption.IDLE_TIMEOUT);else->error("unexpected call")}}
    val amended=checkNotNull(f.repo.appendAddendum(first.id,first.revision,"Измени app.js"))
    check(amended.codingReceipts.single().afterAddenda==0)
    val result=f.run(amended){s,_->when(s.modelCalls){4->write("app.js",v2,f.space(s).inspect("app.js")!!.sha256)
        5->"Правка сохранена";else->error("unexpected call")}}
    check(result.status==WorkStatus.COMPLETE&&result.codingReceipts.last().afterAddenda==1)
    check(WorkCodingPolicy.completionIssue(result.copy(events=emptyList()),100,{path->f.space(result).inspect(path)?.sha256})==null)
}
fun main(){
    val tests=listOf("committed patch reconciled with no replay" to ::committedPatch,"precommit retry after explicit resume" to ::precommitRetry,
        "conflict requires exact target" to ::conflictRequiresTarget,"exact missing-path inspection permits recreation" to ::missingTargetCanBeRecreated,"identical overwrite does not count" to ::unchangedNoSuccess,
        "independent successor/private context" to ::independentSuccessor,"explicit persisted continuation and execution" to ::explicitCompletion,
        "bare continuation rejects stale success" to ::bareContinuation,"unknown patch recovered across exhausted explicit continuation" to ::recoveredAcrossExhaustedTurn,"inherited prohibition held" to ::preservedProhibition,
        "ambiguous legacy scope blocked before model" to ::legacyAmbiguity,"typed amendment evidence survives event pruning" to ::typedInstructionRevision)
    var failures=0
    for((name,test) in tests){
        val home=Files.createTempDirectory("spark-arch-work").toFile()
        try{
            val f=WorkArch(Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},WorkArchResolver))
            test(f);println("PASS $name")
        }catch(e:Exception){failures++;println("FAIL $name: ${e.message}");e.printStackTrace()}
        finally{home.deleteRecursively()}
    }
    check(failures==0){"$failures of ${tests.size} regressions failed"}
}
