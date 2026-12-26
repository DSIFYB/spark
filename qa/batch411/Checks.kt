package dev.lumen.chat
import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.json.JSONArray

private const val ENDPOINT="https://fixture.invalid/v1"
private val html=linkedMapOf(
    "index.html" to """<!doctype html><meta charset="utf-8"><link rel="stylesheet" href="style.css"><main><button id="ball">●</button><output id="score">0</output><output id="timer">30</output><button id="restart">Start</button></main><script src="logic.js"></script><script src="game.js"></script>""",
    "style.css" to """main{margin:2rem;display:grid;gap:1rem}#ball{width:64px;height:64px;border-radius:100%;background:#df6358}""",
    "logic.js" to """function Game(){let score=0,remain=30;return {hit(){if(remain>0)score++;return score},tick(){remain=Math.max(0,remain-1);return remain},reset(){score=0;remain=30;return remain}}}""",
    "game.js" to """const g=Game(),b=document.getElementById('ball'),s=document.getElementById('score'),t=document.getElementById('timer');let id=null;b.onclick=()=>s.value=g.hit();document.getElementById('restart').onclick=()=>{clearInterval(id);s.value=0;t.value=g.reset();id=setInterval(()=>{t.value=g.tick();if(!Number(t.value))clearInterval(id)},1000)};""")
private fun frame(o:JSONObject)=CodingToolProtocol.MARKER+"\n"+o
private fun single(path:String,value:String)=frame(JSONObject().put("tool","file_write").put("path",path).put("content",value))
private fun bundle(rows:Map<String,String>)=frame(JSONObject().put("tool","files_create").put("paths",JSONArray(rows.keys)).put("contents",JSONArray(rows.values)))
private fun verifyZip(h:SmokeHost,id:String,expected:Map<String,String>,out:File){
    val ws=checkNotNull(h.repo.openCodingWorkspace(id))
    val entries=ws.list()
    check(entries.map{it.path}.toSet()==expected.keys)
    val version=ProjectArchive.revision(entries)
    val archive=ProjectArchive.create(ws,version)
    val exact=linkedMapOf<String,String>()
    ZipInputStream(archive.inputStream()).use{z->while(true){val e=z.nextEntry?:break;check(!e.isDirectory&&e.name !in exact);exact[e.name]=z.readBytes().toString(Charsets.UTF_8)}}
    check(exact==expected)
    out.writeBytes(archive)
    ws.write("revision-check.txt","changed")
    check(runCatching{ProjectArchive.create(ws,version)}.isFailure)
}
private fun runProject(out:File,name:String,files:Map<String,String>,batch:Boolean,apk:Boolean=false):Int{
    SmokeHost().use{h->
        val prompt="Создай файлы "+files.keys.joinToString(", ")+". "+if(apk)"Собери APK." else "Создай офлайн игру."
        val task=h.repo.createWorkTask(name,prompt,baseUrl=ENDPOINT,model="fixture",autoOutputs=true,teamMode=true)
        fun space(t:WorkTask)=checkNotNull(h.repo.openCodingWorkspace(t.id))
        val writes=if(batch)files.entries.chunked(4).map{group->if(group.size==1)single(group[0].key,group[0].value) else bundle(group.associate{it.toPair()})} else files.map{single(it.key,it.value)}
        var model=0
        val result=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(get=h.repo::get,checkpoint=h.repo::checkpoint,writeArtifact=h.repo::writeArtifact,
            codingPrepare={t,a,c->CodingToolProtocol.prepareMutation(space(t),a,c::check)},codingObservation={t,p,c->CodingToolProtocol.observeMutation(space(t),p,c::check)},
            codingFileRevision={t,p,c->space(t).inspect(p,c::check)?.sha256},codingTool=h::coding,model={_,_,_,emit->
                model++;emit(when{model==1->"""{"coding_workspace":"requested"}""";model-2 in writes.indices->writes[model-2];else->"Исходники сохранены."});null
            })))
        check(result.modelCalls==writes.size+2)
        check(if(apk)result.status==WorkStatus.FAILED&&result.error?.contains("APK не собран")==true else result.status==WorkStatus.COMPLETE){result.error.orEmpty()}
        val opened=checkNotNull(WorkspaceRepository(h.ctx).get(task.id))
        val receipts=WorkResultProjection.files(opened.codingReceipts)
        check(receipts.map{it.path}.toSet()==files.keys)
        check(receipts.all{r->r.sha256==CodingWorkspace.sha256(files.getValue(r.path).toByteArray())})
        verifyZip(h,task.id,files,File(out,name+".zip"))
        println("$name: ${result.modelCalls} mock model calls; ${receipts.size} verified files; actual ZIP snapshot; APK not built")
        return model
    }
}
private fun recovery(){
    SmokeHost().use{h->
        val req="Создай файлы a.js, b.js, c.js."
        val task=h.repo.createWorkTask("Interrupted",req,baseUrl=ENDPOINT,model="fixture",autoOutputs=true,teamMode=true)
        val rows=linkedMapOf("a.js" to "console.log(1)","b.js" to "console.log(2)","c.js" to "console.log(3)")
        fun space(t:WorkTask)=checkNotNull(h.repo.openCodingWorkspace(t.id))
        var dispatch=0
        val first=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(get=h.repo::get,checkpoint=h.repo::checkpoint,writeArtifact=h.repo::writeArtifact,
            codingPrepare={t,a,c->CodingToolProtocol.prepareMutation(space(t),a,c::check)},
            codingObservation={t,p,c->CodingToolProtocol.observeMutation(space(t),p,c::check)},
            codingFileRevision={t,p,c->space(t).inspect(p,c::check)?.sha256},
            codingTool={t,a,c->
                check(a is CodingToolProtocol.Call.WriteBatch);dispatch++
                // Interrupt the real group after its first genuine publication.
                // No mock write receipt, no model call or journal commit follows.
                val namespace=File(h.ctx.noBackupFilesDir,"spark_coding_v1")
                space(t).createBatch(a.files){
                    c.check()
                    val root=namespace.listFiles()?.singleOrNull()
                    if(root!=null&&File(root,"a.js").isFile)
                        throw CancellationException("Synthetic interruption after first publication")
                }
                error("Interruption did not occur")
            },model={t,_,_,emit->emit(if(t.modelCalls==1)"""{"coding_workspace":"requested"}""" else bundle(rows));null})))
        check(dispatch==1&&first.status!=WorkStatus.COMPLETE)
        val repo=WorkspaceRepository(h.ctx);val pending=checkNotNull(repo.get(task.id))
        val record=pending.codingReceipts.single();check(record.success==null&&record.batch.size==3&&record.result==null)
        val ws=space(task);check(ws.listPaths()==listOf("a.js"))
        // Confirm recovery from durable task and current bytes; a conflict on
        // a different path cannot be promoted to successful write.
        ws.write("c.js","unrelated")
        val recovered=checkNotNull(WorkCodingJournal.resolveBatch(record){p->CodingToolProtocol.observeMutation(ws,p)})
        check(recovered.success==false&&WorkResultProjection.files(listOf(recovered)).map{it.path}==listOf("a.js"))
        val data=JSONObject(recovered.result).getJSONObject("data")
        check(data.getJSONArray("missing").getString(0)=="b.js"&&data.getJSONArray("conflicts").getString(0)=="c.js")
        check(WorkCodingJournal.mutationDenial(listOf(recovered),"c.js","other")!=null)
        check(WorkCodingJournal.mutationDenial(listOf(recovered),"b.js","other")==null)
        var resumedDispatch=0
        val resumed=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(get=repo::get,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
            codingPrepare={t,a,c->CodingToolProtocol.prepareMutation(space(t),a,c::check)},
            codingObservation={t,p,c->CodingToolProtocol.observeMutation(space(t),p,c::check)},
            codingFileRevision={t,p,c->space(t).inspect(p,c::check)?.sha256},
            codingTool={t,a,c->check(a is CodingToolProtocol.Call.Write&&a.path=="b.js");resumedDispatch++;h.coding(t,a,c)},
            model={t,m,_,emit->
                check(t.codingReceipts.first()==recovered&&m.any{"batch_observed" in it.text})
                emit(if(t.codingReceipts.size==1)single("b.js",rows.getValue("b.js")) else "Все файлы готовы.");null
            })))
        check(resumed.status!=WorkStatus.COMPLETE&&resumedDispatch==1){"resume status=${resumed.status}, dispatch=$resumedDispatch, error=${resumed.error}, receipts=${resumed.codingReceipts}"}
        val current=checkNotNull(WorkspaceRepository(h.ctx).get(task.id))
        check(current.codingReceipts.first()==recovered&&current.codingReceipts.last().success==true)
        check(ws.readText("a.js")==rows.getValue("a.js")&&ws.readText("c.js")=="unrelated"&&ws.readText("b.js")==rows.getValue("b.js"))
        check(runCatching{ws.createBatch(rows.map{CodingToolProtocol.Call.Write(it.key,it.value)})}.isFailure)
        check(ws.listPaths()==listOf("a.js","b.js","c.js"))
        println("PASS durable partial batch recovery (one exact, one missing, one conflict), no retry and no overwrite")
    }
}
private fun staleCompletion(){
    for(legitimate in listOf(false,true))SmokeHost().use{h->
        val task=h.repo.createWorkTask("Stale","Создай файлы a.js и b.js.",baseUrl=ENDPOINT,model="fixture",autoOutputs=true,teamMode=true)
        fun space(t:WorkTask)=checkNotNull(h.repo.openCodingWorkspace(t.id))
        val rows=linkedMapOf("a.js" to "console.log(1)","b.js" to "console.log(2)")
        val r=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(get=h.repo::get,checkpoint=h.repo::checkpoint,writeArtifact=h.repo::writeArtifact,
            codingPrepare={t,a,c->CodingToolProtocol.prepareMutation(space(t),a,c::check)},codingObservation={t,p,c->CodingToolProtocol.observeMutation(space(t),p,c::check)},
            codingFileRevision={t,p,c->space(t).inspect(p,c::check)?.sha256},codingTool=h::coding,model={t,_,_,emit->
                emit(when(t.modelCalls){
                    1->"""{"coding_workspace":"requested"}"""
                    2->bundle(rows)
                    3->{
                        val ws=space(t);val digest=ws.inspect("b.js")!!.sha256
                        if(legitimate)frame(JSONObject().put("tool","file_write").put("path","b.js").put("content","console.log(3)").put("expectedSha256",digest))
                        else {ws.write("b.js","concurrent edit",digest);"Все файлы готовы."}
                    }
                    else->"Все файлы готовы."
                });null
            })))
        check((r.status==WorkStatus.COMPLETE)==legitimate){r.error.orEmpty()}
        check(space(task).readText("b.js")==if(legitimate)"console.log(3)" else "concurrent edit")
    }
    println("PASS stale successful group denied at completion; later confirmed exact-SHA revision accepted")
}
private fun publicationRace(){
    SmokeHost().use{h->
        val task=h.repo.createWorkTask("Race","Создай файлы first.js, second.js.",baseUrl=ENDPOINT,model="fixture",autoOutputs=true,codingMode=true)
        val ws=checkNotNull(h.repo.openCodingWorkspace(task.id))
        val files=listOf(CodingToolProtocol.Call.Write("first.js","console.log(1)"),CodingToolProtocol.Call.Write("second.js","console.log(2)"))
        val plan=ws.prepareBatch(files)
        val namespace=File(h.ctx.noBackupFilesDir,"spark_coding_v1")
        var seen=0;var planted=false
        val attempt=runCatching{ws.createBatch(files){
            val scope=namespace.listFiles()?.singleOrNull()?:return@createBatch
            val stage=scope.listFiles()?.singleOrNull{it.name.startsWith(".spark-batch-stage-")&&it.length()==plan[0].afterSizeBytes.toLong()}
            if(stage!=null&&++seen==2){
                File(scope,"first.js").writeText("concurrent ORIGINAL")
                planted=true
            }
        }}
        check(planted&&attempt.isFailure)
        check(ws.readText("first.js")=="concurrent ORIGINAL"&&ws.inspect("second.js")==null)
        // Simulate process death at link publication before unlink. The app
        // must remove only its hidden stage alias when reopening this scope.
        val scope=namespace.listFiles()!!.single()
        val stage=File(scope,".spark-batch-stage-"+java.util.UUID.randomUUID())
        stage.writeText("complete new bytes")
        val target=File(scope,"published.js")
        java.nio.file.Files.createLink(target.toPath(),stage.toPath())
        val reopened=checkNotNull(WorkspaceRepository(h.ctx).openCodingWorkspace(task.id))
        check(reopened.readText("published.js")=="complete new bytes"&&!stage.exists())
        check(reopened.readText("first.js")=="concurrent ORIGINAL")
        // A visible hardlink remains forbidden; cleanup is not blanket.
        val alias=File(scope,"alias.js")
        java.nio.file.Files.createLink(alias.toPath(),target.toPath())
        check(runCatching{reopened.readBytes("alias.js")}.isFailure)
        check(alias.delete())
        println("PASS exclusive publish race preserves concurrent original; post-link crash alias cleanup and visible-link refusal")
    }
}
fun main(args:Array<String>){
    val out=File(args[0]);val base=args[1]=="base"
    val androidRoot=File("qa/complex401/game")
    val kt=androidRoot.walkTopDown().filter{it.isFile}.sortedBy{it.path}.associate{it.relativeTo(androidRoot).invariantSeparatorsPath to it.readText()}
    check(kt.size==5)
    val a=runProject(out,if(base)"html-base" else "html-batch",html,!base)
    val b=runProject(out,if(base)"kotlin-base" else "kotlin-batch",kt,!base,true)
    if(base){check(CodingToolProtocol.parseResponse(bundle(html))==null);check(a==6&&b==7);return}
    check(a==3&&b==4)
    check(File(out,"html-base.zip").readBytes().contentEquals(File(out,"html-batch.zip").readBytes()))
    check(File(out,"kotlin-base.zip").readBytes().contentEquals(File(out,"kotlin-batch.zip").readBytes()))
    val invalids=listOf(
        """{"tool":"files_create","paths":["a","a"],"contents":["1","2"]}""",
        """{"tool":"files_create","paths":["a","a/b.js"],"contents":["1","2"]}""",
        """{"tool":"files_create","paths":["a","../b"],"contents":["1","2"]}""",
        """{"tool":"files_create","paths":["a","b"],"contents":["1"]}""",
        """{"tool":"files_create","paths":["a","b"],"contents":["1","2"],"expectedSha256":"abc"}""",
        """{"tool":"files_create","paths":["a","b"],"contents":["1","2"],"contents":["3","4"]}""")
    check(invalids.all{CodingToolProtocol.parseResponse(CodingToolProtocol.MARKER+"\n"+it)==null})
    SmokeHost().use{h->
        val t=h.repo.createWorkTask("Safety","Создай файлы.",baseUrl=ENDPOINT,model="fixture",autoOutputs=true,codingMode=true)
        val ws=checkNotNull(h.repo.openCodingWorkspace(t.id))
        ws.write("prior.js","original")
        val invalid=bundle(linkedMapOf("new.js" to "new","prior.js" to "overwrite"))
        val call=CodingToolProtocol.parseResponse(invalid) as CodingToolProtocol.Call.WriteBatch
        check(CodingToolProtocol.prepareMutation(ws,call) is WorkCodingJournal.Preparation.Rejected)
        check(!CodingToolProtocol.execute(ws,call).ok&&ws.listPaths()==listOf("prior.js")&&ws.readText("prior.js")=="original")
        repeat(94){ws.write("existing$it.js","")}
        val overflow=CodingToolProtocol.parseResponse(bundle(linkedMapOf("new.js" to "one","new2.js" to "two")))!!
        check(CodingToolProtocol.prepareMutation(ws,overflow) is WorkCodingJournal.Preparation.Rejected)
        check(ws.listPaths().size==95)
    }
    recovery()
    publicationRace()
    staleCompletion()
    println("PASS malformed frames, path collisions, expected absence, aggregate quota, identical baseline ZIPs")
}
