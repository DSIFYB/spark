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
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream

private object NoParallelWorkResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external read")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external read")
    override fun openInputStream(uri:Uri):InputStream?=error("no external read")
}
private const val ENDPOINT="https://parallel-work-fixture.invalid/v1"
private const val MODEL="parallel-frozen-model"
private const val PROMPT="Создай report.docx и отдельную заметку note.md"
private const val DOC_TEXT="Готовый документ: отчёт по воде"
private const val MD_TEXT="# Заметка\n\nНезависимая Markdown-заметка"
private fun compose()=JSONObject().put("tool","compose").put("title","Compose requested result").put("instruction","Prepare distinct requested outputs from selected sources")
private fun review()=JSONObject().put("tool","review").put("title","Review").put("instruction","Check prior result")
private fun save(name:String,format:String,group:String?=null)=JSONObject().put("tool","save_artifact").put("title","Save $name").put("name",name).put("format",format).apply{if(group!=null)put("parallel_group",group)}
private fun read(f:WorkInput)=JSONObject().put("tool","read_document").put("title","Read selected document").put("file_id",f.id)
private fun plan(vararg steps:JSONObject)=JSONObject().put("steps",JSONArray(steps.toList())).toString()
private fun twoPlan(grouped:Boolean=true,f:WorkInput?=null,withReview:Boolean=false)=plan(*buildList{
    f?.let{add(read(it))};add(compose());if(withReview)add(review());add(save("report.docx","docx","1".takeIf{grouped}));add(save("note.md","md","2".takeIf{grouped}))
}.toTypedArray())
private fun targets(msgs:List<RequestMessage>):List<Pair<String,ArtifactFormat>>{
    val a=JSONObject(msgs.last().text).getJSONArray("output_targets")
    return List(a.length()){i->a.getJSONObject(i).let{it.getString("step_id") to ArtifactFormat.entries.single{f->f.extension==it.getString("format")}}}
}
private fun result(targets:List<Pair<String,ArtifactFormat>>,duplicate:Boolean=false):String=JSONObject().put("answer","Подготовлен текст для ${targets.joinToString{it.second.extension}}").put("files",JSONArray(targets.map{(id,format)->
    JSONObject().put("step_id",id).put("content",if(duplicate||format in setOf(ArtifactFormat.DOCX,ArtifactFormat.PDF))DOC_TEXT else MD_TEXT)
})).toString()
private fun zipXml(b:ByteArray):String=ZipInputStream(ByteArrayInputStream(b)).use{z->while(true){val e=z.nextEntry?:break;if(e.name=="word/document.xml")return@use String(z.readBytes(),Charsets.UTF_8)};error("Missing real DOCX XML")}
private fun await(l:CountDownLatch,label:String){check(l.await(12,TimeUnit.SECONDS)){"timeout: $label"}}
private fun waitCanceled(c:ApiCall){val end=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);while(!c.isCanceled&&System.nanoTime()<end)Thread.sleep(4);check(c.isCanceled){"child cancellation not propagated"}}
private class FixtureConnection:HttpURLConnection(URL("https://parallel-fixture.invalid/never-network")){
    val disconnected=CountDownLatch(1)
    override fun disconnect(){disconnected.countDown()}
    override fun usingProxy()=false
    override fun connect(){error("synthetic connection; no network")}
}

fun main(){
    val home=Files.createTempDirectory("spark-work-parallel-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoParallelWorkResolver)
    val repo=WorkspaceRepository(ctx)
    var groups=0
    val writes=CopyOnWriteArrayList<String>()
    fun test(label:String,f:()->Unit){writes.clear();f();groups++;println("PASS: $label")}
    fun task(prompt:String=PROMPT,helper:Boolean=true,files:List<WorkInput> = emptyList())=repo.createWorkTask(
        title="Parallel Work fixture",prompt=prompt,files=files,baseUrl=ENDPOINT,model=MODEL,reasoning="high",temperature=0.3,
        autoOutputs=true,parallelHelper=helper)
    fun run(t:WorkTask,parent:ApiCall=ApiCall(),after:(WorkTask)->Unit={},model:(WorkTask,List<RequestMessage>,ApiCall,(String)->Unit)->Unit):WorkTask = checkNotNull(WorkRunner.run(t.id,parent,WorkBackend(
        get=repo::getWorkTask,
        checkpoint={id,rev,transform->repo.checkpoint(id,rev,transform)?.also(after)},
        writeArtifact={id,step,n,fmt,txt->
            // No local file starts until the validated merged compose output is durable.
            val current=repo.getWorkTask(id)!!
            val completed=current.steps.lastOrNull{it.tool in setOf(WorkTool.COMPOSE,WorkTool.REVIEW)&&it.status==WorkStepStatus.COMPLETED}?:error("premature file write")
            check(completed.outputFiles.singleOrNull{it.stepId==step}?.text==txt)
            writes.add(step);repo.writeArtifact(id,step,n,fmt,txt)
        },
        model={current,msgs,api,delta->
            val durable=repo.getWorkTask(current.id)!!
            check(current.model==MODEL&&current.baseUrl==ENDPOINT&&current.reasoning=="high"&&current.temperature==0.3)
            check(durable.modelCalls>=current.modelCalls&&durable.modelCalls in 1..6&&current.id==t.id)
            model(current,msgs,api,delta);null
        }
    )))
    fun assertTwoFiles(done:WorkTask){
        check(done.status==WorkStatus.COMPLETE&&done.artifacts.size==2&&writes.distinct().size==2){"status=${done.status} error=${done.error} events=${done.events.map{it.text}}"}
        val doc=repo.openArtifact(done.id,done.artifacts.single{it.format==ArtifactFormat.DOCX}.id)!!.use{it.readBytes()}
        val md=repo.openArtifact(done.id,done.artifacts.single{it.format==ArtifactFormat.MD}.id)!!.use{it.readBytes()}
        check(DOC_TEXT in zipXml(doc)&&String(md,Charsets.UTF_8)==MD_TEXT)
        val result=done.steps.last{it.tool in setOf(WorkTool.COMPOSE,WorkTool.REVIEW)}
        check(result.outputFiles.map{it.stepId}.toSet()==done.artifacts.map{it.id}.toSet()&&result.output.isNotBlank())
        check(WorkspaceRepository(ctx).getWorkTask(done.id)==done)
    }
    try{
        test("enabled + marked independence: two REAL overlapping worker invocations, different disjoint app IDs, same frozen provider and pre-dispatch durable attempt count; merged output before actual DOCX+MD writes"){
            val f=WorkInput(newLocalId(),"selected.txt","text/plain","EXPLICIT_SELECTED_EVIDENCE")
            val other=task("Other private task",files=listOf(f.copy(id=newLocalId(),text="OTHER_PRIVATE_TASK")))
            val t=task(files=listOf(f));val parent=ApiCall();val calls=AtomicInteger();val entered=CountDownLatch(2);val active=AtomicInteger();val peak=AtomicInteger();val threadIds=ConcurrentHashMap.newKeySet<Long>();val handles=ConcurrentHashMap.newKeySet<ApiCall>();val subsets=CopyOnWriteArrayList<Set<String>>();val durableCounts=CopyOnWriteArrayList<Int>();val workerIds=ConcurrentHashMap.newKeySet<Int>()
            val done=run(t,parent){current,msgs,api,delta->
                val n=calls.incrementAndGet();val wire=msgs.joinToString("\n"){it.text}
                check(PROMPT in wire&&"OTHER_PRIVATE_TASK" !in wire)
                if(n==1){check(api===parent&&f.id in wire&&f.text !in wire&&JSONObject(msgs.last().text).getBoolean("parallel_helper_enabled"));delta(twoPlan(f=f));return@run}
                val target=targets(msgs);check(target.size==1&&f.text in wire&&workerIds.add(JSONObject(msgs.last().text).getInt("parallel_worker")))
                check(api!==parent&&handles.add(api));threadIds.add(Thread.currentThread().id)
                subsets.add(target.map{it.first}.toSet());durableCounts.add(repo.getWorkTask(t.id)!!.modelCalls)
                val now=active.incrementAndGet();peak.updateAndGet{maxOf(it,now)}
                try{
                    entered.countDown();await(entered,"two branches must overlap inside model callback")
                    check(repo.getWorkTask(t.id)!!.modelCalls==3&&writes.isEmpty()&&repo.getWorkTask(t.id)!!.artifacts.isEmpty())
                    check(current.modelCalls in 2..3)
                    delta(result(target))
                }finally{active.decrementAndGet()}
            }
            check(calls.get()==3&&done.modelCalls==3&&peak.get()==2&&threadIds.size==2&&handles.size==2&&active.get()==0)
            check(subsets.size==2&&subsets[0].intersect(subsets[1]).isEmpty()&&subsets.flatten().toSet()==done.artifacts.map{it.id}.toSet())
            check(durableCounts.all{it==3}&&workerIds==setOf(1,2)&&repo.getWorkTask(other.id)!!.status==WorkStatus.DRAFT)
            for(worker in 1..2){val labels=done.events.map{it.text};val start=labels.indexOfFirst{it.startsWith("Агент $worker начал подготовку")};val end=labels.indexOfFirst{it.startsWith("Агент $worker завершил проверяемое содержимое")};check(start>=0&&end>start)}
            assertTwoFiles(done)
        }
        test("helper disabled, enabled but no independence marker, single output and plan requiring review: ordinary sequential calls, no hidden extra worker"){
            for(helper in listOf(false,true)){
                writes.clear();val t=task(helper=helper);val parent=ApiCall();var calls=0
                val done=run(t,parent){_,msgs,api,delta->
                    check(api===parent);calls++
                    if(calls==1){check(JSONObject(msgs.last().text).getBoolean("parallel_helper_enabled")==helper);delta(twoPlan(grouped=false))}else if(calls==2){check(targets(msgs).size==2&&!JSONObject(msgs.last().text).has("parallel_worker"));delta(result(targets(msgs)))}else error("unexpected helper")
                }
                check(calls==2&&done.modelCalls==2);assertTwoFiles(done)
            }
            writes.clear();val single=task("Создай report.docx");var calls=0;val parent=ApiCall()
            val done=run(single,parent){_,msgs,api,delta->check(api===parent);calls++;if(calls==1)delta(plan(compose(),save("report.docx","docx")))else if(calls==2)delta(result(targets(msgs)))else error("extra worker")}
            check(done.status==WorkStatus.COMPLETE&&calls==2&&done.modelCalls==2&&done.artifacts.size==1&&writes.size==1)
            writes.clear();val reviewTask=task();var seen=0
            val reviewed=run(reviewTask,parent){_,msgs,api,delta->check(api===parent);seen++;if(seen==1)delta(twoPlan(grouped=false,withReview=true))else if(seen in 2..3)delta(result(targets(msgs)))else error("extra helper")}
            check(seen==3&&reviewed.modelCalls==3);assertTwoFiles(reviewed)
        }
        test("strict independence groups: assigned together and disjoint, no unknown groups/partial/one-sided/disabled/initial review; linked DOCX/PDF same document not arbitrarily split"){
            val t=task();val valid=WorkPlan.parse(twoPlan(),t);check(valid.count{it.outputTarget?.parallelGroup==1}==1&&valid.count{it.outputTarget?.parallelGroup==2}==1)
            val invalids=listOf(
                plan(compose(),save("report.docx","docx","1"),save("note.md","md")),
                plan(compose(),save("report.docx","docx","1"),save("note.md","md","1")),
                plan(compose(),save("report.docx","docx","3"),save("note.md","md","2")),
                plan(compose(),save("report.docx","docx").put("parallel_group",1),save("note.md","md","2")),
                plan(compose().put("parallel_group","1"),save("report.docx","docx","1"),save("note.md","md","2")),
                twoPlan(grouped=true,withReview=true)
            )
            invalids.forEachIndexed{i,p->check(runCatching{WorkPlan.parse(p,t)}.isFailure){"invalid grouping $i accepted"}}
            check(runCatching{WorkPlan.parse(twoPlan(),task(helper=false))}.isFailure)
            val paired=task("Создай один документ report.docx и report.pdf, а также отдельную заметку note.md")
            val pairedGood=WorkPlan.parse(plan(compose(),save("report.docx","docx","1"),save("report.pdf","pdf","1"),save("note.md","md","2")),paired)
            check(pairedGood.filter{it.outputTarget?.parallelGroup==1}.size==2&&pairedGood.count{it.outputTarget?.parallelGroup==2}==1)
            // Contradictory grouping may be preserved for audit, but must actually
            // fall back to one full-target synthesis, never separated DOCX/PDF workers.
            val pairedSplit=plan(compose(),save("report.docx","docx","1"),save("report.pdf","pdf","2"),save("note.md","md","2"))
            val parent=ApiCall();var calls=0
            val stopped=run(paired,parent,after={if(it.steps.any{s->s.tool==WorkTool.COMPOSE&&s.status==WorkStepStatus.COMPLETED})parent.cancel()}){_,msgs,api,delta->
                calls++;check(api===parent)
                if(calls==1)delta(pairedSplit)else if(calls==2){check(targets(msgs).size==3);delta(result(targets(msgs),duplicate=false))}else error("paired document incorrectly split")
            }
            // Stop before Android PDF is encoded; other fixture covers actual local writers.
            check(calls==2&&stopped.status==WorkStatus.STOPPED&&stopped.modelCalls==2&&stopped.artifacts.isEmpty()&&writes.isEmpty()){stopped.error.orEmpty()}
        }
        test("worker failure cancels sibling real ApiCall and waits for both callbacks to exit; no partial compose or files, explicit resume only under same 6-attempt cap"){
            val t=task();val parent=ApiCall();val calls=AtomicInteger();val entered=CountDownLatch(2);val siblingCanceled=CountDownLatch(1);val exited=CountDownLatch(2);val conn=FixtureConnection();val childHandles=ConcurrentHashMap.newKeySet<ApiCall>()
            val failed=run(t,parent){_,msgs,api,delta->
                val n=calls.incrementAndGet();if(n==1){delta(twoPlan());return@run}
                val target=targets(msgs).single();check(api!==parent&&childHandles.add(api))
                try{
                    if(target.second==ArtifactFormat.MD)api.attach(conn)
                    entered.countDown();await(entered,"sibling started")
                    if(target.second==ArtifactFormat.DOCX)throw ApiException("fixture HTTP 429",429)
                    waitCanceled(api);await(conn.disconnected,"sibling actual connection disconnected");siblingCanceled.countDown();api.check()
                }finally{if(target.second==ArtifactFormat.MD)api.detach(conn);exited.countDown()}
            }
            check(failed.status==WorkStatus.FAILED&&failed.modelCalls==3&&calls.get()==3&&!parent.isCanceled&&writes.isEmpty()&&failed.artifacts.isEmpty()){"failed=${failed.status}, ${failed.error}"}
            check(exited.count==0L&&siblingCanceled.count==0L&&failed.steps.first{it.tool==WorkTool.COMPOSE}.status!=WorkStepStatus.COMPLETED)
            val resumedCalls=AtomicInteger();val retryEntered=CountDownLatch(2)
            val done=run(failed){_,msgs,_,delta->resumedCalls.incrementAndGet();retryEntered.countDown();await(retryEntered,"both explicit resumed branches");delta(result(targets(msgs)))}
            check(resumedCalls.get()==2&&done.modelCalls==5&&done.id==failed.id&&done.steps.map{it.id}==failed.steps.map{it.id});assertTwoFiles(done)
        }
        test("explicit parent STOP reaches both distinct worker transports, joins both before terminal return and saves no phantom output"){
            val t=task();val parent=ApiCall();val entered=CountDownLatch(2);val exited=CountDownLatch(2);val calls=AtomicInteger();val handles=ConcurrentHashMap.newKeySet<ApiCall>();val conns=CopyOnWriteArrayList<FixtureConnection>();val pool=Executors.newSingleThreadExecutor()
            try{
                val future=pool.submit<WorkTask>{run(t,parent){_,msgs,api,delta->
                    if(calls.incrementAndGet()==1){delta(twoPlan());return@run}
                    check(targets(msgs).size==1&&api!==parent&&handles.add(api));val conn=FixtureConnection();conns.add(conn);api.attach(conn)
                    try{entered.countDown();waitCanceled(api);await(conn.disconnected,"child connection stopped");api.check()}finally{api.detach(conn);exited.countDown()}
                }}
                await(entered,"both worker transports active");check(repo.getWorkTask(t.id)!!.modelCalls==3&&writes.isEmpty())
                parent.cancel()
                val stopped=future.get(15,TimeUnit.SECONDS)
                check(stopped.status==WorkStatus.STOPPED&&stopped.modelCalls==3&&calls.get()==3&&exited.count==0L&&handles.size==2&&handles.all{it.isCanceled})
                check(conns.size==2&&conns.all{it.disconnected.count==0L}&&writes.isEmpty()&&stopped.artifacts.isEmpty())
                check(stopped.steps.first{it.tool==WorkTool.COMPOSE}.outputFiles.isEmpty())
            }finally{parent.cancel();pool.shutdownNow()}
        }
        test("one remaining cumulative model attempt: explicit resume uses one sequential synthesis for all targets, no hidden extra/over cap; no automatic replay at cap"){
            val t=task();val parent=ApiCall();var calls=0
            val stopped=run(t,parent,after={if(it.status==WorkStatus.RUNNING&&it.steps.isNotEmpty())parent.cancel()}){_,_,_,delta->calls++;delta(twoPlan())}
            check(stopped.status==WorkStatus.STOPPED&&stopped.modelCalls==1&&stopped.steps.isNotEmpty()&&calls==1&&writes.isEmpty())
            var capped=stopped;repeat(4){capped=repo.checkpoint(capped.id,capped.revision){it.copy(modelCalls=it.modelCalls+1)}!!}
            check(capped.modelCalls==5)
            val exhausted=repo.checkpoint(capped.id,capped.revision){it.copy(modelCalls=6)}!!
            check(!WorkRunner.canResume(exhausted));val blocked=run(exhausted){_,_,_,_->error("paid over cap")}
            check(blocked.modelCalls==6&&blocked.status!=WorkStatus.COMPLETE&&blocked.artifacts.isEmpty()&&writes.isEmpty())
            // Separate fixture with one remaining charged attempt, never decrease persisted budget.
            val remaining=task();val p2=ApiCall()
            var one=run(remaining,p2,after={if(it.status==WorkStatus.RUNNING&&it.steps.isNotEmpty())p2.cancel()}){_,_,_,delta->delta(twoPlan())}
            repeat(4){one=repo.checkpoint(one.id,one.revision){it.copy(modelCalls=it.modelCalls+1)}!!}
            val resumed=ApiCall();var resumedCalls=0
            val done=run(one,resumed){_,msgs,api,delta->resumedCalls++;check(api===resumed&&targets(msgs).size==2);delta(result(targets(msgs)))}
            check(resumedCalls==1&&done.modelCalls==6);assertTwoFiles(done)
        }
        test("merged full response is validated across independent groups: forged other target ID or duplicate requested Markdown note cannot produce any artifact"){
            for(kind in listOf("wrong-id","duplicate-note")){
                writes.clear();val t=task();val calls=AtomicInteger();val entered=CountDownLatch(2)
                val bad=run(t){current,msgs,_,delta->
                    if(calls.incrementAndGet()==1){delta(twoPlan());return@run}
                    val own=targets(msgs);check(own.size==1);entered.countDown();await(entered,"both validation branches")
                    if(kind=="wrong-id"&&own.single().second==ArtifactFormat.DOCX){
                        val other=current.steps.single{it.outputTarget?.format==ArtifactFormat.MD}
                        delta(result(listOf(other.id to ArtifactFormat.MD)))
                    }else delta(result(own,duplicate=kind=="duplicate-note"))
                }
                check(bad.status==WorkStatus.FAILED&&bad.modelCalls==3&&calls.get()==3&&writes.isEmpty()&&bad.artifacts.isEmpty()){kind+": "+bad.status+" "+bad.error}
            }
        }
        println("$groups Work parallel-helper scenario groups passed (production runner/repository, two actual worker threads and cancellation handles against mock transport, real DOCX/MD; no external model API)")
    }finally{home.deleteRecursively()}
}
