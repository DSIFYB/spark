package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.zip.ZipInputStream

private object FastEditResolver120:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
private const val QUICK="Создай короткий DOCX со списком из трёх советов по уходу за комнатными растениями"
private const val QUICK_DOC="# Уход за комнатными растениями\n\n**Три совета**\n\n- Поливай после подсыхания грунта.\n- Учитывай потребность вида в свете.\n- Удаляй сухие листья."
private const val MODEL_BASE="https://synthetic-work120.invalid/v1"
private const val MODEL_KEY="synthetic-key-not-real-120"
private data class Reply120(val text:String,val finish:String="stop",val status:Int=200)
private class Capture120(url:URL,private val respond:(JSONObject)->Reply120):HttpURLConnection(url){
    val wire=ByteArrayOutputStream()
    val headers=mutableMapOf<String,String>()
    var closed=false
    private val reply by lazy{respond(JSONObject(wire.toString("UTF-8")))}
    override fun connect(){}
    override fun disconnect(){closed=true}
    override fun usingProxy()=false
    override fun getResponseCode()=reply.status
    override fun getContentType()="application/json"
    override fun getOutputStream()=wire
    override fun setRequestProperty(key:String,value:String){headers[key]=value}
    override fun getInputStream()=ByteArrayInputStream(JSONObject().put("choices",JSONArray().put(JSONObject()
        .put("message",JSONObject().put("content",reply.text)).put("finish_reason",reply.finish))).toString().toByteArray(Charsets.UTF_8))
    override fun getErrorStream()=ByteArrayInputStream("{}".toByteArray())
}
private class Wire120(private val respond:(Int,JSONObject)->Reply120){
    val frames=mutableListOf<JSONObject>()
    val sockets=mutableListOf<Capture120>()
    val transport=OpenAiTransport{url->Capture120(url){payload->
        frames+=payload
        respond(frames.size,payload)
    }.also{sockets+=it}}
    fun assertActual(){
        check(sockets.size==frames.size&&sockets.all{it.closed&&it.requestMethod=="POST"&&!it.instanceFollowRedirects})
        check(sockets.all{it.headers["Authorization"]=="Bearer $MODEL_KEY"})
        check(frames.none{MODEL_KEY in it.toString()})
    }
}
private fun payload120(frame:JSONObject)=JSONObject(frame.getJSONArray("messages").let{it.getJSONObject(it.length()-1)}.getString("content"))
private fun result120(p:JSONObject,text:String,wrongId:Boolean=false,answer:String="Подготовил текст документа."):String {
    val target=p.getJSONArray("output_targets").getJSONObject(0)
    check(target.getString("format")=="docx")
    return JSONObject().put("answer",answer).put("files",JSONArray().put(JSONObject()
        .put("step_id",if(wrongId)newLocalId() else target.getString("step_id")).put("content",text))).toString()
}
private fun xml120(bytes:ByteArray):String=ZipInputStream(ByteArrayInputStream(bytes)).use{zip->
    while(true){
        val e=zip.nextEntry?:break
        if(e.name=="word/document.xml")return@use String(zip.readBytes(),Charsets.UTF_8)
    };error("real DOCX document.xml missing")
}
private fun plan120(name:String="structured-long.docx")=JSONObject().put("steps",JSONArray()
    .put(JSONObject().put("tool","compose").put("title","Подготовить документ").put("instruction","Подготовь полезные разделы"))
    .put(JSONObject().put("tool","save_artifact").put("title","Сохранить Word").put("name",name).put("format","docx"))).toString()
fun main(){
    val home=Files.createTempDirectory("spark-fast-edit120-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},FastEditResolver120)
    val repo=WorkspaceRepository(ctx)
    fun task(prompt:String=QUICK,files:List<WorkInput> = emptyList())=repo.createWorkTask(
        title="Synthetic Work120",prompt=prompt,files=files,baseUrl=MODEL_BASE,model="fixture-model",reasoning="high",autoOutputs=true)
    fun run(t:WorkTask,w:Wire120,stopAfter:(WorkTask)->Boolean={false}):WorkTask{
        val api=ApiCall()
        return checkNotNull(WorkRunner.run(t.id,api,WorkBackend(
            get=repo::getWorkTask,checkpoint={id,rev,transform->repo.checkpoint(id,rev,transform)?.also{if(stopAfter(it))api.cancel()}},
            writeArtifact=repo::writeArtifact,model={_,_,_,_->error("must test actual model metadata/wire path")},
            modelInfo={current,messages,call,info,delta->
                check(current.id==t.id&&current.model=="fixture-model")
                w.transport.streamWithInfo(ApiConfig(MODEL_BASE,MODEL_KEY),current.model,messages,current.reasoning,current.temperature,call,info,delta)
            },
            webIntent=WorkInternet::intent,search={_,_,_->error("no public search authorized in fixture")}
        )))
    }
    fun bytes(t:WorkTask)=repo.openArtifact(t.id,t.artifacts.single().id)!!.use{it.readBytes()}
    var groups=0
    fun pass(s:String){groups++;println("PASS $s")}
    try {
        val q=task()
        val w=Wire120{n,frame->check(n==1);val p=payload120(frame)
            check(p.getString("user_task")==QUICK&&p.getJSONArray("output_targets").length()==1)
            check(p.getJSONArray("selected_document_evidence").length()==0)
            Reply120(result120(p,QUICK_DOC))
        }
        val started=System.nanoTime();val made=run(q,w)
        val ms=(System.nanoTime()-started)/1_000_000.0
        check(made.status==WorkStatus.COMPLETE&&made.modelCalls==1&&w.frames.size==1&&made.artifacts.size==1){made.error.orEmpty()}
        val original=bytes(made)
        val xml=xml120(original)
        check("Уход за комнатными растениями" in xml&&"Поливай" in xml&&"w:numPr" in xml&&"w:pStyle" in xml)
        w.assertActual()
        pass("affirmative short DOCX exactly one actual selected-model HTTP synthesis, native artifact bytes and durable modelCalls=1; fixture host total %.2fms".format(java.util.Locale.ROOT,ms))

        for(kind in listOf("wrong_id","length","malformed","429")){
            val t=task()
            val bad=Wire120{n,f->check(n==1);val p=payload120(f)
                when(kind){
                    "wrong_id"->Reply120(result120(p,QUICK_DOC,true))
                    "length"->Reply120(result120(p,QUICK_DOC),finish="length")
                    "malformed"->Reply120("{invalid")
                    else->Reply120("",status=429)
                }}
            val failed=run(t,bad)
            check(failed.status!=WorkStatus.COMPLETE&&failed.modelCalls==1&&failed.artifacts.isEmpty()&&bad.frames.size==1){kind}
            check(repo.getWorkTask(made.id)==made&&bytes(made).contentEquals(original))
            bad.assertActual()
            val resume=Wire120{n,f->check(n==1);Reply120(result120(payload120(f),QUICK_DOC))}
            val recovered=run(repo.getWorkTask(t.id)!!,resume)
            check(recovered.status==WorkStatus.COMPLETE&&recovered.modelCalls==2&&resume.frames.size==1){recovered.error.orEmpty()}
            resume.assertActual()
        }
        pass("invalid target/envelope, real truncation metadata and HTTP 429 each one attempt/no artifact/no automatic retry; explicit bounded resume succeeds using durable local plan")

        val invalidQuick=listOf(
            task("Создай подробный DOCX на 6 страниц о матрицах"),
            task("Создай короткий DOCX и PDF со списком советов"),
            task("Создай короткий DOCX, вычисли интеграл"),
            task("Создай короткий DOCX со списком и затем проверь"),
            task(files=listOf(WorkInput(newLocalId(),"selected.txt","text/plain","selected source")))
        )
        for(t in invalidQuick)check(WorkPlan.quickDocumentPlan(t)==null){"unsafe fast-path eligibility: ${t.prompt}"}
        pass("local shortcut not eligible for long, multi-format, numerical, separate review or selected documents")

        // Editing never touches the original artifact, task or prior export.
        val externalCopy=File(home,"export-of-original.docx").apply{writeBytes(original)}
        val origin=DocumentOrigin(DocumentOriginKind.WORK,made.id,made.artifacts.single().id)
        val source=checkNotNull(DocumentSourceResolver.resolve(ctx,origin))
        check(source.text==QUICK_DOC&&source.format==ArtifactFormat.DOCX)
        val versions=DocumentVersionStore(ctx)
        val before=versions.read(source)
        check(before.head==1&&before.versions.isEmpty())
        val selected="Поливай после подсыхания грунта."
        val start=source.text.indexOf(selected);check(start>=0)
        val selection=checkNotNull(DocumentEditPolicy.capture(source,before,1,source.text,5,start,start+selected.length,false))
        val instruction="Уточни один совет"
        val replacement="Поливай умеренно после подсыхания верхнего слоя грунта."
        val wire=Wire120{n,frame->
            check(n==1)
            val messages=frame.getJSONArray("messages")
            check(messages.length()==2)
            val p=payload120(frame)
            check(p.getString("source_text")==selected&&p.getString("scope")=="selected fragment"&&p.getString("instruction")==instruction)
            check(QUICK_DOC !in frame.toString()&&"Учитывай потребность вида в свете" !in frame.toString())
            Reply120(JSONObject().put("replacement",replacement).toString())
        }
        val raw=StringBuilder();var truncated=false
        wire.transport.streamWithInfo(ApiConfig(MODEL_BASE,MODEL_KEY),"fixture-model",DocumentEditPolicy.prompt(source.format,selection,instruction),
            "high",null,ApiCall(),{truncated=it.outputTruncated},{raw.append(it)})
        val proposed=DocumentProposal(selection,checkNotNull(DocumentEditPolicy.parse(raw.toString(),truncated)))
        val draft=checkNotNull(DocumentEditPolicy.apply(source,before,1,source.text,5,proposed))
        check(draft==source.text.replaceRange(start,start+selected.length,replacement))
        check(versions.read(source)==before)
        check(DocumentEditPolicy.apply(source,before,1,source.text+"x",5,proposed)==null)
        check(DocumentEditPolicy.apply(source,before,1,source.text,6,proposed)==null)
        check(DocumentEditPolicy.parse(raw.toString(),truncated=true)==null)
        check(DocumentEditPolicy.parse("""{"replacement":"one","replacement":"two"}""",false)==null)
        val v2=checkNotNull(versions.append(source,before,1,draft,DocumentEditKind.MODEL,{DocumentSourceResolver.resolve(ctx,origin)==source}))
        check(v2.head==2&&v2.sourceAt(source,1)==QUICK_DOC&&v2.sourceAt(source,2)==draft)
        val revised=ByteArrayOutputStream().also{ArtifactEncoding.write(source.format,draft,it,true)}.toByteArray()
        check("умеренно" in xml120(revised)&&"умеренно" !in xml120(original))
        check(repo.getWorkTask(made.id)==made&&bytes(made).contentEquals(original)&&externalCopy.readBytes().contentEquals(original))
        check(versions.filename(source,2).endsWith("_v2.docx"))
        check(DocumentVersionStore(ctx).read(source)==v2)
        check(versions.append(source,before,1,draft+"x",DocumentEditKind.MANUAL,{true})==null)
        check(versions.append(source,v2,2,draft+"x",DocumentEditKind.MANUAL,{false})==null)
        wire.assertActual()
        pass("selected-fragment real model wire, no unrelated source text/history/key; preview inert; explicit CAS v2 native export, immutable V1 artifact+external copy, stale revision/version rejected")

        // A long declared document uses two bounded synthesis sections with
        // stable target identity. Failure in the second retains real first text.
        val long=task("Создай DOCX на 6 страниц о матрицах и интегралах")
        val first="# Матрицы и интегралы\n## Первая часть\nОбъяснение матриц и проверка определителя."
        val second="## Вторая часть\nОбъяснение интеграла и проверка результата."
        var target=""
        val lw=Wire120{n,frame->
            val p=payload120(frame)
            when(n){
                1->{check(!p.has("output_targets"));Reply120(plan120())}
                2->{check(p.getString("document_section")=="first");target=p.getJSONArray("output_targets").getJSONObject(0).getString("step_id")
                    Reply120(result120(p,first))}
                3->{check(p.getString("document_section")=="second"&&p.getJSONArray("output_targets").getJSONObject(0).getString("step_id")==target)
                    check(p.getJSONArray("previous_file_drafts").getJSONObject(0).getString("content")==first)
                    Reply120(result120(p,second),finish="length")}
                else->error("unexpected automatic replay")
            }}
        val partial=run(long,lw)
        check(partial.status==WorkStatus.FAILED&&partial.modelCalls==3&&lw.frames.size==3&&partial.artifacts.isEmpty()){partial.error.orEmpty()}
        val completedFirst=partial.steps.single{WorkPlan.documentSection(it)=="first"}
        check(completedFirst.status==WorkStepStatus.COMPLETED&&completedFirst.outputFiles.single().text==first)
        val resume=Wire120{n,frame->
            check(n==1)
            val p=payload120(frame)
            check(p.getString("document_section")=="second"&&p.getJSONArray("output_targets").getJSONObject(0).getString("step_id")==target)
            check(p.getJSONArray("previous_file_drafts").getJSONObject(0).getString("content")==first)
            Reply120(result120(p,second))
        }
        val joined=run(repo.getWorkTask(long.id)!!,resume)
        check(joined.status==WorkStatus.COMPLETE&&joined.modelCalls==4&&resume.frames.size==1&&joined.artifacts.size==1){joined.error.orEmpty()}
        val contents=xml120(bytes(joined))
        check(contents.contains("Первая часть")&&contents.contains("Вторая часть"))
        check(contents.split("Первая часть").size==2&&contents.split("Вторая часть").size==2)
        lw.assertActual();resume.assertActual()
        pass("long declared DOCX planner + two real sections, second truncated no file, first exact checkpoint retained, explicit resume only second with stable target and combined native artifact")
        println("$groups independent fast Work/actual document edit scenario groups passed")
    } finally {home.deleteRecursively()}
}
