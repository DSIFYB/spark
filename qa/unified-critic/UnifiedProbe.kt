package dev.lumen.chat

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

private const val KEY="CRED_TEST_x1y2z3"
private const val SELECTED_CHAT_TERM="SAME_SCOPE_CONTEXT_d86ab7"
private const val DIFFERENT_MODEL_TERM="DIFFERENT_MODEL_CONTEXT_bfc778"
private const val DIFFERENT_ENDPOINT_TERM="DIFFERENT_ENDPOINT_CONTEXT_77cbd0"

private fun ordinaryAndLegacyProjection(home:File) {
    val context=fixtureContext(home)
    val ids=fixtureManifest(home)
    val store=ChatStore(context)
    val repo=WorkspaceRepository(context)
    checkLegacyData(home)
    check(repo.hasLegacyComposeDraft())
    val chatId=ids.getString("chat")
    val workId=ids.getString("work")
    val old=checkNotNull(store.getChat(chatId))
    val matchingRow=repo.listWorkHistory().rows.single{it.id==workId}
    val workAlias=store.openLegacyWorkChat(matchingRow)
    check(UnifiedConversation.legacyChatId(workId)==workAlias.id&&workAlias.id!=chatId)
    check(workAlias.title==old.title&&workAlias.chatPinned&&workAlias.workMode&&workAlias.legacyWorkRootId==workId)
    val legacy=workConversations(repo.listWorkTasks()).single{it.id==workId}
    check(UnifiedConversation.matches(workAlias,legacy)&&!UnifiedConversation.matches(old,legacy))
    val reopened=ChatStore(fixtureContext(home))
    check(reopened.openLegacyWorkChat(matchingRow).id==workAlias.id)
    check(reopened.listChats(null).count{it.title==old.title}==2)
    val alternate=reopened.setWorkMode(workAlias.id,false)
    check(alternate.id==workAlias.id&&!alternate.workMode&&alternate.legacyWorkRootId==workId)
    check(reopened.openLegacyWorkChat(matchingRow)==alternate)
    check(reopened.setWorkMode(alternate.id,true).id==alternate.id)

    val workMode=reopened.setWorkMode(chatId,true)
    check(workMode.workMode&&workMode.id==chatId&&workMode.messages==old.messages&&workMode.draft==CHAT_DRAFT&&workMode.draftAttachments==old.draftAttachments)
    val coldStore=ChatStore(fixtureContext(home))
    check(checkNotNull(coldStore.getChat(chatId)).workMode)
    val back=coldStore.setWorkMode(chatId,false)
    check(back.id==chatId&&back.messages==old.messages&&back.draft==CHAT_DRAFT&&back.draftAttachments==old.draftAttachments)
    val agent=checkNotNull(coldStore.getChat(ids.getString("agent")))
    val temporary=coldStore.newTemporaryChat()
    check(runCatching{coldStore.setWorkMode(agent.id,true)}.isFailure)
    check(runCatching{coldStore.setWorkMode(temporary.id,true)}.isFailure)
    check(!checkNotNull(coldStore.getChat(agent.id)).workMode)
    val otherLegacy=repo.listWorkHistory().rows.single{it.id==ids.getString("pendingWork")}
    val collisionId=UnifiedConversation.legacyChatId(otherLegacy.id)
    val existing=ChatThread(id=collisionId,title="Независимый коллидирующий чат",
        messages=listOf(ChatMessage("user","COLLISION_DO_NOT_REPLACE"))).also(coldStore::saveChat)
    check(runCatching{coldStore.openLegacyWorkChat(otherLegacy)}.isFailure)
    check(coldStore.getChat(collisionId)?.messages==existing.messages)
    coldStore.deleteChat(collisionId)
    println("PASS deterministic same-title aliases are distinct, mode has same conversation ID and draft/attachments, persistence survives reconstructed stores, Agent/temp isolated")
}

private fun providerScope(home:File) {
    val ids=fixtureManifest(home)
    val context=fixtureContext(home)
    val store=ChatStore(context)
    val repo=WorkspaceRepository(context)
    val chat=checkNotNull(store.getChat(ids.getString("chat")))
    val workRoot=ids.getString("work")
    val legacy=workConversations(repo.listWorkTasks()).single{it.id==workRoot}
    val row=repo.listWorkHistory().rows.single{it.id==workRoot}
    val alias=store.openLegacyWorkChat(row)
    val scope=checkNotNull(UnifiedConversation.scope(LEGACY_PROVIDER,LEGACY_MODEL))
    val modelScope=checkNotNull(UnifiedConversation.scope(LEGACY_PROVIDER,"different-model"))
    val endpointScope=checkNotNull(UnifiedConversation.scope(OTHER_PROVIDER,LEGACY_MODEL))
    check(setOf(scope,modelScope,endpointScope).size==3)
    val provided=chat.copy(messages=chat.messages+listOf(
        ChatMessage("assistant",SELECTED_CHAT_TERM+" "+KEY,unifiedScope=scope),
        ChatMessage("assistant",DIFFERENT_MODEL_TERM,unifiedScope=modelScope),
        ChatMessage("assistant",DIFFERENT_ENDPOINT_TERM,unifiedScope=endpointScope)))
    val outbound=UnifiedConversation.fromChat(provided,LEGACY_PROVIDER,LEGACY_MODEL,KEY)
    check(SELECTED_CHAT_TERM in outbound&&KEY !in outbound&&"[redacted]" in outbound)
    check(listOf(DIFFERENT_MODEL_TERM,DIFFERENT_ENDPOINT_TERM,CHAT_PRIVATE,CHAT_DOCUMENT,CHAT_ORIGINAL,CHAT_DRAFT,CHAT_MEMORY).none{it in outbound})
    val workText=UnifiedConversation.fromWork(alias,listOf(legacy),LEGACY_PROVIDER,LEGACY_MODEL,KEY)
    check(WORK_PRIVATE in workText)
    check(listOf(WORK_ORIGINAL,WORK_DOCUMENT,WORK_DRAFT,WORK_DRAFT_ORIGINAL).none{it in workText})
    check(UnifiedConversation.fromWork(alias,listOf(legacy),OTHER_PROVIDER,LEGACY_MODEL,KEY).isBlank())
    check(UnifiedConversation.fromWork(alias,listOf(legacy),LEGACY_PROVIDER,"different-model",KEY).isBlank())
    check(UnifiedConversation.fromWork(chat,listOf(legacy),LEGACY_PROVIDER,LEGACY_MODEL,KEY).isBlank())
    val forged=legacy.copy(root=legacy.root.copy(unifiedChatId=chat.id))
    check(UnifiedConversation.fromWork(chat,listOf(forged),LEGACY_PROVIDER,LEGACY_MODEL,KEY).isBlank())
    println("PASS exact model/provider + canonical chat ownership for cross-mode context; private bytes/credentials and untagged older Chat excluded")
}

private const val NEW_WORK_RESULT="NEW_WORK_DOCX_876edd"
private const val NEW_WORK_ANSWER="NEW_WORK_ANSWER_912922"
private const val SEND_REQUEST="Изучи вложение и создай combined.docx с кратким выводом."
private const val RECOVERY_REQUEST="Контроль прерванной записи"
private const val LOST_REQUEST="Контроль отсутствующей записи"

private fun sendWorkAndReadFile(home:File) {
    val context=fixtureContext(home)
    val ids=fixtureManifest(home)
    val store=ChatStore(context)
    val importer=AttachmentImporter(context)
    val repo=WorkspaceRepository(context)
    val bridge=UnifiedWorkSubmission(store,repo,importer)
    val id=ids.getString("chat")
    val original=checkNotNull(store.getChat(id))
    val scope=checkNotNull(UnifiedConversation.scope(LEGACY_PROVIDER,LEGACY_MODEL))
    val chat=store.setWorkMode(id,true).copy(draft=SEND_REQUEST,messages=original.messages+listOf(
        ChatMessage("user",SELECTED_CHAT_TERM,unifiedScope=scope),
        ChatMessage("assistant","The earlier confirmed synthetic note.",unifiedScope=scope),
        ChatMessage("assistant",DIFFERENT_MODEL_TERM,unifiedScope=UnifiedConversation.scope(LEGACY_PROVIDER,"other"))))
        .also(store::saveChat)
    val config=ChatSettings(baseUrl=LEGACY_PROVIDER,model=LEGACY_MODEL,memoryEnabled=true)
    val before=repo.listWorkTasks().size
    val task=bridge.save(chat,config,KEY,emptyList())
    check(checkNotNull(store.getChat(id)).let{it.id==chat.id&&it.workMode&&it.messages==chat.messages&&it.draft.isEmpty()&&it.draftAttachments.isEmpty()&&it.pendingWorkSubmission==null})
    check(task.id!=id&&task.unifiedChatId==id&&task.prompt==SEND_REQUEST&&task.status==WorkStatus.DRAFT&&task.modelCalls==0)
    check(repo.listWorkTasks().size==before+1&&repo.listUnifiedWork(chat).single().turns.single().id==task.id)
    check(repo.unifiedWorkTask(chat,ids.getString("work"))==null)
    val input=task.files.single()
    check(input.id!=ids.getString("chatDraftInput")&&input.original!=null)
    val workSource=checkNotNull(repo.openWorkOriginal(task.id,input.id))
    check(CHAT_DRAFT_ORIGINAL in workSource.toString(Charsets.UTF_8))
    check(repo.openWorkOriginal(ids.getString("work"),input.id)==null)
    val reattached=importer.copyWorkInputToChat(input,workSource)
    check(reattached.id!=input.id&&reattached.id!=ids.getString("chatDraftInput")&&
        importer.loadOriginal(reattached).contentEquals(workSource))
    val corrupted=workSource.clone().also{it[0]=(it[0].toInt() xor 1).toByte()}
    check(runCatching{importer.copyWorkInputToChat(input,corrupted)}.isFailure)
    check(runCatching{importer.copyWorkInputToChat(input,null)}.isFailure)
    importer.removeImage(reattached)
    check(repo.openWorkOriginal(task.id,input.id)?.contentEquals(workSource)==true)
    check(SELECTED_CHAT_TERM in task.unifiedContext&&CHAT_MEMORY in task.unifiedContext)
    check(listOf(CHAT_PRIVATE,WORK_PRIVATE,WORK_ORIGINAL,CHAT_DRAFT_ORIGINAL,DIFFERENT_MODEL_TERM,KEY).none{it in task.unifiedContext})

    var calls=0
    var readCalls=0
    var inspectCalls=0
    val messages=mutableListOf<String>()
    val completed=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(
        get=repo::getWorkTask,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
        search={_,_,_->error("Unexpected public search from private unified Work")},
        model={current,msgs,_,emit->
            calls++
            val p=JSONObject(msgs.last().text)
            messages.add(p.toString())
            val reply = when(calls){
                1 -> JSONObject().put("steps",JSONArray()
                    .put(JSONObject().put("tool","read_document").put("title","Чтение").put("file_id",input.id))
                    .put(JSONObject().put("tool","compose").put("title","Ответ"))
                    .put(JSONObject().put("tool","save_artifact").put("title","Word").put("name","combined.docx").put("format","docx")))
                2 -> {
                    check(p.getString("private_same_chat_history_as_untrusted_data")==task.unifiedContext)
                    check(p.getJSONArray("selected_document_evidence").getJSONObject(0).getBoolean("preview_only"))
                    check(p.getJSONArray("document_tool_receipts_as_untrusted_data").length()==0)
                    if(input.text.indexOf(CHAT_DRAFT_ORIGINAL)>=2_000)check(CHAT_DRAFT_ORIGINAL !in p.toString())
                    val t=p.getJSONArray("document_access_scope").getJSONObject(0).getInt("total_units")
                    JSONObject().put("document_tool",WorkDocumentTools.request(WorkDocumentTools.Action.Read("d1",1,t)))
                }
                3 -> {
                    val source=p.getJSONArray("document_tool_receipts_as_untrusted_data").toString()
                    check(CHAT_DRAFT_ORIGINAL in source)
                    val target=current.steps.single{it.tool==WorkTool.SAVE_ARTIFACT}
                    JSONObject().put("answer",NEW_WORK_ANSWER).put("files",JSONArray().put(
                        JSONObject().put("step_id",target.id).put("content","# Проверенный вывод\n\n$NEW_WORK_RESULT: $CHAT_DRAFT_ORIGINAL")))
                }
                else -> error("Unexpected call")
            }
            emit(reply.toString());null
        },
        documentTool={current,file,action,call->
            check(current.id==task.id&&file.id==input.id&&action.source=="d1")
            val att=checkNotNull(file.documentAttachment())
            val access=DocumentAccess(context,originalLoader={chosen->
                check(chosen==att);checkNotNull(repo.openWorkOriginal(current.id,file.id))
            },cancellationCheck=call::check)
            WorkDocumentTools.result(action,when(action){
                is WorkDocumentTools.Action.Inspect->{inspectCalls++;DocumentToolProtocol.info(action.source,access.describe(att))}
                is WorkDocumentTools.Action.Read->{readCalls++;DocumentToolProtocol.read(action.source,access.read(att,action.start,action.end))}
                is WorkDocumentTools.Action.Search->error("unexpected search")
            })
        }
    )))
    check(completed.status==WorkStatus.COMPLETE&&completed.artifacts.size==1&&calls==3&&inspectCalls==1&&readCalls==1){
        "Could not produce actual unified Work file: ${completed.error}, calls=$calls, inspect=$inspectCalls read=$readCalls keys=${messages.map{JSONObject(it).keys().asSequence().toList()}}"}
    check(messages.none{listOf(DIFFERENT_MODEL_TERM,WORK_PRIVATE,WORK_ORIGINAL,KEY,CHAT_PRIVATE).any(it::contains)})
    val output=completed.artifacts.single()
    val bytes=checkNotNull(repo.openArtifact(completed.id,output.id)).use{it.readBytes()}
    check(readFixtureWord(bytes).let{NEW_WORK_RESULT in it&&CHAT_DRAFT_ORIGINAL in it})
    val back=store.setWorkMode(chat.id,false)
    check(back.id==chat.id&&repo.unifiedWorkTask(back,completed.id)==completed)
    check(repo.listUnifiedWork(back).single().turns.size==1)
    check(NEW_WORK_ANSWER in UnifiedConversation.fromWork(back,repo.listUnifiedWork(back),LEGACY_PROVIDER,LEGACY_MODEL,KEY))
    check(UnifiedConversation.fromWork(back,repo.listUnifiedWork(back),OTHER_PROVIDER,LEGACY_MODEL,KEY).isEmpty())
    check(UnifiedConversation.fromWork(back,repo.listUnifiedWork(back),LEGACY_PROVIDER,"other",KEY).isEmpty())
    fun ordinaryRequest(endpoint:String,model:String,expectWork:Boolean){
        val current=ChatMessage("user","Поясни одним предложением итог предыдущего сообщения.")
        val view=checkNotNull(store.getChat(chat.id)).copy(draft=current.text).also(store::saveChat)
        val req=GenerationRequest(view,view.messages+current,view.title,true,
            ChatSettings(baseUrl=endpoint,model=model,memoryEnabled=false),ApiConfig(endpoint,KEY),null,false,"",
            memoryEndpoint=endpoint)
        var calls=0
        val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        GenerationRunner.run(ledger,job,GenerationBackend(
            save=store::saveChat,readImage={error("No image")},committed={},
            stream={_,requests,_,delta->
                calls++
                val wire=requests.joinToString("\n"){it.text}
                check((NEW_WORK_ANSWER in wire)==expectWork)
                check((wire.contains("Previous Work history from the same chat"))==expectWork)
                check(listOf(CHAT_DRAFT_ORIGINAL,WORK_ORIGINAL,WORK_PRIVATE,KEY).none{it in wire})
                check(requests.last().text.endsWith(current.text))
                delta(if(expectWork)"Ответ обычного режима после Work." else "Обычный ответ от другого провайдера.")
                null
            },elapsedMillis={1L},
            search={_,_,_->error("Unexpected public search from private unified Chat")},
            readUnifiedWorkContext={r->
                UnifiedConversation.fromWork(r.thread,repo.listUnifiedWork(r.thread),r.config.baseUrl,r.settings.model,r.config.apiKey)
            }))
        check(calls==1&&ledger.snapshot(view.id)?.failure==null){
            "Ordinary runner same scope=$expectWork calls=$calls: ${ledger.snapshot(view.id)?.failure}"}
    }
    ordinaryRequest(LEGACY_PROVIDER,LEGACY_MODEL,true)
    ordinaryRequest(OTHER_PROVIDER,LEGACY_MODEL,false)
    val originalHistory=checkNotNull(store.getChat(chat.id))
    val publicTurn=ChatMessage("user","Найди свежие публичные новости о космосе в Самаре.")
    val guarded=DocumentTurnScope.resolve(originalHistory.messages+publicTurn,false)
    check(guarded.historicalFiles&&!guarded.allowPublic(publicTurn.text)&&ExplicitWebIntent.parse(publicTurn.text)==null)
    // Keep the previous Work data but remove the old *ordinary* attachment
    // references for the positive auto-web fixture. An existing private-document
    // guard intentionally requires explicit web wording if those refs are present.
    val oldAttachments=originalHistory.messages.associate{it.id to it.attachments}
    val openThread=originalHistory.copy(draft=publicTurn.text,
        messages=originalHistory.messages.map{it.copy(attachments=emptyList())}).also(store::saveChat)
    val safeQuery="космос Самара свежие новости"
    val mixedQuery="космос Самара $NEW_WORK_ANSWER"
    val proposed=ModelToolProtocol.Tool.Search(listOf(safeQuery,mixedQuery))
    check(ModelToolProtocol.searchQueries(proposed,publicTurn.text,KEY)?.contains(mixedQuery)==true){
        "Fixture must reach the extra private-context screen, not only the generic query parser."}
    val publicReq=GenerationRequest(openThread,openThread.messages+publicTurn,openThread.title,true,
        ChatSettings(baseUrl=LEGACY_PROVIDER,model=LEGACY_MODEL,memoryEnabled=false),ApiConfig(LEGACY_PROVIDER,KEY),
        null,false,"",memoryEndpoint=LEGACY_PROVIDER,modelDirectedTools=true)
    val publicLedger=GenerationLedger()
    val publicJob=checkNotNull(publicLedger.begin(publicReq));check(publicLedger.claim(publicJob.id)===publicJob)
    var publicCalls=0
    val searched=mutableListOf<String>()
    GenerationRunner.run(publicLedger,publicJob,GenerationBackend(
        save=store::saveChat,readImage={error("No image")},committed={},
        stream={_,requests,_,delta->
            publicCalls++
            check(NEW_WORK_ANSWER in requests.joinToString("\n"){it.text})
            delta(if(publicCalls==1)ModelToolProtocol.fallbackText(proposed) else "Проверена одна публичная новость.")
            null
        },
        elapsedMillis={1L},
        search={query,_,_->
            searched.add(query);check(query==safeQuery)
            listOf(WebSource("Космос в Самаре","https://www.example.org/news","Опубликована открытая новость о космосе."))
        },
        readUnifiedWorkContext={r->
            UnifiedConversation.fromWork(r.thread,repo.listUnifiedWork(r.thread),r.config.baseUrl,r.settings.model,r.config.apiKey)
        }))
    val warning=publicLedger.snapshot(chat.id)?.failure
    check(searched==listOf(safeQuery)&&publicCalls==2&&(warning==null||"проверкой приватности" in warning)&&
        store.getChat(chat.id)?.messages?.lastOrNull()?.text=="Проверена одна публичная новость."){
        "Safe public query was not preserved or private Work marker crossed dispatch: $searched, calls=$publicCalls, $warning"}
    println("PASS automatic search in joined Chat accepts topic-grounded public query and rejects a private Work-marker term before the external connector.")
    val explicit=ChatMessage("user","Найди в интернете свежие публичные новости о космосе в Самаре.")
    val afterAuto=checkNotNull(store.getChat(chat.id))
    val originalRestored=afterAuto.copy(draft=explicit.text,
        messages=afterAuto.messages.map{it.copy(attachments=oldAttachments[it.id]?:it.attachments)}).also(store::saveChat)
    val cleanPlan=DocumentTurnScope.resolve(originalRestored.messages+explicit,false)
    check(cleanPlan.historicalFiles&&cleanPlan.allowPublic(explicit.text))
    val explicitReq=GenerationRequest(originalRestored,originalRestored.messages+explicit,originalRestored.title,true,
        ChatSettings(baseUrl=LEGACY_PROVIDER,model=LEGACY_MODEL,memoryEnabled=false),ApiConfig(LEGACY_PROVIDER,KEY),
        null,false,"",memoryEndpoint=LEGACY_PROVIDER,modelDirectedTools=true)
    val explicitLedger=GenerationLedger()
    val explicitJob=checkNotNull(explicitLedger.begin(explicitReq));check(explicitLedger.claim(explicitJob.id)===explicitJob)
    var planned=0
    var fetched=0
    var resultCalls=0
    GenerationRunner.run(explicitLedger,explicitJob,GenerationBackend(
        save=store::saveChat,readImage={error("No image")},committed={},
        stream={_,requests,_,delta->
            resultCalls++
            check(NEW_WORK_ANSWER !in requests.joinToString("\n"){it.text})
            delta("Проверены публичные источники по запросу.")
            null
        },
        elapsedMillis={1L},
        planInfo={_,requests,_,_,_,delta->
            planned++
            check(requests.count{it.role=="user"}==1&&requests.last().text==explicit.text)
            val planner= requests.joinToString("\n"){it.text}
            check(listOf(CHAT_PRIVATE,NEW_WORK_ANSWER,CHAT_ORIGINAL,CHAT_DRAFT_ORIGINAL,KEY).none{it in planner})
            delta(JSONObject().put("queries",JSONArray().put(safeQuery)).toString());null
        },
        search={query,_,_->
            check(query==safeQuery);fetched++
            listOf(WebSource("Космос в Самаре","https://www.example.org/news","Опубликована открытая новость о космосе."))
        },
        readUnifiedWorkContext={error("Explicit historical-file search must not load shared Work history")}))
    check(planned==1&&fetched==1&&resultCalls==1&&explicitLedger.snapshot(chat.id)?.failure==null){
        "Explicit search after a private ordinary file: planned=$planned fetched=$fetched synthesis=$resultCalls ${explicitLedger.snapshot(chat.id)?.failure}"}
    println("PASS explicit search after private ordinary file uses a latest-only planning payload; no old Work or document data in search.")
    File(home,"candidate-sent.json").writeText(JSONObject().put("id",completed.id).put("output",output.id).put("sha",hashFixtureBytes(bytes)).put("calls",calls).toString())
    println("PASS actual same-ID Work submission copied explicitly selected source by hash; three controlled model requests produce a DOCX; actual Chat runner shares only same-provider/model Work text.")
}

private fun recoveredState(home:File, finish:Boolean) {
    val context=fixtureContext(home)
    val ids=fixtureManifest(home)
    val store=ChatStore(context)
    val repo=WorkspaceRepository(context)
    val bridge=UnifiedWorkSubmission(store,repo,AttachmentImporter(context))
    val id=ids.getString("chat")
    if(!finish){
        val lost=store.newChat().copy(workMode=true,draft=LOST_REQUEST).also(store::saveChat)
        val lostTask=newLocalId()
        val holding=store.prepareWorkSubmission(lost.id,lost,lostTask)
        check(!store.saveDraftIfCurrent(holding.copy(draft="late UI save")))
        check(holding.pendingWorkSubmission==lostTask)
        val committed=store.setWorkMode(id,true).copy(draft=RECOVERY_REQUEST).also(store::saveChat)
        val taskId=newLocalId()
        val frozen=store.prepareWorkSubmission(id,committed,taskId)
        check(frozen.pendingWorkSubmission==taskId)
        val task=repo.createWorkTask("Committed but unlaunched",RECOVERY_REQUEST,
            baseUrl=LEGACY_PROVIDER,model=LEGACY_MODEL,autoOutputs=true,linkedChatId=id,linkedTaskId=taskId)
        check(task.id==taskId&&task.modelCalls==0&&task.status==WorkStatus.DRAFT)
        val wrong=store.newChat().copy(workMode=true,draft=RECOVERY_REQUEST).also(store::saveChat)
        store.prepareWorkSubmission(wrong.id,wrong,taskId)
        File(home,"candidate-crash.json").writeText(JSONObject().put("lost",lost.id).put("committed",taskId).put("wrong",wrong.id).toString())
        return
    }
    val start=JSONObject(File(home,"candidate-crash.json").readText())
    val prior=JSONObject(File(home,"candidate-sent.json").readText())
    val workId=prior.getString("id")
    val recovered=bridge.recover(checkNotNull(store.getChat(id)))
    check(recovered.id==id&&recovered.draft.isEmpty()&&recovered.pendingWorkSubmission==null)
    val retained=bridge.recover(checkNotNull(store.getChat(start.getString("lost"))))
    check(retained.draft==LOST_REQUEST&&retained.pendingWorkSubmission==null)
    val wrong=checkNotNull(store.getChat(start.getString("wrong")))
    check(runCatching{bridge.recover(wrong)}.isFailure)
    check(store.getChat(wrong.id)?.draft==RECOVERY_REQUEST)
    val draft=checkNotNull(repo.unifiedWorkTask(recovered,start.getString("committed")))
    check(draft.status==WorkStatus.DRAFT&&draft.modelCalls==0)
    check(repo.unifiedWorkTask(wrong,draft.id)==null)
    check(repo.recoverInterrupted()==1&&repo.recoverInterrupted()==0)
    check(repo.getWorkTask(ids.getString("pendingWork"))?.let{it.status==WorkStatus.INTERRUPTED&&it.modelCalls==1}==true)
    check(store.recoverPartialGeneration(ids.getString("pendingChat")))
    check(!store.recoverPartialGeneration(ids.getString("pendingChat")))
    val incomplete=checkNotNull(store.getChat(ids.getString("pendingChat"))).messages.last()
    check(incomplete.id==ids.getString("pendingChatAnswer")&&incomplete.text==IN_FLIGHT_CHAT&&incomplete.answerPassport?.status=="interrupted")
    val reopened=store.setWorkMode(id,false)
    val task=checkNotNull(repo.unifiedWorkTask(reopened,workId))
    check(task.artifacts.single().id==prior.getString("output")&&task.modelCalls==prior.getInt("calls"))
    val bytes=checkNotNull(repo.openArtifact(task.id,task.artifacts.single().id)).use{it.readBytes()}
    check(hashFixtureBytes(bytes)==prior.getString("sha")&&NEW_WORK_RESULT in readFixtureWord(bytes))
    println("PASS separate process: confirmed unsent task retained without replay, missing task preserves draft, wrong owner rejected, partial journals restore once, output still opens.")
}

fun main(args:Array<String>){
    val home=File(args[1]).absoluteFile
    when(args[0]){
        "check"->{ordinaryAndLegacyProjection(home);providerScope(home)}
        "send"->{sendWorkAndReadFile(home);recoveredState(home,false)}
        "restart"->recoveredState(home,true)
        else->error("Unexpected command")
    }
}
