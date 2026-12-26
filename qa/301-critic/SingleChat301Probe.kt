package dev.lumen.chat

import org.json.JSONObject
import java.io.File

private const val KEY301="SYNTHETIC_301_CREDENTIAL"
private const val FIRST="привет кто ты"
private const val FIRST_ANSWER="Привет! Я Spark. CONTEXT_GREETING_SYNTHETIC"
private const val CHART="нарисуй график роста цены например биткоина"
private const val CHART_QUERY="график цены биткоина"
private const val CODE="Создай файлы index.html и main.js, запусти скрипт и проверь результат."
private const val DOC="Создай Word-документ с кратким описанием результата проверки."
private const val DOC_MARKER="VERIFIED_SINGLE_CHAT_DOCX_301"
private const val HTML="<html><body>Синтетическая проверка</body></html>"
private const val JS="console.log(42);"
private const val CHART_POINTS="2025-01-01: 100; 2025-02-01: 125 (synthetic test series, not Bitcoin quotes)"
private val chartSource=WebSource("Контрольный набор данных", "https://example.org/btc-test", CHART_POINTS, 1_767_225_600_000L)
private val chartAnswer="""Пример графика по условным данным, не реальные котировки. ${WebCitationEvidence.marker(chartSource)}
```lumen-widget
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 300 160" aria-label="Синтетический график"><polyline points="40,130 250,45" fill="none" stroke="#154d93"/><text x="40" y="146">100</text><text x="250" y="38">125</text></svg>
```
"""

private fun codingFrame(vararg args:Pair<String,String>) = CodingToolProtocol.MARKER+"\n"+JSONObject(args.toMap()).toString()

private fun executeWork(repo:WorkspaceRepository, task:WorkTask, call:ApiCall):WorkTask {
    var writes=0
    var executes=0
    var codeModelCalls=0
    val completed=checkNotNull(WorkRunner.run(task.id,call,WorkBackend(
        get=repo::getWorkTask,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
        model={current,msgs,_,emit->
            val context=msgs.joinToString("\n"){it.text}
            check(listOf(KEY301,CHAT_PRIVATE,WORK_PRIVATE,PROJECT_PRIVATE,AGENT_PRIVATE,CHAT_ORIGINAL,WORK_ORIGINAL).none{it in context})
            if(!current.codingMode) {
                check("coding_workspace" in context&&CODE in context)
                emit("""{"coding_workspace":"requested"}""")
            }else{
                codeModelCalls++
                emit(when(codeModelCalls){
                    1 -> codingFrame("tool" to "file_write","path" to "index.html","content" to HTML)
                    2 -> codingFrame("tool" to "file_write","path" to "main.js","content" to JS)
                    3 -> codingFrame("tool" to "terminal","command" to "js main.js")
                    4 -> {
                        check("42" in context&&"index.html" in context)
                        "Оба файла сохранены, фактический вывод 42."
                    }
                    else -> error("Unexpected coding replay")
                })
            }
            null
        },
        codingFileRevision={current,path,api->
            runCatching { CodingWorkspace.sha256(checkNotNull(repo.openCodingWorkspace(current.id)).readBytes(path,api::check)) }.getOrNull()
        },
        codingPrepare={current,action,api->
            CodingToolProtocol.prepareMutation(checkNotNull(repo.openCodingWorkspace(current.id)),action,api::check)
        },
        codingObservation={current,path,api->
            CodingToolProtocol.observeMutation(checkNotNull(repo.openCodingWorkspace(current.id)),path,api::check)
        },
        codingTool={current,action,api->
            check(current.id==task.id)
            val workspace=checkNotNull(repo.openCodingWorkspace(task.id))
            when(action){
                is CodingToolProtocol.Call.Terminal -> {
                    executes++
                    CodingToolProtocol.executeTerminal(workspace,action.command,null,api::check).also{result->
                        check(result.ok&&JSONObject(result.modelData).getString("stdout").trim()=="42")
                    }
                }
                else -> {
                    check(action is CodingToolProtocol.Call.Write)
                    writes++
                    CodingToolProtocol.execute(workspace,action,api::check).also{check(it.ok)}
                }
            }
        }
    )))
    check(completed.status==WorkStatus.COMPLETE&&completed.codingMode&&writes==2&&executes==1&&codeModelCalls==4){
        "Verified coding task did not finish: state=${completed.status}, writes=$writes, executions=$executes, calls=$codeModelCalls, failure=${completed.error}"}
    val workspace=checkNotNull(repo.openCodingWorkspace(task.id))
    check(workspace.readText("index.html")==HTML&&workspace.readText("main.js")==JS)
    check(repo.getWorkTask(task.id)?.codingReceipts?.size==3)
    return completed
}

private fun runSingleChat(home:File) {
    val context=fixtureContext(home)
    val ids=fixtureManifest(home)
    val store=ChatStore(context)
    val repo=WorkspaceRepository(context)
    val importer=AttachmentImporter(context)
    checkLegacyData(home)
    val oldWork=repo.listWorkHistory().rows.single{it.id==ids.getString("work")}
    val alias=store.openLegacyWorkChat(oldWork)
    check(alias.id!=ids.getString("chat")&&alias.legacyWorkRootId==oldWork.id)
    check(repo.listUnifiedWork(alias).single().id==oldWork.id)
    val oldCount=repo.listWorkTasks().size
    val original=store.newChat()
    val ledger=GenerationLedger()
    var prepared=0
    var launched=0
    var searches=0
    var activeTask:WorkTask?=null
    val settings=ChatSettings(baseUrl=LEGACY_PROVIDER,model=LEGACY_MODEL,memoryEnabled=false,contextTokens=65536)

    fun send(text:String, expectedCalls:Int, workspaceExpected:Boolean=false,
             stream:(List<RequestMessage>,Int)->String):Pair<ChatMessage,GenerationSnapshot> {
        val before=checkNotNull(store.getChat(original.id))
        val history=before.copy(draft=text).also(store::saveChat)
        val message=ChatMessage("user",text)
        val request=GenerationRequest(history,history.messages+message,history.title,true,settings,
            ApiConfig(LEGACY_PROVIDER,KEY301),"high",false,"",memoryEndpoint=LEGACY_PROVIDER,modelDirectedTools=true)
        val job=checkNotNull(ledger.begin(request))
        check(ledger.claim(job.id)===job)
        var calls=0
        val preparedAtStart=prepared
        val launchedAtStart=launched
        var routeError:Throwable?=null
        GenerationWorkerExecution.run(ledger,job,{GenerationWorkerStorage(store)}){storage->
        val backend=GenerationBackend(
            save=storage::save,scopeCheck=storage::scopeCheck,readImage={error("No image expected")},committed={},
            elapsedMillis={1L},
            partialSink=ChatGenerationCheckpoint(store,request,job.assistantId),
            createArtifact={ChatArtifact.create(context,it)},
            discardArtifact={ChatArtifact.discard(context,it)},
            stream={req,msgs,_,emit->
                try {
                    calls++
                    check(req.config.baseUrl==LEGACY_PROVIDER&&req.settings.model==LEGACY_MODEL&&req.effort=="high")
                    val serial=msgs.joinToString("\n"){it.text}
                    check(listOf(KEY301,CHAT_PRIVATE,WORK_PRIVATE,PROJECT_PRIVATE,AGENT_PRIVATE,CHAT_ORIGINAL,WORK_ORIGINAL).none{it in serial})
                    val reply=stream(msgs,calls)
                    // Exercise the real transport-agnostic prefix parser split across chunks.
                    reply.chunked(13).forEach(emit)
                    null
                }catch(e:Throwable){routeError=e;throw e}
            },
            search={query,_,_->
                check(text==CHART&&query==CHART_QUERY){"Unexpected outbound search: $query"}
                searches++;listOf(chartSource)
            },
            readUnifiedWorkContext={r->
                UnifiedConversation.fromWork(r.thread,repo.listUnifiedWork(r.thread),r.config.baseUrl,r.settings.model,r.config.apiKey)
            },
            prepareWorkspaceTask={r,submitted,call->
                prepared++
                check(workspaceExpected&&text==CODE&&submitted.id==original.id)
                check(store.getChat(original.id)?.messages?.last()?.id==message.id){"The true current user turn must already exist on disk"}
                UnifiedWorkspaceDispatch.prepare(store,repo,importer,r,submitted,call).also{activeTask=it}
            },
            startWorkspaceTask={task->
                launched++
                check(workspaceExpected&&activeTask?.id==task.id&&task.id==message.id)
                check(store.getChat(original.id)?.hasUnifiedWork==true){"Work must not launch before the conversation marker is committed"}
                executeWork(repo,task,job.call).also{activeTask=it}
                val persisted=checkNotNull(store.getChat(original.id))
                check(runCatching{UnifiedWorkspaceDispatch.prepare(store,repo,importer,request,persisted,ApiCall())}.isFailure){
                    "The exact same committed turn cannot start a second task"}
                true
            })
        GenerationRunner.run(ledger,job,backend)
        }
        check(routeError==null){"Provider assertion failed for request: ${routeError?.message}"}
        val snapshot=checkNotNull(ledger.snapshot(original.id))
        check(calls==expectedCalls&&!snapshot.busy&&snapshot.committed&&snapshot.failure==null){
            "Turn failed: '$text', calls=$calls expected=$expectedCalls snapshot.failure=${snapshot.failure}"}
        val committed=checkNotNull(store.getChat(original.id))
        check(sameChatLineage(snapshot.thread.messages,committed.messages)&&snapshot.thread.hasUnifiedWork==committed.hasUnifiedWork&&
            committed.draft.isEmpty()&&committed.id==original.id){"Live and persisted thread diverged on durable user/assistant content"}
        check(committed.messages.count{it.id==message.id&&it.text==text}==1)
        check(committed.messages.take(history.messages.size)==history.messages)
        check(committed.messages.none{"[[SPARK_TOOL]]" in it.text || "workspace_task" in it.text})
        check(prepared-preparedAtStart==(if(workspaceExpected)1 else 0)&&launched-launchedAtStart==(if(workspaceExpected)1 else 0))
        check(!ledger.running(job.id)&&ledger.claim(job.id)==null)
        return message to snapshot
    }

    send(FIRST,1){wire,n->
        check(n==1&&wire.last().text==FIRST)
        check(wire.none{"workspace_task" in it.text||"coding_workspace" in it.text})
        FIRST_ANSWER
    }
    check(repo.listWorkTasks().size==oldCount)
    val (chartMessage,chart)=send(CHART,2){wire,n->
        val payload=wire.joinToString("\n"){it.text}
        check(FIRST_ANSWER in payload&&CHART in payload&&"lumen-widget" in payload)
        check("workspace_task" !in payload)
        when(n){
            1 -> ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Search(listOf(CHART_QUERY)))
            2 -> {check(CHART_POINTS in payload);chartAnswer}
            else -> error("Chart was replayed")
        }
    }
    check(searches==1&&chart.thread.messages.last().role=="assistant")
    check(chart.thread.messages.count{it.id==chartMessage.id}==1)
    check(WidgetProtocol.containsCompleteWidget(chart.thread.messages.last().text,true))
    check(chart.thread.messages.last().webSources.single().url==chartSource.url)
    check(repo.listWorkTasks().size==oldCount)
    println("PASS screenshot sequence: one real model-runner greeting then grounded search + complete inline SVG; same disk chat/ledger, no Work route or repeated dispatch, High and selected model retained.")

    val (codeMessage,coding)=send(CODE,1,true){wire,n->
        check("workspace_task" in wire.joinToString("\n"){it.text}&&CODE in wire.last().text&&n==1)
        ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.WorkspaceTask)
    }
    val task=checkNotNull(activeTask)
    check(FIRST_ANSWER in task.unifiedContext){"Work lost same-provider ordinary-chat context"}
    check(task.id==codeMessage.id&&task.unifiedChatId==original.id&&task.prompt==CODE&&task.baseUrl==LEGACY_PROVIDER&&task.model==LEGACY_MODEL&&task.reasoning=="high")
    check(coding.thread.messages.last().id==codeMessage.id&&repo.listWorkTasks().size==oldCount+1)
    check(UnifiedWorkspaceDispatch.links(task,codeMessage)&&!UnifiedWorkspaceDispatch.links(task,codeMessage.copy(id=newLocalId())))
    check(ModelToolProtocol.native("workspace_task","{}")==ModelToolProtocol.Tool.WorkspaceTask)
    check(ModelToolProtocol.native("workspace_task","""{"prompt":"unauthorized"}""")==null)
    check(repo.listUnifiedWork(coding.thread).single().turns.single().id==task.id)
    check(repo.unifiedWorkTask(alias,task.id)==null)
    println("PASS model-selected workspace in same conversation: exact user ID, one prepare/start, actual two files and JS output; no duplicate or synthetic second chat answer.")
    val (_,doc)=send(DOC,1){wire,n->
        val payload=wire.joinToString("\n"){it.text}
        check(n==1&&"spark-document" in payload&&"workspace_task" !in payload&&"фактический вывод 42" in payload)
        "```spark-document verified.docx\n# Подтверждённый результат\n\n$DOC_MARKER. Вывод скрипта: 42.\n```"
    }
    val docx=doc.thread.messages.last().generatedChatArtifacts().single()
    val docxBytes=ChatArtifact.materialize(context,docx).file.readBytes()
    check(DOC_MARKER in readFixtureWord(docxBytes)&&repo.listWorkTasks().size==oldCount+1)
    File(home,"passed301.json").writeText(JSONObject().put("chat",original.id).put("task",task.id).put("oldCount",oldCount).put("modelCalls",task.modelCalls)
        .put("docHash",hashFixtureBytes(docxBytes)).toString())
    println("PASS same chat generates a real parseable Word file without a second mode or workspace reroute.")

    val denied=store.newChat().copy(draft="Покажи пример кода в чате, не запускай ничего.").also(store::saveChat)
    val no=ChatMessage("user",denied.draft)
    val deniedReq=GenerationRequest(denied,listOf(no),denied.title,true,settings,ApiConfig(LEGACY_PROVIDER,KEY301),
        "high",false,"",memoryEndpoint=LEGACY_PROVIDER,modelDirectedTools=true)
    val deniedJob=checkNotNull(ledger.begin(deniedReq));check(ledger.claim(deniedJob.id)===deniedJob)
    var rejectedCalls=0
    var unexpectedEffects=0
    GenerationWorkerExecution.run(ledger,deniedJob,{GenerationWorkerStorage(store)}){storage->
        GenerationRunner.run(ledger,deniedJob,GenerationBackend(
            save=storage::save,scopeCheck=storage::scopeCheck,readImage={error("No image")},committed={},
            stream={_,requests,_,delta->
                rejectedCalls++
                check(requests.none{"workspace_task" in it.text})
                delta(ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.WorkspaceTask));null
            },
            prepareWorkspaceTask={_,_,_->unexpectedEffects++;error("Workspace was advertised or granted despite prohibition")},
            startWorkspaceTask={unexpectedEffects++;false},elapsedMillis={1L}
        ))
    }
    val rejected=checkNotNull(ledger.snapshot(denied.id))
    check(rejectedCalls==1&&unexpectedEffects==0&&rejected.committed&&rejected.failure!=null)
    check(rejected.thread.messages.single().id==no.id&&repo.listWorkTasks().size==oldCount+1)
    fun eligible(prompt:String):Boolean {
        val chat=ChatThread(title="Policy fixture",draft=prompt)
        return UnifiedWorkspaceDispatch.authorized(GenerationRequest(chat,listOf(ChatMessage("user",prompt)),chat.title,true,
            settings,ApiConfig(LEGACY_PROVIDER,KEY301),"high",false,"",memoryEndpoint=LEGACY_PROVIDER,modelDirectedTools=true))
    }
    check(!eligible("Сделай анализ формулировки «создай main.js»"))
    check(eligible("Создай файлы `index.html` и «main.js» и запусти скрипт"))
    println("PASS model cannot manufacture workspace authority on a chat-only or quoted-analysis user turn; literal named files still work, native tool accepts no argument overrides.")
}

private fun restartSingleChat(home:File) {
    val c=fixtureContext(home)
    val store=ChatStore(c)
    val repo=WorkspaceRepository(c)
    checkLegacyData(home)
    val saved=JSONObject(File(home,"passed301.json").readText())
    val chat=checkNotNull(store.getChat(saved.getString("chat")))
    val task=checkNotNull(repo.unifiedWorkTask(chat,saved.getString("task")))
    check(chat.messages.map{it.role}==listOf("user","assistant","user","assistant","user","user","assistant"))
    check(chat.messages.filter{it.role=="user"}.map{it.text}==listOf(FIRST,CHART,CODE,DOC))
    check(chat.hasUnifiedWork&&task.id==chat.messages.first{it.text==CODE}.id&&task.status==WorkStatus.COMPLETE&&task.modelCalls==saved.getInt("modelCalls"))
    val doc=ChatArtifact.materialize(c,chat.messages.last().generatedChatArtifacts().single()).file.readBytes()
    check(hashFixtureBytes(doc)==saved.getString("docHash")&&DOC_MARKER in readFixtureWord(doc))
    check(repo.listWorkTasks().size==saved.getInt("oldCount")+1)
    val workspace=checkNotNull(repo.openCodingWorkspace(task.id))
    check(workspace.readText("index.html")==HTML&&workspace.readText("main.js")==JS)
    check(repo.recoverInterrupted()>=0)
    check(repo.getWorkTask(task.id)?.modelCalls==saved.getInt("modelCalls"))
    check(store.getChat(chat.id)?.messages==chat.messages)
    println("PASS separate process: still one chat, original screenshot chart and actual workspace files reopen, old same-title chats/drafts/DOCX intact, no run replay.")
}

fun main(args:Array<String>){
    val home=File(args[1]).absoluteFile
    when(args[0]){
        "send"->runSingleChat(home)
        "restart"->restartSingleChat(home)
        else->error("unexpected command")
    }
}
