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
        endpoint:String="https://first.fixture.invalid/v1",model:String="fixture-first",continueExhausted:Boolean=false)=repo.createWorkTask(
        title,title,baseUrl=endpoint,model=model,autoOutputs=true,teamMode=true,continueFromTaskId=prior?.id,continueExhausted=continueExhausted)
    fun action(task:WorkTask,call:CodingToolProtocol.Call,api:ApiCall):CodingToolProtocol.Result {
        val scope=checkNotNull(repo.openCodingWorkspace(task.id))
        return when(call){
            is CodingToolProtocol.Call.Terminal->{
                val result=CodingTerminal.run(scope,call.command,api::check)
                CodingToolProtocol.Result(result.exitCode==0,"internal",
                    JSONObject().put("stdout",result.stdout).put("exitCode",result.exitCode).toString())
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

private fun clockAndCheckpoint()=fixture("clock-checkpoint"){context->
    var now=50L
    val tracker=WorkLiveTracker{now}
    val work=WorkFixture(context)
    val task=work.repo.createWorkTask("Длинная задача","Кратко опиши содержание приложенного материала.",
        files=listOf(WorkInput(id=newLocalId(),name="source.txt",mime="text/plain",text="Текст выбранного документа.")),autoOutputs=true)
    val original=task.files.single()
    val plan=JSONObject().put("steps",JSONArray().put(JSONObject().put("tool","read_document")
        .put("title","Чтение").put("file_id",original.id)).put(JSONObject().put("tool","compose").put("title","Сводка")))
    val failed=work.run(task,progress=tracker){snapshot,msg->
        if(snapshot.steps.isEmpty())plan.toString()
        else{
            val initial=tracker.snapshot()
            check(initial.phase==WorkLivePhase.WAITING&&initial.secondsSinceSignal==null&&initial.stageSeconds==0L)
            now+=360_000L
            check(tracker.snapshot().let{it.elapsedSeconds==360L&&it.stageSeconds==360L&&it.secondsSinceSignal==null})
            tracker.signal(false)
            check(tracker.snapshot().let{it.phase==WorkLivePhase.WAITING&&it.secondsSinceSignal==null})
            now+=7_000L;tracker.signal(true)
            now+=5_000L;tracker.signal(false) // late sibling accepted, no new model data
            check(tracker.snapshot().let{it.phase==WorkLivePhase.RECEIVING&&it.secondsSinceSignal==5L&&it.stageSeconds==372L})
            check(JSONObject(msg.last().text).toString().contains(original.text))
            throw ApiException("Synthetic paused transport",interruption=ApiInterruption.IDLE_TIMEOUT)
        }
    }
    check(failed.status==WorkStatus.INTERRUPTED&&failed.modelCalls==2&&failed.steps.first().status==WorkStepStatus.COMPLETED)
    check(failed.error!!.contains("Готовые этапы сохранены")&&WorkRunner.canResume(failed))
    work.repo=WorkspaceRepository(context)
    var resumedCalls=0
    val after=work.run(checkNotNull(work.repo.get(task.id))){snapshot,msg->
        resumedCalls++
        check(snapshot.steps.first()==failed.steps.first())
        check(JSONObject(msg.last().text).toString().contains(original.text))
        """{"answer":"Проверенная сводка","files":[]}"""
    }
    check(after.status==WorkStatus.COMPLETE&&after.modelCalls==3&&resumedCalls==1&&after.steps.first()==failed.steps.first())
    println("PASS 1 — waiting/headers/data/silence monotonic clock, timeout and explicit resume of the unfinished Work stage only")
}

private fun codingAndResume()=fixture("coding-resume"){context->
    val work=WorkFixture(context)
    val initial=work.coding()
    var mutatingActions=0
    val cut=work.run(initial,coding={request,action,api->
        val r=work.action(request,action,api)
        check(action is CodingToolProtocol.Call.Write&&r.ok&&request.codingReceipts.last().result==null)
        mutatingActions++
        throw IllegalStateException("Simulated shutdown after file commit but before receipt")
    }){snapshot,messages->
        if(!snapshot.codingMode){
            check(messages.first().text.contains("coding_workspace"))
            routing
        }else writeCode()
    }
    check(cut.status==WorkStatus.FAILED&&cut.modelCalls==2&&mutatingActions==1&&cut.codingReceipts.single().result==null)
    work.repo=WorkspaceRepository(context)
    val saved=checkNotNull(work.repo.get(initial.id))
    val directReplay=work.run(saved,coding={_,_,_->error("No replay reaches filesystem")}){_,_->writeCode()}
    check(directReplay.status==WorkStatus.FAILED&&directReplay.modelCalls==3&&directReplay.codingReceipts.single().result==null)
    val result=work.run(directReplay){snapshot,msg->
        val payload=JSONObject(msg.last().text).getJSONArray("actual_tool_receipts_as_untrusted_data")
        check(payload.getJSONObject(0).getJSONObject("record").getString("status")=="unknown_interrupted")
        when(snapshot.modelCalls){
            4->frame("tool" to "file_read","path" to "src/main.js")
            5->frame("tool" to "terminal","command" to "js src/main.js")
            6->{
                check(payload.getJSONObject(2).getJSONObject("record").getString("stdout").trim()=="42")
                frame("tool" to "file_write","path" to "README.md","content" to "# Running the example")
            }
            7->{
                check(payload.getJSONObject(3).getBoolean("ok"))
                "Проверка скрипта вернула 42; README подготовлен."
            }
            else->error("unexpected model replay")
        }
    }
    check(result.status==WorkStatus.COMPLETE&&result.codingReceipts.count{it.success==true}==3&&mutatingActions==1)
    val continued=work.coding("Проверь, что выводит ранее созданный скрипт",result)
    val continuationResult=work.run(continued){snapshot,msg->
        when(snapshot.modelCalls){
            1->routing
            2->frame("tool" to "terminal","command" to "js src/main.js")
            else->{
                check("42" in JSONObject(msg.last().text).getJSONArray("actual_tool_receipts_as_untrusted_data").toString())
                "Файл и проверка сохранились между сообщениями."
            }
        }
    }
    check(continuationResult.status==WorkStatus.COMPLETE)
    val standalone=work.coding("Создай исходник для проверки удаления")
    val standaloneStored=work.run(standalone){snapshot,_->
        when(snapshot.modelCalls){1->routing;2->writeCode();else->"Сохранено в рабочую папку."}
    }
    check(standaloneStored.status==WorkStatus.COMPLETE)
    val distinct=CodingWorkspace(context.noBackupFilesDir,standalone.id)
    check(distinct.list().size==1)
    check(work.repo.deleteWorkConversation(standalone.id)==WorkDeleteResult.DELETED&&distinct.list().isEmpty())
    val linked=CodingWorkspace(context.noBackupFilesDir,initial.id)
    check(linked.list().map{it.path}.toSet()==setOf("src/main.js","README.md"))
    check(work.repo.deleteWorkConversation(initial.id)==WorkDeleteResult.DELETED&&linked.list().isEmpty())
    println("PASS 2 — native Work route, interrupted mutation cannot replay, real read/JavaScript result and two-turn scope; standalone/linked deletions clean files")
}

private fun choicesAndBudget()=fixture("coding-choices"){context->
    val work=WorkFixture(context)
    val task=work.coding("Нужен небольшой скрипт")
    val question=CodingToolProtocol.MARKER+"\n"+JSONObject().put("tool","ask_user")
        .put("question","Какой язык использовать?").put("options",JSONArray(listOf("JavaScript","Kotlin"))).toString()
    val failed=work.run(task,coding={_,_,_->error("A model question is not a tool")}){r,_->
        if(r.codingMode)question else routing
    }
    check(failed.status==WorkStatus.FAILED&&!WorkRunner.canResume(failed)&&failed.codingReceipts.isEmpty())
    work.repo=WorkspaceRepository(context)
    val pending=checkNotNull(work.repo.get(task.id))
    val q=checkNotNull(pending.openQuestion)
    check(work.repo.answerWorkQuestion(task.id,pending.revision-1,q.id,"JavaScript")==null)
    check(work.repo.answerWorkQuestion(task.id,pending.revision,"bogus",q.options.first())==null)
    check(work.repo.answerWorkQuestion(task.id,pending.revision,q.id,"Python")==null)
    val blocked=work.run(pending){_,_->error("Paid call while waiting for choice")}
    check(blocked==pending)
    val answered=checkNotNull(work.repo.answerWorkQuestion(task.id,pending.revision,q.id,q.options.first()))
    check(answered.openQuestion==null&&WorkRunner.canResume(answered))
    check(work.repo.answerWorkQuestion(task.id,answered.revision,q.id,"Kotlin")==null)
    val capped=work.run(answered){snapshot,msg->
        val add=JSONObject(msg.last().text).getJSONArray("user_addenda").getJSONObject(0)
        check(add.getString("user_requirement")=="JavaScript")
        val n=snapshot.modelCalls
        frame("tool" to "terminal","command" to if(n%2==0)"help" else "pwd")
    }
    check(capped.status==WorkStatus.INTERRUPTED&&WorkHistoryState.from(capped)==WorkHistoryState.PAUSED&&
        capped.modelCalls==10&&capped.codingReceipts.size==8&&WorkRunner.canResume(capped))
    val exhausted=work.run(capped){snapshot,_->when(snapshot.modelCalls){
        11->writeCode()
        12->frame("tool" to "terminal","command" to "js src/main.js") // no terminal call can run at this cap
        else->error("unexpected call")
    }}
    check(exhausted.status==WorkStatus.FAILED&&exhausted.modelCalls==12&&!WorkRunner.canResume(exhausted))
    check(exhausted.codingReceipts.last().attempt==11&&exhausted.codingReceipts.last().tool=="file_write")
    check(workCanHaveSuccessor(exhausted))
    fixture("alternate-provider"){other->
        check(context.noBackupFilesDir.copyRecursively(other.noBackupFilesDir,overwrite=true))
        val cross=WorkFixture(other)
        val fresh=cross.coding("Проверь рабочую папку",checkNotNull(cross.repo.get(exhausted.id)),
            endpoint="https://other.fixture.invalid/v1",model="fixture-other")
        check(!fresh.codingMode&&fresh.continuationOfTaskId==null)
        val duplicate=cross.run(fresh){snapshot,msg->
            val payload=JSONObject(msg.last().text)
            check(!payload.has("explicit_continuation_of_unfinished_turn"))
            when(snapshot.modelCalls){
                1->routing
                2->{
                    check(payload.getJSONArray("actual_tool_receipts_as_untrusted_data").length()==0)
                    writeCode() // independent new task: existing file still cannot be blindly overwritten
                }
                3->"Готово."
                else->error("unexpected call")
            }
        }
        check(duplicate.status==WorkStatus.FAILED&&duplicate.codingReceipts.single().success==false)
        check(cross.repo.openCodingWorkspace(fresh.id)!!.readText("src/main.js")=="console.log(42);")
        val deliberate=cross.run(duplicate){snapshot,msg->
            val payload=JSONObject(msg.last().text)
            check(!payload.has("explicit_continuation_of_unfinished_turn"))
            if(snapshot.modelCalls==4)frame("tool" to "terminal","command" to "js src/main.js")
            else{
                check(payload.getJSONArray("actual_tool_receipts_as_untrusted_data").getJSONObject(1)
                    .getJSONObject("record").getString("stdout").trim()=="42")
                "Файл доступен в том же Work."
            }
        }
        check(deliberate.status==WorkStatus.COMPLETE)
    }
    val newest=work.coding("Заверши проверку скрипта",exhausted,continueExhausted=true)
    check(newest.modelCalls==0&&newest.codingMode&&newest.conversationId==exhausted.conversationId)
    val completed=work.run(newest){snapshot,msg->
        val payload=JSONObject(msg.last().text)
        val previous=payload.getJSONObject("explicit_continuation_of_unfinished_turn")
        check(previous.getJSONArray("prior_actual_tool_receipts_as_untrusted_data").length()==9)
        when(snapshot.modelCalls){
            1->frame("tool" to "terminal","command" to "js src/main.js")
            2->{
                check(payload.getJSONArray("actual_tool_receipts_as_untrusted_data").getJSONObject(0)
                    .getJSONObject("record").getString("stdout").trim()=="42")
                "В той же папке проверен уже написанный скрипт."
            }
            else->error("unexpected dispatch")
        }
    }
    check(completed.status==WorkStatus.COMPLETE&&completed.codingReceipts.size==1&&completed.modelCalls==2)
    check(work.repo.get(exhausted.id)==exhausted&&work.repo.listWorkHistory().rows.single().latestTaskId==newest.id)
    println("PASS 3 — persisted choices and stale-button rejection, no paid call while waiting; both caps, explicit fresh turn stays in the same folder, model/provider switch does not expose prior context")
}

private fun toolProtocolRepair()=fixture("coding-protocol-73"){context->
    val work=WorkFixture(context)
    val task=work.coding("моздай js файл который выведет 73 и покажи мне результат")
    var calls=0
    val result=work.run(task,coding={request,action,api->calls++;work.action(request,action,api)}){snapshot,messages->
        val payload=JSONObject(messages.last().text)
        when(snapshot.modelCalls){
            1->routing
            2->{
                check(messages.first().text.contains("{\"tool\":\"terminal\",\"command\":\"js app.js\"}"))
                check(!payload.has("tool_protocol_error"))
                // The old release would stop immediately: unfamiliar field.
                frame("tool" to "file_write","filename" to "app.js","content" to "console.log(73);")
            }
            3->{
                val err=payload.getJSONObject("tool_protocol_error")
                check(!err.getBoolean("executed")&&err.getString("message").contains("path"))
                check(calls==0&&snapshot.codingReceipts.isEmpty())
                // A compatible provider may still wrap the object in a fence.
                CodingToolProtocol.MARKER+"\n```json\n"+JSONObject().put("tool","file_write").put("path","app.js").put("content","console.log(73);")+"\n```"
            }
            4->{
                check(!payload.has("tool_protocol_error")&&calls==1&&snapshot.codingReceipts.single().success==true)
                // Same-line explicit marker is still a complete action, not prose.
                CodingToolProtocol.MARKER+" "+JSONObject().put("tool","terminal").put("command","js app.js")
            }
            5->{
                check(calls==2&&snapshot.codingReceipts.size==2)
                check(payload.getJSONArray("actual_tool_receipts_as_untrusted_data").getJSONObject(1).getJSONObject("record").getString("stdout").trim()=="73")
                "Создал app.js. Проверенный вывод: 73."
            }
            else->error("unexpected request")
        }
    }
    check(result.status==WorkStatus.COMPLETE&&result.modelCalls==5&&calls==2)
    check(work.repo.openCodingWorkspace(task.id)!!.read("app.js").text=="console.log(73);")
    check(result.events.any{it.message.contains("Команда отклонена без выполнения")})
    println("PASS 4 — exact phone request: invalid call corrected, real file created and terminal returns 73; only two actual actions")
}
private fun toolProtocolBounded()=fixture("coding-protocol-rejected"){context->
    val work=WorkFixture(context)
    val task=work.coding("Создай JS файл для проверки")
    val result=work.run(task,coding={_,_,_->error("Invalid action reached filesystem")}){snapshot,msg->
        val p=JSONObject(msg.last().text)
        when(snapshot.modelCalls){
            1->routing
            2->CodingToolProtocol.MARKER+"\n```json\n```"
            3->{check(p.getJSONObject("tool_protocol_error").getInt("repair")==1);CodingToolProtocol.MARKER+"\n{\"tool\":\"files_list\",\"tool\":\"file_write\"}"}
            4->{check(p.getJSONObject("tool_protocol_error").getInt("repair")==2);"prose\n"+frame("tool" to "file_write","path" to "bad.js","content" to "console.log(1)")}
            else->error("unbounded correction loop")
        }
    }
    check(result.status==WorkStatus.FAILED&&result.modelCalls==4&&result.codingReceipts.isEmpty())
    check(work.repo.openCodingWorkspace(task.id)!!.list().isEmpty())
    check(result.error!!.contains("не смогла исправить формат"))
    val falseSuccess=work.coding("Создай файл и запусти")
    val refused=work.run(falseSuccess,coding={_,_,_->error("Invalid action reached filesystem")}){snapshot,_->when(snapshot.modelCalls){
        1->routing
        2->frame("tool" to "file_write","filename" to "app.js","content" to "console.log(73);")
        3->"Создал app.js, вывод 73."
        else->error("unexpected model request")
    }}
    check(refused.status==WorkStatus.FAILED&&refused.codingReceipts.isEmpty()&&refused.error!!.contains("не подтвердила"))
    check(work.repo.openCodingWorkspace(falseSuccess.id)!!.list().isEmpty())
    println("PASS 5 — empty frame/duplicate keys/prose never execute; two bounded corrections and no false success from text")
}
fun main(){clockAndCheckpoint();codingAndResume();choicesAndBudget();toolProtocolRepair();toolProtocolBounded()}
