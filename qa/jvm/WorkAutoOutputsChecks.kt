package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipInputStream

private object NoAutoWorkResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
private const val ENDPOINT="https://auto-work-fixture.invalid/v1"
private const val MODEL="fixture-locked-model"
private const val THREE="сделать docx pdf и пометку в md"
private const val NAMED_THREE="Создай report.docx и report.pdf, а также заметку note.md"
private const val TWO="Создай report.docx и note.md"
private const val PLAIN="Объясни роль воды в клетке"
private const val DOC_TEXT="Готовый документ 🌙\nУникальный DOCX"
private const val PDF_TEXT="Другой текст PDF"
private const val MD_TEXT="# Заметка\n\nУникальный Markdown"
private const val ANSWER="Подготовил запрошенные материалы по теме воды."
private fun compose()=JSONObject().put("tool","compose").put("title","Compose requested result").put("instruction","Prepare result from selected evidence and explicit request")
private fun review()=JSONObject().put("tool","review").put("title","Review").put("instruction","Check and correct all required outputs")
private fun save(name:String,format:String)=JSONObject().put("tool","save_artifact").put("title","Save $name").put("name",name).put("format",format)
private fun read(f:WorkInput)=JSONObject().put("tool","read_document").put("title","Read selected document").put("file_id",f.id)
private fun plan(vararg steps:JSONObject)=JSONObject().put("steps",JSONArray(steps.toList())).toString()
private fun pending(task:WorkTask)=task.steps.filter{it.tool==WorkTool.SAVE_ARTIFACT&&it.status!=WorkStepStatus.COMPLETED}
private fun output(task:WorkTask,answer:String=ANSWER,byFormat:Map<ArtifactFormat,String> = mapOf(ArtifactFormat.DOCX to DOC_TEXT,ArtifactFormat.PDF to PDF_TEXT,ArtifactFormat.MD to MD_TEXT)):String =
    JSONObject().put("answer",answer).put("files",JSONArray(pending(task).map{step->
        JSONObject().put("step_id",step.id).put("content",byFormat.getValue(step.outputTarget!!.format))
    })).toString()
private fun docxXml(bytes:ByteArray):String{
    val zip=ZipInputStream(ByteArrayInputStream(bytes));zip.use{z->
        while(true){val e=z.nextEntry?:break;if(e.name=="word/document.xml")return String(z.readBytes(),Charsets.UTF_8)}
    };error("No word/document.xml in actual DOCX")
}
/** Test-only deterministic PDF fixture writer at the injectable Android writer seam.
 * It returns the same contract with actual private bytes, but does NOT test Android PDF rendering. */
private fun pdfFixture(text:String):ByteArray{
    val escaped=text.replace("\\","\\\\").replace("(","\\(").replace(")","\\)")
    val stream="BT /F1 12 Tf 36 720 Td ($escaped) Tj ET\n"
    val objs=listOf("<< /Type /Catalog /Pages 2 0 R >>","<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
        "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>","<< /Length ${stream.toByteArray(Charsets.UTF_8).size} >>\nstream\n${stream}endstream")
    val out=java.io.ByteArrayOutputStream();fun write(s:String){out.write(s.toByteArray(Charsets.UTF_8))}
    write("%PDF-1.4\n");val offsets=objs.mapIndexed{i,o->val pos=out.size();write("${i+1} 0 obj\n$o\nendobj\n");pos}
    val start=out.size();write("xref\n0 ${objs.size+1}\n0000000000 65535 f \n")
    offsets.forEach{write(it.toString().padStart(10,'0')+" 00000 n \n")}
    write("trailer\n<< /Size ${objs.size+1} /Root 1 0 R >>\nstartxref\n$start\n%%EOF\n")
    return out.toByteArray()
}
fun main(){
    val home=Files.createTempDirectory("spark-work-auto-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoAutoWorkResolver)
    val repo=WorkspaceRepository(ctx)
    val storage=File(ctx.noBackupFilesDir,"spark_workspace_v1")
    val writes=mutableListOf<Triple<String,ArtifactFormat,String>>()
    var groups=0
    fun test(label:String, action:()->Unit){writes.clear();action();groups++;println("PASS: $label")}
    fun task(prompt:String=THREE,files:List<WorkInput> = emptyList())=repo.createWorkTask(
        title="Auto output fixture",prompt=prompt,files=files,baseUrl=ENDPOINT,model=MODEL,reasoning="high",temperature=0.4,autoOutputs=true)
    fun bytes(t:WorkTask,a:WorkArtifact)=checkNotNull(repo.openArtifact(t.id,a.id)).use{it.readBytes()}
    fun write(id:String,stepId:String,name:String,format:ArtifactFormat,text:String):WorkArtifact{
        val current=repo.getWorkTask(id)!!
        val step=current.steps.single{it.id==stepId}
        check(current.status==WorkStatus.RUNNING&&step.status==WorkStepStatus.RUNNING&&step.tool==WorkTool.SAVE_ARTIFACT)
        if(current.autoOutputs){
            check(step.outputTarget?.format==format&&step.outputTarget?.name==name)
            if(format!=ArtifactFormat.PDF){
                // Direct repository boundary tests, not only model parser validation.
                check(runCatching{repo.writeArtifact(id,stepId,"../outside",format,text)}.isFailure)
                check(runCatching{repo.writeArtifact(id,stepId,name,ArtifactFormat.CSV,text)}.isFailure)
                check(runCatching{repo.writeArtifact(id,stepId,name,format,text+" forged")}.isFailure)
                check(runCatching{repo.writeArtifact(id,newLocalId(),name,format,text)}.isFailure)
                check(runCatching{repo.checkpoint(id,current.revision){it.copy(steps=it.steps.map{s->if(s.id==stepId)s.copy(outputTarget=WorkOutputTarget("different.${format.extension}",format))else s})}}.isFailure)
            }
        }
        check(repo.openArtifact(id,stepId)==null)
        writes+=Triple(stepId,format,text)
        if(format!=ArtifactFormat.PDF)return repo.writeArtifact(id,stepId,name,format,text)
        // Actual repository checkpoint validates canonical key, association, format/name and private bytes.
        val key="$stepId.pdf";val data=pdfFixture(text)
        val f=File(File(storage,"outputs"),"$id/$key")
        f.parentFile.mkdirs();f.writeBytes(data)
        return WorkArtifact(stepId,ArtifactEncoding.filename(name,format),format.mime,format,data.size.toLong(),System.currentTimeMillis(),key)
    }
    fun run(t:WorkTask,call:ApiCall=ApiCall(),afterCheckpoint:(WorkTask)->Unit={},writer:(String,String,String,ArtifactFormat,String)->WorkArtifact=::write,
            model:(WorkTask,List<RequestMessage>,ApiCall,(String)->Unit)->Unit):WorkTask = checkNotNull(WorkRunner.run(t.id,call,WorkBackend(
        get=repo::getWorkTask,
        checkpoint={id,rev,transform->repo.checkpoint(id,rev,transform)?.also(afterCheckpoint)},
        writeArtifact=writer,
        model={current,messages,api,delta->
            check(repo.getWorkTask(current.id)==current&&current.model==MODEL&&current.baseUrl==ENDPOINT&&current.reasoning=="high"&&current.temperature==0.4)
            model(current,messages,api,delta);null
        }
    )))
    try{
        test("legacy fixed-format task persists and reopens without new fields/forced migration; auto-output mode immutable"){
            val legacy=repo.createWorkTask("Legacy", "Legacy user question",outputFormat=ArtifactFormat.TXT,artifactName="old",baseUrl=ENDPOINT,model=MODEL,reasoning="high",temperature=0.4)
            check(!legacy.autoOutputs)
            var calls=0
            val done=run(legacy){_,_,_,delta->
                calls++
                if(calls==1)delta(plan(compose(),JSONObject().put("tool","save_artifact").put("title","Save legacy")))
                else if(calls==2)delta(JSONObject().put("content","legacy exact bytes").toString()) else error("unexpected legacy call")
            }
            check(done.status==WorkStatus.COMPLETE&&done.modelCalls==2&&done.artifacts.size==1)
            val path=File(File(storage,"tasks"),"${done.id}.json")
            val raw=JSONObject(path.readText());raw.remove("autoOutputs")
            val s=raw.getJSONArray("steps");for(i in 0 until s.length()){s.getJSONObject(i).remove("outputTarget");s.getJSONObject(i).remove("outputFiles")}
            path.writeText(raw.toString());val before=path.readBytes()
            check(WorkspaceRepository(ctx).getWorkTask(done.id)==done&&path.readBytes().contentEquals(before))
            check(String(bytes(done,done.artifacts.single()),Charsets.UTF_8)=="legacy exact bytes")
            val auto=task();check(auto.autoOutputs&&WorkspaceRepository(ctx).getWorkTask(auto.id)==auto)
            check(runCatching{repo.checkpoint(auto.id,auto.revision){it.copy(autoOutputs=false)}}.isFailure)
        }
        test("automatic DOCX + PDF + MD plan returns actual three distinct checkpointed files and readable answer; selected documents only; frozen provider and 3-call budget"){
            val f=WorkInput(newLocalId(),"selected.txt","text/plain","SELECTED_EVIDENCE")
            val unrelated=task("Other private task",listOf(f.copy(id=newLocalId(),text="UNSELECTED_SECRET")))
            val t=task(THREE,listOf(f));var calls=0;val visibleCounts=mutableListOf<Int>()
            val done=run(t,afterCheckpoint={now->
                visibleCounts+=now.artifacts.size
                now.artifacts.forEach{a->check(bytes(now,a).size.toLong()==a.sizeBytes)}
            }){now,msgs,_,delta->
                calls++;check(now.modelCalls==calls)
                val wire=msgs.joinToString("\n"){it.text};check(THREE in wire&&"UNSELECTED_SECRET" !in wire)
                if(calls==1){check(f.id in wire&&f.text !in wire);delta(plan(read(f),compose(),review(),save("report.docx","docx"),save("report.pdf","pdf"),save("note.md","md")))}
                else {
                    check(f.text in wire)
                    check(pending(now).size==3&&pending(now).all{it.id in wire&&it.outputTarget!!.name in wire})
                    if(calls==2)delta(output(now,"Первый черновик"))
                    else if(calls==3){check("Первый черновик" in wire||DOC_TEXT in wire);delta(output(now))}
                    else error("unexpected call")
                }
            }
            check(done.status==WorkStatus.COMPLETE&&done.modelCalls==3&&calls==3&&done.artifacts.size==3&&writes.size==3){"Multi-output failed: status=${done.status}, error=${done.error}, calls=$calls, events=${done.events.map{it.text}}"}
            check(visibleCounts.containsAll(listOf(0,1,2,3))&&done.steps.all{it.status==WorkStepStatus.COMPLETED})
            val answer=done.steps.last{it.tool==WorkTool.REVIEW};check(answer.output==ANSWER&&answer.outputFiles.size==3)
            check(answer.outputFiles.map{it.stepId}.toSet()==done.artifacts.map{it.id}.toSet())
            val by=done.artifacts.associateBy{it.format};val doc=bytes(done,by.getValue(ArtifactFormat.DOCX));val pdf=bytes(done,by.getValue(ArtifactFormat.PDF));val md=bytes(done,by.getValue(ArtifactFormat.MD))
            check(docxXml(doc).contains("Уникальный DOCX")&&!docxXml(doc).contains("Другой текст PDF"))
            check(pdf.contentEquals(pdfFixture(PDF_TEXT))) // fake Android writer only
            check(String(md,Charsets.UTF_8)==MD_TEXT&&done.artifacts.map{it.storageKey}.distinct().size==3)
            check(done.artifacts.map{it.name}.toSet()==setOf("report.docx","report.pdf","note.md"))
            check(done.steps.filter{it.tool==WorkTool.SAVE_ARTIFACT}.all{it.id==it.artifactId&&it.outputTarget!!.format==done.artifacts.single{a->a.id==it.id}.format})
            check(WorkspaceRepository(ctx).getWorkTask(t.id)==done&&repo.openArtifact(unrelated.id,done.artifacts.first().id)==null)
            val repeated=run(done){_,_,_,_->error("completed task replayed")};check(repeated==done&&writes.size==3)
        }
        test("ordinary text-only Work plan completes with actual answer, zero artifacts, no manual format and no fallback file"){
            val t=task(PLAIN);var calls=0
            val done=run(t){now,_,_,delta->calls++;if(calls==1)delta(plan(compose()))else if(calls==2)delta(output(now,"Вода служит растворителем и участвует в обмене.")) else error("unexpected call")}
            check(done.status==WorkStatus.COMPLETE&&done.modelCalls==2&&done.steps.single().output.contains("растворителем")&&done.steps.single().outputFiles.isEmpty())
            check(done.artifacts.isEmpty()&&writes.isEmpty()&&repo.getWorkTask(done.id)==done)
        }
        test("auto plan rejects unrequested/unsupported/unsafe outputs, missing explicit format, duplicate names, injected IDs or paths; no writes or retries"){
            val t=task()
            val good=plan(compose(),save("report.docx","docx"),save("report.pdf","pdf"),save("note.md","md"))
            check(WorkPlan.parse(good,task(NAMED_THREE)).size==4)
            check(WorkPlan.parse(good,t).size==4)
            check(WorkPlan.parse(plan(compose(),save("report.docx","docx"),save("note.md","md")),task(TWO)).size==3)
            check(WorkPlan.parse(plan(compose()),task("Объясни разницу между docx, pdf и markdown, без файлов")).size==1)
            fun invalid(vararg steps:JSONObject)=check(runCatching{WorkPlan.parse(plan(*steps),t)}.isFailure){"accepted unsafe or incomplete plan ${plan(*steps)}"}
            invalid(compose(),save("report.docx","docx"),save("note.md","md"))
            invalid(compose(),save("../../report.docx","docx"),save("report.pdf","pdf"),save("note.md","md"))
            invalid(compose(),save("report.docx","docx"),save("report.pdf","pdf"),save("note.md","md"),save("script.sh","shell"))
            invalid(compose(),save("report.docx","docx"),save("report.pdf","pdf"),save("note.md","md"),save("secret.json","json"))
            invalid(compose(),save("report.docx","docx"),save("report.pdf","pdf"),save("note.md","md"),save("note.md","md"))
            invalid(compose(),save("report.docx","docx"),save("report.pdf","pdf"),save("note.md","md"),save("NOTE.md","md"))
            invalid(compose(),save("CON.docx","docx"),save("report.pdf","pdf"),save("note.md","md"))
            invalid(compose(),save("report.pdf","docx"),save("report.pdf","pdf"),save("note.md","md"))
            invalid(compose(),save("report.docx","docx").put("step_id",newLocalId()),save("report.pdf","pdf"),save("note.md","md"))
            invalid(compose(),save("report.docx","docx").put("path","/private/key"),save("report.pdf","pdf"),save("note.md","md"))
            check(runCatching{WorkPlan.parse(plan(compose(),save("ghost.md","md")),task(PLAIN))}.isFailure)
            var calls=0
            val bad=run(t){_,_,_,delta->calls++;delta(plan(compose(),save("../bad.docx","docx")))}
            check(bad.status==WorkStatus.FAILED&&bad.modelCalls==1&&calls==1&&writes.isEmpty()&&bad.artifacts.isEmpty())
        }
        test("invalid answer envelope / missing or forged target IDs / duplicate target text never produce fake file or automatic paid retry"){
            for(kind in listOf("plain","missing","duplicate","forged","extra","empty")){
                val t=task(TWO);var calls=0
                val bad=run(t){now,_,_,delta->
                    calls++
                    if(calls==1)delta(plan(compose(),save("report.docx","docx"),save("note.md","md")))
                    else if(calls==2){
                        val obj=JSONObject(output(now));val files=obj.getJSONArray("files")
                        when(kind){
                            "plain"->delta("Файлы готовы")
                            "missing"->delta(obj.put("files",JSONArray().put(files.getJSONObject(0))).toString())
                            "duplicate"->delta(obj.put("files",JSONArray().put(files.getJSONObject(0)).put(files.getJSONObject(0))).toString())
                            "forged"->delta(obj.also{files.getJSONObject(0).put("step_id",newLocalId())}.toString())
                            "extra"->delta(obj.put("path","/etc/passwd").toString())
                            else->delta(obj.also{files.getJSONObject(0).put("content","")}.toString())
                        }
                    }else error("unexpected retry")
                }
                check(bad.status==WorkStatus.FAILED&&bad.modelCalls==2&&calls==2&&bad.artifacts.isEmpty()&&writes.isEmpty()){"$kind was accepted: $bad"}
            }
        }
        test("stop after first durable file; explicit resume saves only pending target with no repeated model call, even at existing six-attempt cap"){
            val t=task(TWO);val api=ApiCall();var calls=0
            val stopped=run(t,api,afterCheckpoint={now->if(now.artifacts.size==1&&now.status==WorkStatus.RUNNING)api.cancel()}){now,_,_,delta->
                calls++;if(calls==1)delta(plan(compose(),save("report.docx","docx"),save("note.md","md")))else if(calls==2)delta(output(now))else error("unexpected call")
            }
            check(stopped.status==WorkStatus.STOPPED&&stopped.modelCalls==2&&stopped.artifacts.size==1&&writes.size==1)
            val first=stopped.artifacts.single();val original=bytes(stopped,first);var capped=stopped
            repeat(4){capped=repo.checkpoint(capped.id,capped.revision){it.copy(modelCalls=it.modelCalls+1)}!!}
            check(capped.modelCalls==6&&repo.checkpoint(capped.id,stopped.revision){error("stale transform") }==null)
            val done=run(capped){_,_,_,_->error("local remaining write must not call provider")}
            check(done.status==WorkStatus.COMPLETE&&done.modelCalls==6&&done.artifacts.size==2&&writes.size==2&&done.artifacts.first()==first)
            check(bytes(done,first).contentEquals(original)&&String(bytes(done,done.artifacts.last()),Charsets.UTF_8)==MD_TEXT)
        }
        test("stop, append requirement, explicitly resume after first auto-file: completed artifact immutable, remaining result revised, same task and cumulative budget"){
            val t=task(TWO);val api=ApiCall();var calls=0
            val stopped=run(t,api,afterCheckpoint={now->if(now.artifacts.size==1&&now.status==WorkStatus.RUNNING)api.cancel()}){now,_,_,delta->
                calls++;if(calls==1)delta(plan(compose(),save("report.docx","docx"),save("note.md","md")))else if(calls==2)delta(output(now))else error("unexpected call")
            }
            val first=stopped.artifacts.single();val firstBytes=bytes(stopped,first);val prefix=stopped.steps.takeWhile{it.status==WorkStepStatus.COMPLETED}
            val addendum="В оставшейся заметке добавь раздел об ограничениях"
            val amended=repo.appendAddendum(t.id,stopped.revision,addendum)!!
            check(amended.modelCalls==2&&amended.steps==stopped.steps&&amended.artifacts==stopped.artifacts&&amended.id==t.id)
            var resumedCalls=0
            val revised="# Заметка\n\n## Ограничения\nИспользован тестовый источник."
            val done=run(amended){now,msgs,_,delta->
                resumedCalls++;val wire=msgs.joinToString("\n"){it.text};check(addendum in wire)
                check(pending(now).size==1&&pending(now).single().outputTarget!!.format==ArtifactFormat.MD)
                delta(output(now,"Заметка дополнена; ранее созданный DOCX оставлен без изменений.",mapOf(ArtifactFormat.MD to revised)))
            }
            check(resumedCalls==1&&done.status==WorkStatus.COMPLETE&&done.modelCalls==3&&done.appliedAddenda==1&&done.id==t.id)
            check(done.artifacts.size==2&&done.artifacts.first()==first&&bytes(done,first).contentEquals(firstBytes)&&done.steps.take(prefix.size)==prefix)
            check(String(bytes(done,done.artifacts.last()),Charsets.UTF_8)==revised&&writes.size==2)
        }
        test("real local writer failure midway is truthful: earlier saved file remains, no phantom PDF or automatic paid retry"){
            val t=task(TWO);var calls=0
            val out=run(t,writer={id,step,n,fmt,txt->if(fmt==ArtifactFormat.MD)throw java.io.IOException("fixture disk failure") else write(id,step,n,fmt,txt)}){now,_,_,delta->
                calls++;if(calls==1)delta(plan(compose(),save("report.docx","docx"),save("note.md","md")))else if(calls==2)delta(output(now))else error("unexpected retry")
            }
            check(out.status==WorkStatus.FAILED&&out.modelCalls==2&&calls==2&&out.artifacts.size==1&&writes.size==1)
            check(docxXml(bytes(out,out.artifacts.single())).contains("Уникальный DOCX"))
            check(out.steps.count{it.tool==WorkTool.SAVE_ARTIFACT&&it.status==WorkStepStatus.COMPLETED}==1)
            check(out.steps.filter{it.tool==WorkTool.SAVE_ARTIFACT&&it.status!=WorkStepStatus.COMPLETED}.all{it.artifactId==null})
        }
        println("$groups Work auto-output scenario groups passed (production runner + repository, real DOCX/MD/TXT; injected PDF fixture writer, no Android PDF or model API)")
    }finally{home.deleteRecursively()}
}
