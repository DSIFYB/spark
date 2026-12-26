package dev.lumen.chat

import android.net.Uri
import java.io.File
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject

private const val MARK="TARGET_LAB07_P061_QUARTZ"

/** Actual independent Work original selection + repository + local reader +
 * runner journal, with only the AI answers controlled. */
fun main(args:Array<String>){
    val dir=File(args[0]);val home=Files.createTempDirectory("spark-work-long-source-critic").toFile()
    try {
        val fixture=CriticDocumentFixture(dir,home)
        val repo=WorkspaceRepository(fixture.context)
        val draft=newLocalId()
        val input=repo.importWorkInput(draft,Uri("content","manual.pdf"),24_000,fixture.importer)
        check(input.original!=null&&input.text.length<=24_000&&MARK !in input.text)
        val prompt="Лабораторная работа 7: прочитай страницу 61 из документа."
        val endpoint="https://work-document-fixture.invalid/v1"
        val task=repo.createWorkTask("Fixture",prompt,files=listOf(input),baseUrl=endpoint,model="fixture",
            autoOutputs=true,sourceDraftId=draft)
        check(repo.openWorkOriginal(task.id,input.id)!!.contentEquals(File(dir,"manual.pdf").readBytes()))
        var calls=0;var reads=0;var inspected=0;var public=0
        val result=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(
            get=repo::get,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
            model={current,messages,_,emit->
                val packet=JSONObject(messages.last().text)
                val wire=messages.joinToString("\n"){it.text}
                check(!wire.contains(checkNotNull(input.original).sha256))
                val response=when(++calls){
                    1->JSONObject().put("steps",JSONArray()
                        .put(JSONObject().put("tool","read_document").put("title","Чтение").put("file_id",input.id))
                        .put(JSONObject().put("tool","compose").put("title","Разбор"))).toString()
                    2->{
                        check(MARK !in wire)
                        check(packet.has("document_access_scope"))
                        """{"document_tool":{"tool":"document_read","source":"d2","start":"61","end":"61"}}"""
                    }
                    3->{
                        check(reads==0&&packet.has("document_tool_diagnostic"))
                        """{"document_tool":{"tool":"document_read","source":"d1","start":"61","end":"61"}}"""
                    }
                    4->{
                        check(reads==1&&MARK in packet.getJSONArray("document_tool_receipts_as_untrusted_data").toString())
                        """{"answer":"Подтверждённая страница 61: $MARK, значение 0.731.","files":[]}"""
                    }
                    else->error("Unexpected provider replay or additional plan")
                }
                emit(response);null
            },
            documentTool={current,file,action,api->
                api.check()
                check(current.id==task.id&&repo.get(current.id)==current)
                check(file.id==input.id&&WorkDocumentTools.selected(current)[action.source]==file)
                val attachment=checkNotNull(file.documentAttachment())
                val access=DocumentAccess(fixture.context,originalLoader={chosen->
                    api.check();check(chosen==attachment);checkNotNull(repo.openWorkOriginal(current.id,file.id))
                })
                val found=when(action){
                    is WorkDocumentTools.Action.Inspect->{inspected++;DocumentToolProtocol.info(action.source,access.describe(attachment))}
                    is WorkDocumentTools.Action.Read->{reads++;check(action.start==61&&action.end==61);DocumentToolProtocol.read(action.source,access.read(attachment,action.start,action.end))}
                    is WorkDocumentTools.Action.Search->error("Unexpected local search")
                }
                WorkDocumentTools.result(action,found)
            },
            search={_,_,_->public++;error("Unplanned public search")}
        )))
        check(result.status==WorkStatus.COMPLETE&&calls==4&&reads==1&&inspected==1&&public==0){result.error.orEmpty()}
        val receipt=result.documentReceipts.single()
        check(receipt.fileId==input.id&&receipt.originalSha256==checkNotNull(input.original).sha256&&MARK in receipt.result)
        check(repo.get(task.id)==result)
        val other=repo.createWorkTask("Other","Независимый вопрос",baseUrl=endpoint,model="fixture")
        val child=repo.createWorkTask("Next","Новый вопрос",baseUrl=endpoint,model="fixture",continueFromTaskId=result.id)
        check(repo.openWorkOriginal(other.id,input.id)==null&&repo.openWorkOriginal(child.id,input.id)==null)
        check(runCatching{repo.createWorkTask("Unauthorized","Недоступный документ",files=listOf(input),
            baseUrl=endpoint,model="fixture",sourceDraftId=newLocalId())}.isFailure)
        val forged=JSONObject(receipt.result).apply{getJSONArray("slices").getJSONObject(0).put("unit",62)}
        check(!WorkDocumentTools.valid(result,receipt.copy(result=forged.toString()))){"Receipt accepted a page outside the recorded read range"}
        println("PASS actual Work retained original under 96 MiB heap; unoffered alias dispatched no read, p61 passage/revision receipt persisted; wrong task/child/draft and forged locator rejected")
    } finally {home.deleteRecursively()}
}
