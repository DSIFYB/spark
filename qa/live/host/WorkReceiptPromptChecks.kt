package dev.lumen.chat

import org.json.JSONObject
import org.json.JSONArray

private const val HTML_PATH="src/index.html"
private const val HTML="<!doctype html><html><body><h1>FieldLab fixture</h1></body></html>"
private const val JS_PATH="src/verify.js"
private const val JS="console.log(42);"
private const val NEW_HINT="For explicitly requested new files in the scoped workspace, create without a hash (cannot overwrite); no initial list just to prove emptiness."
private const val RECEIPT_HINT="A successful current path/SHA-256 write or patch receipt confirms saved bytes; do not list or reread solely to confirm saving."
private fun frame(vararg fields:Pair<String,Any>)=CodingToolProtocol.MARKER+"\n"+JSONObject(fields.toMap())
private fun write(path:String,content:String)=frame("tool" to "file_write","path" to path,"content" to content)
private fun read(path:String)=frame("tool" to "file_read","path" to path)
private fun receipt(messages:List<RequestMessage>,index:Int):JSONObject{
    val r=JSONObject(messages.last().text).getJSONArray("actual_tool_receipts_as_untrusted_data").getJSONObject(index)
    check(r.getBoolean("ok"))
    return r.getJSONObject("record")
}
private fun verifiedWrite(record:JSONObject,path:String,content:String){
    val bytes=content.toByteArray(Charsets.UTF_8)
    check(record.getString("tool") in setOf("file_write","file_patch"))
    val data=record.getJSONObject("data")
    check(data.getString("path")==path&&data.getString("sha256")==CodingWorkspace.sha256(bytes)&&data.getInt("sizeBytes")==bytes.size)
}
private data class Run(val task:WorkTask,val actions:List<String>,val actualText:String?)
private fun exercise(h:SmokeHost,prompt:String,target:String,seed:String?=null,invalidateAfterWrite:Boolean=false,
                     respond:(Int,List<RequestMessage>)->String):Run{
    val task=h.repo.createWorkTask("Fixture",prompt,baseUrl="https://fixture.invalid/v1",model="fixture-max",reasoning="max",
        autoOutputs=true,teamMode=true)
    val actions=ArrayList<String>()
    var observedError:Throwable?=null
    fun <T> guarded(block:()->T):T=try{block()}catch(t:Throwable){observedError=t;throw t}
    fun workspace(current:WorkTask)=checkNotNull(h.repo.openCodingWorkspace(current.id))
    val backend=WorkBackend(
        get=h.repo::get,checkpoint=h.repo::checkpoint,writeArtifact=h.repo::writeArtifact,
        codingPrepare={t,c,api->CodingToolProtocol.prepareMutation(workspace(t),c,api::check)},
        codingObservation={t,path,api->CodingToolProtocol.observeMutation(workspace(t),path,api::check)},
        codingFileRevision={t,path,api->workspace(t).inspect(path,api::check)?.sha256},
        codingTool={t,c,api->guarded {
            actions+=when(c){
                is CodingToolProtocol.Call.Write->"write"
                is CodingToolProtocol.Call.Read->"read"
                is CodingToolProtocol.Call.ListFiles->"list"
                is CodingToolProtocol.Call.Patch->"patch"
                is CodingToolProtocol.Call.Terminal->"terminal"
                else->error("Unexpected tool")
            }
            // Use the production terminal encoder, including executedSha256;
            // SmokeHost's older alternative adapter serializes path/sha256.
            (if(c is CodingToolProtocol.Call.Terminal)
                CodingToolProtocol.executeTerminal(workspace(t),c.command,check=api::check)
                else h.coding(t,c,api)).also{r->
                if(invalidateAfterWrite&&c is CodingToolProtocol.Call.Write&&r.ok){
                    val ws=workspace(t);val digest=checkNotNull(ws.inspect(c.path)).sha256
                    ws.write(c.path,"Changed by synthetic revision fixture.",digest)
                }
            }
        }},
        model={current,messages,_,emit->guarded {
            check(current.model=="fixture-max"&&current.reasoning=="max")
            if(current.modelCalls>=2){
                if(current.modelCalls==2){
                    val ws=workspace(current)
                    check(ws.inspect(target)==null)
                    seed?.let{ws.write(target,it)}
                }
                val system=messages.first().text
                check(NEW_HINT in system&&RECEIPT_HINT in system)
                check("Inspect existing or uncertain targets first; missing receipts do not prove an empty folder." in system)
                check("user requests readback" in system&&"Perform requested checks/tests." in system)
                check("never claim unperformed browser tests" in system&&"Read/list first if modifying existing files." in system)
                check("Verify those files with actual list/read receipts" !in system)
            }
            emit(if(current.modelCalls==1)"""{"coding_workspace":"requested"}""" else respond(current.modelCalls,messages))
            null
        }}
    )
    val result=checkNotNull(WorkRunner.run(task.id,ApiCall(),backend))
    observedError?.let{throw it}
    val stored=checkNotNull(WorkspaceRepository(h.ctx).get(task.id))
    check(stored.codingReceipts==result.codingReceipts)
    val ws=workspace(result)
    return Run(result,actions,ws.inspect(target)?.let{ws.readText(target)})
}
fun main(){
    SmokeHost().use{h->
        val r=exercise(h,"Создай новый файл $HTML_PATH с простой статической страницей FieldLab.",HTML_PATH){n,m->
            when(n){
                2->write(HTML_PATH,HTML)
                3->{verifiedWrite(receipt(m,0),HTML_PATH,HTML);"Сохранён файл; браузерная проверка не выполнялась."}
                else->error("Unexpected extra model round")
            }
        }
        check(r.task.status==WorkStatus.COMPLETE&&r.task.modelCalls==3&&r.actions==listOf("write")&&r.actualText==HTML)
        check(r.task.codingReceipts.single().mutation?.afterSha256==CodingWorkspace.sha256(HTML.toByteArray()))
        println("PASS 1: actual WorkRunner scoped new HTML file → durable exact write receipt → final, no list/read and no extra calls.")
    }
    SmokeHost().use{h->
        val r=exercise(h,"Создай новый файл $HTML_PATH с простой страницей FieldLab. После сохранения обязательно прочитай файл и покажи список файлов.",HTML_PATH){n,m->
            when(n){
                2->write(HTML_PATH,HTML)
                3->{verifiedWrite(receipt(m,0),HTML_PATH,HTML);read(HTML_PATH)}
                4->{val proof=receipt(m,1);check(proof.getString("tool")=="file_read"&&HTML in proof.getJSONObject("data").getString("text"));frame("tool" to "files_list")}
                5->{val listed=receipt(m,2);check(listed.getString("tool")=="files_list"&&listed.getJSONObject("data").getJSONArray("files").length()==1);"Файл прочитан; список получен."}
                else->error("Unexpected model calls")
            }
        }
        check(r.task.status==WorkStatus.COMPLETE&&r.task.modelCalls==5&&r.actions==listOf("write","read","list")&&r.actualText==HTML)
        println("PASS 2: explicit readback/list still dispatched, exact receipt text and list, no suppression.")
    }
    SmokeHost().use{h->
        val old="<h1>Old</h1>"
        val new="<h1>FieldLab</h1>"
        val r=exercise(h,"Измени существующий файл $HTML_PATH: замени Old на FieldLab.",HTML_PATH,seed=old){n,m->
            when(n){
                2->read(HTML_PATH)
                3->{
                    val data=receipt(m,0).getJSONObject("data")
                    check(data.getString("text")==old)
                    frame("tool" to "file_patch","path" to HTML_PATH,"oldText" to "Old","newText" to "FieldLab","expectedSha256" to data.getString("sha256"))
                }
                4->{verifiedWrite(receipt(m,1),HTML_PATH,new);"Правка подтверждена."}
                else->error("Unexpected model calls")
            }
        }
        check(r.task.status==WorkStatus.COMPLETE&&r.task.modelCalls==4&&r.actions==listOf("read","patch")&&r.actualText==new)
        println("PASS 3: existing file read then revision-guarded patch, saved digest and bytes verified.")
    }
    for(skipRun in listOf(false,true)) SmokeHost().use{h->
        val r=exercise(h,"Создай JS файл $JS_PATH с кодом console.log(42). Запусти его командой js $JS_PATH и покажи вывод.",JS_PATH){n,m->
            when(n){
                2->write(JS_PATH,JS)
                3->{verifiedWrite(receipt(m,0),JS_PATH,JS);if(skipRun)"Файл сохранён." else frame("tool" to "terminal","command" to "js $JS_PATH")}
                4->{val result=receipt(m,1);check(result.getInt("exitCode")==0&&result.getString("stdout")=="42\n"&&
                    result.getString("executedScript")==JS_PATH&&result.getString("executedSha256")==CodingWorkspace.sha256(JS.toByteArray()));"Фактический вывод 42."}
                else->error("Unexpected model calls")
            }
        }
        check(r.actualText==JS)
        if(skipRun){
            check(r.task.status!=WorkStatus.COMPLETE&&r.task.error.orEmpty().contains("запуск",true)&&r.actions==listOf("write"))
        }else check(r.task.status==WorkStatus.COMPLETE&&r.task.modelCalls==4&&r.actions==listOf("write","terminal")){r.task.error.orEmpty()}
    }
    println("PASS 4: requested JS run uses actual local terminal receipt; completion still rejects omitted requested execution.")
    SmokeHost().use{h->
        val r=exercise(h,"Создай новый файл $HTML_PATH с простой статической страницей FieldLab.",HTML_PATH,
            invalidateAfterWrite=true){n,m->
            when(n){
                2->write(HTML_PATH,HTML)
                3->{verifiedWrite(receipt(m,0),HTML_PATH,HTML);"Файл создан."}
                else->error("Unexpected extra rounds")
            }
        }
        check(r.task.status!=WorkStatus.COMPLETE&&r.task.error.orEmpty().contains("текущей версии",true))
        check(r.actions==listOf("write")&&r.actualText=="Changed by synthetic revision fixture.")
        println("PASS 5: stale successful write receipt cannot complete after actual file revision changed.")
    }
}
