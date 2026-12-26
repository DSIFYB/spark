package dev.lumen.chat

import java.security.MessageDigest
import java.util.UUID

/** Durable linkage never uses titles or currently selected screens as identity.
 * Legacy Work stays in its original store; one deterministic Chat alias points at its verified root. */
internal object UnifiedConversation {
    const val CONTEXT_LIMIT = 12_000
    fun legacyChatId(root:String):String {
        require(validLocalId(root))
        return UUID.nameUUIDFromBytes("spark/work-chat-v1/$root".toByteArray(Charsets.UTF_8)).toString()
    }

    /** Exact API path + model, not the user-facing label or API host. The token
     * is local metadata, not provider authentication or a claim about a backend. */
    fun scope(endpoint:String,model:String):String? {
        val base=endpoint.trim().trimEnd('/')
        if(base.isBlank()||model.isBlank())return null
        return MessageDigest.getInstance("SHA-256").digest(("spark/work-scope-v1\u0000"+base+"\u0000"+model)
            .toByteArray(Charsets.UTF_8)).toLowerHex()
    }
    fun validScope(value:String)=value.length==64&&value.all{it in '0'..'9'||it in 'a'..'f'}
    fun eligible(thread:ChatThread)=!thread.temporary&&!isPermanentAgent(thread)
    fun owner(row:WorkHistoryRow):String=row.unifiedChatId?:legacyChatId(row.id)
    fun matches(thread:ChatThread,row:WorkHistoryRow):Boolean=eligible(thread)&&
        (row.unifiedChatId==thread.id||row.unifiedChatId==null&&thread.legacyWorkRootId==row.id&&thread.id==legacyChatId(row.id))
    fun matches(thread:ChatThread,group:WorkConversation):Boolean=eligible(thread)&&
        group.turns.all{it.unifiedChatId==group.root.unifiedChatId}&&
        (group.root.unifiedChatId==thread.id||group.root.unifiedChatId==null&&thread.legacyWorkRootId==group.id&&thread.id==legacyChatId(group.id))

    private fun bounded(value:String,max:Int):String=value.take(max.coerceAtLeast(0)).let{
        if(it.lastOrNull()?.isHighSurrogate()==true)it.dropLast(1)else it
    }
    fun validContext(value:String)=value.length<=CONTEXT_LIMIT&&value.all{!it.isISOControl()||it in "\n\r\t"}&&
        (value.isEmpty()||validChatArtifactSource(value))
    private fun safe(value:String,key:String)=bounded(value.filter{!it.isISOControl()||it in "\n\r\t"}
        .let{if(key.isBlank())it else it.replace(key,"[redacted]")},3_000).takeIf(::validContext).orEmpty().trim()
    private fun join(entries:List<Pair<Long,String>>):String {
        val newest=entries.filter{it.second.isNotBlank()}.sortedByDescending{it.first}
        val lines=ArrayList<String>()
        var available=CONTEXT_LIMIT
        for((_,text) in newest){
            if(available<64||lines.size>=10)break
            val line=bounded(text,available-2)
            lines.add(line);available-=line.length+2
        }
        return lines.asReversed().joinToString("\n\n")
    }

    /** Only tagged turns from the exact selected model are ever used across
     * modes. Rows predating provenance stay visible, but are never guessed. */
    fun fromChat(thread:ChatThread,endpoint:String,model:String,key:String):String {
        if(!eligible(thread))return ""
        val scope=scope(endpoint,model)?:return ""
        return join(thread.messages.asReversed().asSequence().filter{it.unifiedScope==scope&&it.role in setOf("user","assistant")}
            .take(10).map{it.createdAt to (it.role+": "+safe(it.text,key))}.toList())
    }
    fun fromWork(thread:ChatThread,groups:List<WorkConversation>,endpoint:String,model:String,key:String):String {
        if(!eligible(thread))return ""
        val scope=scope(endpoint,model)?:return ""
        return join(groups.asSequence().filter{matches(thread,it)}.flatMap{it.turns.asSequence()}
            .filter{it.status==WorkStatus.COMPLETE&&scope(it.baseUrl,it.model)==scope}
            .sortedByDescending{it.updatedAt}.take(5).flatMap{task->
                sequenceOf(task.createdAt to ("user: "+safe(task.prompt,key)),
                    task.updatedAt to ("assistant: "+safe(WorkFollowupContext.visibleAnswer(task),key)))
            }.toList())
    }
}

/** One local submission transaction. A marker can neither start nor resume
 * anything. Reconcile only the exact frozen owner/task identity after restart. */
internal class UnifiedWorkSubmission(private val chatStore:ChatStore,private val work:WorkspaceRepository,
                                     private val importer:AttachmentImporter) {
    fun recover(thread:ChatThread):ChatThread {
        val id=thread.pendingWorkSubmission?:return thread
        val task=work.getWorkTask(id)
        if(task!=null){
            require(task.unifiedChatId==thread.id||
                task.unifiedChatId==null&&task.conversationRootId==thread.legacyWorkRootId&&
                    thread.legacyWorkRootId?.let(UnifiedConversation::legacyChatId)==thread.id)
            require(task.prompt==frozenPrompt(thread))
        }
        return chatStore.finishWorkSubmission(thread.id,id,task!=null,task?.title)
    }

    /** The caller owns an explicit current Send. Returning a task is not
     * authorization to launch it from restoration, polling or another chat. */
    fun save(thread:ChatThread,settings:ChatSettings,key:String,efforts:List<String>):WorkTask {
        require(UnifiedConversation.eligible(thread)&&thread.workMode&&thread.pendingWorkSubmission==null)
        require(thread.draft.length<=32_000&&thread.draftAttachments.size<=WorkspaceRepository.MAX_INPUTS)
        require(thread.draftAttachments.none{it.imagePath.isNotEmpty()}){"Work пока не поддерживает изображения"}
        require(settings.baseUrl.isNotBlank()&&settings.model.isNotBlank())
        val prompt=frozenPrompt(thread)
        require(prompt.isNotBlank())
        val groups=work.listUnifiedWork(thread)
        val latest=groups.flatMap{it.turns}.maxByOrNull{it.createdAt}
        require(latest==null||latest.status !in setOf(WorkStatus.DRAFT,WorkStatus.RUNNING,WorkStatus.PLANNING)) {
            "Открой и заверши текущую задачу Work или останови её."
        }
        val parent=groups.filter{it.turns.size<MAX_WORK_TURNS&&workCanHaveSuccessor(it.latest)}
            .maxByOrNull{it.latest.createdAt}?.latest?.takeIf{it.baseUrl.trimEnd('/')==settings.baseUrl.trimEnd('/')&&it.model==settings.model}
        val context=combine(
            UnifiedConversation.fromChat(thread,settings.baseUrl,settings.model,key),
            UnifiedConversation.fromWork(thread,groups,settings.baseUrl,settings.model,key),
            if(settings.memoryEnabled)chatStore.chatContextMemoryFor(settings.baseUrl,thread.id) else "",key
        )
        val draftId=newLocalId()
        val snapshot=chatStore.prepareWorkSubmission(thread.id,thread,draftId)
        val staged=ArrayList<WorkInput>()
        try{
            snapshot.draftAttachments.forEach{staged+=work.stageChatAttachment(draftId,it,importer)}
            val priorFiles=when{
                staged.isNotEmpty()||parent==null->emptyList()
                else->when(val selected=WorkFollowupContext.sourceSelection(parent,prompt)){
                    WorkFollowupContext.SourceSelection.None->emptyList()
                    WorkFollowupContext.SourceSelection.Ambiguous->error("Укажи или приложи точный исходный файл.")
                    is WorkFollowupContext.SourceSelection.Selected->selected.files
                }
            }
            val files=staged+priorFiles
            val title=thread.title.takeUnless{it=="Новый чат"}?:prompt.replace(Regex("\\s+")," ").take(80)
            val task=work.createWorkTask(title=title,prompt=prompt,files=files,
                baseUrl=settings.baseUrl,model=settings.model,reasoning=settings.reasoning,temperature=settings.temperature,
                autoOutputs=true,webSearchProvider=settings.webSearchProvider,helperAvailableEfforts=efforts,teamMode=true,
                sourceDraftId=draftId,continueFromTaskId=parent?.id,
                linkedChatId=thread.id,linkedTaskId=draftId,linkedContext=context)
            chatStore.finishWorkSubmission(thread.id,draftId,true,task.title)
            return task
        }catch(e:Exception){
            // A confirmed task, even if clearing the draft fails, remains
            // linked and can be found after restart. Never re-send it here.
            runCatching{chatStore.getChat(thread.id)?.let(::recover)}
            throw e
        }finally{
            staged.filter{it.original!=null}.forEach{runCatching{work.discardWorkOriginal(it.id)}}
        }
    }

    private fun combine(chat:String,work:String,memory:String,key:String):String =
        listOf(chat.take(5500),work.take(4500),memory.take(1600).let{if(key.isBlank())it else it.replace(key,"[redacted]")})
            .filter{it.isNotBlank()}.joinToString("\n\n").takeIf(UnifiedConversation::validContext).orEmpty()

    private fun frozenPrompt(thread:ChatThread)=thread.draft.trim().ifBlank{
        if(thread.draftAttachments.isNotEmpty())"Изучи прикреплённые документы и кратко объясни их содержание." else ""
    }
}

/** One authenticated current message may open one bounded workspace task. The
 * model selects the capability, never writes a replacement prompt or adds files. */
internal object UnifiedWorkspaceDispatch {
    private val starter=Regex("""(?iu)^\s*(?:(?:пожалуйста|please|можешь(?:\s+ли)?|could\s+you|can\s+you)[, ]+)*(?:созда(?:й|ть|йте)|сдела(?:й|ть|йте)|напиш(?:и|ите)|написать|запуст(?:и|ить|ите)|выполн(?:и|ить|ите)|собер(?:и|ите)|собрать|поправ(?:ь|ить)|исправ(?:ь|ить|ьте)|добав(?:ь|ить)|измен(?:и|ить|ите)|реализ(?:уй|овать)|протестируй|обнов(?:и|ить)|отредактируй|сравни|построй|build|create|make|write|run|execute|edit|update|fix|implement|test|compare|generate)(?![\p{L}\p{M}])""")
    private val sourceFile=Regex("""(?iu)(?<![\p{L}\p{N}])(?:[\p{L}\p{N}_-]{1,90}\.(?:js|mjs|ts|jsx|tsx|css|html?|py|kt|rs|java|cpp|json|sql))(?![\p{L}\p{N}])""")
    private val code=Regex("""(?iu)(?<![\p{L}\p{N}])(?:скрипт\p{L}*|программ\p{L}*|проект\p{L}*|консол\p{L}*|терминал\p{L}*|код\p{L}*|html|javascript|typescript|python|скрипт\p{L}*|сайт\p{L}*|веб[- ]?страниц\p{L}*|приложен\p{L}*|игр\p{L}*|script\p{L}*|source\s+code|website\p{L}*|web\s+page\p{L}*|project\p{L}*|terminal|repository|app\b|game\b)(?![\p{L}\p{N}])""")
    private val actual=Regex("""(?iu)(?<![\p{L}\p{N}])(?:файл\p{L}*|рабоч\p{L}*\s+(?:папк\p{L}*|пространств\p{L}*)|папк\p{L}*|запуст\p{L}*|выполн\p{L}*|протестир\p{L}*|собер\p{L}*|сборк\p{L}*|веб[- ]?страниц\p{L}*|проект\p{L}*|сайт\p{L}*|игр\p{L}*|file\p{L}*|workspace|folder\p{L}*|run|execute|tests?|build|project\p{L}*|website\p{L}*|web\s+page\p{L}*|game\b)(?![\p{L}\p{N}])""")
    private val chatOnly=Regex("""(?iu)(?:без\s+(?:запуска|выполнения|создания\s+файлов)|не\s+(?:запускай|выполняй|создавай\s+файлы|меняй\s+файлы)|только\s+(?:покажи|пример)|(?:прямо|только)\s+в\s+чате|chat[- ]only|without\s+(?:running|executing|creating\s+files)|(?:do\s+not|don.t)\s+(?:run|execute|create\s+files)|just\s+(?:show|explain)|only\s+in\s+chat)""")
    private val execution=Regex("""(?iu)(?<![\p{L}\p{N}])(?:запусти(?:ть|те)?|выполни(?:ть|те)?|протестируй|execute|run|test)(?![\p{L}\p{N}])""")
    private val analysisOnly=Regex("""(?iu)^\s*(?:(?:мне|нам|для\s+меня|пожалуйста|me|for\s+me|an?|the)\s+)*(?:анализ\p{L}*|разбор\p{L}*|объяснен\p{L}*|пояснен\p{L}*|инструкци\p{L}*|перевод\p{L}*|обзор\p{L}*|analysis|explanation|instructions?|summary|translation|review)(?![\p{L}\p{N}])""")
    private val quoted=Regex("""(?s)```.*?```|«[^»]*»|“[^”]*”|"[^"]*"|`[^`]*`""")
    private fun qualification(raw:String):String=quoted.replace(raw){match->
        val interior=match.value.drop(1).dropLast(1).trim()
        val before=raw.getOrNull(match.range.first-1)
        val after=raw.getOrNull(match.range.last+1)
        // Keep a quoted *literal filename*, never the quoted command.
        if(sourceFile.matches(interior)&&before?.isLetterOrDigit()!=true&&after?.isLetterOrDigit()!=true)" $interior " else " "
    }

    private val marker=Regex("""(?iu)\[\[SPARK_[A-Z_]+]]""")

    /** Only affirmative requested workspace work is gateable. A public chart
     * request stays on the existing search/interactive path. */
    fun authorized(request:GenerationRequest):Boolean{
        val latest=request.messages.lastOrNull()?.takeIf{it.role=="user"}?:return false
        if(!request.consumeDraft||!request.modelDirectedTools||request.researchMode!=ResearchMode.OFF||
            !UnifiedConversation.eligible(request.thread)||request.thread.pendingWorkSubmission!=null||
            latest.attachments.size>WorkspaceRepository.MAX_INPUTS||latest.attachments.any{it.imagePath.isNotEmpty()}||
            request.config.apiKey.isBlank()||request.settings.baseUrl.isBlank()||request.config.baseUrl.isBlank()||request.settings.model.isBlank()||
            UnifiedConversation.scope(request.settings.baseUrl,request.settings.model)!=UnifiedConversation.scope(request.config.baseUrl,request.settings.model))return false
        val prompt=latest.text.trim()
        if(prompt.length !in 4..32_000||!validChatArtifactSource(prompt)||
            CalculatorIntent.toolsForbidden(prompt)||chatOnly.containsMatchIn(prompt)||marker.containsMatchIn(prompt)||
            prompt.contains(request.config.apiKey.trim()))return false
        val verb=starter.find(prompt)?:return false
        if(analysisOnly.containsMatchIn(prompt.substring(verb.range.last+1)))return false
        val terms=qualification(prompt)
        return sourceFile.containsMatchIn(terms)||(code.containsMatchIn(terms)&&actual.containsMatchIn(terms))
    }

    /** A project with several named source files, or a request to execute
     * source, must not be reduced to the one-file static HTML/JSON writer.
     * Keep ordinary stand-alone downloads on their established artifact path. */
    fun prefersWorkspaceOverArtifact(raw:String):Boolean{
        val terms=qualification(raw)
        val paths=sourceFile.findAll(terms).map{it.value.lowercase(java.util.Locale.ROOT)}.distinct().take(2).toList()
        return paths.size>1||((paths.isNotEmpty()||code.containsMatchIn(terms))&&execution.containsMatchIn(terms))
    }

    /** The independent legacy record remains visible; only a task with the
     * exact stable ID and original prompt can share its existing user bubble. */
    fun links(task:WorkTask,message:ChatMessage?):Boolean=message?.role=="user"&&message.id==task.id&&message.text.trim()==task.prompt

    fun prepare(store:ChatStore,work:WorkspaceRepository,importer:AttachmentImporter,
                request:GenerationRequest,submitted:ChatThread,call:ApiCall):WorkTask{
        require(authorized(request))
        val requested=request.messages.last()
        val actual=checkNotNull(store.getChat(request.thread.id))
        val user=checkNotNull(actual.messages.lastOrNull())
        require(submitted.id==request.thread.id&&submitted.projectId==request.projectScope&&
            actual.id==submitted.id&&actual.projectId==submitted.projectId&&UnifiedConversation.eligible(actual)&&
            actual.draft.isEmpty()&&actual.draftAttachments.isEmpty()&&actual.pendingWorkSubmission==null&&
            sameChatLineage(actual.messages,submitted.messages)&&user.id==requested.id&&user.role=="user"&&
            user.unifiedScope==UnifiedConversation.scope(request.config.baseUrl,request.settings.model)&&
            user.text==requested.text&&user.attachments==requested.attachments&&validLocalId(user.id)){
            "Не удалось подтвердить исходное сообщение задачи."
        }
        // Do not reuse a row or execute a previously consumed/cancelled send.
        require(!work.hasWorkTaskRecord(user.id)){"Для сообщения уже сохранена задача."}
        call.check()
        val groups=work.listUnifiedWork(actual)
        require(groups.none{it.latest.status in setOf(WorkStatus.DRAFT,WorkStatus.RUNNING,WorkStatus.PLANNING)}){
            "В этом чате уже есть незавершённая задача."
        }
        val model=request.settings.model
        val endpoint=request.config.baseUrl.trim().trimEnd('/')
        val secret=request.config.apiKey.trim()
        val scope=UnifiedConversation.scope(endpoint,model)
        val parent=groups.filter{it.turns.size<MAX_WORK_TURNS&&workCanHaveSuccessor(it.latest)}
            .maxByOrNull{it.latest.createdAt}?.latest?.takeIf{UnifiedConversation.scope(it.baseUrl,it.model)==scope}
        fun bounded(text:String,count:Int)=text.take(count).let{if(it.lastOrNull()?.isHighSurrogate()==true)it.dropLast(1)else it}
        val context=listOf(
            bounded(UnifiedConversation.fromChat(actual.copy(messages=actual.messages.dropLast(1)),endpoint,model,secret),5300),
            bounded(UnifiedConversation.fromWork(actual,groups,endpoint,model,secret),4300),
            bounded(request.memory.replace(secret,"[redacted]"),1500)
        ).filter{it.isNotBlank()}.joinToString("\n\n").takeIf(UnifiedConversation::validContext).orEmpty()
        val staged=ArrayList<WorkInput>()
        try{
            user.attachments.forEach{attachment->
                call.check()
                require(secret !in attachment.name&&secret !in attachment.text)
                staged+=work.stageChatAttachment(user.id,attachment,importer)
            }
            call.check()
            val title=(actual.title.takeUnless{it=="Новый чат"}?:user.text.replace(Regex("\\s+")," ")).replace(secret,"[redacted]").take(80)
            return work.createWorkTask(
                title=title,prompt=user.text.trim(),files=staged,
                baseUrl=endpoint,model=model,reasoning=request.effort.orEmpty(),temperature=request.settings.temperature,
                autoOutputs=true,webSearchProvider=request.settings.webSearchProvider,
                helperAvailableEfforts=request.researchEfforts.distinct(),teamMode=true,
                sourceDraftId=user.id,continueFromTaskId=parent?.id,linkedChatId=actual.id,linkedTaskId=user.id,linkedContext=context
            )
        }finally{
            staged.filter{it.original!=null}.forEach{runCatching{work.discardWorkOriginal(it.id)}}
        }
    }
}
