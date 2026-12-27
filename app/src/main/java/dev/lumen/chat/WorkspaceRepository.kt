package dev.lumen.chat

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.time.ZoneId

enum class WorkStatus { DRAFT, PLANNING, RUNNING, COMPLETE, FAILED, STOPPED, INTERRUPTED }
enum class WorkTool { READ_DOCUMENT, CALCULATE, COMPOSE, REVIEW, SAVE_ARTIFACT }
enum class WorkStepStatus { PENDING, RUNNING, COMPLETED, FAILED, STOPPED, INTERRUPTED, SKIPPED }

data class WorkInput(val id: String, val name: String, val mime: String, val text: String, val truncated: Boolean = false,
    val original:WorkOriginalRef?=null)
/** App-issued SAVE step ID is the output's stable identity, not a local path. */
data class WorkOutputTarget(val name: String, val format: ArtifactFormat, val parallelGroup: Int? = null)
data class WorkOutputContent(val stepId: String, val text: String)

internal fun workOutputFilename(raw: String, format: ArtifactFormat): String? {
    val name = raw.trim()
    if (name.length !in 1..110 || name.startsWith(".") || name.endsWith(".") ||
        name.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() || it in "\\/:*?\"<>|" })
        return null
    val known = ArtifactFormat.values().firstOrNull { name.endsWith("." + it.extension, ignoreCase = true) }
    if (known != null && known != format) return null
    val stem = if (known != null) name.dropLast(known.extension.length + 1).trimEnd() else name
    // The encoder trims the entire input at 100 characters; a longer final
    // filename could otherwise be truncated and acquire a duplicated suffix.
    if (stem.isBlank() || stem.length > 100 - format.extension.length - 1 || stem.endsWith(".")) return null
    val reserved = stem.substringBefore('.').uppercase(java.util.Locale.ROOT)
    if (reserved in setOf("CON", "PRN", "AUX", "NUL") || reserved.matches(Regex("(?:COM|LPT)[1-9]"))) return null
    return ArtifactEncoding.filename(stem, format).takeIf { it.length in 1..100 }
}

data class WorkStep(
    val id: String = newLocalId(), val title: String, val tool: WorkTool, val fileId: String? = null,
    val instruction: String = "", val status: WorkStepStatus = WorkStepStatus.PENDING,
    val output: String = "", val artifactId: String? = null,
    val outputTarget: WorkOutputTarget? = null, val outputFiles: List<WorkOutputContent> = emptyList()
)
data class WorkEvent(val message: String, val stepId: String? = null, val createdAt: Long = System.currentTimeMillis()) {
    val at: Long get() = createdAt
    val text: String get() = message
}
data class WorkArtifact(
    val id: String, val name: String, val mime: String, val format: ArtifactFormat,
    val sizeBytes: Long, val createdAt: Long, val storageKey: String
)
data class WorkAddendum(val id: String = newLocalId(), val text: String, val createdAt: Long = System.currentTimeMillis())

data class WorkHelperMemo(val fingerprint: String, val notes: String)
/** A generated public query bound to the exact user turn authorizing search. */
data class WorkSearchPlan(val authorization:String,val query:String,val sourceAddendumId:String?=null)
internal fun workSearchAuthorization(taskId:String,sourceAddendumId:String?,raw:String):String =
    chatArtifactDigest(listOf("spark-work-search-v1",taskId,sourceAddendumId.orEmpty(),raw)
        .joinToString(""){it.length.toString()+":"+it})
/** A primary model's bounded analytical assignment, accepted only against a
 * current user's explicit generic helper authorization. No effort/tool fields. */
data class WorkHelperDelegation(val authorization:String,val assignment:String)
/** Additive v2 helper plan. The primary model chooses bounded assignments;
 * worker results are appended durably, never replaced by another worker. */
data class WorkTeamFollowup(val worker:Int,val assignment:String)
data class WorkTeamResult(val worker:Int,val round:Int,val notes:String)
data class WorkTeamPlan(
    val authorization:String,val effort:String,val assignments:List<String>,
    val results:List<WorkTeamResult> = emptyList(),val followup:WorkTeamFollowup?=null
)
internal fun validPlannedWorkHelperAssignment(value:String):Boolean = value.length in 3..500&&value==value.trim()&&
    value.any{it.isLetterOrDigit()}&&validChatArtifactSource(value)&&
    value.none{it.isISOControl()||Character.getType(it)==Character.FORMAT.toInt()||it in "`<>{}"}&&
    !Regex("(?iu)(?:https?://|www\\.|mailto:|file:|content:|javascript:|data:|\\bbearer\\s+\\S+|(?:api[ _-]?key|password|access[ _-]?token|пароль|токен)\\s*[:=])").containsMatchIn(value)
internal fun validTeamAssignment(value:String):Boolean=validPlannedWorkHelperAssignment(value)&&
    !Regex("""(?iu)(?:api[ _-]?(?:key|ключ)|парол\p{L}*|password|access\s+token|токен\s+доступа|private\s+key|seed\s+phrase|shell\s+command|выполни\s+код|отправь\s+(?:письмо|сообщение|запрос)|сделай\s+покупку)""").containsMatchIn(value)

data class WorkQuestion(val question:String,val options:List<String>,val afterAddenda:Int,val id:String=newLocalId())
data class WorkCodingReceipt(val attempt:Int,val tool:String,val summary:String,val fingerprint:String,
    val result:String?=null,val success:Boolean?=null,
    val mutation:WorkMutationIntent?=null,val afterAddenda:Int?=null,val readTarget:String?=null,val batch:List<WorkMutationIntent> = emptyList())

private val workQuestionLink=Regex("""(?iu)(?:https?://|www\.|mailto:|file:|content:|javascript:|data:)""")
private val workQuestionSecret=Regex("""(?iu)(?:\b(?:password|passphrase|otp|bearer)\b|api[ _-]?(?:key|ключ)|парол\p{L}*|(?:access|private|seed)[ _-]?(?:token|key|phrase)|токен\p{L}*\s+доступа|секретн\p{L}*\s+ключ|код\s+(?:из\s+смс|подтверждени\p{L}*)|verification\s+code|номер\s+карт|card\s+number)""")
internal fun validWorkQuestionText(text:String,max:Int):Boolean =
    text.length in 1..max&&text==text.trim()&&text.any{it.isLetterOrDigit()}&&
        text.none{it.isISOControl()||Character.getType(it)==Character.FORMAT.toInt()||it in "`<>"}&&
        !workQuestionLink.containsMatchIn(text)&&!workQuestionSecret.containsMatchIn(text)
internal fun validWorkQuestion(question:WorkQuestion)=validLocalId(question.id)&&question.afterAddenda>=0&&
    question.question.length>=3&&validWorkQuestionText(question.question,400)&&question.question.count{it=='?'}<=1&&
    (question.options.isEmpty()||question.options.size in 2..4&&question.options.all{validWorkQuestionText(it,90)}&&
        question.options.map{it.lowercase(java.util.Locale.ROOT)}.distinct().size==question.options.size)
internal const val WORK_MODEL_CALLS_MAX=6
internal const val WORK_CODING_CALLS_MAX=12
internal fun workModelCallLimit(task:WorkTask)=when{
    task.codingMode->WORK_CODING_CALLS_MAX
    WorkDocumentTools.available(task)->WorkDocumentTools.MAX_TASK_CALLS
    else->WORK_MODEL_CALLS_MAX
}
internal fun workExhaustedCodingTask(task:WorkTask)=task.codingMode&&task.modelCalls>=WORK_CODING_CALLS_MAX&&
    task.status in setOf(WorkStatus.FAILED,WorkStatus.INTERRUPTED,WorkStatus.STOPPED)
internal const val LEGACY_WORK_CONTINUATION_REJECTED="Обновление Work: старое продолжение не содержит явного разрешения."
internal fun workLegacyContinuationRejected(task:WorkTask)=task.continuationFormat==0&&task.codingMode&&task.previousTaskId!=null&&task.status==WorkStatus.FAILED&&
        task.error?.startsWith(LEGACY_WORK_CONTINUATION_REJECTED)==true
internal fun workCanHaveSuccessor(task:WorkTask)=task.status==WorkStatus.COMPLETE||workExhaustedCodingTask(task)||workLegacyContinuationRejected(task)

internal val workCodingTools=setOf("files_list","file_read","file_write","files_create","file_patch","terminal","web_search","web_read")

data class WorkTask(
    val id: String = newLocalId(), val title: String, val prompt: String,
    val files: List<WorkInput> = emptyList(),
    val outputFormat: ArtifactFormat = ArtifactFormat.MD, val artifactName: String = "Результат",
    val baseUrl: String = "", val model: String = "", val reasoning: String = "", val temperature: Double? = null,
    val steps: List<WorkStep> = emptyList(), val events: List<WorkEvent> = emptyList(),
    val artifacts: List<WorkArtifact> = emptyList(), val status: WorkStatus = WorkStatus.DRAFT,
    val createdAt: Long = System.currentTimeMillis(), val updatedAt: Long = createdAt,
    val revision: Long = 0, val error: String? = null, val modelCalls: Int = 0,
    val addenda: List<WorkAddendum> = emptyList(), val appliedAddenda: Int = 0,
    val autoOutputs: Boolean = false,
    val parallelHelper: Boolean = false,
    val webSearchProvider: WebSearchProvider = WebSearchProvider.PARALLEL,
    val helperAvailableEfforts: List<String> = emptyList(),
    val helperMemo: WorkHelperMemo? = null,
    val helperDelegation: WorkHelperDelegation? = null,
    val searchPlan:WorkSearchPlan? = null,
    // Additive local-only identity. A legacy standalone task is its own root.
    // Every turn has its own immutable request, files and independent budget.
    val conversationRootId:String? = null,
    val previousTaskId:String? = null,
    val turnIndex:Int = 0,
    val teamMode:Boolean=false,
    val teamPlan:WorkTeamPlan?=null,
    val codingMode:Boolean=false,
    val codingReceipts:List<WorkCodingReceipt> = emptyList(),
    val clarification:WorkQuestion?=null,
    // Legacy successors lack this explicit permission and remain independent.
    val continuationOfTaskId:String?=null,
    val continuationFormat:Int=1,
    val documentReceipts:List<WorkDocumentReceipt> = emptyList(),
    val unifiedChatId:String?=null,
    val unifiedContext:String=""
){
    val conversationId:String get()=conversationRootId?:id
    val openQuestion:WorkQuestion? get()=clarification?.takeIf{it.afterAddenda==addenda.size}
}

internal const val MAX_WORK_TURNS=32
internal data class WorkConversation(val root:WorkTask,val turns:List<WorkTask>){
    val id:String get()=root.id
    val latest:WorkTask get()=turns.last()
}
/** Resolve only a complete, unbranched ancestry. Broken/orphan records remain
 * individually visible, never silently grouped into an unrelated conversation. */
private fun <T> groupWorkTurns(records:List<T>,idOf:(T)->String,rootOf:(T)->String,indexOf:(T)->Int,
                               previousOf:(T)->String?,complete:(T)->Boolean):List<List<T>>{
    return records.groupBy(rootOf).flatMap{(id,members)->
        val ordered=members.sortedBy(indexOf)
        val root=ordered.first()
        val valid=idOf(root)==id&&members.size<=MAX_WORK_TURNS&&
            ordered.withIndex().all{(i,t)->indexOf(t)==i&&
                (if(i==0)previousOf(t)==null else previousOf(t)==idOf(ordered[i-1])&&complete(ordered[i-1]))}
        if(valid)listOf(ordered) else members.map{listOf(it)}
    }
}
internal fun workConversations(tasks:List<WorkTask>):List<WorkConversation> =
    groupWorkTurns(tasks,{it.id},{it.conversationId},{it.turnIndex},{it.previousTaskId},::workCanHaveSuccessor)
        .map{WorkConversation(it.first(),it)}

/** Presentation only; old persisted errors and execution state are untouched.
 * A recoverable pause or a model clarification is not an undifferentiated error. */
internal enum class WorkHistoryState {
    DRAFT,PLANNING,RUNNING,READY,QUESTION,PAUSED,COMMAND_REJECTED,FAILED,STOPPED,INTERRUPTED;
    companion object {
        fun from(status:WorkStatus,error:String?=null,question:Boolean=false):WorkHistoryState {
            if(question||error?.startsWith("Нужно уточнить:")==true)return QUESTION
            if(status in setOf(WorkStatus.FAILED,WorkStatus.INTERRUPTED)&&error==
                "Пауза после нескольких обращений к модели. Готовые действия сохранены. Продолжение только вручную.")return PAUSED
            return when(status){
                WorkStatus.DRAFT->if(error.isNullOrBlank())DRAFT else FAILED
                WorkStatus.PLANNING->PLANNING
                WorkStatus.RUNNING->RUNNING
                WorkStatus.COMPLETE->READY
                WorkStatus.STOPPED->STOPPED
                WorkStatus.INTERRUPTED->INTERRUPTED
                WorkStatus.FAILED->when(error){
                    "Модель не смогла исправить формат команды. Отклонённое действие не выполнялось; готовые файлы сохранены."->COMMAND_REJECTED
                    "Пауза после нескольких обращений к модели. Готовые действия сохранены. Продолжение только вручную."->PAUSED
                    else->FAILED
                }
            }
        }
        fun from(task:WorkTask)=from(task.status,task.error,task.openQuestion!=null)
    }
}
internal data class WorkHistoryRow(
    val id: String, val title: String, val updatedAt: Long, val status: WorkStatus, val searchable: String,
    val pinned:Boolean = false,val latestTaskId:String=id,
    val presentationState:WorkHistoryState=WorkHistoryState.from(status),
    val unifiedChatId:String?=null
)
internal data class WorkHistoryResult(val rows: List<WorkHistoryRow>, val unreadable: Int)
internal data class WorkPresentation(val title:String, val pinned:Boolean=false)
internal data class ReadableWorkTasks(val tasks: List<WorkTask>, val unreadable: Int,
    val presentation:Map<String,WorkPresentation> = emptyMap())
enum class WorkDeleteResult { DELETED, CLEANUP_PENDING, BLOCKED_ACTIVE, NOT_FOUND }

/** Metadata only. No timer registration, wakeup, action permission or execution is implied. */
enum class AgentSchedulePermission { NONE, READ_ONLY_APPROVED }
data class AgentSchedule(
    val id: String = newLocalId(), val title: String, val tool: String, val nextRunAt: Long,
    val zoneId: String, val enabled: Boolean = false,
    val permission: AgentSchedulePermission = AgentSchedulePermission.NONE
)

/** App-private durable checkpoint store; no network, automatic retries or chat mutations. */
class WorkspaceRepository(context: Context) {
    private val appContext = context
    private val dir = File(context.noBackupFilesDir, "spark_workspace_v1")
    private val tasks = File(dir, "tasks")
    private val outputs = File(dir, "outputs")
    private val sourceInputs=File(dir,"source_inputs")
    // Display-only metadata never changes the frozen request or a worker's CAS revision.
    private val uiMetadata = File(dir,"work_ui")
    private val deleted = File(dir,"work_deleted")
    private val deletedChats = File(dir,"work_chat_deleted")
    private val schedules = File(dir, "schedules.json")

    fun createWorkTask(
        title: String, prompt: String, files: List<WorkInput> = emptyList(),
        outputFormat: ArtifactFormat = ArtifactFormat.MD, artifactName: String = "Результат",
        baseUrl: String = "", model: String = "", reasoning: String = "", temperature: Double? = null,
        autoOutputs: Boolean = false, parallelHelper: Boolean = false,
        webSearchProvider: WebSearchProvider = WebSearchProvider.PARALLEL,
        helperAvailableEfforts: List<String> = emptyList(),
        continueFromTaskId:String? = null,
        teamMode:Boolean=false,
        codingMode:Boolean=false,
        continueExhausted:Boolean=false,
        sourceDraftId:String?=null,
        linkedChatId:String?=null,
        linkedTaskId:String?=null,
        linkedContext:String=""
    ): WorkTask = synchronized(lock) {
        val prior=continueFromTaskId?.let{id->
            require(validLocalId(id))
            val parent=getWorkTask(id)?:error("Предыдущий ответ недоступен")
            val readable=listReadableWorkTasks()
            // An unreadable record could be a newer child. Never branch from
            // a parent until the complete local membership can be established.
            require(readable.unreadable==0){"Часть истории Work не читается. Начни новый чат."}
            val chain=workConversations(readable.tasks).singleOrNull{
                it.turns.any{turn->turn.id==id}
            }?:error("История Work недоступна")
            require(chain.id==parent.conversationId&&chain.root.conversationRootId==null&&
                workCanHaveSuccessor(parent)){"История Work повреждена или задача ещё может быть возобновлена"}
            require(chain.turns.size<MAX_WORK_TURNS){"В этом Work достигнут лимит сообщений"}
            require(chain.latest.id==parent.id){"Уже существует продолжение. Открой последнее сообщение."}
            parent
        }
        val owner=prior?.unifiedChatId?:linkedChatId
        require(linkedChatId==null||validLocalId(linkedChatId)&&linkedChatId!=AGENT_CHAT_ID&&
            (prior==null||prior.unifiedChatId==null&&linkedChatId==UnifiedConversation.legacyChatId(prior.conversationId)||prior.unifiedChatId==linkedChatId))
        require(linkedTaskId==null||linkedChatId!=null&&validLocalId(linkedTaskId)&&
            !hasWorkTaskRecord(linkedTaskId)&&deletionRecord(linkedTaskId)==null&&chatDeletionRecord(linkedTaskId)==null)
        require(linkedContext.isEmpty()||linkedChatId!=null&&UnifiedConversation.validContext(linkedContext))
        // Legacy descendants retain their null link; their verified root
        // controls the whole projected group. New rooted chains record the owner.
        val durableOwner=if(prior!=null)prior.unifiedChatId else owner
        // A normal new message shares the workspace, never the unfinished
        // authorization or route. An explicit Continue action creates a new
        // budget for the same unfinished coding task, under the same identity.
        if(continueExhausted){
            require(prior!=null&&workExhaustedCodingTask(prior)&&files.isEmpty()&&
                prior.baseUrl==baseUrl&&prior.model==model){"Для продолжения незавершённой задачи нужна та же модель и API без новых вложений"}
            WorkCodingSession.ancestors(prior,::getWorkTask)
        }
        val nextCoding=codingMode||continueExhausted
        val task = WorkTask(
            id=linkedTaskId?:newLocalId(),unifiedChatId=durableOwner,unifiedContext=linkedContext,
            title = title.trim(), prompt = prompt, files = files.toList(),
            outputFormat = outputFormat, artifactName = artifactName, baseUrl = baseUrl,
            model = model, reasoning = reasoning, temperature = temperature, autoOutputs = autoOutputs||nextCoding, parallelHelper = parallelHelper&&!nextCoding,
            webSearchProvider = webSearchProvider, helperAvailableEfforts = helperAvailableEfforts.toList(),
            conversationRootId=prior?.conversationId,previousTaskId=prior?.id,turnIndex=prior?.let{it.turnIndex+1}?:0,
            teamMode=teamMode&&!nextCoding,codingMode=nextCoding,
            continuationOfTaskId=prior?.id?.takeIf{continueExhausted}
        )
        validate(task)
        val selected=task.files.filter{it.original!=null}
        if(selected.isNotEmpty()){
            val explicitPrior=if(prior!=null&&prior.baseUrl.trimEnd('/')==baseUrl.trimEnd('/')&&prior.model==model)
                (WorkFollowupContext.sourceSelection(prior,prompt) as? WorkFollowupContext.SourceSelection.Selected)?.files.orEmpty()
                else emptyList()
            val unchecked=selected.filterNot{WorkSourceLifecycle.authorized(appContext.noBackupFilesDir,sourceDraftId,it)||
                it in explicitPrior}
            val draft=if(unchecked.isEmpty())null else readSourceDraft()
            val durableDraft=draft?.takeIf{it.first==sourceDraftId}?.second.orEmpty()
            require(unchecked.all{it in durableDraft}) {
                "Исходник не выбран в текущем рабочем черновике"
            }
            selected.forEach{readVerifiedSource(it)}
        }
        write(taskFile(task.id), encode(task))
        task
    }

    fun listWorkTasks(): List<WorkTask> = synchronized(lock) {
        tasks.listFiles().orEmpty().map { it.name.removeSuffix(".bak").removeSuffix(".new").removeSuffix(".json") }
            .filter(::validLocalId).distinct().mapNotNull(::getWorkTask).sortedByDescending { it.updatedAt }
    }

    /** A broken local record must not hide otherwise readable conversations.
     * Snapshot IDs first, then read one record per lock. Never skip validation
     * for a record, repair it automatically, or release a failed strict mutation. */
    private fun <T> readWorkRecords(project: (WorkTask) -> T): Pair<List<T>, Int> {
        val ids = synchronized(lock) {
            val entries = if (!tasks.exists()) emptyArray<File>() else
                tasks.listFiles() ?: throw IOException("Не удалось прочитать папку Work")
            entries.map { it.name.removeSuffix(".bak").removeSuffix(".new").removeSuffix(".json") }
                .filter(::validLocalId).distinct()
        }
        val visible = ArrayList<T>(ids.size)
        var unreadable = 0
        for (id in ids) {
            val task = try { getWorkTask(id) } catch (_: Exception) {
                unreadable++
                continue
            } ?: continue
            visible.add(project(task))
        }
        return Pair(visible, unreadable)
    }

    internal fun listReadableWorkTasks(): ReadableWorkTasks {
        val (records, unreadable) = readWorkRecords { it to presentation(it) }
        val metadata=records.associate{(task,ui)->task.id to ui}.toMutableMap()
        workConversations(records.map{it.first}).forEach{chat->
            val rootMeta=metadata.getValue(chat.id)
            chat.turns.forEach{metadata[it.id]=rootMeta}
        }
        return ReadableWorkTasks(records.map{it.first}.sortedWith(
            compareByDescending<WorkTask>{metadata[it.id]?.pinned==true}.thenByDescending{it.updatedAt}), unreadable,metadata)
    }

    internal fun listWorkHistory(): WorkHistoryResult {
        data class HistoryTurn(val id:String,val root:String,val previous:String?,val index:Int,val mayHaveSuccessor:Boolean,val row:WorkHistoryRow)
        // The drawer should never retain full long document/output snapshots.
        // Build small projections one record at a time, then group identities.
        val (records, unreadable) = readWorkRecords { task ->
            val searchable = buildString {
                append(task.prompt.take(4000))
                task.addenda.forEach{append('\n');append(it.text.take(1200))}
            }
            val ui=presentation(task)
            HistoryTurn(task.id,task.conversationId,task.previousTaskId,task.turnIndex,workCanHaveSuccessor(task),
                WorkHistoryRow(task.id,ui.title,task.updatedAt,task.status,searchable,ui.pinned,presentationState=WorkHistoryState.from(task),unifiedChatId=task.unifiedChatId))
        }
        val visible=groupWorkTurns(records,{it.id},{it.root},{it.index},{it.previous},{it.mayHaveSuccessor}).map{turns->
            val root=turns.first().row;val latest=turns.last().row
            root.copy(updatedAt=latest.updatedAt,status=latest.status,latestTaskId=latest.id,presentationState=latest.presentationState,
                searchable=turns.joinToString("\n"){it.row.searchable})
        }
        return WorkHistoryResult(visible.sortedWith(compareByDescending<WorkHistoryRow>{it.pinned}.thenByDescending{it.updatedAt}), unreadable)
    }

    internal fun listUnifiedWork(thread:ChatThread):List<WorkConversation>{
        if(!UnifiedConversation.eligible(thread))return emptyList()
        val (records,_)=readWorkRecords{task->task.takeIf{
            it.unifiedChatId==thread.id||it.unifiedChatId==null&&it.conversationId==thread.legacyWorkRootId
        }}
        return workConversations(records.filterNotNull()).filter{UnifiedConversation.matches(thread,it)}.sortedBy{it.root.createdAt}
    }

    /** Revalidate membership on action (not just click-time cached presentation). */
    internal fun unifiedWorkTask(thread:ChatThread,id:String):WorkTask? =
        listUnifiedWork(thread).asSequence().flatMap{it.turns.asSequence()}.singleOrNull{it.id==id}

    /** Pass selected originals into Work without handing it Chat's file paths.
     * Each copied blob has a fresh local ID, checksum and lifecycle guard. */
    internal fun stageChatAttachment(owner:String,attachment:ChatAttachment,importer:AttachmentImporter):WorkInput{
        require(validLocalId(owner)&&attachment.imagePath.isEmpty()){"В режиме Work пока доступны текстовые документы без изображений"}
        val id=newLocalId()
        val clipped=attachment.text.take(WorkInputCodec.MAX_NEW_PREVIEW_CHARS)
            .let{if(it.lastOrNull()?.isHighSurrogate()==true)it.dropLast(1)else it}
        val root=appContext.noBackupFilesDir
        WorkSourceLifecycle.begin(root)
        var pending:WorkInput?=null
        try{
            val reference=importer.copyChatOriginalToWork(attachment,id)
            val value=WorkInput(id,attachment.name,attachment.mime,clipped,
                attachment.truncated||clipped.length<attachment.text.length,reference)
            require(WorkInputCodec.valid(value)){"Не удалось передать вложение в режим Work"}
            if(reference!=null)synchronized(lock){readVerifiedSource(value)}
            pending=value
            return value
        }finally{
            WorkSourceLifecycle.finish(root,owner,pending?.takeIf{it.original!=null})
            if(pending==null)discardWorkOriginal(id)
        }
    }

    fun getWorkTask(id: String): WorkTask? = synchronized(lock) {
        if (!validLocalId(id)) return@synchronized null
        if (deletionRecord(id)!=null||chatDeletionRecord(id)!=null) return@synchronized null
        read(taskFile(id))?.let { decode(id, it).also(::validate) }?.takeUnless{task->
            task.conversationRootId?.let{chatDeletionRecord(it)?.containsKey(id)==true}==true
        }
    }
    /** Verify the actual local linked-turn chain before turning an ID into a file capability. */
    internal fun openCodingWorkspace(taskId:String):CodingWorkspace?=synchronized(lock){
        val task=getWorkTask(taskId)?.takeIf{it.codingMode}?:return@synchronized null
        val chain=workConversations(listReadableWorkTasks().tasks).singleOrNull{work->
            work.id==task.conversationId&&work.root.conversationRootId==null&&work.turns.any{it.id==task.id}
        }?:return@synchronized null
        CodingWorkspace(appContext.noBackupFilesDir,chain.id)
    }
    fun get(id: String): WorkTask? = getWorkTask(id)

    private fun sourceFile(inputId:String):File{
        require(validLocalId(inputId))
        return checkedFamily(sourceInputs,inputId).first()
    }

    private fun readVerifiedSource(input:WorkInput):ByteArray{
        val ref=checkNotNull(input.original){"Исходный файл не сохранён"}
        val bytes=ConfirmedFileCommit.readBounded(sourceFile(input.id),12*1024*1024)
        require(bytes.size.toLong()==ref.sizeBytes&&
            java.security.MessageDigest.getInstance("SHA-256").digest(bytes).toLowerHex()==ref.sha256){"Исходный файл Work повреждён"}
        return bytes
    }

    /** The caller supplies only the chosen task ID and an actual input ID.
     * An arbitrary blob ID (even if it exists) cannot grant access. */
    internal fun openWorkOriginal(taskId:String,fileId:String):ByteArray?=synchronized(lock){
        if(!validLocalId(taskId)||!validLocalId(fileId))return@synchronized null
        val input=getWorkTask(taskId)?.files?.singleOrNull{it.id==fileId&&it.original!=null}
            ?:return@synchronized null
        readVerifiedSource(input)
    }

    /** Explicit SAF selection: one exact import, no Chat-original staging.
     * Keep an uncommitted resource protected until successful draft save. */
    internal fun importWorkInput(draftId:String,uri:android.net.Uri,remaining:Int,importer:AttachmentImporter):WorkInput{
        require(validLocalId(draftId)&&remaining in 1..MAX_INPUT_CHARS)
        val root=appContext.noBackupFilesDir
        WorkSourceLifecycle.begin(root)
        var source:ChatAttachment?=null
        var selected:WorkInput?=null
        try{
            val attached=importer.importWorkFile(uri)
            source=attached
            if(attached.imagePath.isNotEmpty()){
                runCatching{importer.removeImage(attached)}
                throw IOException("Work поддерживает текстовые документы, не изображения")
            }
            val ref=WorkOriginalRef(attached.sizeBytes,attached.originalSha256)
            require(attached.originalPath==attached.id)
            val clipped=attached.text.take(minOf(remaining,WorkInputCodec.MAX_NEW_PREVIEW_CHARS)).let{
                if(it.lastOrNull()?.isHighSurrogate()==true)it.dropLast(1)else it
            }
            val value=WorkInput(attached.id,attached.name,attached.mime,clipped,
                attached.truncated||clipped.length<attached.text.length,ref)
            require(WorkInputCodec.valid(value)){"Нет доступного текста в пределах лимита"}
            synchronized(lock){readVerifiedSource(value)}
            selected=value
            return value
        }finally{
            WorkSourceLifecycle.finish(root,draftId,selected)
            if(selected==null)source?.takeIf{it.originalPath==it.id&&validLocalId(it.id)}?.let{
                discardWorkOriginal(it.id)
            }
        }
    }

    private fun sourceDraftFile():File{
        val root=appContext.noBackupFilesDir
        val file=File(root,"spark_work_compose_draft.json")
        listOf(file,File(file.path+".bak"),File(file.path+".new")).forEach{
            require(!Files.isSymbolicLink(it.toPath())&&it.canonicalFile==File(root.canonicalFile,it.name)&&
                (!it.exists()||it.isFile)){"Небезопасный рабочий черновик"}
        }
        return file
    }

    private fun readSourceDraft():Pair<String,List<WorkInput>>?{
        val file=sourceDraftFile()
        val raw=try{
            JSONObject(String(ConfirmedFileCommit.readBounded(file,1_200_000),Charsets.UTF_8))
        }catch(e:FileNotFoundException){
            if(file.exists()||File(file.path+".bak").exists())throw e
            return null
        }
        val id=raw.getString("id")
        require(validLocalId(id)&&raw.getString("prompt").length<=32_000)
        raw.opt("parentId")?.let{require(it is String&&validLocalId(it))}
        return id to objects(raw.getJSONArray("files"),MAX_INPUTS).map(WorkInputCodec::decode).also(::validateDraftInputs)
    }
    internal fun hasLegacyComposeDraft():Boolean=synchronized(lock){
        val draft=readSourceDraft()?:return@synchronized false
        draft.second.isNotEmpty()||!read(sourceDraftFile())?.optString("prompt").isNullOrBlank()
    }

    private fun validateDraftInputs(files:List<WorkInput>){
        require(files.size<=MAX_INPUTS&&files.map{it.id}.distinct().size==files.size&&
            files.sumOf{it.text.length.toLong()}<=MAX_TOTAL_INPUT_CHARS&&files.all(WorkInputCodec::valid))
    }

    /** Called under the same Work lock after the UI checks its draft revision.
     * No blob is released until this metadata is confirmed on disk. */
    internal fun saveSourceDraft(value:JSONObject,retired:Set<String> = emptySet())=synchronized(lock){
        val previous=readSourceDraft()
        val draftId=value.getString("id")
        require(validLocalId(draftId)&&value.getString("prompt").length<=32_000)
        val selected=objects(value.getJSONArray("files"),MAX_INPUTS).map(WorkInputCodec::decode)
        validateDraftInputs(selected)
        val originals=selected.filter{it.original!=null}
        val sameDraft=previous?.takeIf{it.first==draftId}?.second.orEmpty()
        require(originals.all{it in sameDraft||
            WorkSourceLifecycle.authorized(appContext.noBackupFilesDir,draftId,it)}) {
            "Исходник не выбран в рабочем черновике"
        }
        val bytes=value.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size<=1_200_000)
        ConfirmedFileCommit.write(sourceDraftFile(),bytes)
        val kept=originals.map{it.id}.toSet()
        val removed=(previous?.second.orEmpty().filter{it.original!=null}.map{it.id}+retired).toSet()-kept
        WorkSourceLifecycle.release(appContext.noBackupFilesDir,kept+removed)
        reclaimSources(removed)
    }

    internal fun clearSourceDraftForParent(parentId:String,retired:Set<String>):Boolean=synchronized(lock){
        require(validLocalId(parentId))
        val file=sourceDraftFile()
        val raw=try{
            JSONObject(String(ConfirmedFileCommit.readBounded(file,1_200_000),Charsets.UTF_8))
        }catch(e:FileNotFoundException){
            if(file.exists()||File(file.path+".bak").exists())throw e
            null
        }
        val removed=HashSet(retired)
        if(raw?.opt("parentId")==parentId){
            require(validLocalId(raw.getString("id"))&&raw.getString("prompt").length<=32_000)
            val files=objects(raw.getJSONArray("files"),MAX_INPUTS).map(WorkInputCodec::decode)
            validateDraftInputs(files)
            removed.addAll(files.filter{it.original!=null}.map{it.id})
            ConfirmedFileCommit.deleteConfirmed(file)
        }
        WorkSourceLifecycle.release(appContext.noBackupFilesDir,removed)
        // A retained source may still belong to another draft/task. Failed
        // cleanup is retried by the next strict Work source sweep.
        reclaimSources(removed)
        true
    }

    internal fun discardWorkOriginal(id:String):Boolean=synchronized(lock){
        if(!validLocalId(id))return@synchronized false
        WorkSourceLifecycle.release(appContext.noBackupFilesDir,listOf(id))
        reclaimSources(setOf(id))
    }

    /** Strict projection, one record at a time. Unknown/corrupt task or
     * draft metadata means no candidate may be physically reclaimed. */
    private fun referencedSources():Set<String> = buildSet {
        checkedRoot(tasks)
        if(tasks.exists()){
            val names=tasks.listFiles()?:throw IOException("Не удалось прочитать задания Work")
            val ids=names.map{it.name.removeSuffix(".bak").removeSuffix(".new").removeSuffix(".json")}
                .filter(::validLocalId).distinct()
            for(id in ids){
                val raw=read(checkedFamily(tasks,"$id.json").first())?:continue
                val task=decode(id,raw).also(::validate)
                task.files.filter{it.original!=null}.forEach{add(it.id)}
            }
        }
        readSourceDraft()?.second.orEmpty().filter{it.original!=null}.forEach{add(it.id)}
        addAll(WorkSourceLifecycle.protected(appContext.noBackupFilesDir))
    }

    private fun reclaimSources(ids:Set<String>):Boolean{
        if(ids.isEmpty())return true
        if(WorkSourceLifecycle.importing(appContext.noBackupFilesDir))return false
        return try{
            val retained=referencedSources()
            (ids-retained).forEach{id->ConfirmedFileCommit.deleteConfirmed(sourceFile(id))}
            true
        }catch(_:Exception){false}
    }

    /** A cold process may have died before publishing a selected source's
     * draft. Only this app's UUID file families, complete readable refs,
     * and no pending importer are eligible. Unknown files remain untouched. */
    internal fun sweepUnreferencedWorkSources():Boolean=synchronized(lock){
        checkedRoot(sourceInputs)
        if(!sourceInputs.exists())return@synchronized true
        val files=sourceInputs.listFiles()?:return@synchronized false
        val ids=files.map{it.name.removeSuffix(".bak").removeSuffix(".new")}.filter(::validLocalId).toSet()
        reclaimSources(ids)
    }

    private fun validTitle(title:String)=title.length in 1..120 &&
        title.none{it.isISOControl()||Character.getType(it)==Character.FORMAT.toInt()}
    private fun checkedRoot(folder:File){
        require(dir.canonicalFile==File(appContext.noBackupFilesDir.canonicalFile,dir.name)&&
            !Files.isSymbolicLink(dir.toPath())&&folder.canonicalFile==File(dir.canonicalFile,folder.name)&&
            !Files.isSymbolicLink(folder.toPath())){"Небезопасный путь Work"}
    }
    /** Verify each AtomicFile variant independently; never follow another file's symlink. */
    private fun checkedFamily(folder:File,name:String):List<File>{
        checkedRoot(folder)
        require(name.isNotEmpty()&&name.none{it in "/\\\u0000"})
        return listOf("",".bak",".new").map{suffix->
            File(folder,name+suffix).also{file->
                require(!Files.isSymbolicLink(file.toPath())&&file.canonicalFile==File(folder.canonicalFile,file.name)&&
                    (!file.exists()||file.isFile)){"Небезопасный файл Work"}
            }
        }
    }
    private fun readPresentation(task:WorkTask):WorkPresentation{
        val value=read(checkedFamily(uiMetadata,"${task.id}.json").first())?:return WorkPresentation(task.title)
        require(value.optString("id")==task.id&&value.keys().asSequence().toSet()==setOf("id","title","pinned"))
        val title=value.opt("title") as? String ?:error("Ошибка названия Work")
        val pinned=value.opt("pinned") as? Boolean ?:error("Ошибка закрепления Work")
        require(validTitle(title))
        return WorkPresentation(title,pinned)
    }
    private fun presentation(task:WorkTask)=synchronized(lock){
        runCatching{readPresentation(task)}.getOrDefault(WorkPresentation(task.title))
    }
    private fun writePresentation(id:String,value:WorkPresentation){
        write(checkedFamily(uiMetadata,"$id.json").first(),JSONObject().put("id",id)
            .put("title",value.title).put("pinned",value.pinned))
    }
    fun renameWorkTask(id:String,title:String):Boolean=synchronized(lock){
        val value=title.trim()
        if(!validLocalId(id)||!validTitle(value))return@synchronized false
        val requested=getWorkTask(id)?:return@synchronized false
        val task=workConversations(listReadableWorkTasks().tasks).singleOrNull{
            it.id==requested.conversationId&&it.turns.any{turn->turn.id==id}
        }?.root?:return@synchronized false
        val current=readPresentation(task)
        if(current.title!=value)writePresentation(task.id,current.copy(title=value))
        true
    }
    fun setWorkPinned(id:String,pinned:Boolean):Boolean=synchronized(lock){
        val requested=getWorkTask(id)?:return@synchronized false
        val task=workConversations(listReadableWorkTasks().tasks).singleOrNull{
            it.id==requested.conversationId&&it.turns.any{turn->turn.id==id}
        }?.root?:return@synchronized false
        val current=readPresentation(task)
        require(validTitle(current.title)){"Некорректное название Work"}
        if(current.pinned!=pinned)writePresentation(task.id,current.copy(pinned=pinned))
        true
    }

    /** Cheap reservation guard. Deletion and Start hold the coordinator lock before
     * using this repository; a stale UI cannot reserve a task already deleted. */
    internal fun hasWorkTaskRecord(id:String):Boolean=synchronized(lock){
        if(!validLocalId(id))return@synchronized false
        if(deletionRecord(id)!=null||chatDeletionRecord(id)!=null)return@synchronized false
        // No large task decode on the main-thread reservation path; only
        // inspect outstanding exact deletion intents, normally none.
        if(deletedChats.exists()){
            checkedRoot(deletedChats)
            val markers=deletedChats.listFiles()?:throw IOException("Не удалось прочитать удаления Work")
            for(root in markers.map{it.name.removeSuffix(".bak").removeSuffix(".new").removeSuffix(".json")}.filter(::validLocalId).distinct()){
                if(chatDeletionRecord(root)?.containsKey(id)==true)return@synchronized false
            }
        }
        checkedFamily(tasks,"$id.json").take(2).any{it.isFile}
    }
    private fun validOutputKey(name:String)=ArtifactFormat.values().any{format->
        name.endsWith(".${format.extension}")&&validLocalId(name.removeSuffix(".${format.extension}"))
    }
    private data class DeletionMember(val outputs:List<String>,val sources:Set<String>)
    private fun decodeDeletionMember(value:JSONObject):DeletionMember{
        val fields=value.keys().asSequence().toSet()
        require(fields==setOf("id","outputs")||fields==setOf("id","outputs","sources"))
        val keys=value.getJSONArray("outputs")
        require(keys.length()<=MAX_STEPS+MAX_OUTPUT_FILES)
        val outputs=List(keys.length()){keys.getString(it)}.also{require(it.distinct().size==it.size&&it.all(::validOutputKey))}
        val refs=if(value.has("sources"))value.getJSONArray("sources")else JSONArray()
        require(refs.length()<=MAX_INPUTS)
        val sources=List(refs.length()){refs.getString(it)}.also{require(it.distinct().size==it.size&&it.all(::validLocalId))}.toSet()
        return DeletionMember(outputs,sources)
    }
    private fun encodeDeletionMember(id:String,member:DeletionMember)=JSONObject()
        .put("id",id).put("outputs",JSONArray(member.outputs)).apply{
            if(member.sources.isNotEmpty())put("sources",JSONArray(member.sources.toList()))
        }
    private fun deletionRecord(id:String):DeletionMember?{
        // The common case has no tombstone; keep recurring worker checkpoints cheap.
        val marker=File(deleted,"$id.json")
        if(!marker.exists()&&!File(marker.path+".bak").exists()&&!Files.isSymbolicLink(marker.toPath()))return null
        val value=read(checkedFamily(deleted,marker.name).first())?:return null
        require(value.optString("id")==id)
        return decodeDeletionMember(value)
    }
    private fun deletionOutputFolder(id:String):File{
        checkedRoot(outputs)
        return File(outputs,id).also{folder->
            require(!Files.isSymbolicLink(folder.toPath())&&folder.canonicalFile==File(outputs.canonicalFile,id)&&
                (!folder.exists()||folder.isDirectory)){"Небезопасный каталог результата Work"}
        }
    }
    private fun deletionOutputFamily(id:String,key:String):List<File>{
        require(validOutputKey(key))
        val folder=deletionOutputFolder(id)
        return listOf("",".bak",".new").map{suffix->File(folder,key+suffix).also{file->
            require(!Files.isSymbolicLink(file.toPath())&&file.canonicalFile==File(folder.canonicalFile,file.name)&&
                (!file.exists()||file.isFile)){"Небезопасный файл результата Work"}
        }}
    }
    /** One atomic intent covers every exact turn of a confirmed conversation.
     * Unlike recursive deletion, each output path is derived from validated
     * app-created IDs. The marker hides all members until cleanup succeeds. */
    private fun chatDeletionRecord(id:String):Map<String,DeletionMember>?{
        val marker=File(deletedChats,"$id.json")
        if(!marker.exists()&&!File(marker.path+".bak").exists()&&!Files.isSymbolicLink(marker.toPath()))return null
        val value=read(checkedFamily(deletedChats,marker.name).first())?:return null
        require(value.optString("id")==id&&value.keys().asSequence().toSet()==setOf("id","turns"))
        val turns=objects(value.getJSONArray("turns"),MAX_WORK_TURNS)
        val members=turns.associate{turn->
            val member=turn.getString("id");require(validLocalId(member))
            member to decodeDeletionMember(turn)
        }
        require(members.size==turns.size&&id in members)
        return members
    }
    private fun outputKeys(task:WorkTask):List<String> =
        (task.artifacts.map{it.storageKey}+task.steps.filter{it.tool==WorkTool.SAVE_ARTIFACT}
            .map{step->"${step.id}.${(step.outputTarget?.format?:task.outputFormat).extension}"}).distinct()
    private fun deletionMember(task:WorkTask):DeletionMember =
        DeletionMember(outputKeys(task),task.files.filter{it.original!=null}.map{it.id}.toSet())
    internal fun deleteWorkConversation(id:String,activeTaskId:String?=null,cleanupDrafts:(String)->Boolean={true}):WorkDeleteResult=synchronized(lock){
        if(!validLocalId(id))return@synchronized WorkDeleteResult.NOT_FOUND
        chatDeletionRecord(id)?.let{members->
            if(activeTaskId!=null&&activeTaskId in members)return@synchronized WorkDeleteResult.BLOCKED_ACTIVE
            return@synchronized finishConversationDeletion(id,members,cleanupDrafts)
        }
        if(deletionRecord(id)!=null){
            if(activeTaskId==id)return@synchronized WorkDeleteResult.BLOCKED_ACTIVE
            return@synchronized deleteWorkTask(id,cleanupDrafts)
        }
        val requested=getWorkTask(id)?:return@synchronized WorkDeleteResult.NOT_FOUND
        val readable=listReadableWorkTasks()
        val chat=workConversations(readable.tasks).single{it.turns.any{turn->turn.id==id}}
        // A broken chain must not cause another conversation or a surviving
        // child to be deleted accidentally. Refuse rather than infer ancestry.
        require(chat.id==requested.conversationId&&chat.root.conversationRootId==null&&
            readable.tasks.count{it.conversationId==chat.id}==chat.turns.size){"Повреждена история Work"}
        // With a corrupt record we cannot establish the exact member set.
        // Never allow an unreadable child to be orphaned by group deletion.
        require(readable.unreadable==0){"Часть истории Work не читается. Удаление недоступно."}
        if(chat.turns.any{it.id==activeTaskId||it.status in setOf(WorkStatus.PLANNING,WorkStatus.RUNNING)})
            return@synchronized WorkDeleteResult.BLOCKED_ACTIVE
        if(chat.turns.size==1)return@synchronized deleteWorkTask(chat.id,cleanupDrafts)
        val members=chat.turns.associate{task->
            val member=deletionMember(task)
            val keys=member.outputs
            require(keys.size<=MAX_STEPS+MAX_OUTPUT_FILES&&keys.all(::validOutputKey))
            checkedFamily(tasks,"${task.id}.json");checkedFamily(uiMetadata,"${task.id}.json")
            deletionOutputFolder(task.id);keys.forEach{deletionOutputFamily(task.id,it)}
            task.id to member
        }
        write(checkedFamily(deletedChats,"${chat.id}.json").first(),JSONObject().put("id",chat.id).put("turns",
            JSONArray(members.map{(id,member)->encodeDeletionMember(id,member)})))
        finishConversationDeletion(chat.id,members,cleanupDrafts)
    }
    private fun finishConversationDeletion(id:String,members:Map<String,DeletionMember>,cleanupDrafts:(String)->Boolean):WorkDeleteResult{
        return try{
            var clean=true
            members.forEach{(member,record)->
                val files=checkedFamily(tasks,"$member.json")+checkedFamily(uiMetadata,"$member.json")+
                    record.outputs.flatMap{deletionOutputFamily(member,it)}
                val folder=deletionOutputFolder(member)
                files.forEach{Files.deleteIfExists(it.toPath())}
                if(folder.exists()&&!folder.delete())clean=false
                if(!cleanupDrafts(member))clean=false
            }
            if(!clean||!CodingWorkspace(appContext.noBackupFilesDir,id).removeAfterConversationDeleted())return WorkDeleteResult.CLEANUP_PENDING
            if(!reclaimSources(members.values.flatMap{it.sources}.toSet()))return WorkDeleteResult.CLEANUP_PENDING
            checkedFamily(deletedChats,"$id.json").asReversed().forEach{Files.deleteIfExists(it.toPath())}
            WorkDeleteResult.DELETED
        }catch(_:Exception){WorkDeleteResult.CLEANUP_PENDING}
    }
    /** Only caller-confirmed task IDs may acquire a tombstone. Coordinator must
     * also hold its exact active-reservation lock; never mutate a running task. */
    internal fun deleteWorkTask(id:String,cleanupDrafts:(String)->Boolean={true}):WorkDeleteResult=synchronized(lock){
        if(!validLocalId(id))return@synchronized WorkDeleteResult.NOT_FOUND
        val previous=deletionRecord(id)
        if(previous!=null)return@synchronized finishDeletion(id,previous,cleanupDrafts)
        val task=getWorkTask(id)?:return@synchronized WorkDeleteResult.NOT_FOUND
        if(task.status in setOf(WorkStatus.PLANNING,WorkStatus.RUNNING))return@synchronized WorkDeleteResult.BLOCKED_ACTIVE
        // SAVE step IDs also cover a file created before its final checkpoint.
        // Standalone legacy deletion stays compatible. Group deletion is
        // the only allowed path once a continuation exists.
        val readable=listReadableWorkTasks()
        require(readable.unreadable==0&&task.conversationRootId==null&&readable.tasks.none{it.conversationRootId==id})
        val member=deletionMember(task)
        val keys=member.outputs
        require(keys.size<=MAX_STEPS+MAX_OUTPUT_FILES&&keys.all(::validOutputKey))
        checkedFamily(tasks,"$id.json");checkedFamily(uiMetadata,"$id.json")
        deletionOutputFolder(id);keys.forEach{deletionOutputFamily(id,it)}
        // Commit the deletion intent first. A crash after this point cannot
        // resurrect the task, even if an AtomicFile backup/exports cleanup remains.
        write(checkedFamily(deleted,"$id.json").first(),encodeDeletionMember(id,member))
        finishDeletion(id,member,cleanupDrafts)
    }
    private fun finishDeletion(id:String,member:DeletionMember,cleanupDrafts:(String)->Boolean):WorkDeleteResult{
        return try{
            val files=checkedFamily(tasks,"$id.json")+checkedFamily(uiMetadata,"$id.json")+
                member.outputs.flatMap{deletionOutputFamily(id,it)}
            val folder=deletionOutputFolder(id)
            files.forEach{Files.deleteIfExists(it.toPath())}
            // Never recurse into an unknown file or directory. An unexpected
            // entry survives and reports cleanup pending, not fabricated success.
            if(folder.exists()&&!folder.delete())return WorkDeleteResult.CLEANUP_PENDING
            if(!cleanupDrafts(id)||!CodingWorkspace(appContext.noBackupFilesDir,id).removeAfterConversationDeleted())return WorkDeleteResult.CLEANUP_PENDING
            if(!reclaimSources(member.sources))return WorkDeleteResult.CLEANUP_PENDING
            checkedFamily(deleted,"$id.json").asReversed().forEach{Files.deleteIfExists(it.toPath())}
            WorkDeleteResult.DELETED
        }catch(_:Exception){WorkDeleteResult.CLEANUP_PENDING}
    }
    /** Only durable, validated, previously user-authorized tombstones are retried. */
    internal fun finishDeletedWork(cleanupDrafts:(String)->Boolean)=synchronized(lock){
        checkedRoot(deleted)
        val ids=deleted.listFiles().orEmpty().map{it.name.removeSuffix(".bak").removeSuffix(".new").removeSuffix(".json")}
            .filter(::validLocalId).distinct()
        ids.forEach{id->runCatching{deletionRecord(id)?.let{finishDeletion(id,it,cleanupDrafts)}}}
        checkedRoot(deletedChats)
        val chats=deletedChats.listFiles().orEmpty().map{it.name.removeSuffix(".bak").removeSuffix(".new").removeSuffix(".json")}
            .filter(::validLocalId).distinct()
        chats.forEach{id->runCatching{chatDeletionRecord(id)?.let{finishConversationDeletion(id,it,cleanupDrafts)}}}
    }

    /** Caller must supply the last observed revision. Immutable request and source snapshots are never edited. */
    fun checkpoint(id: String, expectedRevision: Long, transform: (WorkTask) -> WorkTask): WorkTask? = synchronized(lock) {
        val current = getWorkTask(id) ?: return@synchronized null
        if (current.revision != expectedRevision) return@synchronized null
        require(current.revision < Long.MAX_VALUE) { "Исчерпан номер ревизии" }
        val proposed = transform(current)
        require(proposed.copy(
            steps = current.steps, events = current.events, artifacts = current.artifacts,
            status = current.status, updatedAt = current.updatedAt, revision = current.revision, error = current.error,
            modelCalls = current.modelCalls, appliedAddenda = current.appliedAddenda, helperMemo = current.helperMemo,
            helperDelegation = current.helperDelegation,searchPlan=current.searchPlan,teamPlan=current.teamPlan,
            codingMode=current.codingMode,codingReceipts=current.codingReceipts,clarification=current.clarification,
            documentReceipts=current.documentReceipts
        ) == current) { "Исходное задание нельзя менять" }
        if(proposed.codingMode!=current.codingMode)require(!current.codingMode&&proposed.codingMode&&
            current.autoOutputs&&!current.parallelHelper&&current.teamPlan==null&&current.searchPlan==null&&
            current.status==WorkStatus.PLANNING&&current.steps.isEmpty()&&current.modelCalls>0&&
            proposed.status==WorkStatus.RUNNING&&proposed.steps.singleOrNull()?.tool==WorkTool.COMPOSE&&
            proposed.modelCalls==current.modelCalls){"Режим кода выбирается только в проверенном плане Work"}
        if(proposed.clarification!=current.clarification){
            val next=proposed.clarification?:error("Уточнение нельзя удалить")
            require(current.openQuestion==null&&next.afterAddenda==current.addenda.size&&
                proposed.status==WorkStatus.FAILED&&current.status in setOf(WorkStatus.PLANNING,WorkStatus.RUNNING)&&
                proposed.modelCalls==current.modelCalls&&current.modelCalls>0)
        }
        require(WorkCodingJournal.validTransition(current,proposed)){"Некорректный переход журнала Work"}
        require(WorkDocumentTools.validAppend(current,proposed)){"Некорректный переход журнала чтения документа"}
        if(proposed.teamPlan!=current.teamPlan){
            val next=proposed.teamPlan?:error("Нельзя удалить сохранённые результаты команды")
            val old=current.teamPlan
            require(current.teamMode&&current.modelCalls>0&&proposed.modelCalls==current.modelCalls&&
                proposed.status==WorkStatus.RUNNING)
            if(old==null){
                require(next.results.isEmpty()&&next.followup==null&&current.status in setOf(WorkStatus.PLANNING,WorkStatus.RUNNING))
            }else{
                require(current.status==WorkStatus.RUNNING&&next.copy(results=old.results,followup=old.followup)==old&&
                    next.results.take(old.results.size)==old.results)
                if(old.followup!=next.followup)
                    require(old.followup==null&&next.followup!=null&&next.results==old.results&&
                        old.results.count{it.round==1}==old.assignments.size)
                else require(next.results.size==old.results.size+1)
            }
        }
        if(proposed.helperDelegation!=current.helperDelegation)require(current.helperDelegation==null&&
            proposed.helperDelegation!=null&&current.steps.isEmpty()&&proposed.steps.isNotEmpty()&&
            current.status==WorkStatus.PLANNING&&proposed.status==WorkStatus.RUNNING&&
            proposed.modelCalls==current.modelCalls&&current.modelCalls>0){"Поручение агента сохраняется только с исходным проверенным планом"}
        if(proposed.searchPlan!=current.searchPlan){
            val search=proposed.searchPlan?:error("Нельзя заменять поисковый план пустым.")
            val first=current.searchPlan==null&&current.steps.isEmpty()&&proposed.steps.isNotEmpty()&&
                current.status==WorkStatus.PLANNING&&proposed.status==WorkStatus.RUNNING
            val newest=current.addenda.indexOfFirst{it.id==search.sourceAddendumId}
            val explicitRevision=newest>=current.appliedAddenda&&newest>=0&&current.steps.isNotEmpty()&&
                current.status==WorkStatus.RUNNING&&proposed.status==WorkStatus.RUNNING&&
                search.authorization!=current.searchPlan?.authorization
            require((first||explicitRevision)&&proposed.modelCalls==current.modelCalls&&current.modelCalls>0){
                "Поисковый запрос сохраняется только с проверенным планом или новым уточнением пользователя"
            }
        }
        require(proposed.appliedAddenda in current.appliedAddenda..current.addenda.size) { "Некорректная ревизия дополнений" }
        if (proposed.appliedAddenda > current.appliedAddenda) {
            require(proposed.appliedAddenda == current.addenda.size && proposed.steps.any { step ->
                step.tool in setOf(WorkTool.COMPOSE, WorkTool.REVIEW) && step.status == WorkStepStatus.COMPLETED &&
                    step.output.isNotBlank() && current.steps.none { it.id == step.id && it.status == WorkStepStatus.COMPLETED }
            }) { "Дополнение должно быть отражено в новом результате шага" }
        }
        val completed = current.steps.takeWhile { it.status == WorkStepStatus.COMPLETED }
        require(proposed.steps.take(completed.size) == completed) { "Завершённые шаги нельзя заменить" }
        require(current.artifacts.all { it in proposed.artifacts }) { "Сохранённые файлы нельзя заменить" }
        if (current.steps.isEmpty() && proposed.steps.any { it.outputTarget?.parallelGroup != null })
            require(proposed.steps.none { it.tool == WorkTool.REVIEW }) { "Параллельный план не включает отдельную проверку" }
        if (current.steps.isNotEmpty()) require(
            current.steps.filter { it.tool == WorkTool.SAVE_ARTIFACT }.map { it.id to it.outputTarget } ==
                proposed.steps.filter { it.tool == WorkTool.SAVE_ARTIFACT }.map { it.id to it.outputTarget }
        ) { "Запланированные файлы нельзя заменить" }
        if (proposed.helperMemo != current.helperMemo) {
            require(current.status == WorkStatus.RUNNING && proposed.status == WorkStatus.RUNNING &&
                proposed.helperMemo != null && proposed.helperMemo.fingerprint != current.helperMemo?.fingerprint &&
                proposed.modelCalls == current.modelCalls && current.modelCalls > 0) {
                "Заметки помощника сохраняются только после фактического завершения его запроса"
            }
        }
        require(proposed.modelCalls in current.modelCalls..(current.modelCalls + 1)) { "Некорректный счётчик запросов" }
        if (proposed.steps.any { step ->
            step.tool == WorkTool.CALCULATE && step.status == WorkStepStatus.COMPLETED &&
                current.steps.none { it.id == step.id && it.status == WorkStepStatus.COMPLETED }
        }) require(proposed.modelCalls == current.modelCalls) { "Локальный расчёт не расходует запрос к модели" }
        require(transition(current.status, proposed.status)) { "Недопустимый переход задания" }
        val candidate = proposed.copy(
            updatedAt = System.currentTimeMillis(), revision = current.revision + 1,
            steps = proposed.steps.toList(), events = proposed.events.takeLast(MAX_EVENTS), artifacts = proposed.artifacts.toList()
        )
        validate(candidate)
        for (artifact in candidate.artifacts) if (artifact !in current.artifacts ||
            (candidate.autoOutputs && candidate.status == WorkStatus.COMPLETE)) {
            val file = artifactFile(candidate.id, artifact)
            require(file.isFile && file.length() == artifact.sizeBytes) { "Файл результата отсутствует или повреждён" }
        }
        write(taskFile(id), encode(candidate))
        candidate
    }
    fun compareAndSet(id: String, expectedRevision: Long, transform: (WorkTask) -> WorkTask): WorkTask? =
        checkpoint(id, expectedRevision, transform)

    /** Append a user requirement only after the worker reaches a safe stopped boundary.
     * A caller-generated ID makes persisting a staged requirement retry-safe after process death.
     */
    fun appendAddendum(taskId: String, expectedRevision: Long, text: String, addendumId: String = newLocalId()): WorkTask? = synchronized(lock) {
        require(validLocalId(addendumId)) { "Некорректный идентификатор дополнения" }
        val normalized = text.trim()
        require(normalized.length in 1..MAX_ADDENDUM_CHARS) { "Дополнение должно содержать до 4000 символов" }
        val task = getWorkTask(taskId) ?: return@synchronized null
        task.addenda.firstOrNull { it.id == addendumId }?.let {
            require(it.text == normalized) { "Дополнение с таким идентификатором уже существует" }
            return@synchronized task
        }
        if (task.revision != expectedRevision || task.status !in setOf(WorkStatus.DRAFT, WorkStatus.STOPPED, WorkStatus.INTERRUPTED, WorkStatus.FAILED))
            return@synchronized null
        require(task.revision < Long.MAX_VALUE) { "Исчерпан номер ревизии" }
        val addition = WorkAddendum(addendumId, normalized)
        val candidate = task.copy(
            addenda = task.addenda + addition,
            events = (task.events + WorkEvent(message = "Пользователь добавил требование №${task.addenda.size + 1}.")).takeLast(MAX_EVENTS),
            revision = task.revision + 1, updatedAt = System.currentTimeMillis()
        )
        validate(candidate)
        write(taskFile(taskId), encode(candidate))
        candidate
    }

    /** A chip belongs to the exact persisted question and revision, never whichever
     * request is currently open when a stale Android click finally arrives. */
    fun answerWorkQuestion(taskId:String,expectedRevision:Long,questionId:String,option:String):WorkTask?=synchronized(lock){
        val task=getWorkTask(taskId)?:return@synchronized null
        val question=task.openQuestion?:return@synchronized null
        if(task.revision!=expectedRevision||question.id!=questionId||option !in question.options)return@synchronized null
        appendAddendum(task.id,expectedRevision,option)
    }

    fun requestCancellation(id: String, expectedRevision: Long): WorkTask? = checkpoint(id, expectedRevision) {
        it.copy(status = WorkStatus.STOPPED,
            steps = it.steps.map { step -> if (step.status == WorkStepStatus.RUNNING) step.copy(status = WorkStepStatus.STOPPED) else step },
            events = it.events + WorkEvent(message = "Работа остановлена"))
    }

    /** Call once on actual cold process startup, never Activity/object recreation. */
    fun recoverInterrupted(): Int = synchronized(lock) {
        var count = 0
        for (task in listReadableWorkTasks().tasks) {
            if (task.status !in setOf(WorkStatus.PLANNING, WorkStatus.RUNNING)) continue
            if (checkpoint(task.id, task.revision) {
                it.copy(status = WorkStatus.INTERRUPTED,
                    steps = it.steps.map { step -> if (step.status == WorkStepStatus.RUNNING) step.copy(status = WorkStepStatus.INTERRUPTED) else step },
                    events = it.events + WorkEvent(message = "Процесс был прерван. Возобновление только вручную."))
            } != null) count++
        }
        count
    }

    /** Encodes a real file, then durably writes into the task's private folder.
     * The step ID is stable across explicit resumes; there is no duplicate visible artifact.
     */
    fun writeArtifact(taskId: String, stepId: String, name: String, format: ArtifactFormat, text: String): WorkArtifact =
        synchronized(lock) {
            val task = getWorkTask(taskId) ?: error("Задание не найдено")
            require(task.status == WorkStatus.RUNNING)
            val index = task.steps.indexOfFirst { it.id == stepId && it.tool == WorkTool.SAVE_ARTIFACT && it.status == WorkStepStatus.RUNNING }
            require(index >= 0)
            val step = task.steps[index]
            if (task.autoOutputs) {
                val target = requireNotNull(step.outputTarget)
                require(format == target.format && workOutputFilename(name, format) == target.name) { "Файл не соответствует плану" }
                val draft = task.steps.take(index).lastOrNull {
                    it.tool in setOf(WorkTool.COMPOSE, WorkTool.REVIEW) && it.status == WorkStepStatus.COMPLETED
                }
                require(draft?.outputFiles?.singleOrNull { it.stepId == stepId }?.text == text) { "Текст файла не соответствует сохранённому результату" }
            } else require(format == task.outputFormat)
            val old = task.artifacts.firstOrNull { it.id == stepId }
            if (old != null) {
                require(artifactFile(taskId, old).length() == old.sizeBytes) { "Файл результата повреждён" }
                return@synchronized old
            }
            val saved = ArtifactStore(appContext).prepare(format, name, text,workDocument=true)
            try {
                val key = "$stepId.${format.extension}"
                val size = saved.file.length()
                val metadata = WorkArtifact(stepId, saved.title, format.mime, format, size, System.currentTimeMillis(), key)
                val target = artifactFile(taskId, metadata)
                require(size in 1..MAX_ARTIFACT_BYTES)
                ensureParent(target)
                ConfirmedFileCommit.copy(target,saved.file,size)
                metadata
            } finally { saved.file.delete() }
        }


    fun openArtifact(taskId: String, artifactId: String): InputStream? = synchronized(lock) {
        val task = getWorkTask(taskId) ?: return@synchronized null
        val artifact = task.artifacts.firstOrNull { it.id == artifactId } ?: return@synchronized null
        val file = artifactFile(taskId, artifact)
        if (!file.isFile || file.length() != artifact.sizeBytes) return@synchronized null
        file.inputStream()
    }
    fun openWorkArtifact(taskId: String, artifactId: String): InputStream? = openArtifact(taskId, artifactId)

    fun listAgentSchedules(): List<AgentSchedule> = synchronized(lock) {
        val array = read(schedules)?.optJSONArray("items") ?: JSONArray()
        objects(array, 100).map {
            val schedule = AgentSchedule(it.getString("id"), it.getString("title"), it.getString("tool"),
                it.getLong("nextRunAt"), it.getString("zoneId"), false,
                AgentSchedulePermission.valueOf(it.getString("permission")))
            validateSchedule(schedule)
            schedule
        }.sortedBy { it.nextRunAt }
    }

    fun saveAgentSchedule(schedule: AgentSchedule): AgentSchedule = synchronized(lock) {
        validateSchedule(schedule)
        val all = listAgentSchedules().filterNot { it.id == schedule.id } + schedule
        require(all.size <= 100) { "Слишком много расписаний" }
        writeSchedules(all)
        schedule
    }

    fun deleteAgentSchedule(id: String): Boolean = synchronized(lock) {
        if (!validLocalId(id)) return@synchronized false
        val all = listAgentSchedules()
        val remaining = all.filterNot { it.id == id }
        if (remaining.size == all.size) return@synchronized false
        writeSchedules(remaining)
        true
    }

    private fun writeSchedules(all: List<AgentSchedule>) {
        write(schedules, JSONObject().put("items", JSONArray(all.map {
            JSONObject().put("id", it.id).put("title", it.title).put("tool", it.tool)
                .put("nextRunAt", it.nextRunAt).put("zoneId", it.zoneId)
                .put("permission", it.permission.name).put("enabled", false)
        })))
    }
    private fun validateSchedule(value: AgentSchedule) {
        require(validLocalId(value.id) && value.title.length in 1..120 && value.tool.length in 1..80)
        require(value.nextRunAt > 0 && value.zoneId.length <= 80)
        ZoneId.of(value.zoneId)
        require(!value.enabled) { "Фоновые расписания пока не выполняются" }
    }

    private fun transition(from: WorkStatus, to: WorkStatus): Boolean = when (from) {
        WorkStatus.DRAFT -> to in setOf(WorkStatus.DRAFT, WorkStatus.PLANNING, WorkStatus.STOPPED)
        WorkStatus.PLANNING -> to in setOf(WorkStatus.PLANNING, WorkStatus.RUNNING, WorkStatus.FAILED, WorkStatus.STOPPED, WorkStatus.INTERRUPTED)
        WorkStatus.RUNNING -> to in setOf(WorkStatus.RUNNING, WorkStatus.COMPLETE, WorkStatus.FAILED, WorkStatus.STOPPED, WorkStatus.INTERRUPTED)
        WorkStatus.FAILED, WorkStatus.STOPPED, WorkStatus.INTERRUPTED ->
            to in setOf(from, WorkStatus.PLANNING, WorkStatus.RUNNING, WorkStatus.STOPPED)
        WorkStatus.COMPLETE -> false
    }

    private fun validate(task: WorkTask) {
        require(task.unifiedChatId==null||validLocalId(task.unifiedChatId)&&task.unifiedChatId!=AGENT_CHAT_ID)
        require(UnifiedConversation.validContext(task.unifiedContext)&&
            (task.unifiedContext.isEmpty()||task.unifiedChatId!=null||task.conversationRootId!=null))
        require(validLocalId(task.id) && task.title.length in 1..120 && task.prompt.isNotBlank() && task.prompt.length <= 32_000)
        require(if(task.conversationRootId==null)task.previousTaskId==null&&task.turnIndex==0 else
            validLocalId(task.conversationRootId)&&task.conversationRootId!=task.id&&
            task.previousTaskId?.let{validLocalId(it)&&it!=task.id}==true&&task.turnIndex in 1 until MAX_WORK_TURNS)
        require(task.artifactName.length in 1..120 && task.model.length <= 256 && task.reasoning.length <= 64)
        require(!task.parallelHelper || task.autoOutputs) { "Помощник доступен только для нового задания Work" }
        task.clarification?.let{q->
            require(validWorkQuestion(q)&&q.afterAddenda<=task.addenda.size&&task.modelCalls>0)
            if(task.openQuestion!=null)require(task.status in setOf(WorkStatus.FAILED,WorkStatus.STOPPED))
        }
        require(task.continuationFormat in 0..1)
        require(task.continuationOfTaskId==null||task.continuationFormat==1&&task.codingMode&&task.continuationOfTaskId==task.previousTaskId&&task.files.isEmpty())
        require(task.codingMode||task.codingReceipts.isEmpty())
        require(task.documentReceipts.isEmpty()||!task.codingMode&&WorkDocumentTools.available(task))
        require(task.documentReceipts.size<=WorkDocumentTools.MAX_TASK_CALLS&&
            task.documentReceipts.sumOf{WorkDocumentTools.receiptBytes(it).toLong()}<=WorkDocumentTools.MAX_TOTAL_RECEIPT_BYTES&&
            task.documentReceipts.zipWithNext().all{(a,b)->a.attempt<b.attempt}&&
            task.documentReceipts.all{WorkDocumentTools.valid(task,it)})
        if(task.codingMode)require(task.autoOutputs&&task.teamPlan==null&&task.searchPlan==null&&!task.parallelHelper&&
            task.steps.size<=1&&task.steps.all{it.tool==WorkTool.COMPOSE})
        require(task.codingReceipts.size<=WORK_CODING_CALLS_MAX&&task.codingReceipts.zipWithNext().all{(a,b)->a.attempt<b.attempt})
        task.codingReceipts.forEach{r->
            require(r.attempt in 1..task.modelCalls&&r.tool in workCodingTools&&r.summary.length in 1..320&&
                r.fingerprint.matches(Regex("[0-9a-f]{64}"))&&(r.result==null)==(r.success==null)&&
                (r.result==null||r.result.length in 2..16_000&&runCatching{JSONObject(r.result)}.isSuccess))
            require(r.afterAddenda==null||r.afterAddenda in 0..task.addenda.size)
            require(r.mutation==null||WorkCodingJournal.valid(r.mutation,r.tool))
            require(WorkCodingJournal.validBatch(r))
            require(r.readTarget==null||r.tool=="file_read"&&CodingWorkspace.validRelativePath(r.readTarget))
        }
        task.helperMemo?.let { memo ->
            require(memo.fingerprint.matches(Regex("[0-9a-f]{64}")) && memo.notes.length in 1..20_000 &&
                validChatArtifactSource(memo.notes)) { "Некорректные заметки помощника" }
        }
        task.helperDelegation?.let{delegation->
            require(delegation.authorization.matches(Regex("[0-9a-f]{64}"))&&validPlannedWorkHelperAssignment(delegation.assignment)){
                "Некорректное поручение агента"
            }
        }
        require(!task.teamMode||task.autoOutputs&&!task.parallelHelper)
        task.teamPlan?.let{team->
            require(task.teamMode&&team.authorization.matches(Regex("[0-9a-f]{64}"))&&
                team.effort in setOf("","none","minimal","low","medium","high","xhigh","max","ultra")&&
                team.assignments.size in 1..2&&team.assignments.distinct().size==team.assignments.size&&
                team.assignments.all(::validTeamAssignment))
            team.followup?.let{require(it.worker in 1..team.assignments.size&&validTeamAssignment(it.assignment))}
            require(team.results.size<=team.assignments.size+(if(team.followup==null)0 else 1)&&
                team.results.map{it.worker to it.round}.distinct().size==team.results.size)
            team.results.forEach{result->
                require(result.worker in 1..team.assignments.size&&
                    (result.round==1||result.round==2&&team.followup?.worker==result.worker)&&
                    result.notes.length in 1..20_000&&validChatArtifactSource(result.notes))
            }
        }
        task.searchPlan?.let{plan->
            val original=if(plan.sourceAddendumId==null)task.prompt else task.addenda.singleOrNull{it.id==plan.sourceAddendumId}?.text
                ?:error("Не найдено уточнение, разрешившее поиск")
            require(plan.authorization==workSearchAuthorization(task.id,plan.sourceAddendumId,original)&&
                safePublicSearchText(plan.query,240)==plan.query){
                "Некорректный сохранённый поисковый запрос"
            }
        }
        require(task.helperAvailableEfforts.size <= 9 && task.helperAvailableEfforts.distinct().size == task.helperAvailableEfforts.size &&
            task.helperAvailableEfforts.all { it in setOf("", "none", "minimal", "low", "medium", "high", "xhigh", "max", "ultra") }) {
            "Некорректный список доступных уровней рассуждений"
        }
        require(task.baseUrl.length <= 2048)
        if (task.baseUrl.isNotEmpty()) {
            val uri = URI(task.baseUrl)
            require(uri.scheme == "https" && uri.host != null && uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null)
        }
        require(task.temperature == null || (task.temperature.isFinite() && task.temperature in 0.0..2.0))
        require(task.files.sumOf { it.text.length.toLong() } <= MAX_TOTAL_INPUT_CHARS)
        require(task.files.size <= MAX_INPUTS && task.files.map { it.id }.distinct().size == task.files.size)
        task.files.forEach { require(WorkInputCodec.valid(it)) }
        require(task.steps.size <= MAX_STEPS && task.steps.map { it.id }.distinct().size == task.steps.size)
        val fileIds = task.files.map { it.id }.toSet()
        val stepIds = task.steps.map { it.id }.toSet()
        val saves = task.steps.filter { it.tool == WorkTool.SAVE_ARTIFACT }
        val saveIds = saves.map { it.id }.toSet()
        require(saves.size <= if (task.autoOutputs) MAX_OUTPUT_FILES else 1)
        if (task.autoOutputs) {
            require(saves.all { step -> step.outputTarget?.let { workOutputFilename(it.name, it.format) == it.name } == true })
            require(saves.map { it.outputTarget!!.name.lowercase(java.util.Locale.ROOT) }.distinct().size == saves.size)
            val groups = saves.map { it.outputTarget!!.parallelGroup }
            if (groups.any { it != null }) {
                require(task.parallelHelper && groups.none { it == null } && groups.toSet() == setOf(1, 2)) {
                    "Параллельные группы должны быть явно назначены обоим помощникам"
                }
                require(task.addenda.isNotEmpty() || task.steps.none { it.tool == WorkTool.REVIEW })
            }
        }
        require(task.steps.count { it.tool == WorkTool.CALCULATE } <= 1)
        val calculation = task.steps.indexOfFirst { it.tool == WorkTool.CALCULATE }
        if (calculation >= 0) {
            require(task.steps.take(calculation).all { it.tool == WorkTool.READ_DOCUMENT } &&
                task.steps.take(calculation).mapNotNull { it.fileId }.toSet() == fileIds &&
                task.steps.drop(calculation + 1).firstOrNull()?.tool == WorkTool.COMPOSE)
        }
        task.steps.forEachIndexed { index, it ->
            val outputLimit=if(!task.autoOutputs&&it.tool in setOf(WorkTool.COMPOSE,WorkTool.REVIEW))
                WorkDocumentText.limit(task.outputFormat) else WorkspaceText.MAX_CHARS
            require(validLocalId(it.id) && it.title.length in 1..160 && it.instruction.length <= 4_000 && it.output.length <= outputLimit)
            require(if (it.tool == WorkTool.READ_DOCUMENT) it.fileId in fileIds else it.fileId == null)
            if (it.tool == WorkTool.CALCULATE) {
                require(it.instruction.isNotBlank() && it.instruction.length <= MAX_CALCULATOR_EXPRESSION &&
                    it.output.length <= MAX_CALCULATOR_OUTPUT)
                require(it.status != WorkStepStatus.COMPLETED || it.output.isNotBlank())
            }
            require(it.artifactId == null || (it.tool == WorkTool.SAVE_ARTIFACT && it.artifactId == it.id))
            if (task.autoOutputs) {
                require((it.outputTarget != null) == (it.tool == WorkTool.SAVE_ARTIFACT))
                require(it.outputFiles.size <= MAX_OUTPUT_FILES && it.outputFiles.map { file -> file.stepId }.distinct().size == it.outputFiles.size)
                require(it.outputFiles.all { file ->
                    val format=saves.firstOrNull{step->step.id==file.stepId}?.outputTarget?.format
                    file.stepId in saveIds&&format!=null&&WorkDocumentText.validStored(format,file.text)
                })
                require(it.outputFiles.sumOf { file -> file.text.length.toLong() } <= MAX_TOTAL_OUTPUT_CHARS)
                if (it.tool in setOf(WorkTool.COMPOSE, WorkTool.REVIEW) && it.status == WorkStepStatus.COMPLETED) {
                    val earlierSaves = task.steps.take(index).filter { step -> step.tool == WorkTool.SAVE_ARTIFACT }.map { step -> step.id }.toSet()
                    require(it.output.isNotBlank() && it.outputFiles.map { file -> file.stepId }.toSet() == saveIds - earlierSaves) {
                        "Тексты результата должны соответствовать оставшимся файлам"
                    }
                } else require(it.outputFiles.isEmpty())
            } else require(it.outputTarget == null && it.outputFiles.isEmpty())
        }
        // Historic journal references may outlive a retired pending step after an amendment.
        require(task.events.size <= MAX_EVENTS && task.events.all { it.at > 0 && it.text.length in 1..1600 && (it.stepId == null || validLocalId(it.stepId)) })
        require(task.addenda.size <= MAX_ADDENDA && task.addenda.map { it.id }.distinct().size == task.addenda.size)
        require(task.addenda.sumOf { it.text.length.toLong() } <= MAX_TOTAL_ADDENDUM_CHARS)
        require(task.addenda.all { validLocalId(it.id) && it.text.isNotBlank() && it.text.length <= MAX_ADDENDUM_CHARS && it.createdAt > 0 })
        require(task.appliedAddenda in 0..task.addenda.size)
        require(task.artifacts.size <= (if (task.autoOutputs) MAX_OUTPUT_FILES else 1) && task.artifacts.map { it.id }.distinct().size == task.artifacts.size)
        task.artifacts.forEach {
            require(it.id in stepIds && task.steps.any { step -> step.id == it.id && step.tool == WorkTool.SAVE_ARTIFACT })
            require(it.name == ArtifactEncoding.filename(it.name, it.format) && it.mime == it.format.mime)
            if (task.autoOutputs) {
                val owner = saves.single { step -> step.id == it.id }
                val target = requireNotNull(owner.outputTarget)
                require(target.format == it.format && target.name == it.name &&
                    owner.status == WorkStepStatus.COMPLETED && owner.artifactId == it.id)
            } else require(it.format == task.outputFormat)
            require(it.createdAt > 0 && it.sizeBytes in 1..MAX_ARTIFACT_BYTES)
            artifactFile(task.id, it) // structural only; a missing file must not erase the task history
        }
        if (task.status == WorkStatus.COMPLETE) {
            require(task.steps.isNotEmpty() && task.steps.all { it.status == WorkStepStatus.COMPLETED } && task.appliedAddenda == task.addenda.size)
            if (task.autoOutputs) {
                require(task.artifacts.map { it.id }.toSet() == saveIds &&
                    task.steps.any { it.tool in setOf(WorkTool.COMPOSE, WorkTool.REVIEW) && it.output.isNotBlank() })
            } else require(task.artifacts.size == 1)
        }
        require(task.createdAt > 0 && task.updatedAt > 0 && task.revision >= 0 && task.modelCalls in 0..workModelCallLimit(task) && (task.error?.length ?: 0) <= 2000)
    }

    private fun artifactFile(taskId: String, artifact: WorkArtifact): File {
        require(validLocalId(taskId) && validLocalId(artifact.id))
        val expected = "${artifact.id}.${artifact.format.extension}"
        require(artifact.storageKey == expected)
        val folder = File(outputs, taskId)
        val file = File(folder, expected)
        require(outputs.canonicalFile.parentFile == dir.canonicalFile &&
            folder.canonicalFile.parentFile == outputs.canonicalFile &&
            file.canonicalFile.parentFile == folder.canonicalFile &&
            file.canonicalFile.name == expected)
        return file
    }
    private fun taskFile(id: String): File {
        require(validLocalId(id))
        return checkedFamily(tasks,"$id.json").first()
    }

    private fun encode(task: WorkTask): JSONObject = JSONObject()
        .put("title", task.title).put("prompt", task.prompt).put("outputFormat", task.outputFormat.name)
        .put("conversationRootId",task.conversationRootId?:JSONObject.NULL)
        .put("unifiedChatId",task.unifiedChatId?:JSONObject.NULL)
        .put("unifiedContext",task.unifiedContext)
        .put("previousTaskId",task.previousTaskId?:JSONObject.NULL).put("turnIndex",task.turnIndex)
        .put("codingMode",task.codingMode)
        .put("continuationOfTaskId",task.continuationOfTaskId?:JSONObject.NULL)
        .put("continuationFormat",task.continuationFormat)
        .put("documentReceipts",JSONArray(task.documentReceipts.map{r->JSONObject()
            .put("attempt",r.attempt).put("fileId",r.fileId).put("originalSha256",r.originalSha256)
            .put("request",r.request).put("result",r.result).put("afterAddenda",r.afterAddenda)}))
        .put("codingReceipts",JSONArray(task.codingReceipts.map{r->JSONObject()
            .put("attempt",r.attempt).put("tool",r.tool).put("summary",r.summary).put("fingerprint",r.fingerprint)
            .put("result",r.result?:JSONObject.NULL).put("success",r.success?:JSONObject.NULL)
            .put("afterAddenda",r.afterAddenda?:JSONObject.NULL)
            .put("readTarget",r.readTarget?:JSONObject.NULL)
            .also{row->if(r.batch.isNotEmpty())row.put("batch",JSONArray(r.batch.map{m->JSONObject().put("path",m.path).put("afterSha256",m.afterSha256).put("afterSizeBytes",m.afterSizeBytes)}))}
            .put("mutation",r.mutation?.let{m->JSONObject().put("path",m.path).put("beforeSha256",m.beforeSha256?:JSONObject.NULL)
                .put("afterSha256",m.afterSha256).put("afterSizeBytes",m.afterSizeBytes)}?:JSONObject.NULL)}))
        .put("clarification",task.clarification?.let{q->JSONObject().put("id",q.id).put("question",q.question)
            .put("options",JSONArray(q.options)).put("afterAddenda",q.afterAddenda)}?:JSONObject.NULL)
        .put("teamMode",task.teamMode)
        .put("teamPlan",task.teamPlan?.let{team->JSONObject().put("authorization",team.authorization)
            .put("effort",team.effort).put("assignments",JSONArray(team.assignments))
            .put("results",JSONArray(team.results.map{JSONObject().put("worker",it.worker).put("round",it.round).put("notes",it.notes)}))
            .put("followup",team.followup?.let{JSONObject().put("worker",it.worker).put("assignment",it.assignment)}?:JSONObject.NULL)
        }?:JSONObject.NULL)
        .put("artifactName", task.artifactName).put("autoOutputs", task.autoOutputs).put("parallelHelper", task.parallelHelper)
        .put("webSearchProvider", task.webSearchProvider.id)
        .put("helperAvailableEfforts", JSONArray(task.helperAvailableEfforts))
        .put("helperMemo", task.helperMemo?.let { JSONObject().put("fingerprint",it.fingerprint).put("notes",it.notes) } ?: JSONObject.NULL)
        .put("helperDelegation",task.helperDelegation?.let{JSONObject().put("authorization",it.authorization).put("assignment",it.assignment)}?:JSONObject.NULL)
        .put("searchPlan",task.searchPlan?.let{JSONObject().put("authorization",it.authorization).put("query",it.query)
            .put("sourceAddendumId",it.sourceAddendumId?:JSONObject.NULL)}?:JSONObject.NULL)
        .put("baseUrl", task.baseUrl).put("model", task.model)
        .put("reasoning", task.reasoning).put("temperature", task.temperature ?: JSONObject.NULL)
        .put("status", task.status.name).put("createdAt", task.createdAt).put("updatedAt", task.updatedAt)
        .put("revision", task.revision).put("error", task.error ?: JSONObject.NULL).put("modelCalls", task.modelCalls)
        .put("appliedAddenda", task.appliedAddenda)
        .put("addenda", JSONArray(task.addenda.map { JSONObject().put("id", it.id).put("text", it.text).put("createdAt", it.createdAt) }))
        .put("files", JSONArray(task.files.map(WorkInputCodec::encode)))
        .put("steps", JSONArray(task.steps.map {
            JSONObject().put("id", it.id).put("title", it.title).put("tool", it.tool.name)
                .put("fileId", it.fileId ?: JSONObject.NULL).put("instruction", it.instruction)
                .put("status", it.status.name).put("output", it.output).put("artifactId", it.artifactId ?: JSONObject.NULL)
                .put("outputTarget", it.outputTarget?.let { target ->
                    JSONObject().put("name", target.name).put("format", target.format.name)
                        .put("parallelGroup", target.parallelGroup ?: JSONObject.NULL)
                } ?: JSONObject.NULL)
                .put("outputFiles", JSONArray(it.outputFiles.map { file ->
                    JSONObject().put("stepId", file.stepId).put("text", file.text)
                }))
        }))
        .put("events", JSONArray(task.events.map {
            JSONObject().put("at", it.at).put("stepId", it.stepId ?: JSONObject.NULL).put("text", it.text)
        }))
        .put("artifacts", JSONArray(task.artifacts.map {
            JSONObject().put("id", it.id).put("name", it.name).put("mime", it.mime).put("format", it.format.name)
                .put("sizeBytes", it.sizeBytes).put("createdAt", it.createdAt).put("storageKey", it.storageKey)
        }))

    private fun decode(id: String, o: JSONObject): WorkTask = WorkTask(
        id = id, title = o.getString("title"), prompt = o.getString("prompt"),
        unifiedChatId=if(o.isNull("unifiedChatId"))null else o.opt("unifiedChatId") as? String?:error("Некорректный владелец Work"),
        unifiedContext=if(o.isNull("unifiedContext"))"" else o.opt("unifiedContext") as? String?:error("Некорректный контекст чата"),
        files = objects(o.getJSONArray("files"), MAX_INPUTS).map(WorkInputCodec::decode),
        outputFormat = ArtifactFormat.valueOf(o.getString("outputFormat")), artifactName = o.getString("artifactName"),
        baseUrl = o.getString("baseUrl"), model = o.getString("model"), reasoning = o.getString("reasoning"),
        temperature = if (o.isNull("temperature")) null else o.getDouble("temperature"),
        steps = objects(o.getJSONArray("steps"), MAX_STEPS).map {
            WorkStep(it.getString("id"), it.getString("title"), WorkTool.valueOf(it.getString("tool")),
                it.opt("fileId") as? String, it.getString("instruction"), WorkStepStatus.valueOf(it.getString("status")),
                it.getString("output"), it.opt("artifactId") as? String,
                it.optJSONObject("outputTarget")?.let { target ->
                    val rawGroup = target.opt("parallelGroup")
                    val group = if (rawGroup == null || rawGroup == JSONObject.NULL) null else
                        (rawGroup as? Number)?.toString()?.toIntOrNull()
                            ?: throw IllegalArgumentException("Некорректная параллельная группа")
                    WorkOutputTarget(target.getString("name"), ArtifactFormat.valueOf(target.getString("format")), group)
                },
                objects(it.optJSONArray("outputFiles") ?: JSONArray(), MAX_OUTPUT_FILES).map { file ->
                    WorkOutputContent(file.getString("stepId"), file.getString("text"))
                })
        },
        events = objects(o.getJSONArray("events"), MAX_EVENTS).map {
            WorkEvent(it.getString("text"), it.opt("stepId") as? String, it.getLong("at"))
        },
        artifacts = objects(o.getJSONArray("artifacts"), MAX_OUTPUT_FILES).map {
            WorkArtifact(it.getString("id"), it.getString("name"), it.getString("mime"), ArtifactFormat.valueOf(it.getString("format")),
                it.getLong("sizeBytes"), it.getLong("createdAt"), it.getString("storageKey"))
        }, status = WorkStatus.valueOf(o.getString("status")), createdAt = o.getLong("createdAt"),
        updatedAt = o.getLong("updatedAt"), revision = o.getLong("revision"), error = o.opt("error") as? String,
        modelCalls = o.optInt("modelCalls", 0),
        addenda = objects(o.optJSONArray("addenda") ?: JSONArray(), MAX_ADDENDA).map {
            WorkAddendum(it.getString("id"), it.getString("text"), it.getLong("createdAt"))
        },
        appliedAddenda = o.optInt("appliedAddenda", 0),
        autoOutputs = o.opt("autoOutputs") == true,
        parallelHelper = o.opt("autoOutputs") == true && o.opt("parallelHelper") == true,
        webSearchProvider = WebSearchProvider.fromId(o.opt("webSearchProvider") as? String),
        helperAvailableEfforts = o.optJSONArray("helperAvailableEfforts")?.let { values ->
            require(values.length() <= 9)
            List(values.length()) { index -> values.opt(index) as? String
                ?: throw IllegalArgumentException("Некорректный уровень рассуждений помощника") }
        } ?: emptyList(),
        helperMemo = o.optJSONObject("helperMemo")?.let { memo ->
            require(memo.keys().asSequence().toSet() == setOf("fingerprint","notes"))
            WorkHelperMemo(memo.opt("fingerprint") as? String ?: error("Некорректный отпечаток помощника"),
                memo.opt("notes") as? String ?: error("Некорректные заметки помощника"))
        },
        helperDelegation = o.optJSONObject("helperDelegation")?.let{delegation->
            require(delegation.keys().asSequence().toSet()==setOf("authorization","assignment"))
            WorkHelperDelegation(delegation.opt("authorization") as? String?:error("Некорректная авторизация агента"),
                delegation.opt("assignment") as? String?:error("Некорректное поручение агента"))
        },
        searchPlan=o.optJSONObject("searchPlan")?.let{plan->
            require(plan.keys().asSequence().toSet()==setOf("authorization","query","sourceAddendumId"))
            require(plan.isNull("sourceAddendumId")||plan.opt("sourceAddendumId") is String)
            WorkSearchPlan(plan.opt("authorization") as? String?:error("Некорректная авторизация поиска"),
                plan.opt("query") as? String?:error("Некорректный поисковый запрос"),plan.opt("sourceAddendumId") as? String)
        },
        conversationRootId=if(o.isNull("conversationRootId"))null else
            o.opt("conversationRootId") as? String?:error("Некорректный ID чата Work"),
        previousTaskId=if(o.isNull("previousTaskId"))null else
            o.opt("previousTaskId") as? String?:error("Некорректный предыдущий ID Work"),
        turnIndex=if(o.isNull("turnIndex"))0 else
            (o.opt("turnIndex") as? Number)?.toString()?.toIntOrNull()?:error("Некорректный номер сообщения Work"),
        codingMode=o.opt("codingMode")==true,
        continuationOfTaskId=if(o.isNull("continuationOfTaskId"))null else
            o.opt("continuationOfTaskId") as? String?:error("Некорректное продолжение Work"),
        continuationFormat=if(o.isNull("continuationFormat"))0 else
            (o.opt("continuationFormat") as? Number)?.toString()?.toIntOrNull()?:error("Некорректный формат продолжения"),
        documentReceipts=objects(o.optJSONArray("documentReceipts")?:JSONArray(),WorkDocumentTools.MAX_TASK_CALLS).map{r->
            WorkDocumentReceipt(r.getInt("attempt"),r.getString("fileId"),r.getString("originalSha256"),
                r.getString("request"),r.getString("result"),r.getInt("afterAddenda"))
        },
        codingReceipts=objects(o.optJSONArray("codingReceipts")?:JSONArray(),WORK_CODING_CALLS_MAX).map{r->
            WorkCodingReceipt(r.getInt("attempt"),r.getString("tool"),r.getString("summary"),r.getString("fingerprint"),
                r.opt("result") as? String,r.opt("success") as? Boolean,
                if(r.isNull("mutation"))null else r.getJSONObject("mutation").let{m->
                    require(m.keys().asSequence().toSet()==setOf("path","beforeSha256","afterSha256","afterSizeBytes"))
                    WorkMutationIntent(m.getString("path"),if(m.isNull("beforeSha256"))null else
                        m.opt("beforeSha256") as? String?:error("Некорректная ревизия"),
                        m.getString("afterSha256"),m.getInt("afterSizeBytes"))
                },if(r.isNull("afterAddenda"))null else
                    (r.opt("afterAddenda") as? Number)?.toString()?.toIntOrNull()?:error("Некорректный номер уточнения"),
                if(r.isNull("readTarget"))null else r.opt("readTarget") as? String?:error("Некорректный путь чтения"),
                if(!r.has("batch"))emptyList() else objects(r.getJSONArray("batch"),4).map{m->
                    require(m.keys().asSequence().toSet()==setOf("path","afterSha256","afterSizeBytes"))
                    WorkMutationIntent(m.getString("path"),null,m.getString("afterSha256"),m.getInt("afterSizeBytes"))
                })
        },
        clarification=o.optJSONObject("clarification")?.let{q->
            val options=q.getJSONArray("options")
            require(options.length()<=4)
            WorkQuestion(q.getString("question"),List(options.length()){i->options.opt(i) as? String?:error("Некорректный вариант")},
                q.getInt("afterAddenda"),q.getString("id"))
        },
        teamMode=o.opt("teamMode")==true,
        teamPlan=o.optJSONObject("teamPlan")?.let{team->
            require(team.keys().asSequence().toSet()==setOf("authorization","effort","assignments","results","followup"))
            val assignments=team.getJSONArray("assignments")
            require(assignments.length() in 1..2)
            WorkTeamPlan(team.getString("authorization"),team.getString("effort"),
                List(assignments.length()){assignments.opt(it) as? String?:error("Некорректное поручение агента")},
                objects(team.getJSONArray("results"),3).map{result->
                    require(result.keys().asSequence().toSet()==setOf("worker","round","notes"))
                    WorkTeamResult(result.getInt("worker"),result.getInt("round"),result.getString("notes"))
                },team.optJSONObject("followup")?.let{f->
                    require(f.keys().asSequence().toSet()==setOf("worker","assignment"))
                    WorkTeamFollowup(f.getInt("worker"),f.getString("assignment"))
                })
        }
    )

    private fun objects(array: JSONArray, max: Int): List<JSONObject> {
        require(array.length() <= max) { "Избыточное содержимое задания" }
        return List(array.length()) { array.getJSONObject(it) }
    }
    private fun read(file: File): JSONObject? = try {
        val bytes = ConfirmedFileCommit.readBounded(file,MAX_RECORD_BYTES)
        JSONObject(String(bytes, Charsets.UTF_8))
    } catch (e: FileNotFoundException) {
        if (file.exists() || File(file.path + ".bak").exists()) throw e
        null
    }
    private fun ensureParent(file: File) {
        val parent = file.parentFile ?: return
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Не удалось создать каталог")
    }
    private fun write(file: File, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_RECORD_BYTES) { "Задание превышает допустимый объём" }
        ensureParent(file)
        ConfirmedFileCommit.write(file,bytes)
    }

    companion object {
        const val MAX_INPUTS = 4
        const val MAX_INPUT_CHARS = 60_000
        const val MAX_TOTAL_INPUT_CHARS = 120_000L
        const val MAX_CALCULATOR_EXPRESSION = 512
        const val MAX_CALCULATOR_OUTPUT = 512
        const val MAX_OUTPUT_FILES = 4
        const val MAX_TOTAL_OUTPUT_CHARS = 400_000L
        const val MAX_STEPS = 14
        const val MAX_ADDENDA = 8
        const val MAX_ADDENDUM_CHARS = 4_000
        const val MAX_TOTAL_ADDENDUM_CHARS = 16_000L
        const val MAX_EVENTS = 120
        private const val MAX_ARTIFACT_BYTES = 16_777_216L
        private const val MAX_RECORD_BYTES = 16 * 1024 * 1024
        private val lock = WorkSourceLifecycle.lock
    }
}
