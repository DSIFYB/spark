package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

private object NoLongWordResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external read")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external read")
    override fun openInputStream(uri:Uri):InputStream?=error("no external read")
}
private const val WORD_NS="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
private const val PROMPT="сделай документ на 10 страниц word о мат. анализ, покажи матрицы и интегралы и задачи с ними, подключи агента high, дай ему доп. задачи"
private const val DELEGATED="Подбери дополнительные задачи по матрицам и интегралам"

/** Recover actual XML paragraphs and tab characters, not just ZIP magic. */
private fun decodeWord(bytes:ByteArray):Pair<String,Int>{
    ZipInputStream(ByteArrayInputStream(bytes)).use{zip->
        val entries=mutableMapOf<String,ByteArray>()
        while(true){val e=zip.nextEntry?:break;entries[e.name]=zip.readBytes()}
        check(entries.keys.containsAll(listOf("word/document.xml","[Content_Types].xml","_rels/.rels")))
        val factory=DocumentBuilderFactory.newInstance().apply{
            isNamespaceAware=true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl",true)
            setFeature("http://xml.org/sax/features/external-general-entities",false)
            setFeature("http://xml.org/sax/features/external-parameter-entities",false)
        }
        val document=factory.newDocumentBuilder().parse(ByteArrayInputStream(entries.getValue("word/document.xml")))
        val paras=document.getElementsByTagNameNS(WORD_NS,"p")
        var pageBreaks=0
        val text=(0 until paras.length).joinToString("\n"){i->
            val part=StringBuilder()
            fun walk(node:org.w3c.dom.Node){
                if(node.namespaceURI==WORD_NS&&node.localName=="t")part.append(node.textContent)
                else if(node.namespaceURI==WORD_NS&&node.localName=="tab")part.append('\t')
                else if(node.namespaceURI==WORD_NS&&node.localName=="br"&&node.attributes.getNamedItemNS(WORD_NS,"type")?.nodeValue=="page"){
                    pageBreaks++;part.append("[PAGE_BREAK]")
                }
                else{var child=node.firstChild;while(child!=null){walk(child);child=child.nextSibling}}
            }
            walk(paras.item(i));part.toString()
        }
        return text to pageBreaks
    }
}

fun main(){
    val home=Files.createTempDirectory("spark-long-word-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoLongWordResolver)
    val repo=WorkspaceRepository(ctx)
    val endpoint="https://qa-word.invalid/v1"
    val content=buildString{
        appendLine("МАТЕМАТИЧЕСКИЙ АНАЛИЗ — ТЕОРИЯ И ПРАКТИКА")
        for(section in 1..10){
            if(section>1)appendLine("[PAGE_BREAK]")
            appendLine("Раздел $section. Определения, матрицы, интегралы и упражнения")
            repeat(43){i->
                appendLine("Пример $section.${i+1}: A = [[1, 2], [3, 4]]; det A = 4 − 6 = −2. Матрица B = A².")
                appendLine("Вычислим ∫₀¹ x² dx = 1/3; при 0 < x < 1 выполняется x² < x & x > 0. Обоснуй переход.")
                appendLine("Матрица:\t1\t2\t3; вектор u = (α, β, γ). Проверь вычисления, затем объясни ответ своими словами.")
                if(i==0)appendLine("LaTeX: \\frac{1}{3}, \\begin{pmatrix}1&2\\\\3&4\\end{pmatrix}, \\alpha + \\beta.")
            }
        }
        append("КОНЕЦ — контрольная задача: вычисли интеграл и определитель, затем сравни ответы.")
    }
    check(content.length in 100_001..199_999){"fixture length ${content.length}"}
    data class Outcome(val saved:WorkTask,val calls:List<String>,val written:Int)
    fun run(source:String,corruptMathEscapes:Boolean=false,truncateEnvelope:Boolean=false,providerTruncated:Boolean=false):Outcome{
        val task=repo.createWorkTask("Математический анализ",PROMPT,baseUrl=endpoint,model="fixture-model",reasoning="high",
            autoOutputs=true,helperAvailableEfforts=listOf("high"))
        val called=mutableListOf<String>();var written=0
        val result=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(get=repo::getWorkTask,checkpoint=repo::checkpoint,
            writeArtifact={id,step,name,fmt,text->written++;check(fmt==ArtifactFormat.DOCX);repo.writeArtifact(id,step,name,fmt,text)},
            model={_,_,_,_->error("exercise actual Work modelInfo route")},
            modelInfo={current,messages,api,onInfo,delta->
                api.check();check(current.id==task.id&&current.baseUrl==endpoint&&current.model=="fixture-model"&&current.reasoning=="high")
                val payload=JSONObject(messages.last().text)
                val answer=when{
                    payload.has("helper_assignment")->{called+="helper";check(payload.getString("helper_assignment")==DELEGATED);"Дополнительные задания: матрицы и интегралы."}
                    payload.has("output_targets")->{called+="compose";check(payload.getString("user_task")==PROMPT&&payload.has("auxiliary_agent_evidence"))
                        val target=payload.getJSONArray("output_targets").getJSONObject(0)
                        JSONObject().put("answer","Документ готов").put("files",JSONArray().put(JSONObject().put("step_id",target.getString("step_id")).put("content",source))).toString().let{json->
                            // Real model mistake: one slash instead of two in JSON for
                            // LaTeX frac/begin. JSON decodes control escapes; document
                            // normalizer should repair those exact known TeX suffixes.
                            val repairedFixture=if(corruptMathEscapes)json.replace("\\\\frac","\\frac").replace("\\\\begin","\\begin")else json
                            if(truncateEnvelope)repairedFixture.dropLast(2)else repairedFixture
                        }}
                    else->{called+="plan";check(payload.getString("user_task")==PROMPT)
                        JSONObject().put("steps",JSONArray().put(JSONObject().put("tool","compose").put("title","Подготовить документ").put("instruction","Теория и все примеры"))
                            .put(JSONObject().put("tool","save_artifact").put("title","Сохранить Word").put("name","analysis.docx").put("format","docx")))
                            .put("helper_assignment",DELEGATED).toString()}
                }
                for(part in answer.chunked(2048)){api.check();delta(part)}
                if(providerTruncated&&payload.has("output_targets"))onInfo(ApiResponseInfo(outputTruncated=true))
                null
            })))
        return Outcome(result,called,written)
    }
    try{
        val long=run(content,corruptMathEscapes=true)
        check(long.saved.status==WorkStatus.COMPLETE&&long.saved.modelCalls==3&&long.calls==listOf("plan","helper","compose")&&long.written==1){long.saved.error.orEmpty()}
        val reloaded=WorkspaceRepository(ctx).getWorkTask(long.saved.id)!!
        check(reloaded==long.saved&&reloaded.artifacts.size==1)
        check(workHelperPresence(reloaded)?.task==DELEGATED)
        val bytes=repo.openArtifact(reloaded.id,reloaded.artifacts.single().id)!!.use{it.readBytes()}
        check(bytes.size.toLong()==reloaded.artifacts.single().sizeBytes)
        val decoded=decodeWord(bytes)
        check(decoded.first==content&&decoded.second==9){"Actual Word XML round-trip changed/truncated content or lost explicit page breaks"}
        println("PASS long ${content.length}-character Russian math DOCX through exact helper/plan/compose budget (3 calls), repaired narrow TeX JSON escapes, actual zipped XML preserves every paragraph, tab, matrix, inequality, integral and final exercise plus nine explicit page breaks")

        val oversized=run("x".repeat(WorkDocumentText.MAX_DOCUMENT_CHARS+1))
        check(oversized.saved.status==WorkStatus.FAILED&&oversized.saved.artifacts.isEmpty()&&oversized.written==0&&oversized.saved.modelCalls==3&&oversized.calls==listOf("plan","helper","compose"))
        check(!oversized.saved.error.isNullOrBlank())
        check(repo.openArtifact(reloaded.id,reloaded.artifacts.single().id)!!.use{it.readBytes()}.contentEquals(bytes))
        println("PASS per-file oversize rejected without silently truncated file, paid retry or changing earlier completed artifact")
        val bad=run("Невалидный контрольный символ \u0000 в тексте")
        check(bad.saved.status==WorkStatus.FAILED&&bad.saved.artifacts.isEmpty()&&bad.written==0&&bad.saved.modelCalls==3&&bad.calls==listOf("plan","helper","compose"))
        println("PASS unknown control still rejected, repair applies only supported document math escapes, no fallback or fake artifact")
        val cut=run("Неоконченная модельная выдача",truncateEnvelope=true)
        check(cut.saved.status==WorkStatus.FAILED&&cut.saved.artifacts.isEmpty()&&cut.written==0&&cut.saved.modelCalls==3&&cut.calls==listOf("plan","helper","compose"))
        println("PASS incomplete model JSON rejected, no auto replay or fabricated Word")
        val limited=run("Формально валидный, но ограниченный ответ",providerTruncated=true)
        check(limited.saved.status==WorkStatus.FAILED&&limited.saved.artifacts.isEmpty()&&limited.written==0&&limited.saved.modelCalls==3&&limited.calls==listOf("plan","helper","compose"))
        check(limited.saved.error?.contains("лимит",ignoreCase=true)==true)
        println("PASS actual provider truncation metadata prevents a valid-looking partial document from being marked saved")
    } finally {home.deleteRecursively()}
}
