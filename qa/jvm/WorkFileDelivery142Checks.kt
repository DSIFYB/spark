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
import java.util.zip.ZipInputStream

private object DeliveryResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("No external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("No external reads")
}
private fun xml(bytes:InputStream):String=ZipInputStream(bytes).use{z->
    while(true){val e=z.nextEntry?:break;if(e.name=="word/document.xml")return@use String(z.readBytes(),Charsets.UTF_8)}
    error("No actual DOCX document.xml")
}
fun main(args:Array<String>){
    val home=Files.createTempDirectory("spark142-files").toFile()
    try{
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},DeliveryResolver)
        val repo=WorkspaceRepository(ctx)
        val task=repo.createWorkTask("Документ и заметка","Создай report.docx и отдельную заметку note.md о клеточной мембране",baseUrl="https://delivery.fixture.invalid/v1",model="fixture",autoOutputs=true)
        val doc="# Клеточная мембрана\n\n## Строение\nМембрана состоит из липидного бислоя и белков.\n\n## Функции\n- Отделяет содержимое клетки от среды.\n- Регулирует перенос веществ.\n\n## Вывод\nМембрана обеспечивает избирательную проницаемость."
        val note="# Краткая заметка\n\nМембрана: барьер, транспорт, связь."
        var calls=0
        val result=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(get=repo::getWorkTask,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
            model={current,_,api,delta->
                api.check();calls++
                if(calls==1){
                    delta(JSONObject().put("steps",JSONArray()
                        .put(JSONObject().put("tool","compose").put("title","Подготовка материалов").put("instruction","Документ и заметка"))
                        .put(JSONObject().put("tool","save_artifact").put("title","Документ").put("name","report.docx").put("format","docx"))
                        .put(JSONObject().put("tool","save_artifact").put("title","Заметка").put("name","note.md").put("format","md"))).toString())
                }else{
                    val pending=current.steps.filter{it.tool==WorkTool.SAVE_ARTIFACT&&it.status!=WorkStepStatus.COMPLETED}
                    check(pending.size==2)
                    delta(JSONObject().put("answer","Документ и заметка готовы.").put("files",JSONArray(pending.map{s->
                        JSONObject().put("step_id",s.id).put("content",if(s.outputTarget!!.format==ArtifactFormat.DOCX)doc else note)
                    })).toString())
                };null
            })))
        check(result.status==WorkStatus.COMPLETE&&result.artifacts.size==2&&calls==2){"${result.status}: ${result.error}, calls=$calls"}
        val reopened=WorkspaceRepository(ctx);val saved=checkNotNull(reopened.getWorkTask(task.id));check(saved==result)
        val docx=saved.artifacts.single{it.format==ArtifactFormat.DOCX};val md=saved.artifacts.single{it.format==ArtifactFormat.MD}
        val docBytes=checkNotNull(reopened.openArtifact(saved.id,docx.id)).use{it.readBytes()}
        val mdBytes=checkNotNull(reopened.openArtifact(saved.id,md.id)).use{it.readBytes()}
        val content=xml(docBytes.inputStream())
        check(docx.name=="report.docx"&&docBytes.size.toLong()==docx.sizeBytes&&"Клеточная мембрана" in content&&"Избирательная" !in content&&"избирательную проницаемость" in content)
        check(md.name=="note.md"&&mdBytes.size.toLong()==md.sizeBytes&&String(mdBytes,Charsets.UTF_8)==note)
        val out=File(args.single()).apply{mkdirs()};File(out,"report.docx").writeBytes(docBytes);File(out,"note.md").writeBytes(mdBytes)
        println("PASS Work: genuine DOCX and separate MD artifact, exact metadata/bytes after reopen, no fake text-only result")
    }finally{home.deleteRecursively()}
}
