package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object NoCalcResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
private fun f(n:String)=WorkInput(newLocalId(),"${n}.txt","text/plain","${n}_LOCAL_EVIDENCE")
private fun steps(files:List<WorkInput>,expression:String="0.1+0.2",review:Boolean=false):List<JSONObject>{
    val read=files.map{JSONObject().put("tool","read_document").put("title","Read").put("file_id",it.id)}
    val calc=JSONObject().put("tool","calculate").put("title","Calculate").put("expression",expression)
    val compose=JSONObject().put("tool","compose").put("title","Compose").put("instruction","Use computed value")
    val check=JSONObject().put("tool","review").put("title","Review").put("instruction","Check value")
    val save=JSONObject().put("tool","save_artifact").put("title","Save")
    return read+calc+compose+(if(review)listOf(check) else emptyList())+save
}
private fun plan(s:List<JSONObject>)=JSONObject().put("steps",JSONArray(s)).toString()
private fun content(s:String)=JSONObject().put("content",s).toString()
fun main(){
    val home=Files.createTempDirectory("spark-work-calc-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoCalcResolver)
    val repo=WorkspaceRepository(ctx)
    var groups=0
    fun test(label:String, action:()->Unit){action();groups++;println("PASS: $label")}
    fun make(files:List<WorkInput> = listOf(f("SELECTED")))=repo.createWorkTask("Calculator","Compute 0.1+0.2 exactly",files,
        ArtifactFormat.TXT,"calculation","https://calc.invalid/v1","fixture")
    fun run(t:WorkTask,available:Boolean,calc:(String)->WorkCalculation,call:ApiCall=ApiCall(),
            model:(WorkTask,List<RequestMessage>,ApiCall,(String)->Unit)->Unit):WorkTask =
        checkNotNull(WorkRunner.run(t.id,call,WorkBackend(
            get=repo::getWorkTask,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
            model={current,messages,api,delta->model(current,messages,api,delta);null},
            calculatorAvailable={available},calculate=calc
        )))
    try{
        test("CALCULATE strict optional local tool, only when available; one expression, after selected reads and before compose, initial seven-step cap"){
            val t=make(List(4){f("D$it")})
            val s=steps(t.files)
            check(s.size==7)
            check(runCatching{WorkPlan.parse(plan(s),t)}.isFailure)
            val parsed=WorkPlan.parse(plan(s),t,calculatorAvailable=true)
            check(parsed.size==7&&parsed[4].tool==WorkTool.CALCULATE)
            val wrongs=listOf(
                plan(s.take(4)+s[4]+s[4]+s.drop(5)),
                plan(listOf(s[4])+s.take(4)+s.drop(5)),
                plan(s.take(4)+s[5]+s[4]+s.last()),
                plan(steps(t.files,"1;exec('/private/secret')")),
                plan(steps(t.files,"x=2")),
                plan(steps(t.files,"a".repeat(4_097))),
                plan(s.toMutableList().apply{set(4,JSONObject(s[4].toString()).put("path","/private/key"))}),
                plan(steps(t.files,review=true))
            )
            wrongs.forEachIndexed{i,json->check(runCatching{WorkPlan.parse(json,t,calculatorAvailable=true)}.isFailure){"invalid calc plan $i accepted"}}
        }
        test("enabled calculator runs exactly once locally, no extra paid-model call; local provenance and result fed to actual artifact"){
            val t=make();var modelCalls=0;var calcCalls=0
            val out=run(t,true,{expr->
                calcCalls++;check(expr=="0.1+0.2")
                val durable=repo.getWorkTask(t.id)!!
                check(durable.modelCalls==1&&durable.steps.first().status==WorkStepStatus.COMPLETED)
                WorkCalculation("3","10","0.3",true)
            }){_,messages,_,delta->
                modelCalls++
                val wire=messages.joinToString("\n"){it.text}
                if(modelCalls==1){check("calculate" in wire);delta(plan(steps(t.files)))}
                else if(modelCalls==2){
                    check("local_calculation" in wire&&"0.1+0.2" in wire&&"numerator" in wire&&"denominator" in wire&&"0.3" in wire&&t.files.single().text in wire)
                    delta(content("Exact result is 3/10."))
                }else error("unexpected provider")
            }
            check(out.status==WorkStatus.COMPLETE&&out.modelCalls==2&&modelCalls==2&&calcCalls==1)
            val result=JSONObject(out.steps.single{it.tool==WorkTool.CALCULATE}.output)
            check(result.getString("numerator")=="3"&&result.getString("denominator")=="10"&&result.getString("decimal")=="0.3"&&result.getBoolean("decimalExact"))
            check(repo.openArtifact(out.id,out.artifacts.single().id)!!.use{String(it.readBytes(),Charsets.UTF_8)}=="Exact result is 3/10.")
        }
        test("planner automatically chooses actual local calculator for natural numeric task without tool keyword; no extra model call"){
            val t=repo.createWorkTask("Скидка","Цена 100 рублей, скидка 12.5 процента. Какова итоговая цена?",emptyList(),
                ArtifactFormat.TXT,"calculation","https://calc.invalid/v1","fixture")
            var modelCalls=0;var calcCalls=0
            val out=run(t,true,{expr->
                calcCalls++;check(expr=="100*(1-12.5/100)")
                WorkCalculation("175","2","87.5",true)
            }){_,messages,_,delta->
                modelCalls++
                val wire=messages.joinToString("\n"){it.text}
                if(modelCalls==1){check(wire.contains("even when the user did not say calculator"));delta(plan(steps(t.files,"100*(1-12.5/100)")))}
                else if(modelCalls==2){check(wire.contains("87.5")&&wire.contains("local_calculation"));delta(content("Итоговая цена 87,5 рубля."))}
                else error("unexpected extra model")
            }
            check(out.status==WorkStatus.COMPLETE&&calcCalls==1&&modelCalls==2&&out.modelCalls==2)
        }
        test("unavailable calculator never advertised, hostile model plan rejected; explicit arithmetic failure persisted without extra model call/fabricated fallback"){
            val t=make();var calls=0
            val disabled=run(t,false,{error("disabled tool executed")}){_,messages,_,delta->
                calls++;val wire=messages.joinToString("\n"){it.text}
                check("\"tool\":\"calculate\"" !in wire)
                delta(plan(steps(t.files)))
            }
            check(disabled.status==WorkStatus.FAILED&&calls==1&&disabled.modelCalls==1&&disabled.artifacts.isEmpty())
            val e=make();var calcCalls=0;var modelCalls=0
            val failed=run(e,true,{expr->
                calcCalls++;check(expr=="1/0");throw WorkFailure("division by zero")
            }){_,_,_,delta->
                modelCalls++;delta(plan(steps(e.files,expression="1/0")))
            }
            check(failed.status==WorkStatus.FAILED&&failed.artifacts.isEmpty()&&calcCalls==1&&modelCalls==1&&failed.modelCalls==1)
            check(failed.steps.single{it.tool==WorkTool.CALCULATE}.status==WorkStepStatus.FAILED)
        }
        test("resume after completed local calculation does not repeat it, even if native becomes unavailable; persisted result still used"){
            val t=make();val call=ApiCall();var modelCalls=0;var calcCalls=0
            val stop=run(t,true,{calcCalls++;WorkCalculation("3","10","0.3",true)},call){_,_,api,delta->
                modelCalls++
                if(modelCalls==1)delta(plan(steps(t.files)))else{api.cancel();api.check()}
            }
            check(stop.status==WorkStatus.STOPPED&&stop.modelCalls==2&&calcCalls==1)
            val saved=stop.steps.single{it.tool==WorkTool.CALCULATE}
            check(saved.status==WorkStepStatus.COMPLETED&&JSONObject(saved.output).getString("numerator")=="3")
            var newCalls=0
            val done=run(stop,false,{error("completed calculator repeated")}){_,messages,_,delta->
                newCalls++;check(messages.joinToString("\n"){it.text}.contains("numerator")&&messages.joinToString("\n"){it.text}.contains("0.3"));delta(content("Resumed result"))
            }
            check(done.status==WorkStatus.COMPLETE&&done.modelCalls==3&&newCalls==1)
            check(done.steps.single{it.tool==WorkTool.CALCULATE}==saved)
        }
        println("$groups Work local calculator integration groups passed (production runner; injected deterministic test calculator, not Android JNI execution)")
    }finally{home.deleteRecursively()}
}
