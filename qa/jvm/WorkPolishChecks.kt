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

private object PolishWorkResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("Only private Work files")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No SAF")
    override fun openInputStream(uri:Uri):InputStream?=error("No SAF")
}
private fun packet(tool:String,vararg fields:Pair<String,Any>):String=
    CodingToolProtocol.MARKER+"\n"+JSONObject().put("tool",tool).also{obj->fields.forEach{(key,value)->obj.put(key,value)}}.toString()
private fun write(path:String,content:String)=packet("file_write","path" to path,"content" to content)
private fun terminal(command:String)=packet("terminal","command" to command)
private const val ROUTING="{\"coding_workspace\":\"requested\"}"

fun main(){
    val home=Files.createTempDirectory("spark-work-polish").toFile()
    try{
        val context=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},PolishWorkResolver)
        var repo=WorkspaceRepository(context)
        var actual=0
        fun task(prompt:String)=repo.createWorkTask(prompt.take(80),prompt,baseUrl="https://fixture.invalid/v1",model="fixture",autoOutputs=true,teamMode=true)
        fun run(t:WorkTask,response:(WorkTask,List<RequestMessage>)->String):WorkTask=checkNotNull(
            WorkRunner.run(t.id,ApiCall(),WorkBackend(get=repo::get,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
                model={snapshot,requests,_,delta->delta(response(snapshot,requests));null},
                codingTool={snapshot,action,api->
                    actual++
                    val workspace=checkNotNull(repo.openCodingWorkspace(snapshot.id))
                    if(action is CodingToolProtocol.Call.Terminal){
                        val r=CodingTerminal.run(workspace,action.command,api::check)
                        CodingToolProtocol.Result(r.exitCode==0,"terminal",JSONObject().put("stdout",r.stdout)
                            .put("stderr",r.stderr).put("exitCode",r.exitCode).put("truncated",r.truncated).toString())
                    }else CodingToolProtocol.execute(workspace,action,api::check)
                })))
        val companion=task("Создай маленький JS файл и README.md")
        check(ArtifactFormat.MD in WorkDeliverables.requested(companion).required)
        check(WorkPlan.quickDocumentPlan(companion)==null)
        val plain=task("Создай короткую памятку в MD с тремя советами")
        check(WorkPlan.quickDocumentPlan(plain)!=null)

        val coffee=task("Создай файлы index.html, style.css и app.js для сайта кофейни")
        val markup="""<html><head><link href="style.css" rel="stylesheet"></head><body><h1>Coffee</h1><script src="app.js"></script></body></html>"""
        val css="h1{color:#52392d}"
        val js="document.querySelector('h1').textContent='Spark Coffee';"
        val firstCall=write("index.html",markup)
        val unfenced=firstCall.substringAfter('\n')
        val fence=Char(96).toString().repeat(3)
        val unmarked=fence+"json\n"+unfenced+"\n"+fence
        check(CodingToolProtocol.parseResponse(unmarked)==null&&CodingToolProtocol.resemblesToolResponse(unmarked))
        val created=run(coffee){snapshot,requests->when(snapshot.modelCalls){
            1->fence+"json\n"+ROUTING+"\n"+fence
            2->unmarked
            3->{
                check(actual==0&&JSONObject(requests.last().text).getJSONObject("tool_protocol_error").getBoolean("executed")==false)
                check("not modules, async, defer" in requests.first().text)
                firstCall
            }
            4->write("style.css",css)
            5->write("app.js",js)
            6->packet("files_list")
            7->"Файлы локально созданы; браузерный запуск не проверялся."
            else->error("unexpected coffee model call")
        }}
        check(created.status==WorkStatus.COMPLETE&&actual==4)
        val space=checkNotNull(repo.openCodingWorkspace(coffee.id))
        check(space.readText("index.html")==markup&&space.readText("style.css")==css&&space.readText("app.js")==js)
        check(WorkResultProjection.files(created.codingReceipts).map{it.path}.toSet()==setOf("index.html","style.css","app.js"))
        val bundled=CodingPreview.bundle(space,"index.html")
        check(css in bundled.html&&js in bundled.html&&bundled.warnings.isEmpty())
        check("allow-same-origin" !in InlineWidgetMarkup.page(bundled.html,false))
        println("PASS Work coffee project: fenced planner, unmarked tool rejected and corrected, three exact real files and isolated local preview bundle")

        val falseDone=task("Создай файл app.js и запусти скрипт")
        val unmade=run(falseDone){snapshot,_->when(snapshot.modelCalls){
            1->ROUTING;2->packet("files_list");else->"Готово"
        }}
        check(unmade.status==WorkStatus.FAILED&&unmade.error?.contains("запись или правка")==true)
        check(checkNotNull(repo.openCodingWorkspace(falseDone.id)).listPaths().isEmpty())
        val script=task("Создай файл app.js и запусти скрипт")
        val missingRun=run(script){snapshot,_->when(snapshot.modelCalls){
            1->ROUTING;2->write("app.js","console.log(73);");3->terminal("ls");else->"Готово"
        }}
        check(missingRun.status==WorkStatus.FAILED&&missingRun.error?.contains("запуск JavaScript")==true&&WorkRunner.canResume(missingRun))
        repo=WorkspaceRepository(context)
        val recovered=run(checkNotNull(repo.get(script.id))){snapshot,_->when(snapshot.modelCalls){
            5->terminal("js app.js");6->"Вывод подтверждён: 73.";else->error("unexpected recovery")
        }}
        check(recovered.status==WorkStatus.COMPLETE&&WorkResultProjection.terminals(recovered.codingReceipts).last().result.stdout.trim()=="73")
        check(repo.openCodingWorkspace(script.id)!!.readText("app.js")=="console.log(73);")
        val review=task("Проверь список файлов в папке")
        val reviewed=run(review){snapshot,_->when(snapshot.modelCalls){1->ROUTING;2->packet("files_list");else->"Папка пуста."}}
        check(reviewed.status==WorkStatus.COMPLETE&&reviewed.codingReceipts.size==1)
        check(repo.listWorkHistory().rows.single{it.id==falseDone.id}.presentationState==WorkHistoryState.FAILED)
        println("PASS completed read-only request; false create/run rejected, real saved JS survives reopen and explicit execution succeeds")

        // Old readable bytes cannot establish a requested edit. Use real read
        // and patch receipts, and a distinct unknown create fingerprint.
        val existing=checkNotNull(repo.openCodingWorkspace(script.id))
        val oldRead=CodingToolProtocol.execute(existing,CodingToolProtocol.Call.Read("app.js"))
        val oldRecord=JSONObject(oldRead.modelData).getJSONObject("data")
        val fakeUnknown=WorkResultProjection.sha256(JSONArray(listOf("file_write","app.js","console.log(99);",null)).toString().toByteArray())
        val stale=WorkCodingReceipt(1,"file_write","reserved",fakeUnknown)
        val readReceipt=WorkCodingReceipt(2,"file_read","read","a".repeat(64),oldRead.modelData,true)
        val edit=script.copy(prompt="Исправь app.js",codingReceipts=listOf(stale,readReceipt))
        check(CodingToolProtocol.completionIssue(edit)!=null)
        val patched=CodingToolProtocol.execute(existing,CodingToolProtocol.Call.Patch("app.js","73","99",oldRecord.getString("sha256")))
        check(patched.ok)
        val patchReceipt=WorkCodingReceipt(3,"file_patch","patch","b".repeat(64),patched.modelData,true)
        check(CodingToolProtocol.completionIssue(edit.copy(codingReceipts=edit.codingReceipts+patchReceipt))==null)
        val amended=edit.copy(addenda=listOf(WorkAddendum(text="Измени app.js")),
            codingReceipts=edit.codingReceipts+patchReceipt,
            events=listOf(WorkEvent("Пользователь добавил требование №1."),
                WorkEvent("Попытка обращения к модели: Работа с кодом · 4/12")))
        check(CodingToolProtocol.completionIssue(amended,3)!=null)
        val nextRead=existing.list().single().sha256
        val nextPatch=CodingToolProtocol.execute(existing,CodingToolProtocol.Call.Patch("app.js","99","100",nextRead))
        check(nextPatch.ok&&CodingToolProtocol.completionIssue(amended.copy(codingReceipts=amended.codingReceipts+
            WorkCodingReceipt(4,"file_patch","patch","c".repeat(64),nextPatch.modelData,true)),4)==null)
        println("PASS stale read and stale pre-amendment mutation are not completion evidence; new actual patch satisfies explicit edit")

        val escaped=("\\\"/".repeat(4_000)+"🙂".repeat(1_500)+"\r\nnext\n")
        space.write("escaped.js",escaped)
        var line=1;var column=1;var iterations=0
        val assembled=StringBuilder()
        while(true){
            val result=CodingToolProtocol.execute(space,CodingToolProtocol.Call.Read("escaped.js",line,200,column))
            check(result.ok&&result.modelData.length<=16_000)
            val data=JSONObject(result.modelData).getJSONObject("data")
            assembled.append(data.getString("text"));iterations++
            check(iterations<12)
            if(!data.getBoolean("truncated"))break
            val l=data.getInt("nextStartLine");val c=data.getInt("nextStartColumn")
            check(l>line||l==line&&c>column);line=l;column=c
        }
        check(assembled.toString()==escaped&&iterations>1)
        val stdout="\"".repeat(8_192)
        val oversized=JSONObject().put("stdout",stdout).put("stderr","").put("exitCode",0).put("truncated",false).toString()
        check(oversized.length>16_000)
        val compact=checkNotNull(CodingToolProtocol.boundedTerminalData(oversized,true))
        val record=JSONObject(compact)
        check(compact.length<=16_000&&record.getInt("exitCode")==0&&record.getBoolean("truncated")&&stdout.startsWith(record.getString("stdout")))
        println("PASS bounded continuation through an escaped/minified Unicode line, exact reconstruction, terminal escaping cap preserves real exit status")

        val long=task("Создай документ на 10 страниц Word о клетке")
        val target=WorkStep(title="Сохранить",tool=WorkTool.SAVE_ARTIFACT,outputTarget=WorkOutputTarget("cell.docx",ArtifactFormat.DOCX))
        val sparse=(1..10).joinToString("\n\n[PAGE_BREAK]\n\n"){"## Раздел $it\nКороткое пояснение."}
        val sparseResult=WorkComposed("Документ подготовлен",listOf(WorkOutputContent(target.id,sparse)))
        val caution=checkNotNull(WorkPlan.documentVolumeNote(long,sparseResult,listOf(target)))
        check("10 стр." in caution&&"не проверено" in caution)
        val substantive=(1..12).joinToString("\n\n"){"## Раздел $it\n"+"Содержательная проверяемая фраза о строении клетки. ".repeat(30)}
        check(WorkPlan.documentVolumeNote(long,WorkComposed("Готово",listOf(WorkOutputContent(target.id,substantive))),listOf(target))==null)
        println("PASS 10-page break padding cannot masquerade as text volume; warning is advisory, substantial text is not rejected")
    }finally{home.deleteRecursively()}
}
