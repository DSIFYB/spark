package dev.lumen.chat
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
private const val MARK="HOST_DOCX_READBACK_71"
private const val DOCX="application/vnd.openxmlformats-officedocument.wordprocessingml.document"

fun main(args:Array<String>){
    SmokeHost(quickJsWorker=File(args.single())).use{h->
        val user="Создай DOCX и CSV о контрольных значениях."
        val draft=JSONObject().put("kind","files").put("files",JSONArray(listOf(
            JSONObject().put("name","report.docx").put("content","# Заголовок\n\n$MARK\n\n| Показатель | Значение |\n|---|---|\n| Тест | 17 |"),
            JSONObject().put("name","values.csv").put("content","value,number\nTest,17")))).toString()
        val settings=ChatSettings(model="fixture-synthetic",contextTokens=32768,memoryEnabled=false)
        val thread=ChatThread(title="fixture",draft=user)
        val req=GenerationRequest(thread,listOf(ChatMessage("user",user)),thread.title,true,settings,
            ApiConfig("https://fixture.invalid/v1","fixture-key"),null,false,"",modelDirectedTools=true)
        val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
            stream={_,_,_,emit->emit(draft);null},elapsedMillis=System::currentTimeMillis,createArtifact=h::create,
            discardArtifact={ChatArtifact.discard(h.ctx,it)},documentAccess=h.documentBackend))
        val s=checkNotNull(ledger.snapshot(thread.id))
        check(s.failure==null&&s.committed) {s.failure.orEmpty()}
        val fs=s.thread.messages.last().generatedChatArtifacts()
        check(fs.size==2 && fs.map{it.format}.toSet()==setOf("docx","csv"))
        val doc=h.materialize(fs.single{it.format=="docx"})
        h.materialize(fs.single{it.format=="csv"})
        val at=h.imported(doc,DOCX)
        check(MARK in at.text)
        val info=h.documentBackend.describe(at)
        check(info.kind==DocumentUnitKind.DOCX_PARAGRAPH)
        val hit=h.documentBackend.search(at,MARK,1).hits.single()
        check(h.documentBackend.read(at,hit.unit,hit.unit).slices.single().text==MARK)
        println("PASS exact GenerationRunner + actual DOCX/CSV creation + hash/readback; actual importer and local read/search (host parser)")
        val task=h.repo.createWorkTask("Fixture","Создай JS-файл src/runtime.js, запусти его через qjs и покажи вывод",
            baseUrl="https://fixture.invalid/v1",model="fixture-synthetic",autoOutputs=true,teamMode=true)
        fun framed(vararg fields:Pair<String,String>)=CodingToolProtocol.MARKER+"\n"+JSONObject(fields.toMap())
        val result=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(get=h.repo::get,checkpoint=h.repo::checkpoint,
            writeArtifact=h.repo::writeArtifact,codingTool=h::coding,model={current,messages,_,emit->
                emit(when(current.modelCalls){
                    1->"""{"coding_workspace":"requested"}"""
                    2->framed("tool" to "file_write","path" to "src/runtime.js","content" to "console.log([8,2,5].toSorted((a,b)=>a-b).join(', '));")
                    3->framed("tool" to "terminal","command" to "qjs src/runtime.js")
                    4->{
                        val receipts=JSONObject(messages.last().text).getJSONArray("actual_tool_receipts_as_untrusted_data")
                        val actual=receipts.getJSONObject(1).getJSONObject("record")
                        check(actual.getString("stdout")=="2, 5, 8\n"&&actual.getInt("exitCode")==0)
                        "Готово: 2, 5, 8."
                    }
                    else->error("unexpected call")
                });null
            })))
        check(result.status==WorkStatus.COMPLETE && result.codingReceipts.count{it.success==true}==2) { result.error.orEmpty() }
        val actual=h.repo.openCodingWorkspace(task.id)!!.readText("src/runtime.js")
        check("toSorted" in actual && WorkspaceRepository(h.ctx).get(task.id)!!.codingReceipts==result.codingReceipts)
        check(h.qjs("while(true){}").exitCode==124)
        check(h.qjs("console.log(42)").stdout=="42\n")
        println("PASS exact WorkRunner writes/persists file, actual host QuickJS sandbox core returns verified output; timeout recovery")
    }
}
