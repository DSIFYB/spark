package dev.lumen.chat
import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import org.json.JSONObject
private object PreviewOnlyResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=null
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
    override fun openInputStream(uri:Uri):InputStream?=error("Old Work did not retain original")
}
fun main(){
    val home=Files.createTempDirectory("spark-work-preview").toFile()
    try{
        val context=Context(home,home,PreviewOnlyResolver);val repo=WorkspaceRepository(context)
        val file=WorkInput(newLocalId(),"long.pdf","application/pdf","First 40 pages only. ".repeat(1200),true)
        val task=repo.createWorkTask("Найди страницу","Что написано на странице 61?",files=listOf(file),
            baseUrl="https://fixture.invalid/v1",model="fixture",autoOutputs=true,teamMode=true)
        val result=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(get=repo::get,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
            model={s,m,_,delta->
                if(s.modelCalls==1)delta("""{"steps":[{"tool":"read_document","title":"Чтение","file_id":"${file.id}"},{"tool":"compose","title":"Ответ"}]}""")
                else{
                    val data=JSONObject(m.last().text)
                    check(data.getJSONArray("selected_document_evidence").getJSONObject(0).getBoolean("truncated"))
                    check(!data.has("document_access_scope"))
                    delta("""{"document_tool":{"tool":"document_read","source":"d1","start":"61","end":"61"}}""")
                }
                null
            })))
        check(result.status==WorkStatus.FAILED)
        check(result.steps.single{it.tool==WorkTool.READ_DOCUMENT}.status==WorkStepStatus.COMPLETED)
        println("BASELINE reproduced: preview only, READ_DOCUMENT marked complete, no tool for physical p61; Work failed")
    }finally{home.deleteRecursively()}
}
