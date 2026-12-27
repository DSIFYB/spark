package dev.lumen.chat

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.net.URI
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.Executors

/** Main's single native shell owns navigation and overlays. Work is a retained
 * view controller; the foreground worker, not this UI, owns actual execution. */
internal const val EXTRA_RETAINED_DRAFT="spark_retained_work_draft"

internal enum class WorkDestination { CHAT, AGENT, CHAT_ID, HISTORY, PROJECTS, SETTINGS, NEW_CHAT, FILES }

internal class WorkController(private val host:Activity,private val attachContent:(View)->Unit,
                              private val activityMotionFromHost:()->Boolean={true},
                              private val navigate:(WorkDestination,String?)->Unit):ContextThemeWrapper(host,0) {
    var isVisible:Boolean=false
        private set
    val selectedWorkId:String? get()=conversation(selected)?.id?:selected
    val selectedWorkTaskId:String? get()=selected
    private var started=false
    private var hostResumed=false
    private var retainedContent:View?=null
    private var intent=Intent()
    private val window get()=host.window
    private val isFinishing get()=host.isFinishing||host.isDestroyed
    private var suppressAttachment=false
    private val targetLookup=WorkTargetLookup()
    private val awaitingLocalTarget:Boolean get()=targetLookup.pending!=null
    private var coldExplicitTarget:String?=null
    private var targetFailure:String?=null
    private var suppliedSettings:ChatSettings?=null
    private var retainedRoute:String?=null
    private var retainedAppearance:List<Any?>?=null
    private fun presentationKey():List<Any?> {
        val prefs=host.getPreferences(MODE_PRIVATE)
        val c=resources.configuration
        return listOf(settings,scopedReasoningChoices,dark,SparkAccent.current(this),SparkVisualStyle.current(this),SparkLocale.isEnglish(this),
            c.screenWidthDp,c.fontScale,prefs.getString("answer_font",AnswerSizePreview.DEFAULT_STYLE),
            prefs.getInt("answer_size",AnswerSizePreview.DEFAULT_SP))
    }
    private fun setContentView(content:View){
        retainedContent=content;retainedRoute=routeKey();retainedAppearance=presentationKey()
        if(isVisible&&!suppressAttachment)attachContent(content)
    }
    private fun startActivityForResult(intent:Intent,request:Int)=host.startActivityForResult(intent,request)
    private fun shellPrefs()=applicationContext.getSharedPreferences("spark_work_shell",MODE_PRIVATE)
    private val rememberedScroll=LinkedHashMap<String,Int>()
    private var pendingScroll:Int?=null
    private fun routeKey()=if(page=="detail")selected.orEmpty() else "draft:$draftId"
    private fun rememberPosition(){
        val key=routeKey();val offset=scroll?.scrollY?:0
        if(key.isNotBlank()){
            rememberedScroll.remove(key);rememberedScroll[key]=offset
            while(rememberedScroll.size>64)rememberedScroll.remove(rememberedScroll.keys.first())
        }
        if(started&&ready)shellPrefs().edit().putString("page",if(page=="detail")"detail" else "compose")
            .putString("selected",selected).putInt("scroll",offset).apply()
    }
    fun show(request:Intent,state:Bundle?=null,fresh:Boolean=false,currentSettings:ChatSettings?=null){
        val returning=!isVisible
        val before=retainedContent
        intent=request;isVisible=true
        currentSettings?.let{suppliedSettings=it;settings=it}
        val target=request.getStringExtra(WorkCoordinator.EXTRA_TASK_ID)?.takeIf(::validLocalId)
        if(!started){
            started=true;create(state,fresh)
        }else{
            // A warm mode switch only commits the finished destination tree.
            // Reusing the unchanged retained tree preserves its editor/scroll and
            // avoids attaching an old route, then a replacement, in one frame.
            suppressAttachment=true
            try {
                if(ready){
                    currentSettings?.let{applyReasoningSnapshot(it)}
                    if(returning){
                        val endpoint=settings.baseUrl;hasKey=false
                        disk.execute{
                            val available=runCatching{chatStore.apiKeyFor(endpoint).isNotBlank()}.getOrDefault(false)
                            main{if(settings.baseUrl==endpoint&&hasKey!=available){hasKey=available;if(isVisible)render()}}
                        }
                    }
                    paint()
                    val known=target!=null&&conversation(target)!=null
                    val switched=known&&(page!="detail"||conversation(selected)?.id!=conversation(target)?.id)
                    if(switched){showTask(target!!)}
                    else if(target!=null&&!known){
                        if(targetLookup.pending?.target!=target){
                            rememberPosition();selected=target;page="detail";scroll=null;pendingScroll=null
                            loadMissingTarget(target)
                        }
                    }else if(request.getBooleanExtra(EXTRA_RETAINED_DRAFT,false)){
                        rememberPosition();targetLookup.cancel();targetFailure=null;continuationSend=null
                        page="compose";selected=draftParentId;scroll=null;pendingScroll=rememberedScroll[routeKey()]
                        render()
                    }else if(fresh){requestNewTask()}
                    else{
                        val routeIsValid=page!="detail"||resolveSelection()
                        val changed=retainedContent==null||retainedRoute!=routeKey()||
                            retainedAppearance!=presentationKey()||(page!="compose"&&fingerprint()!=rendered)
                        if(routeIsValid&&changed){
                            if(returning){pendingScroll=rememberedScroll[routeKey()];detailLayoutTask=null}
                            render()
                        }
                    }
                }else if(target!=null){
                    coldExplicitTarget=target
                    if(selected!=target){
                        selected=target;page="detail";pendingScroll=null
                        base(tr("Работа","Work")).second.addView(label(tr("Открываю чат…","Opening chat…"),15f,colors.muted),ww())
                    }
                }
            }finally{
                suppressAttachment=false
            }
            if(returning||before!==retainedContent)retainedContent?.let(attachContent)
            if(returning&&before===retainedContent){
                val viewport=scroll;val offset=rememberedScroll[routeKey()];val serial=renderSerial
                if(viewport!=null&&offset!=null)viewport.post{
                    if(isVisible&&serial==renderSerial&&viewport===scroll&&viewport.isAttachedToWindow)viewport.scrollTo(0,offset)
                }
            }
            // While opening a different existing Work chat, refresh once; on
            // warm mode return resume() owns the one refresh instead.
            if(!returning&&ready&&(target==null||conversation(target)!=null))refresh()
        }
        if(hostResumed)resume()
    }
    fun hide(){if(!isVisible)return;rememberPosition();pause();isVisible=false;dismissDialogs()}
    fun hostResume(){hostResumed=true;if(isVisible)resume()}
    fun hostPause(){hostResumed=false;if(isVisible)pause()}
    private val activeDialogs=java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Dialog,Boolean>())
    private fun dismissDialogs(){activeDialogs.toList().forEach{runCatching{it.dismiss()}};activeDialogs.clear()}
    private fun rememberDialog(dialog:Dialog){activeDialogs.removeAll{!it.isShowing};activeDialogs.add(dialog)}
    fun back():Boolean {
        if(!isVisible)return false
        if(page=="compose"&&draftParentId!=null){queueDraftSave(true);showTask(draftParentId!!)}
        else leaveWork()
        return true
    }

    private data class Palette(val bg:Int,val surface:Int,val soft:Int,val line:Int,val ink:Int,val muted:Int,val paper:Int)
    private lateinit var colors:Palette
    private lateinit var sans:Typeface
    private lateinit var readingSans:Typeface
    private lateinit var serif:Typeface
    private lateinit var repository:WorkspaceRepository
    private lateinit var importer:AttachmentImporter
    private lateinit var chatStore:ChatStore
    private val ui=Handler(Looper.getMainLooper())
    private val disk=Executors.newSingleThreadExecutor()
    private val terminalDisk=Executors.newSingleThreadExecutor()
    private var settings=ChatSettings()
    private var hasKey=false
    private var scopedReasoningChoices:List<ReasoningChoice>?=null
    private var draftEffort:DraftEffort?=null
    private val expandedHelperDetails=HashSet<String>()
    private val revealedTurns=HashMap<String,Int>()
    private var dark=false
    private var resumed=false
    @Volatile private var destroyed=false
    private var ready=false
    private var reading=false
    private var writing=false
    private var importing=false
    private var page="compose"
    private var selected:String?=null
    private var tasks:List<WorkTask> = emptyList()
    private var presentation:Map<String,WorkPresentation> = emptyMap()
    private var scroll:ScrollView?=null
    private var renderSerial=0L
    private var detailResultEpoch=0L
    private val expandedWorkActivity=LinkedHashSet<String>()
    private var activeWorkTrail:SparkActivityTrailView?=null
    private var activeWorkTrailTask:WorkTask?=null
    private var activeWorkTrailSteps:List<SparkActivityTrail.Step> = emptyList()
    private var activeWorkTrailFallback=SparkActivityTrail.preparing
    private var activeWorkTrailHasDetails=false
    private var nextDurableRefresh=0L
    private var activeCodingPreview:Pair<InlineWidgets,View>?=null
    private var rendered=""
    private var readError=""
    private var draftId=newLocalId()
    private var draftTitle=""
    private var draftPrompt=""
    private var draftFiles:List<WorkInput> = emptyList()
    private var draftParentId:String?=null
    private var exportTask:String?=null
    private var exportArtifact:String?=null
    private data class CodingFileTarget(val taskId:String,val workId:String,val path:String,val sha256:String,val archive:Boolean=false,val offline:Boolean=false,val signedGame:Boolean=false)
    private var codingExport:CodingFileTarget?=null
    private var pendingCodingExport:Pair<CodingFileTarget,Uri>?=null
    private data class CodingImportTarget(val taskId:String,val workId:String)
    private var codingImport:CodingImportTarget?=null
    private var pendingCodingImport:Pair<CodingImportTarget,Uri>?=null
    /** The system picker result can only attach to the exact draft that opened it. */
    private var documentImportDraft:String?=null
    private var pendingFile:Pair<String,Uri>?=null
    private data class DraftEffort(val baseUrl:String,val model:String,val level:String)
    private data class ComposeDraft(val id:String,val title:String,val prompt:String,val files:List<WorkInput>,
        val effort:DraftEffort?=null,val parentId:String?=null)
    private var draftSaveCallback:Runnable?=null
    private val composeOwner=newLocalId()
    private val additionDrafts=ConcurrentHashMap<String,String>()
    private var detailLayoutTask:String?=null
    private var detailFolderControl:View?=null
    private var detailBody:LinearLayout?=null
    private var detailFooter:LinearLayout?=null
    private var detailEditor:EditText?=null
    private var detailActions:LinearLayout?=null
    private var detailRecovery:LinearLayout?=null
    private var detailHint:TextView?=null
    private var detailContext:LinearLayout?=null
    private data class PendingAddendum(val id:String,val text:String)
    /** A single visible Send may authorize a continuation after its durable
     * addendum. Never stored in preferences, Bundle or companion state. */
    private data class AddendumSend(val taskId:String,val addendumId:String)
    private var continuationSend:AddendumSend?=null
    private var detailRetry:View?=null
    private var detailSend:View?=null
    private var detailSendAllowed=false
    private val poll=object:Runnable{
        override fun run(){
            if(!resumed||destroyed)return
            val completedDetail=page=="detail"&&tasks.any{it.id==selected&&it.status==WorkStatus.COMPLETE}
            val now=android.os.SystemClock.elapsedRealtime()
            // The live clock is in memory. Don’t repeatedly decode all saved
            // documents and receipts during a long silent provider request.
            if(now>=nextDurableRefresh&&ready&&page!="compose"&&!writing&&!completedDetail){
                nextDurableRefresh=now+2_000L;refresh()
            }
            if(page=="detail")updateWorkClock()
            ui.postDelayed(this,450L)
        }
    }

    private fun create(state:Bundle?,fresh:Boolean){
        synchronized(composeDraftLock){activeComposeOwner=composeOwner}
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        sans=SparkTypography.ui(this)
        readingSans=SparkTypography.reading(this)
        serif=SparkTypography.book(this)
        val requested=intent?.getStringExtra(WorkCoordinator.EXTRA_TASK_ID)?.takeIf(::validLocalId)
        // A launch Intent may still point to the old detail after '+' opened
        // a draft. Rotation restores the actually visible route first.
        val previous=shellPrefs().getString("selected",null)?.takeIf(::validLocalId)
        val savedSelected=state?.getString("work_selected")?.takeIf(::validLocalId)
        val route=WorkHostPolicy.initialRoute(requested,state?.getString("work_page"),savedSelected,
            shellPrefs().getString("page",null),previous,fresh||intent.getBooleanExtra(EXTRA_RETAINED_DRAFT,false),
            intent.getBooleanExtra(EXTRA_HISTORY,false))
        selected=route.selected;page=route.page
        coldExplicitTarget=requested?:state?.getString("work_pending_target")?.takeIf{it==route.selected}
        pendingScroll=when(route.offset){
            WorkHostPolicy.OffsetSource.SAVED->state?.getInt("work_scroll",0)
            WorkHostPolicy.OffsetSource.LAST->shellPrefs().getInt("scroll",0)
            WorkHostPolicy.OffsetSource.NONE->null
        }
        savedSelected?.let { id -> state?.getString("work_addition_draft")?.let { additionDrafts[id]=it } }
        draftId=state?.getString("work_draft_id")?.takeIf(::validLocalId) ?:newLocalId()
        draftTitle=state?.getString("work_title").orEmpty()
        draftPrompt=state?.getString("work_prompt").orEmpty()
        draftParentId=state?.getString("work_draft_parent")?.takeIf(::validLocalId)
        draftEffort=readDraftEffort(state?.getString("work_effort_base"),state?.getString("work_effort_model"),state?.getString("work_effort_level"))
        draftFiles=drafts[draftId].orEmpty()
        documentImportDraft=state?.getString("work_document_import_draft")?.takeIf(::validLocalId)
        exportTask=state?.getString("work_export_task")?.takeIf(::validLocalId)
        exportArtifact=state?.getString("work_export_artifact")?.takeIf(::validLocalId)
        if(state!=null){
            val task=state.getString("coding_export_task")?.takeIf(::validLocalId)
            val work=state.getString("coding_export_work")?.takeIf(::validLocalId)
            val path=state.getString("coding_export_path")?.takeIf{it.isNotBlank()&&it.length<=256}
            val digest=state.getString("coding_export_digest")?.takeIf{it.matches(Regex("[a-f0-9]{64}"))}
            if(task!=null&&work!=null&&path!=null&&digest!=null)codingExport=CodingFileTarget(task,work,path,digest,state.getBoolean("coding_export_archive"),state.getBoolean("coding_export_offline"),state.getBoolean("coding_export_signed"))
            val importTask=state.getString("coding_import_task")?.takeIf(::validLocalId)
            val importWork=state.getString("coding_import_work")?.takeIf(::validLocalId)
            if(importTask!=null&&importWork!=null)codingImport=CodingImportTarget(importTask,importWork)
        }
        paint()
        base("Work").second.addView(label(tr("Загружаю задания…","Loading tasks…"),15f,colors.muted),ww())
        disk.execute{
            try{
                repository=WorkspaceRepository(applicationContext)
                importer=AttachmentImporter(applicationContext)
                chatStore=ChatStore(applicationContext)
                WorkCoordinator.recover(applicationContext)
                runCatching{repository.sweepUnreferencedWorkSources()}
                val options=chatStore.settings()
                val endpoint=(suppliedSettings?:options).baseUrl
                val available=chatStore.apiKeyFor(endpoint).isNotBlank()
                val history=readHistory()
                val restoredDraft=readComposeDraft()
                main{
                    if(restoredDraft!=null){ // latest in-process or durable draft is authoritative over a stale Activity bundle
                        draftId=restoredDraft.id;draftTitle=restoredDraft.title;draftPrompt=restoredDraft.prompt
                        draftFiles=restoredDraft.files;draftEffort=restoredDraft.effort;draftParentId=restoredDraft.parentId
                        drafts[draftId]=draftFiles
                    }
                    settings=suppliedSettings?:options;applyReasoningSnapshot(settings)
                    hasKey=available&&settings.baseUrl==endpoint;tasks=history.tasks;presentation=history.presentation;readError=historyWarning(history.unreadable);ready=true;paint()
                    val retry=coldExplicitTarget
                    coldExplicitTarget=null
                    val resolved=page!="detail"||resolveSelection()
                    when(WorkHostPolicy.initialLoad(page,selected,retry,resolved)){
                        WorkHostPolicy.InitialLoad.RETRY_TARGET->{
                            // Notification may arrive after the initial index
                            // read but before its callback. Retry exactly once.
                            loadMissingTarget(checkNotNull(retry))
                        }
                        WorkHostPolicy.InitialLoad.SHOW_LIST->{selected=null;page="list";render()}
                        WorkHostPolicy.InitialLoad.RENDER->render()
                    }
                    pendingFile?.let{(owner,uri)->pendingFile=null;importDocument(owner,uri)}
                    pendingCodingExport?.let{(target,uri)->pendingCodingExport=null;saveCodingFile(target,uri)}
                    pendingCodingImport?.let{(target,uri)->pendingCodingImport=null;importCodingFile(target,uri)}
                    if(state?.getBoolean("work_had_files")==true&&draftFiles.isEmpty()&&page=="compose")
                        toast(tr("Вложения несохранённого черновика не восстановлены. Выбери их повторно.","Draft attachments could not be restored. Select them again."))
                }
            }catch(_:Exception){main{readError=tr("Не удалось открыть рабочее хранилище.","Could not open Work storage.");page="list";render()}}
        }
    }

    fun saveState(out:Bundle){
        if(!started)return
        out.putInt("work_scroll",scroll?.scrollY?:0)
        out.putString("work_page",page);out.putString("work_selected",selected)
        out.putString("work_pending_target",coldExplicitTarget?:targetLookup.pending?.target)
        out.putString("work_draft_id",draftId);out.putString("work_title",draftTitle)
        out.putString("work_prompt",draftPrompt);out.putBoolean("work_had_files",draftFiles.isNotEmpty())
        out.putString("work_draft_parent",draftParentId)
        draftEffort?.let{choice->out.putString("work_effort_base",choice.baseUrl);out.putString("work_effort_model",choice.model);out.putString("work_effort_level",choice.level)}
        out.putString("work_export_task",exportTask);out.putString("work_export_artifact",exportArtifact)
        out.putString("work_document_import_draft",documentImportDraft)
        codingExport?.let{
            out.putString("coding_export_task",it.taskId);out.putString("coding_export_work",it.workId)
            out.putBoolean("coding_export_signed",it.signedGame);out.putBoolean("coding_export_offline",it.offline);out.putBoolean("coding_export_archive",it.archive);out.putString("coding_export_path",it.path);out.putString("coding_export_digest",it.sha256)
        }
        codingImport?.let{out.putString("coding_import_task",it.taskId);out.putString("coding_import_work",it.workId)}
        selected?.let { out.putString("work_addition_draft",additionDrafts[it]) }
    }

    private fun resume(){
        if(resumed||destroyed||!isVisible)return
        resumed=true
        nextDurableRefresh=android.os.SystemClock.elapsedRealtime()+2_000L
        if(ready&&page=="detail")refresh()
        activeCodingPreview?.let{(viewer,viewport)->viewer.resume(viewport)}
        ui.removeCallbacks(poll);ui.post(poll)
    }
    private fun pause(){
        continuationSend=null;queueDraftSave(true);resumed=false;ui.removeCallbacks(poll)
        activeCodingPreview?.first?.pause()
        activeWorkTrail?.refreshMotion()
    }
    fun destroy(){
        if(destroyed)return
        if(isVisible)rememberPosition();continuationSend=null;queueDraftSave(true);destroyed=true;isVisible=false;ui.removeCallbacks(poll)
        targetLookup.cancel();dismissDialogs();draftSaveCallback?.let(ui::removeCallbacks);draftSaveCallback=null
        activeCodingPreview?.first?.clear();activeCodingPreview=null
        terminalDisk.shutdownNow();disk.shutdown()
    }

    private fun readDraftEffort(base:String?,model:String?,level:String?):DraftEffort?{
        if(base.isNullOrBlank()||base.length>2048||model.isNullOrBlank()||model.length>256||level==null)return null
        if(level.isNotEmpty()&&ReasoningProfiles.normalize(level)!=level)return null
        return DraftEffort(base.trimEnd('/'),model,level)
    }

    /** The internal activity handoff contains model capability labels only, not a
     * key/prompt/history. A mismatched or missing scope uses ordinary profiles. */
    private fun applyReasoningSnapshot(options:ChatSettings){
        scopedReasoningChoices=null
        if(intent.getStringExtra(EXTRA_SCOPE_BASE)!=options.baseUrl.trimEnd('/')||
            intent.getStringExtra(EXTRA_SCOPE_MODEL)!=options.model)return
        // The freshly selected non-secret search ID may not yet be written by Main's
        // background settings save. The same-model/base internal handoff is authoritative.
        intent.getStringExtra(EXTRA_WEB_SEARCH_PROVIDER)?.let { raw ->
            WebSearchProvider.values().firstOrNull{it.id==raw}?.let{settings=settings.copy(webSearchProvider=it)}
        }
        val ids=intent.getStringArrayListExtra(EXTRA_REASON_IDS) ?:return
        val sources=intent.getStringArrayListExtra(EXTRA_REASON_SOURCES) ?:return
        val labels=intent.getStringArrayListExtra(EXTRA_REASON_LABELS) ?:return
        if(ids.size !in 1..16||sources.size!=ids.size||labels.size!=ids.size||ids.distinct().size!=ids.size)return
        val choices=ids.indices.mapNotNull{i->
            val id=ids[i]
            val source=runCatching{ReasoningSource.valueOf(sources[i])}.getOrNull() ?:return@mapNotNull null
            if((id.isBlank()&&id!=""||id.isNotBlank()&&ReasoningProfiles.normalize(id)!=id)||
                (id.isEmpty())!=(source==ReasoningSource.DEFAULT)||labels[i]!=ReasoningProfiles.label(id))return@mapNotNull null
            ReasoningChoice(id,labels[i],source)
        }
        if(choices.size!=ids.size||choices.none{it.id.isEmpty()})return
        scopedReasoningChoices=choices
        // Model and provider were checked against fresh private settings. Keep the
        // configured current level even if it is now unavailable; never auto-reset.
        intent.getStringExtra(EXTRA_CONFIGURED_EFFORT)?.takeIf{it.length<=64}?.let{settings=settings.copy(reasoning=it)}
    }
    private fun workEffortChoices():List<ReasoningChoice> =
        scopedReasoningChoices ?:ReasoningProfiles.choices(settings.baseUrl,ModelInfo(settings.model),experimental=false)
    private fun selectedWorkEffort():String{
        val value=draftEffort?.takeIf{it.baseUrl==settings.baseUrl.trimEnd('/')&&it.model==settings.model}?.level ?:settings.reasoning
        return if(value=="default")"" else value
    }
    private fun chooseWorkEffort(){
        if(!ready||writing||importing)return
        if(settings.model.isBlank()){toast(tr("Сначала выбери модель в настройках Spark","Select a model in Spark settings first"));return}
        val base=settings.baseUrl.trimEnd('/');val model=settings.model;val target=draftId
        SparkSettingsControls.showQuickReasoning(activity=host,current=selectedWorkEffort(),choices=workEffortChoices(),uiTypeface=sans,darkMode=dark,onSelect={value->
            if(isVisible&&!writing&&!importing&&page=="compose"&&draftId==target&&settings.baseUrl.trimEnd('/')==base&&settings.model==model&&
                workEffortChoices().any{it.id==value}){
                draftEffort=DraftEffort(base,model,value);queueDraftSave(true)
            }else toast(tr("Модель или черновик изменились. Открой уровень заново.","The model or draft changed. Reopen reasoning settings."))
        })
    }

    private fun composeDraftFile()=java.io.File(applicationContext.noBackupFilesDir,"spark_work_compose_draft.json")
    private fun captureComposeDraft()=ComposeDraft(draftId,draftTitle,draftPrompt,draftFiles.toList(),draftEffort,draftParentId)
    /** Save locally only. The in-process revision prevents stale Activity writes from
     * replacing a newer draft; the atomic file restores text and extracted documents.
     */
    private fun queueDraftSave(immediate:Boolean=false){
        if(!ready||destroyed||disk.isShutdown)return
        val snapshot=captureComposeDraft()
        val version=synchronized(composeDraftLock){
            if(activeComposeOwner!=composeOwner)return
            if(snapshot.parentId?.let{it in deletedDraftParents}==true)return
            val kept=snapshot.files.map{it.id}.toSet()
            latestComposeDraft?.files.orEmpty().filter{it.original!=null&&it.id !in kept}
                .forEach{retiredDraftSources.add(it.id)}
            latestComposeDraft=snapshot;++composeDraftVersion
        }
        draftSaveCallback?.let(ui::removeCallbacks)
        val callback=Runnable{
            if(disk.isShutdown)return@Runnable
            disk.execute{
                synchronized(composeDraftLock){
                    if(version!=composeDraftVersion)return@synchronized
                    runCatching{
                        val data=org.json.JSONObject().put("version",7).put("id",snapshot.id).put("title",snapshot.title)
                            .put("prompt",snapshot.prompt)
                            .put("files",org.json.JSONArray(snapshot.files.map(WorkInputCodec::encode)))
                        snapshot.parentId?.let{data.put("parentId",it)}
                        snapshot.effort?.let{choice->data.put("effort",org.json.JSONObject().put("baseUrl",choice.baseUrl)
                            .put("model",choice.model).put("level",choice.level))}
                        if(repository.saveSourceDraft(data,retiredDraftSources.toSet()))retiredDraftSources.clear()
                    }.onFailure{main{toast(tr("Не удалось сохранить рабочий черновик локально","Could not save the Work draft locally"))}}
                }
            }
        }
        draftSaveCallback=callback
        if(immediate)callback.run() else ui.postDelayed(callback,300L)
    }
    private fun readComposeDraft():ComposeDraft?=synchronized(composeDraftLock){
        latestComposeDraft?.let{return@synchronized it}
        runCatching{
            val bytes=ConfirmedFileCommit.readBounded(composeDraftFile(),1_200_000)
            val item=org.json.JSONObject(String(bytes,Charsets.UTF_8))
            val id=item.getString("id");check(validLocalId(id))
            // v1 drafts also had artifactName/format. Ignore those obsolete
            // selectors; the user's actual prompt and documents remain authoritative.
            val title=item.optString("title").take(120);val prompt=item.getString("prompt")
            check(prompt.length<=32000)
            val array=item.getJSONArray("files");check(array.length()<=4)
            val files=(0 until array.length()).map{i->WorkInputCodec.decode(array.getJSONObject(i))}
            check(files.map{it.id}.distinct().size==files.size&&files.all(WorkInputCodec::valid)&&files.sumOf{it.text.length}<=120000)
            // v3/v4 had a helper toggle. Ignore that obsolete flag; only the
            // text request may authorize an additional worker on a new task.
            val effort=item.optJSONObject("effort")?.let{readDraftEffort(it.optString("baseUrl"),it.optString("model"),it.optString("level"))}
            val parent=item.opt("parentId")?.let{raw->(raw as? String)?.also{check(validLocalId(it))}?:error("Некорректный черновик Work")}
            ComposeDraft(id,title,prompt,files,effort=effort,parentId=parent)
                .also{latestComposeDraft=it}
        }.getOrNull()
    }
    private fun additionPrefs()=applicationContext.getSharedPreferences("spark_work_addition_drafts",MODE_PRIVATE)
    private fun additionText(id:String)=additionDrafts[id] ?:additionPrefs().getString(id,"").orEmpty().take(4000)
    private fun changeAddition(id:String,text:String){
        additionDrafts[id]=text
        if(detailLayoutTask==id)refreshDetailSendState(text)
        if(text.isEmpty())additionPrefs().edit().remove(id).apply()
        else additionPrefs().edit().putString(id,text).apply()
    }

    private fun main(action:()->Unit){ui.post{if(!destroyed&&!isFinishing)action()}}
    private fun dp(n:Int)=(n*resources.displayMetrics.density+0.5f).toInt()
    private fun lp(w:Int,h:Int,weight:Float=0f)=LinearLayout.LayoutParams(w,h,weight)
    private fun ww()=lp(-1,-2)
    private fun font(path:String,weight:Int,fallback:Typeface):Typeface =
        runCatching{Typeface.Builder(assets,path).setFontVariationSettings("'wght' $weight").build()}.getOrElse{fallback}
    private fun paint(){
        dark=when(settings.theme){"dark"->true;"light"->false
            else->resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES}
        val p=SparkVisualStyle.palette(this,dark)
        colors=Palette(p.bg,p.surface,p.soft,p.line,p.ink,p.muted,p.paper)
        if(isVisible){window.statusBarColor=colors.bg;window.navigationBarColor=colors.bg
            window.decorView.systemUiVisibility=if(dark)0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR}
    }
    private fun col()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun bold()=SparkTypography.ui(this,SparkDesignTokens.Type.MEDIUM)
    private fun headingFace()=SparkTypography.heading(this,bold())
    private fun tr(ru:String,en:String)=SparkLocale.t(this,ru,en)
    private fun label(text:String,size:Float=15f,color:Int=colors.ink,face:Typeface=sans)=TextView(this).apply{
        this.text=text;textSize=size;setTextColor(color);typeface=face;includeFontPadding=false;setLineSpacing(dp(3).toFloat(),1.08f)
    }
    private fun card(fill:Int,r:Int,stroke:Int?=null)=GradientDrawable().apply{
        setColor(fill);cornerRadius=dp(r).toFloat();stroke?.let{setStroke(dp(1),it)}
    }
    private fun tap(fill:Int=Color.TRANSPARENT,r:Int=15)=RippleDrawable(
        ColorStateList.valueOf(if(dark)0x26FFFFFF else 0x17000000),card(fill,r),card(Color.WHITE,r))
    private fun gap(parent:LinearLayout,n:Int){parent.addView(View(this),lp(1,dp(n)))}
    private fun localFailureToast(detail:String?,fallback:String):String {
        if(detail.isNullOrBlank())return fallback
        if(!SparkLocale.isEnglish(this))return detail.take(160)
        return WorkUiDiagnostics.error(detail)?:detail.take(160).takeUnless{it.any{c->c in 'А'..'я'||c=='Ё'||c=='ё'}}?:fallback
    }
    private fun toast(text:String)=Toast.makeText(this,text,Toast.LENGTH_SHORT).show()
    private fun button(text:String,primary:Boolean=false,action:()->Unit)=label(text,15f,if(primary)colors.paper else colors.ink,bold()).apply{
        gravity=Gravity.CENTER;minHeight=dp(49);setPadding(dp(13),dp(8),dp(13),dp(8))
        background=tap(if(primary)colors.ink else Color.TRANSPARENT,18);isFocusable=true
        setOnClickListener{action()}
    }
    private fun composerAction(shape:String,description:String,action:()->Unit)=
        SparkComposerAction(this,shape,description,dark,
            SparkAccent.color(this,dark,SparkVisualStyle.palette(this,dark).accent),
            colors.ink,colors.muted,action)

    private fun heading(parent:LinearLayout,text:String){parent.addView(label(text,19f,face=headingFace()).apply{
        setPadding(dp(2),dp(12),dp(2),dp(7));if(Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
    },ww())}
    private fun leaveWork(agent:Boolean=false,history:Boolean=false){
        if(writing||importing){toast(if(importing)tr("Документ ещё импортируется","Document is still importing") else tr("Локальная запись ещё выполняется","Local save is still running"));return}
        rememberPosition();queueDraftSave(true)
        if(!history)continuationSend=null
        // Same host: an observation/navigation event never dispatches a model request.
        navigate(if(history)WorkDestination.HISTORY else if(agent)WorkDestination.AGENT else WorkDestination.CHAT,null)
    }

    /** New conversations always start in the shared composer. Keep any
     * historical unsent task draft intact as a separate recovery entry. */
    private fun requestNewTask(){
        if(writing||importing){toast(tr("Дождись локального сохранения","Wait for the local save"));return}
        rememberPosition();queueDraftSave(true);continuationSend=null
        navigate(WorkDestination.NEW_CHAT,null)
    }
    private fun conversations()=workConversations(tasks)
    private fun conversation(id:String?)=conversations().firstOrNull{chat->chat.turns.any{it.id==id}}
    /** Launch intents use stable root IDs (or exact notification turn IDs).
     * The editor always belongs to the newest turn of that logical chat. */
    private fun resolveSelection():Boolean{
        val chat=conversation(selected)?:return false
        if(selected!=chat.latest.id){selected=chat.latest.id;continuationSend=null}
        return true
    }
    private fun sameProviderModel(task:WorkTask)=
        task.baseUrl.trimEnd('/')==settings.baseUrl.trimEnd('/')&&task.model==settings.model
    private fun includePrevious(task:WorkTask)=sameProviderModel(task)&&additionPrefs().getBoolean(task.id+":context",true)
    private fun canFollowup(task:WorkTask):Boolean{
        val chat=conversation(task.id)?:return false
        return workCanHaveSuccessor(task)&&chat.id==task.conversationId&&chat.root.conversationRootId==null&&
            chat.latest.id==task.id&&chat.turns.size<MAX_WORK_TURNS
    }
    /** Optional attachment/effort editor. It retains the completed parent ID,
     * so its Send creates a new turn in the SAME chat, not a drawer entry.
     * Direct follow-up text does not need this extra screen. */
    private fun prepareFollowup(task:WorkTask,text:String){
        if(!ready||writing||importing||!resumed||!canFollowup(task))return
        if(draftParentId==task.id){page="compose";scroll=null;renderCompose();return}
        val prompt=text.trim().take(4000)
        fun open(){
            continuationSend=null;resetDraft()
            draftTitle=displayTitle(task)
            draftParentId=task.id
            draftPrompt=prompt
            WorkFollowupContext.material(task)?.takeIf{includePrevious(task)}?.let{material->
                draftFiles=listOf(material)
                drafts[draftId]=draftFiles
            }
            queueDraftSave(true)
            page="compose";selected=task.id;scroll=null;renderCompose()
        }
        if(draftPrompt.isNotBlank()||draftFiles.isNotEmpty()){
            sheet(tr("Открыть вложения?","Open attachments?"),tr("Есть другой неотправленный рабочий черновик. Если продолжить, он будет заменён.","You have another unsent Work draft. Continuing will replace it."),
                listOf(tr("Остаться","Stay") to {}, tr("Продолжить","Continue") to {open()}))
        }else open()
    }
    private fun workspaceInMenu():Boolean {
        val c=resources.configuration
        // Without a duplicated Chat/Work switch the file action fits a normal
        // phone. Keep the title readable at enlarged font sizes or narrow width.
        return c.screenWidthDp<320||(c.screenWidthDp<400&&c.fontScale>1.3f)
    }
    private var detailTitleControl:TextView?=null
    private fun base(title:String,subtitle:String?=null,manageId:String?=null):Pair<LinearLayout,LinearLayout>{
        val outer=col().apply{setBackgroundColor(colors.bg);isFocusableInTouchMode=true}
        val head=SparkCompactNavigation.headerBar(this,colors.bg,colors.line)
        head.addView(codingGlyph("history",tr("История чатов","Chat history")){leaveWork(history=true)},lp(dp(48),dp(48)))
        val names=col().apply{
            gravity=Gravity.CENTER_VERTICAL;setPaddingRelative(dp(4),dp(5),dp(2),dp(5))
        }
        val displayTitle=label(title,18f,colors.ink,SparkTypography.title(this)).apply{
            gravity=Gravity.START or Gravity.CENTER_VERTICAL
            maxLines=if(resources.configuration.fontScale>1.3f)2 else 1
            ellipsize=TextUtils.TruncateAt.END;includeFontPadding=true
            if(Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
        }
        detailTitleControl=displayTitle
        names.addView(displayTitle,ww())
        head.addView(names,lp(0,-2,1f))
        detailFolderControl=codingGlyph("folder",tr("Вложения и файлы","Attachments and files")){openFiles()}.apply{
            visibility=if(workspaceInMenu())View.GONE else View.VISIBLE
            head.addView(this,lp(dp(48),dp(48)))
        }
        head.addView(codingGlyph(if(manageId==null&&!workspaceInMenu())"new" else "more",
            if(manageId==null&&!workspaceInMenu())tr("Новый чат","New chat") else tr("Действия с задачей: ","Task actions: ")+title){
            if(manageId==null&&workspaceInMenu())sheet(tr("Действия","Actions"),"",listOf(
                tr("Вложения и файлы","Attachments and files") to {openFiles()},tr("Новый чат","New chat") to {requestNewTask()}
            )) else if(manageId==null)requestNewTask() else manageTask(manageId)
        },lp(dp(48),dp(48)))
        outer.addView(head,ww())
        val sc=ScrollView(this).apply {isFillViewport=true;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS}
        val body=col().apply{setPadding(dp(16),dp(12),dp(16),dp(16))}
        sc.addView(body,ViewGroup.LayoutParams(-1,-2));outer.addView(sc,lp(-1,0,1f))
        sc.setOnScrollChangeListener{_,_,_,_,_->activeWorkTrail?.refreshMotion()}
        scroll=sc;setContentView(outer)
        return outer to body
    }

    /** One shared dock; selecting Work again leaves the retained task untouched. */
    private fun bottomNav(outer:LinearLayout){
        val bar=SparkCompactNavigation.detailBottomBar(this,dark,colors.ink,colors.muted,colors.bg,bold(),
            onChats={leaveWork()},onAgent={leaveWork(true)})
        outer.addView(bar,ww());SparkCompactNavigation.hideWhileKeyboard(outer,bar)
    }

    private fun readHistory():ReadableWorkTasks{
        val history=repository.listReadableWorkTasks()
        return history.copy(tasks=applyPendingAddenda(history.tasks).sortedWith(
            compareByDescending<WorkTask>{history.presentation[it.id]?.pinned==true}.thenByDescending{it.updatedAt}))
    }
    private fun historyWarning(unreadable:Int)=if(unreadable>0)tr("Не удалось прочитать часть истории рабочих чатов ($unreadable). Остальные чаты доступны.","Could not read part of Work history ($unreadable). Other chats are available.") else ""

    /** Main's shared history can mutate completed chats even while Work is
     * hidden. Refresh only local records, never continue or dispatch a task. */
    fun historyChanged(){
        if(!started||destroyed||!ready||awaitingLocalTarget)return
        refreshHistory(null)
    }
    private fun loadMissingTarget(target:String){
        targetFailure=null
        // No previous conversation may flash under a new ID.
        base(tr("Работа","Work")).second.addView(label(tr("Открываю чат…","Opening chat…"),15f,colors.muted),ww())
        val ticket=targetLookup.begin(target)
        refreshHistory(ticket)
    }
    private fun refreshHistory(ticket:WorkTargetLookup.Ticket?){
        val revision=targetLookup.revision
        disk.execute{
            val result=runCatching{readHistory()}
            main{
                if(revision!=targetLookup.revision)return@main
                val resolving=ticket!=null
                if(ticket!=null&&!targetLookup.finish(ticket))return@main
                if(resolving&&(page!="detail"||selected!=ticket?.target))return@main
                result.onSuccess{
                    val previous=tasks.map{it.id}.toSet()
                    tasks=it.tasks;presentation=it.presentation;readError=historyWarning(it.unreadable)
                    val removed=previous-tasks.map{t->t.id}.toSet()
                    removed.forEach{additionDrafts.remove(it)}
                    if(continuationSend?.taskId in removed)continuationSend=null
                    if(draftParentId in removed)resetDraft()
                    if(page=="detail"&&!resolveSelection()){
                        selected=null;page=if(resolving)"list" else "compose";scroll=null;pendingScroll=null
                        detailLayoutTask=null;continuationSend=null
                        if(resolving)targetFailure=tr("Не удалось найти выбранный рабочий чат.","Could not find the requested Work conversation.")
                    }
                    if(resolving||fingerprint()!=rendered){if(isVisible)render() else retainedContent=null}
                }.onFailure{
                    readError=tr("Не удалось обновить список заданий.","Could not refresh the task list.")
                    if(resolving){
                        targetFailure=tr("Не удалось открыть выбранный рабочий чат.","Could not open the requested Work conversation.")
                        selected=null;page="list";scroll=null;pendingScroll=null;detailLayoutTask=null
                        if(isVisible)render() else retainedContent=null
                    }
                }
            }
        }
    }
    private fun refresh(){
        if(reading||!ready||writing||awaitingLocalTarget)return
        reading=true
        val revision=targetLookup.revision
        disk.execute{
            val result=runCatching{readHistory()}
            main{
                reading=false
                if(revision!=targetLookup.revision||awaitingLocalTarget)return@main
                result.onSuccess{tasks=it.tasks;presentation=it.presentation;readError=historyWarning(it.unreadable)
                    if(page=="detail")resolveSelection();maybeContinueAfterSend()}
                    .onFailure{continuationSend=null;readError=tr("Не удалось обновить список заданий.","Could not refresh the task list.")}
                val signature=fingerprint()
                if(isVisible&&!awaitingLocalTarget&&page!="compose"&&signature!=rendered)render()
            }
        }
    }
    private fun fingerprint():String{
        fun signature(task:WorkTask)=task.id+":"+task.revision+":"+task.status.name+":"+
            (WorkCoordinator.activeTaskId()==task.id)+":"+WorkCoordinator.isStopping(task.id)+":"+pendingAddendum(task.id)?.id+
            ":"+displayTitle(task)+":"+(presentation[task.id]?.pinned==true)
        // Another task's checkpoints must not replace selected response views or
        // interrupt text selection in the currently open conversation.
        val visible=if(page=="detail")conversation(selected)?.turns?.joinToString(";"){signature(it)}.orEmpty()
            else tasks.joinToString(";"){signature(it)}
        return page+"|"+selected+"|"+readError+"|"+targetFailure+"|"+continuationSend?.addendumId+"|"+visible
    }
    private fun render(){
        if(awaitingLocalTarget&&page=="detail")return
        val serial=++renderSerial
        val targetPage=page
        val targetTask=selected
        val oldScroll=scroll
        val y=oldScroll?.scrollY ?:0
        val follow=conversation(targetTask)?.turns?.none{it.id in expandedWorkActivity}!=false &&
            expandedHelperDetails.none{it==targetTask||it.startsWith("$targetTask:")} &&
            (oldScroll==null || (oldScroll.getChildAt(0)?.height ?:0)-oldScroll.height-y<dp(70))
        rendered=fingerprint()
        when(page){
            "compose"->renderCompose()
            "detail"->tasks.firstOrNull{it.id==selected}?.let(::renderDetail) ?:showList()
            else->renderList()
        }
        val target=scroll ?:return
        val restored=pendingScroll;pendingScroll=null
        if(restored!=null){target.post{if(serial==renderSerial&&scroll===target&&page==targetPage&&selected==targetTask&&target.isAttachedToWindow)target.scrollTo(0,restored.coerceAtLeast(0))};return}
        if(targetPage=="compose"||!follow&&y==0)return
        target.post{
            if(serial!=renderSerial||scroll!==target||page!=targetPage||selected!=targetTask||!target.isAttachedToWindow)return@post
            // A user scroll after posting the correction takes priority; a
            // reused detail scroll needs no offset restore if not following.
            if(target===oldScroll&&(target.scrollY!=y||!follow))return@post
            if(targetPage=="detail"&&follow)
                target.scrollTo(0,((target.getChildAt(0)?.height ?:0)-target.height).coerceAtLeast(0))
            else if(y>0)target.scrollTo(0,y)
        }
    }

    private fun showList(){targetLookup.cancel();targetFailure=null;continuationSend=null;page="list";selected=null;scroll=null;render()}
    private fun showTask(id:String){targetLookup.cancel();targetFailure=null;rememberPosition();continuationSend=null;page="detail";selected=id;resolveSelection();scroll=null;pendingScroll=rememberedScroll[routeKey()];render()}
    private fun resetDraft(){drafts.remove(draftId);draftId=newLocalId();draftTitle="";draftPrompt="";draftFiles=emptyList();draftEffort=null;draftParentId=null;queueDraftSave(true)}

    private fun status(task:WorkTask):String=when{
        WorkCoordinator.isStopping(task.id)->tr("Останавливаю…","Stopping…")
        WorkCoordinator.activeTaskId()==task.id&&task.status==WorkStatus.DRAFT->tr("Запускаю…","Starting…")
        else->when(WorkHistoryState.from(task)){
            WorkHistoryState.DRAFT->tr("Не запущено","Not started")
            WorkHistoryState.PLANNING->if(WorkCoordinator.activeTaskId()==task.id)tr("Создаю план","Planning") else tr("Работа не подтверждена","No active run confirmed")
            WorkHistoryState.RUNNING->if(WorkCoordinator.activeTaskId()==task.id)tr("В работе","Working") else tr("Работа не подтверждена","No active run confirmed")
            WorkHistoryState.READY->tr("Готово","Done")
            WorkHistoryState.QUESTION->tr("Ждёт ответа","Awaiting reply")
            WorkHistoryState.PAUSED->tr("На паузе","Paused")
            WorkHistoryState.COMMAND_REJECTED->tr("Команда отклонена","Command rejected")
            WorkHistoryState.FAILED->tr("Не завершено","Incomplete")
            WorkHistoryState.STOPPED->tr("Остановлено","Stopped")
            WorkHistoryState.INTERRUPTED->tr("Прервано","Interrupted")
        }
    }
    private fun done(step:WorkStep)=step.status.name in setOf("DONE","COMPLETED","SKIPPED")
    private fun displayLocale()=java.util.Locale.forLanguageTag(if(SparkLocale.isEnglish(this))"en" else "ru")
    private fun date(time:Long)=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT,displayLocale()).format(Date(time))
    private fun displayTitle(task:WorkTask)=presentation[task.id]?.title?:task.title

    private fun manageTask(id:String){
        if(!ready||writing||importing)return
        val task=tasks.firstOrNull{it.id==id}?:return
        val pinned=presentation[id]?.pinned==true
        val actions=mutableListOf<Pair<String,()->Unit>>()
        if(workspaceInMenu()||page=="list")actions.add(tr("Вложения и файлы","Attachments and files") to {openFiles()})
        actions.add(tr("Переименовать","Rename") to {renameTask(id)})
        actions.add((if(pinned)tr("Открепить","Unpin") else tr("Закрепить","Pin")) to {changeTaskMetadata(id){repository.setWorkPinned(id,!pinned)}})
        actions.add(tr("Новый чат","New chat") to {requestNewTask()})
        actions.add(tr("Удалить чат","Delete chat") to {confirmDeleteTask(id)})
        sheet(displayTitle(task),tr("Задача","Task"),actions)
    }
    private fun renameTask(id:String){
        val task=tasks.firstOrNull{it.id==id}?:return
        var title=displayTitle(task)
        val dialog=android.app.Dialog(host).also(::rememberDialog)
        val panel=col().apply{background=card(colors.surface,24);setPadding(dp(16),dp(14),dp(16),dp(16))}
        panel.addView(label(tr("Название чата","Chat title"),17f,face=bold()),ww());gap(panel,8)
        val field=edit(title,tr("Название","Title"),false,120){title=it};panel.addView(field,ww());gap(panel,10)
        panel.addView(button(tr("Сохранить","Save"),true){
            val value=title.trim()
            if(value.isBlank()||value.any{it.isISOControl()||Character.getType(it)==Character.FORMAT.toInt()}){toast(tr("Введи обычное название","Enter a valid title"));return@button}
            dialog.dismiss();changeTaskMetadata(id){repository.renameWorkTask(id,value)}
        },ww());gap(panel,5)
        panel.addView(button(tr("Отмена","Cancel")){dialog.dismiss()},ww())
        dialog.setContentView(panel);dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show();dialog.window?.setLayout(minOf(resources.displayMetrics.widthPixels-dp(18),dp(550)),-2)
        field.requestFocus();field.setSelection(field.text.length)
    }
    private fun changeTaskMetadata(id:String,action:()->Boolean){
        if(writing||importing||tasks.none{it.id==id})return
        writing=true
        disk.execute{
            val result=runCatching{check(action());readHistory()}
            main{
                writing=false
                result.onSuccess{tasks=it.tasks;presentation=it.presentation;readError=historyWarning(it.unreadable);render()}
                    .onFailure{toast(tr("Не удалось изменить рабочий чат.","Could not update the Work chat."));refresh()}
            }
        }
    }
    private fun confirmDeleteTask(id:String){
        val chat=conversation(id)?:return
        if(chat.turns.any{WorkCoordinator.activeTaskId()==it.id||it.status in setOf(WorkStatus.PLANNING,WorkStatus.RUNNING)}){
            toast(tr("Сначала останови этот рабочий чат, затем удали его.","Stop this Work chat before deleting it."));return
        }
        sheet(tr("Удалить рабочий чат?","Delete Work chat?"),tr("Будут удалены переписка, локальные черновики и файлы, созданные в этом чате. Исходные документы и сохранённые на устройство копии останутся.","The conversation, local drafts and generated files in this chat will be deleted. Original documents and exported copies remain."),
            listOf(tr("Отмена","Cancel") to {},tr("Удалить","Delete") to {deleteTask(id)}))
    }
    private fun deleteTask(id:String){
        val chat=conversation(id)?:return
        if(writing||importing)return
        val memberIds=chat.turns.map{it.id}.toSet()
        writing=true
        if(continuationSend?.taskId in memberIds)continuationSend=null
        disk.execute{
            val result=runCatching{WorkCoordinator.deleteTask(applicationContext,id)}
            main{
                writing=false
                when(result.getOrNull()){
                    WorkDeleteResult.DELETED,WorkDeleteResult.CLEANUP_PENDING->{
                        memberIds.forEach{member->additionDrafts.remove(member);expandedWorkActivity.remove(member)
                            expandedHelperDetails.removeAll{it==member||it.startsWith("$member:")}}
                        tasks=tasks.filterNot{it.id in memberIds};presentation=presentation-memberIds
                        if(draftParentId in memberIds)resetDraft()
                        toast(if(result.getOrNull()==WorkDeleteResult.DELETED)tr("Рабочий чат удалён","Work chat deleted") else tr("Чат удалён из истории, часть локальных файлов ещё не очищена.","Chat removed from history. Some local files are still being cleaned up."))
                        if(page=="detail"&&selected in memberIds)leaveWork(history=true) else{render();refresh()}
                    }
                    WorkDeleteResult.BLOCKED_ACTIVE->toast(tr("Сначала останови этот рабочий чат.","Stop this Work chat first."))
                    WorkDeleteResult.NOT_FOUND->{toast(tr("Чат уже недоступен","Chat no longer available"));refresh()}
                    null->toast(tr("Не удалось удалить рабочий чат.","Could not delete the Work chat."))
                }
            }
        }
    }
    private fun renderList(){
        val (outer,body)=base(tr("История рабочих чатов","Work history"))
        targetFailure?.let{body.addView(label(it,14f,colors.muted),ww())}
        if(readError.isNotBlank())body.addView(label(readError,14f,colors.muted),ww())
        if(tasks.isEmpty()){
            gap(body,27);body.addView(label(tr("Пока нет рабочих чатов","No Work chats yet"),19f,face=serif).apply{gravity=Gravity.CENTER},ww())
            gap(body,7);body.addView(label(tr("Опиши задачу и при необходимости приложи документы.","Describe a task and attach documents if needed."),14f,colors.muted).apply{gravity=Gravity.CENTER},ww())
            gap(body,14);body.addView(button(tr("Новый чат","New chat"),true){requestNewTask()},ww())
        }else conversations().sortedWith(compareByDescending<WorkConversation>{presentation[it.id]?.pinned==true}
            .thenByDescending{it.latest.updatedAt}).forEach{chat->
            val task=chat.latest
            val item=col().apply{
                background=tap(Color.TRANSPARENT,12);setPadding(dp(6),dp(3),dp(4),dp(5))
                isFocusable=true;setOnClickListener{showTask(chat.id)}
                setOnLongClickListener{manageTask(task.id);true}
            }
            val titleRow=row()
            titleRow.addView(label((if(presentation[task.id]?.pinned==true)"⌑  " else "")+displayTitle(task),15f,face=sans).apply{
                maxLines=2;ellipsize=TextUtils.TruncateAt.END
            },lp(0,-2,1f))
            titleRow.addView(label("⋯",21f,colors.muted).apply{
                gravity=Gravity.CENTER;isFocusable=true;background=tap();contentDescription=tr("Действия с чатом ","Chat actions: ")+displayTitle(task)
                setOnClickListener{manageTask(task.id)}
            },lp(dp(48),dp(48)))
            item.addView(titleRow,ww())
            gap(item,2)
            item.addView(label(status(task),13f,colors.muted),ww());gap(item,4)
            val resultMeta=when{
                !task.autoOutputs->task.outputFormat.label
                task.artifacts.isNotEmpty()->tr("Файлы: ${task.artifacts.size}","Files: ${task.artifacts.size}")
                task.status==WorkStatus.COMPLETE->tr("Ответ","Response")
                else->""
            }
            item.addView(label(date(task.updatedAt)+resultMeta.takeIf{it.isNotBlank()}?.let{" · "+it}.orEmpty(),12f,colors.muted),ww())
            body.addView(item,ww());gap(body,4)
        }
        bottomNav(outer)
    }

    private fun edit(value:String,hint:String,multi:Boolean,max:Int,changed:(String)->Unit)=EditText(this).apply{
        setTextColor(colors.ink);setHintTextColor(colors.muted);textSize=16f;typeface=sans
        background=card(colors.soft,17);setPadding(dp(13),dp(11),dp(13),dp(11))
        inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            (if(multi)InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        if(multi){gravity=Gravity.TOP;minLines=4;maxLines=10}else{isSingleLine=true;minHeight=dp(49)}
        filters=arrayOf(InputFilter.LengthFilter(max));this.hint=hint;setText(value)
        addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){changed(s?.toString().orEmpty())}
            override fun afterTextChanged(s:Editable?){}
        })
    }

    private fun renderCompose(){
        val (outer,body)=base("Work")
        body.gravity=Gravity.CENTER
        val continued=draftParentId!=null||draftTitle.startsWith("Продолжение: ")
        body.addView(label(if(continued)tr("Продолжение задачи","Continue the task") else tr("Новая задача","New task"),23f,face=headingFace()).apply{
            gravity=Gravity.CENTER
            if(Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
        },ww());gap(body,8)
        val explanation=if(draftParentId!=null)tr("Тот же чат. Исходные документы не передаются автоматически.","Same chat. Original documents are not sent automatically.")
            else if(continued)tr("Предыдущий ответ приложен как документ. Его можно открыть или убрать.","Previous response is attached. You can view or remove it.")
            else tr("Опишите результат, который нужен.","Describe the result you need.")
        body.addView(label(explanation,14f,colors.muted).apply{gravity=Gravity.CENTER},ww())
        val composerArea=col()
        val panel=col().apply{background=SparkComposerDock.surface(this@WorkController,dark)}
        if(draftFiles.isNotEmpty()){
            // Keep the keyboard and conversation visible even with four documents.
            val fileStrip=android.widget.HorizontalScrollView(this).apply{
                isHorizontalScrollBarEnabled=false
                setPaddingRelative(dp(8),dp(5),dp(2),0)
                contentDescription=tr("Вложения к запросу","Request attachments")
            }
            val fileChips=row()
            draftFiles.forEach{file->
                val item=row().apply{background=card(colors.soft,14);setPadding(dp(8),0,0,0)}
                val names=col().apply{minimumHeight=dp(48);gravity=Gravity.CENTER_VERTICAL;isFocusable=true;setOnClickListener{previewText(if(draftParentId!=null&&file.name==WorkFollowupContext.DISPLAY_NAME)tr("Предыдущий ответ","Previous response") else file.name,file.text,if(file.name==WorkFollowupContext.DISPLAY_NAME)tr("Контекст новой задачи","New task context")+if(file.truncated)tr(" · сокращён до 16 000 символов"," · limited to 16,000 characters") else "" else documentPreviewNote(file))}}
                names.addView(label(if(draftParentId!=null&&file.name==WorkFollowupContext.DISPLAY_NAME)tr("Предыдущий ответ","Previous response") else file.name,13f,face=sans).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END},ww())
                names.addView(label(tr("${file.text.length} символов","${file.text.length} characters")+
                    if(file.original!=null)tr(" · исходник сохранён"," · original retained")else if(file.truncated)tr(" · часть текста"," · excerpt")else "",11f,colors.muted),ww())
                item.addView(names,lp(dp(144),-2));item.addView(label("×",21f,colors.muted).apply{
                    gravity=Gravity.CENTER;contentDescription=tr("Убрать ","Remove ")+file.name;background=tap();isFocusable=true
                    setOnClickListener{if(!importing&&!writing){draftFiles=draftFiles.filterNot{it.id==file.id};drafts[draftId]=draftFiles;queueDraftSave(true);renderCompose()}}
                },lp(dp(48),dp(48)))
                fileChips.addView(item,lp(-2,-2).apply{marginEnd=dp(6)})
            }
            fileStrip.addView(fileChips,ViewGroup.LayoutParams(-2,-2))
            panel.addView(fileStrip,ww())
        }
        val attach=composerAction(if(importing)"busy" else "plus",tr("Вложения и параметры","Attachments and controls")){openWorkComposerTools()}
            .apply{
                isEnabled=!writing&&!importing
                setOnLongClickListener{pickFile();true}
                tooltipText=tr("Вложения и параметры · удерживай для выбора файла","Attachments and controls · hold to choose a file")
            }
        val sendControl=composerAction(if(writing)"busy" else "send",tr("Отправить запрос","Send Work message")){submit()}
            .apply{stronger=draftPrompt.isNotBlank();isEnabled=!writing&&!importing}
        val field=SparkComposerDock.prepareEditor(edit(draftPrompt,tr("Описать задачу","Describe a task"),true,32_000){
            draftPrompt=it;sendControl.stronger=it.isNotBlank();queueDraftSave()
        },6).apply{
            isEnabled=!writing&&!importing;contentDescription=tr("Сообщение Work","Work message")
            setSelection(text.length);textSize=15f
        }
        // Reasoning remains in the Add menu. No second permanent toolbar;
        // the picker is also opened if the saved effort becomes unavailable.
        panel.addView(SparkComposerDock(this,field,attach,trailing=sendControl),ww())
        composerArea.addView(panel,ww())
        if(importing||writing){
            gap(composerArea,3)
            composerArea.addView(label(if(importing)tr("Читаю документ…","Reading document…") else tr("Сохраняю запрос…","Saving message…"),12f,colors.muted),ww())
        }
        outer.addView(composerArea,ww().apply{setMargins(dp(10),0,dp(10),dp(6))})
        bottomNav(outer)
    }

    private fun openWorkComposerTools(){
        if(!isVisible||!ready||page!="compose"||writing||importing)return
        val apiHost=runCatching{URI(settings.baseUrl).host}.getOrNull().orEmpty()
            .ifBlank{tr("выбранный API","selected API")}
        val detail=tr("На ","Sent to ")+apiHost+
            tr(" отправляются сообщение и выбранные файлы. Другие чаты и память не передаются.",
                ": your message and selected files. Other chats and memory are not sent.")
        val effort=selectedWorkEffort()
        val effortLabel=when{
            workEffortChoices().none{it.id==effort}->tr("Уточнить","Choose")
            effort.isBlank()->tr("Авто","Auto")
            else->SparkLocale.reasoningLabel(this,effort,ReasoningProfiles.label(effort))
        }
        sheet(tr("Вложения и параметры","Attachments and controls"),detail,listOf(
            tr("Прикрепить документ","Attach document") to {pickFile()},
            (tr("Уровень рассуждений","Reasoning level")+" · "+effortLabel) to {chooseWorkEffort()}
        ))
    }

    private fun pickFile(){
        if(!isVisible||!ready||page!="compose"||documentImportDraft!=null)return
        if(importing||writing||draftFiles.size>=4){toast(tr("До четырёх документов","Up to four documents"));return}
        if(draftFiles.sumOf{it.text.length}>=120_000){toast(tr("Лимит предпросмотра старых вложений исчерпан. Убери одно из них.","Older attachments fill the preview limit. Remove one of them."));return}
        documentImportDraft=draftId
        queueDraftSave(true)
        try{startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="*/*"},IMPORT)}
        catch(_:Exception){documentImportDraft=null;toast(tr("Не нашла приложение для выбора файла","No file picker available"))}
    }
    @Deprecated("Compatibility with Framework document picker")
    fun activityResult(requestCode:Int,resultCode:Int,data:Intent?):Boolean{
        if(requestCode !in setOf(IMPORT,EXPORT,CODING_EXPORT,CODING_IMPORT))return false
        // Always release the gate on a returned export, including document
        // providers that return RESULT_OK with a missing data URI.
        if(requestCode==CODING_IMPORT){
            val target=codingImport;codingImport=null
            if(resultCode==Activity.RESULT_OK){
                val uri=data?.data
                if(target!=null&&uri?.scheme=="content"){
                    if(ready)importCodingFile(target,uri) else pendingCodingImport=target to uri
                }else toast(tr("Файл не получен","No file selected"))
            }
        }else if(requestCode==CODING_EXPORT){
            val target=codingExport;codingExport=null
            if(resultCode==Activity.RESULT_OK){
                val uri=data?.data
                if(target!=null&&uri?.scheme=="content"){
                    if(ready)saveCodingFile(target,uri) else pendingCodingExport=target to uri
                }else toast(tr("Место сохранения не получено","No save location received"))
            }
        }else if(requestCode==EXPORT){
            val taskId=exportTask;val artifactId=exportArtifact
            exportTask=null;exportArtifact=null
            if(resultCode==Activity.RESULT_OK){
                val uri=data?.data
                if(taskId!=null&&artifactId!=null&&uri!=null)saveArtifact(taskId,artifactId,uri)
                else toast(tr("Не получено место сохранения. Попробуй ещё раз.","No save location received. Try again."))
            }
        }else if(requestCode==IMPORT){
            val owner=documentImportDraft;documentImportDraft=null
            if(resultCode==Activity.RESULT_OK){
                val uri=data?.data
                if(owner!=null&&uri?.scheme=="content")importDocument(owner,uri)
                else toast(tr("Черновик или файл недоступен. Выбери документ заново.","The draft or file is unavailable. Select the document again."))
            }
        }
        return true
    }

    private fun importDocument(owner:String,uri:Uri){
        if(!validLocalId(owner)||uri.scheme!="content")return
        if(!ready){if(pendingFile==null)pendingFile=owner to uri;return}
        if(!WorkHostPolicy.acceptsDocument(owner,draftId,page)){toast(tr("Черновик изменился. Выбери документ заново.","The draft changed. Select the document again."));return}
        if(importing||writing||draftFiles.size>=4)return
        val remaining=(120_000-draftFiles.sumOf{it.text.length}).coerceAtMost(WorkInputCodec.MAX_NEW_PREVIEW_CHARS)
        if(remaining<=0){toast(tr("Лимит предпросмотра старых вложений исчерпан.","Older attachments fill the preview limit."));return}
        importing=true;renderCompose()
        disk.execute{
            val result=runCatching{repository.importWorkInput(owner,uri,remaining,importer)}
            val appRepository=repository
            // Unlike a normal UI callback, a rejected/destroyed host must
            // explicitly release its uncommitted source ownership.
            ui.post{
                if(destroyed||isFinishing||synchronized(composeDraftLock){activeComposeOwner!=composeOwner}){
                    result.getOrNull()?.let{value->WorkSourceLifecycle.cleanupAsync{appRepository.discardWorkOriginal(value.id)}}
                    return@post
                }
                importing=false
                result.onSuccess{value->
                    if(!WorkHostPolicy.acceptsDocument(owner,draftId,page)){
                        WorkSourceLifecycle.cleanupAsync{appRepository.discardWorkOriginal(value.id)}
                        toast(tr("Черновик изменился. Документ не добавлен; выбери его заново.","The draft changed. The document was not attached; select it again."))
                        return@onSuccess
                    }
                    draftFiles=draftFiles+value;drafts[owner]=draftFiles;queueDraftSave(true)
                    if(value.truncated)toast(tr("Исходник сохранён. Предпросмотр содержит часть текста.","Original retained. The preview contains only part of the text."))
                }.onFailure{toast(localFailureToast(it.message,tr("Не удалось прочитать документ","Could not read the document")))}
                if(page=="compose")renderCompose()
            }
        }
    }

    private fun canLaunch():Boolean{
        if(!isVisible||!resumed||!ready||writing||importing)return false
        if(WorkCoordinator.isActive()){queueDraftSave(true);toast(tr("Выполняется другая рабочая задача. Черновик сохранён.","Another Work task is running. Your draft is saved."));return false}
        if(WorkExecutionLease.isEditorBusy()){queueDraftSave(true);toast(tr("Выполняется запрос редактора. Рабочий черновик сохранён.","The editor is running a request. Your Work draft is saved."));return false}
        if(ArenaActivity.hasActiveComparison()){
            queueDraftSave(true);toast(tr("Выполняется сравнение на Арене. Рабочий черновик сохранён.","Arena comparison is running. Your Work draft is saved."));return false
        }
        return true
    }
    /** Send itself authorizes this configured API request and its bounded
     * task calls; no routine launch modal, no automatic dispatch later. */
    private fun submit(){
        if(!resumed||!canLaunch())return
        val prompt=draftPrompt.trim()
        if(prompt.isBlank()){toast(tr("Опиши, что нужно сделать","Describe what to do"));return}
        if(!hasKey||settings.model.isBlank()){toast(tr("Подключи API и выбери модель в настройках Spark","Connect an API and select a model in Spark settings"));return}
        val effort=selectedWorkEffort()
        if(workEffortChoices().none{it.id==effort}){
            toast(tr("Выбранный уровень не подтверждён. Выбери доступный уровень.","The selected level is unavailable. Choose an available level."))
            chooseWorkEffort();return
        }
        val frozen=settings.copy(reasoning=effort)
        val frozenHelperEfforts=workEffortChoices().filter{it.source!=ReasoningSource.EXPERIMENTAL}.map{it.id}
        val files=draftFiles.toList()
        val sourceOwner=draftId
        val parent=draftParentId
        if(files.any{it.name==WorkFollowupContext.DISPLAY_NAME&&it.original==null}&&parent!=null&&
            tasks.singleOrNull{it.id==parent}?.let(::sameProviderModel)!=true){
            toast(tr("Убери предыдущий ответ или верни исходные модель и API.",
                "Remove the previous response or return to its original model and API."));return
        }
        val title=draftTitle.trim().ifBlank{prompt.replace(Regex("""\s+""")," ").take(80)}
        writing=true;renderCompose()
        disk.execute{
            val result=runCatching{repository.createWorkTask(title=title,prompt=prompt,files=files,
                baseUrl=frozen.baseUrl,model=frozen.model,reasoning=frozen.reasoning,temperature=frozen.temperature,
                autoOutputs=true,parallelHelper=false,webSearchProvider=frozen.webSearchProvider,
                helperAvailableEfforts=frozenHelperEfforts,continueFromTaskId=parent,teamMode=true,sourceDraftId=sourceOwner)}
            main{
                writing=false
                result.onSuccess{task->
                    parent?.let{clearSentFollowup(it,prompt)}
                    parent?.let{presentation[it]}?.let{presentation=presentation+(task.id to it)}
                    resetDraft();tasks=listOf(task)+tasks;showTask(task.id)
                    // Explicit visible Send, exact saved task. If the person left,
                    // retain DRAFT; never silently start a paid request from background.
                    if(resumed&&canLaunch()){
                        if(!WorkCoordinator.start(this,task.id))toast(tr("Задача сохранена. Не удалось запустить; открой её и повтори запуск.","Task saved. Could not start; reopen it and tap Start."))
                    }
                    refresh()
                }.onFailure{toast(localFailureToast(it.message,tr("Не удалось сохранить задачу","Could not save the task")));renderCompose()}
            }
        }
    }
    /** Use the runner's authoritative eligibility rule for a validated durable task. */
    private fun canFinishLocally(task:WorkTask)=WorkRunner.canFinishLocally(task)
    private fun canResume(task:WorkTask)=WorkRunner.canResume(task)

    /** Continue/Start/Finish button is the explicit authorization for the
     * immutable task's remaining bounded work, including local-only completion. */
    private fun resumeTask(task:WorkTask){
        if(pendingAddendum(task.id)!=null){refresh();toast(tr("Сначала сохраняю дополнение","Saving the clarification first"));return}
        if(!resumed||!canLaunch()||!canResume(task))return
        if(!WorkCoordinator.start(this,task.id))toast(tr("Не удалось запустить задачу. Проверь подключение.","Could not start. Check your connection."))
        refresh()
    }

    private fun clearSentFollowup(id:String,text:String){
        // A staged clarification that completed just before cancellation
        // remains recoverable until that exact text has been durably sent.
        pendingAddendum(id)?.takeIf{it.text==text}?.let{
            pendingPrefs().edit().remove(id).commit()
        }
        changeAddition(id,"")
        additionPrefs().edit().remove(id+":context").apply()
    }

    /** New-message Send does not carry an exhausted task's authorization.
     * Continuing the old task is a separate, visible action and uses the same
     * source provider/model. The workspace itself remains the same. */
    private fun sendFollowup(task:WorkTask,continueExhausted:Boolean=false){
        if(!resumed||page!="detail"||selected!=task.id||!canFollowup(task)||writing||importing)return
        if(continueExhausted&&!workExhaustedCodingTask(task))return
        if(draftParentId==task.id){
            if(continueExhausted){toast(tr("Закрой черновик с вложениями перед продолжением старой задачи.","Close the attachment draft before continuing the old task."));return}
            prepareFollowup(task,additionText(task.id));return
        }
        val typed=additionText(task.id).trim()
        val prompt=if(continueExhausted&&typed.isBlank())tr("Продолжи незавершённое поручение.","Continue the unfinished task.")else typed
        if(prompt.isBlank()||prompt.length>4000||!canLaunch())return
        if(!hasKey||settings.model.isBlank()){toast(tr("Подключи API и выбери модель","Connect an API and select a model"));return}
        if(continueExhausted&&(settings.baseUrl!=task.baseUrl||settings.model!=task.model)){
            toast(tr("Для продолжения выбери прежнюю модель и API. Или отправь новую задачу.","Choose the original model and API to continue, or send a new task."));return
        }
        val sourceChoice=if(continueExhausted)WorkFollowupContext.SourceSelection.None else WorkFollowupContext.sourceSelection(task,prompt)
        val sources=when(sourceChoice){
            WorkFollowupContext.SourceSelection.None->emptyList()
            WorkFollowupContext.SourceSelection.Ambiguous->{
                toast(tr("Уточни, какой исходник использовать, или прикрепи его в продолжении.","Specify the original source or attach it to the follow-up."))
                prepareFollowup(task,prompt);return
            }
            is WorkFollowupContext.SourceSelection.Selected->{
                if(settings.baseUrl.trimEnd('/')!=task.baseUrl.trimEnd('/')||settings.model!=task.model){
                    toast(tr("Для другого API или модели прикрепи исходник заново.","For a different API or model, attach the original again."))
                    prepareFollowup(task,prompt);return
                }
                sourceChoice.files
            }
        }
        val effort=settings.reasoning.let{if(it=="default")"" else it}
        if(workEffortChoices().none{it.id==effort}){
            if(continueExhausted){toast(tr("Выбери доступный уровень рассуждений в настройках.","Choose an available reasoning level in Settings."));return}
            prepareFollowup(task,prompt);return
        }
        val frozen=settings.copy(reasoning=effort)
        val helperEfforts=workEffortChoices().filter{it.source!=ReasoningSource.EXPERIMENTAL}.map{it.id}
        val material=if(continueExhausted)null else WorkFollowupContext.material(task)?.takeIf{includePrevious(task)}
        val files=sources+listOfNotNull(material?.takeIf{sources.size<WorkspaceRepository.MAX_INPUTS})
        if(material!=null&&sources.size>=WorkspaceRepository.MAX_INPUTS)
            toast(tr("Выбраны четыре исходника. Предыдущий ответ не добавлен.","Four original sources selected. Previous response was not attached."))
        val title=displayTitle(task)
        writing=true;updateDetailComposer(task,pendingAddendum(task.id))
        disk.execute{
            val result=runCatching{repository.createWorkTask(title=title,prompt=prompt,files=files,
                baseUrl=frozen.baseUrl,model=frozen.model,reasoning=frozen.reasoning,temperature=frozen.temperature,
                autoOutputs=true,webSearchProvider=frozen.webSearchProvider,helperAvailableEfforts=helperEfforts,
                continueFromTaskId=task.id,teamMode=true,continueExhausted=continueExhausted)}
            main{
                writing=false
                result.onSuccess{next->
                    val stillHere=page=="detail"&&selected==task.id
                    clearSentFollowup(task.id,prompt)
                    presentation[task.id]?.let{presentation=presentation+(next.id to it)}
                    tasks=listOf(next)+tasks
                    if(stillHere)showTask(next.id)
                    if(stillHere&&resumed&&canLaunch()){
                        if(!WorkCoordinator.start(this,next.id))toast(tr("Сообщение сохранено. Нажми «Запустить».","Message saved. Tap Start."))
                    }
                    refresh()
                }.onFailure{toast(localFailureToast(it.message,tr("Не удалось сохранить продолжение","Could not save the follow-up")));render();refresh()}
            }
        }
    }

    private fun stepStatus(step:WorkStep):String=when(step.status.name){
        "PENDING"->tr("Ожидает","Waiting");"RUNNING"->tr("Выполняется","Running");"DONE","COMPLETED"->tr("Готово","Done");"FAILED"->tr("Ошибка","Error");"STOPPED"->tr("Остановлен","Stopped");"INTERRUPTED"->tr("Прерван","Interrupted");"SKIPPED"->tr("Пропущен","Skipped");else->step.status.name
    }
    private fun toolTitle(tool:WorkTool)=when(tool){
        WorkTool.READ_DOCUMENT->tr("Чтение документа","Reading document");WorkTool.COMPOSE->tr("Подготовка","Preparing");WorkTool.REVIEW->tr("Проверка","Checking");WorkTool.SAVE_ARTIFACT->tr("Сохранение файла","Saving file");WorkTool.CALCULATE->tr("Калькулятор Rust","Rust calculator")
    }
    private fun userBubble(body:LinearLayout,text:String,meta:String?=null,files:List<WorkInput> = emptyList()){
        val line=row().apply{gravity=Gravity.END}
        val maxText=minOf(dp(510),(resources.displayMetrics.widthPixels*.80f).toInt()-dp(25)).coerceAtLeast(dp(96))
        val bubble=col().apply{background=card(colors.soft,21);setPadding(dp(14),dp(10),dp(14),dp(10))}
        if(meta!=null){bubble.addView(label(meta,11f,colors.muted).apply{maxWidth=maxText},lp(-2,-2));gap(bubble,3)}
        bubble.addView(label(text,16f).apply{maxWidth=maxText;setLineSpacing(dp(2).toFloat(),1.20f);setTextIsSelectable(true)},lp(-2,-2))
        files.forEach{file->
            gap(bubble,7)
            bubble.addView(label(tr("Документ · ","Document · ")+file.name,13f,colors.ink,bold()).apply{
                minHeight=dp(48);maxWidth=maxText;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(9),dp(5),dp(9),dp(5));background=tap(colors.surface,12)
                isFocusable=true;setOnClickListener{previewText(file.name,file.text,documentPreviewNote(file))}
            },lp(-2,-2))
        }
        line.addView(bubble,lp(-2,-2));body.addView(line,ww());gap(body,16)
    }

    private fun renderDetail(task:WorkTask){
        detailResultEpoch++
        val body:LinearLayout
        if(detailLayoutTask==task.id&&detailBody?.isAttachedToWindow==true){
            body=detailBody!!;body.removeAllViews()
        }else{
            val (outer,fresh)=base(displayTitle(task),manageId=task.id)
            body=fresh;detailBody=fresh;detailLayoutTask=task.id
            val footer=col()
            detailFooter=footer
            val hint=label("",12f,colors.muted).apply{setPadding(dp(7),dp(2),dp(7),dp(3))};detailHint=hint;footer.addView(hint,ww())
            val recovery=row();detailRecovery=recovery;footer.addView(recovery,ww())
            val editor=SparkComposerDock.prepareEditor(edit(additionText(task.id),tr("Сообщение…","Message…"),true,4000){
                changeAddition(task.id,it)
            },5).apply{
                setSelection(text.length);textSize=15f;contentDescription=tr("Сообщение Work","Work message")
            }
            val context=row();detailContext=context
            detailEditor=editor
            val actions=row();detailActions=actions
            footer.addView(SparkComposerDock(this,editor,leading=context,trailing=actions).apply{
                background=SparkComposerDock.surface(this@WorkController,dark)
            },ww())
            outer.addView(footer,ww().apply{setMargins(dp(10),0,dp(10),dp(6))})
            bottomNav(outer)
        }

        detailFolderControl?.visibility=if(workspaceInMenu())View.GONE else View.VISIBLE
        detailTitleControl?.text=displayTitle(task)
        activeWorkTrail=null;activeWorkTrailTask=null;activeWorkTrailSteps=emptyList()
        val turns=conversation(task.id)?.turns?:listOf(task)
        val shown=(revealedTurns[task.conversationId]?:4).coerceIn(1,turns.size)
        if(shown<turns.size){
            body.addView(label(tr("Показать предыдущие сообщения · ","Show earlier messages · ")+(turns.size-shown),13f,colors.muted,bold()).apply{
                minimumHeight=dp(48);gravity=Gravity.CENTER;background=tap();isFocusable=true
                setOnClickListener{revealedTurns[task.conversationId]=(shown+4).coerceAtMost(turns.size)
                    // This is a local read action; never start a model request.
                    renderDetail(task);scroll?.post{scroll?.scrollTo(0,0)}}
            },ww());gap(body,6)
        }
        turns.takeLast(shown).forEachIndexed{index,turn->
            if(index>0)gap(body,16)
            renderTurn(body,turn,turn.id==task.id)
        }
        updateDetailComposer(task,pendingAddendum(task.id))
    }

    private fun renderTurn(body:LinearLayout,task:WorkTask,latest:Boolean){
        userBubble(body,task.prompt,files=task.files)
        task.addenda.forEachIndexed{i,addition->
            // Applied additions are conversation messages, not accounting rows.
            userBubble(body,addition.text,if(i<task.appliedAddenda)null else tr("Ещё не учтено","Not yet applied"))
        }
        val staged=pendingAddendum(task.id)
        if(staged!=null){
            val activeOrStopping=WorkCoordinator.activeTaskId()==task.id||task.status in setOf(WorkStatus.PLANNING,WorkStatus.RUNNING)
            userBubble(body,staged.text,if(activeOrStopping)
                tr("Ожидает остановки","Waiting for stop") else tr("Не отправлено","Not sent"))
            if(latest&&workCanHaveSuccessor(task))body.addView(button(tr("Вернуть в поле ввода","Move to composer")){
                if(additionText(task.id).isBlank()||additionText(task.id)==staged.text){
                    changeAddition(task.id,staged.text);detailEditor?.setText(staged.text)
                }else toast(tr("Сначала сохрани текущий черновик","Save your current draft first"))
            },lp(-2,-2))
            else if(latest&&!activeOrStopping)
                body.addView(button(tr("Вернуть в поле ввода","Move to composer")){restoreStagedDraft(task,staged)},lp(-2,-2))
        }

        val question=task.openQuestion
        val olderQuestion=task.error?.takeIf{question==null&&task.clarification==null&&it.startsWith("Нужно уточнить:")}
        val failure=task.error?.takeIf{it.isNotBlank()&&question==null&&!it.startsWith("Нужно уточнить:")}
        val active=WorkCoordinator.activeTaskId()==task.id
        val state=WorkTurnPresentation.state(task.status,active,active&&WorkCoordinator.isStopping(task.id),
            question!=null||olderQuestion!=null,failure)
        if(question!=null)renderQuestion(body,task,question,latest,staged!=null)
        else olderQuestion?.let{renderWorkAnswer(body,it.removePrefix("Нужно уточнить:").trim())}
        // During a run keep one small real status in view. For a settled turn
        // prefer readable content/files and expose the underlying journal once.
        if(active)renderWorkProgress(body,task,latest,state,failure)
        // Show actual delegated work on the latest turn, not fabricated
        // progress animations. Earlier agents remain in the actions sheet.
        if(latest&&(workHelperPresence(task)!=null||workTeamPresence(task).isNotEmpty()))
            renderHelperPresence(body,task)
        if(task.status in setOf(WorkStatus.COMPLETE,WorkStatus.STOPPED,WorkStatus.INTERRUPTED,WorkStatus.FAILED)){
            val answer=WorkFollowupContext.visibleAnswer(task)
            if(answer.isNotBlank()){
                val notApplied=task.appliedAddenda<task.addenda.size
                if(task.status!=WorkStatus.COMPLETE||notApplied){
                    val draftNote=if(notApplied)tr("Черновик без последних дополнений","Draft without latest additions")
                        else tr("Черновик ответа","Draft response")
                    body.addView(label(draftNote,12f,colors.muted),ww());gap(body,4)
                }
                renderWorkAnswer(body,answer)
            }
        }
        renderWorkResults(body,task)
        if(latest)renderLatestWorkTools(body,task)
        if(!active)renderWorkProgress(body,task,latest,state,failure)
    }

    /** The reply shows durable, local deliverables, not model prose naming files.
     * Documents and code use the same compact row; save is a separate 48dp target. */
    private fun outputFileRow(name:String,note:String,extension:String,open:(()->Unit)?,save:(()->Unit)?,displayName:String=name):LinearLayout {
        val item=row().apply{
            minimumHeight=dp(64);setPadding(dp(8),dp(4),dp(4),dp(4))
            background=card(colors.surface,17,colors.line)
        }
        val opener=row().apply{
            minimumHeight=dp(48);setPadding(dp(2),dp(3),dp(2),dp(3))
            if(open!=null){background=tap(Color.TRANSPARENT,10);isFocusable=true;contentDescription=tr("Открыть $name","Open $name")+". "+note;setOnClickListener{open()}}
        }
        opener.addView(object:View(this){
            private val pen=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{
                color=colors.muted;style=android.graphics.Paint.Style.STROKE;strokeWidth=1.5f
                strokeCap=android.graphics.Paint.Cap.ROUND;strokeJoin=android.graphics.Paint.Join.ROUND
            }
            init{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO;background=card(colors.soft,10)}
            override fun onDraw(canvas:android.graphics.Canvas){
                super.onDraw(canvas);canvas.save();canvas.translate(width/2f,height/2f);canvas.scale(dp(20)/20f,dp(20)/20f)
                val outline=android.graphics.Path().apply{moveTo(-6f,-9f);lineTo(2f,-9f);lineTo(7f,-4f);lineTo(7f,9f);lineTo(-6f,9f);close()}
                canvas.drawPath(outline,pen);canvas.drawLine(1.7f,-8.5f,1.7f,-4f,pen);canvas.drawLine(1.7f,-4f,6.6f,-4f,pen)
                canvas.drawLine(-3f,1f,4f,1f,pen);canvas.drawLine(-3f,4.5f,3f,4.5f,pen);canvas.restore()
            }
        },lp(dp(36),dp(38)))
        opener.addView(View(this),lp(dp(10),1))
        val names=col()
        names.addView(label(displayName,14f,colors.ink,bold()).apply{
            maxLines=2;ellipsize=TextUtils.TruncateAt.END;setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE)
        },ww())
        val kind=extension.takeIf{it.matches(Regex("[A-Za-z0-9]{1,8}"))}?.uppercase(java.util.Locale.ROOT).orEmpty()
        val metadata=listOf(kind,note).filter{it.isNotBlank()}.joinToString(" · ")
        gap(names,2);names.addView(label(metadata,12f,colors.muted),ww())
        opener.addView(names,lp(0,-2,1f))
        item.addView(opener,lp(0,-2,1f))
        if(save!=null)item.addView(object:View(this){
            private val pen=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{
                color=colors.muted;style=android.graphics.Paint.Style.STROKE;strokeWidth=1.4f
                strokeCap=android.graphics.Paint.Cap.ROUND;strokeJoin=android.graphics.Paint.Join.ROUND
            }
            init{
                contentDescription=tr("Сохранить копию $name","Save a copy of $name");isFocusable=true;background=tap()
                setOnClickListener{save()}
            }
            override fun onDraw(canvas:android.graphics.Canvas){
                super.onDraw(canvas);canvas.save();canvas.translate(width/2f,height/2f)
                val k=dp(18)/20f;canvas.scale(k,k)
                canvas.drawLine(0f,-9f,0f,2f,pen);canvas.drawLine(-4f,-2f,0f,2f,pen);canvas.drawLine(0f,2f,4f,-2f,pen)
                canvas.drawLine(-8f,6f,8f,6f,pen);canvas.restore()
            }
        },lp(dp(48),dp(48)))
        return item
    }

    private fun renderWorkResults(body:LinearLayout,task:WorkTask){
        val epoch=detailResultEpoch
        val expectedFiles=if(task.codingMode)WorkResultProjection.files(task.codingReceipts) else emptyList()
        if(task.artifacts.isEmpty()&&expectedFiles.isEmpty()){
            if(task.codingMode&&task.codingReceipts.any{it.tool in setOf("file_write","file_patch","files_create")})
                body.addView(label(tr("Нет подтверждённых новых файлов","No verified new files"),12f,colors.muted),ww())
            return
        }
        val host=col().apply{
            setPadding(0,dp(6),0,0)
            addView(label(tr("Проверяю файлы…","Checking files…"),12f,colors.muted),ww())
        }
        body.addView(host,ww())
        // A historical write alone cannot authorize export or preview of changed bytes.
        disk.execute{
            val availableArtifacts=task.artifacts.associateWith{artifact->
                runCatching{repository.openArtifact(task.id,artifact.id)?.use{true}?:false}.getOrDefault(false)
            }
            val previewable=hashSetOf<String>()
            val verified=if(expectedFiles.isEmpty())emptyList() else runCatching{
                val workspace=checkedCodingWorkspace(task.id,task.conversationId)
                WorkResultProjection.verify(expectedFiles){path->
                    workspace.readBytes(path).also{bytes->
                        if(isCodingWebFile(path)&&InlineWidgetMarkup.supported(bytes.toString(Charsets.UTF_8)))
                            previewable.add(path)
                    }
                }
            }.getOrElse{expectedFiles.map{WorkResultProjection.FileResult(it,WorkResultProjection.FileState.UNAVAILABLE)}}
            main{
                // A newer rendering may have detached this host, even for
                // the same conversation. Never inject results into another chat.
                if(page!="detail"||detailResultEpoch!=epoch||!host.isAttachedToWindow||
                    selected!=task.id&&conversation(selected)?.id!=task.conversationId)return@main
                val viewport=scroll
                val offset=viewport?.scrollY?:0
                val following=selected==task.id&&viewport!=null&&
                    (viewport.getChildAt(0)?.height?:0)-viewport.height-offset<dp(70)
                host.removeAllViews()
                task.artifacts.forEach{artifact->
                    val available=availableArtifacts[artifact]==true
                    val note=if(available)size(artifact.sizeBytes) else tr("Файл недоступен","File unavailable")
                    host.addView(outputFileRow(artifact.name,note,artifact.format.extension,
                        if(available){{openArtifact(task,artifact)}} else null,
                        if(available){{export(task,artifact)}} else null),ww().apply{topMargin=dp(7)})
                }
                WorkTurnPresentation.prioritizeFiles(verified,previewable).forEach{result->
                    val file=result.receipt
                    val target=CodingFileTarget(task.id,task.conversationId,file.path,file.sha256)
                    val matched=result.state==WorkResultProjection.FileState.MATCH
                    val preview=matched&&file.path in previewable
                    val note=when(result.state){
                        WorkResultProjection.FileState.MATCH->size(file.sizeBytes.toLong())+
                            (if(preview)tr(" · Предпросмотр"," · Preview") else "")
                        WorkResultProjection.FileState.CHANGED->tr("Версия изменилась","Version changed")
                        WorkResultProjection.FileState.UNAVAILABLE->tr("Файл недоступен","File unavailable")
                    }
                    val open:(()->Unit)?=when {
                        preview->{ {previewCodingWeb(task,target,sourceFallback=true)} }
                        matched->{ {openCodingSource(task,file.path,file.sha256)} }
                        result.state==WorkResultProjection.FileState.CHANGED->{ {openFiles()} }
                        else->null
                    }
                    host.addView(outputFileRow(file.path,note,file.path.substringAfterLast('.',""),
                        open,if(matched){{exportCodingFile(target)}} else null),ww().apply{topMargin=dp(7)})
                }
                if(following&&viewport!=null)viewport.post{
                    if(detailResultEpoch==epoch&&host.isAttachedToWindow&&scroll===viewport&&viewport.scrollY==offset&&selected==task.id)
                        viewport.scrollTo(0,((viewport.getChildAt(0)?.height?:0)-viewport.height).coerceAtLeast(0))
                }
            }
        }
    }

    private fun renderLatestWorkTools(body:LinearLayout,task:WorkTask){
        val terminal=task.codingReceipts.lastOrNull{it.tool=="terminal"}?:return
        val title=tr("Консоль","Console")
        val item=row().apply{
            minimumHeight=dp(48);background=tap(Color.TRANSPARENT,12);isFocusable=true
            setPadding(dp(4),dp(2),dp(4),dp(2))
            contentDescription=title+". "+receiptState(terminal)+tr(". Открыть вывод",". Open output")
            setOnClickListener{
                val panel=codingDialog(title)
                renderCodingReceipt(panel.body,terminal)
                showCodingPanel(panel)
            }
        }
        item.addView(label(">_",14f,colors.muted,SparkTypography.mono(this)).apply{
            gravity=Gravity.CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },lp(dp(30),dp(32)))
        item.addView(label(title+" · "+receiptState(terminal),13f,colors.muted).apply{
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },lp(0,-2,1f))
        item.addView(label("›",20f,colors.muted).apply{
            gravity=Gravity.CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },lp(dp(22),dp(32)))
        body.addView(item,ww())
    }

    private fun isCodingWebFile(path:String)=
        path.endsWith(".html",true)||path.endsWith(".htm",true)||path.endsWith(".svg",true)

    private fun renderCodingSources(body:LinearLayout,sources:List<WebSource>){
        val verified=validatedWebSources(sources)
        verified.forEachIndexed{i,source->
            val domain=runCatching{URI(source.url).host.orEmpty()}.getOrDefault("")
            body.addView(codingAction("${i+1}. ${source.title}",domain){
                val checked=validatedWebSources(listOf(source)).firstOrNull()?:return@codingAction
                val uri=Uri.parse(checked.url)
                if(!uri.scheme.equals("https",ignoreCase=true)||uri.host.isNullOrBlank())return@codingAction
                try{startActivity(Intent(Intent.ACTION_VIEW,uri).addCategory(Intent.CATEGORY_BROWSABLE))}
                catch(_:Exception){toast(tr("Не удалось открыть браузер","Could not open browser"))}
            },ww())
        }
    }

    private fun renderQuestion(body:LinearLayout,task:WorkTask,question:WorkQuestion,latest:Boolean,staged:Boolean){
        renderWorkAnswer(body,question.question)
        if(!latest||staged||writing||continuationSend!=null||WorkCoordinator.activeTaskId()==task.id||
            task.modelCalls>=WorkRunner.modelCallLimit(task)||
            task.addenda.size>=8||task.addenda.sumOf{it.text.length}>=16_000)return
        val left=16_000-task.addenda.sumOf{it.text.length}
        question.options.filter{it.length<=left}.forEach { option ->
            val choice=codingAction(option,""){answerWorkChoice(task,question,option)}.apply{
                background=tap(colors.soft,10)
            }
            body.addView(choice,ww());gap(body,3)
        }
        // The ordinary composer remains the alternative to any offered choice.
        if(question.options.isNotEmpty())gap(body,5)
    }

    private fun answerWorkChoice(task:WorkTask,question:WorkQuestion,option:String){
        if(!resumed||page!="detail"||selected!=task.id||writing||continuationSend!=null||
            pendingAddendum(task.id)!=null||WorkCoordinator.activeTaskId()==task.id||
            task.openQuestion?.id!=question.id)return
        if(additionText(task.id).isNotBlank()){
            toast(tr("Сначала отправь или очисти свой ответ","Send or clear your draft first"));return
        }
        writing=true
        render()
        disk.execute{
            val result=runCatching{repository.answerWorkQuestion(task.id,task.revision,question.id,option)}
            main{
                writing=false
                val saved=result.getOrNull()
                if(saved==null)toast(tr("Вопрос изменился. Открой актуальный вариант.","The question changed. Choose from the current options."))
                else{
                    tasks=tasks.map{if(it.id==task.id)saved else it}
                    // This tap is the explicit Send; read/recovery cannot start an API call.
                    if(resumed&&page=="detail"&&selected==saved.id&&canResume(saved)&&canLaunch()){
                        if(!WorkCoordinator.start(this,saved.id))toast(tr("Ответ сохранён. Нажми «Продолжить».","Answer saved. Tap Continue."))
                    }
                }
                render();refresh()
            }
        }
    }

    private fun helperGlyph():View=object:View(this){
        private val ink=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=colors.ink}
        init{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
        override fun onDraw(canvas:android.graphics.Canvas){
            super.onDraw(canvas)
            canvas.save();canvas.translate(width/2f,height/2f)
            val scale=minOf(width,height)/28f
            canvas.scale(scale,scale);SparkIconGlyphs.draw(canvas,"model",ink);canvas.restore()
        }
    }

    private fun renderHelperTimeline(detail:LinearLayout,timeline:List<WorkHelperTimelineEntry>){
        if(timeline.isEmpty())return
        detail.addView(label(tr("Действия","Actions"),11f,colors.muted,bold()),ww())
        val clock=DateFormat.getTimeInstance(DateFormat.MEDIUM,displayLocale())
        val date=DateFormat.getDateInstance(DateFormat.SHORT,displayLocale())
        val today=date.format(Date())
        timeline.forEach{event->
            val whenText=Date(event.at)
            val timestamp=if(date.format(whenText)==today)clock.format(whenText) else date.format(whenText)+" "+clock.format(whenText)
            val action=when(event.state){
                WorkHelperStatus.RUNNING->tr("Начал поручение","Started assignment")
                WorkHelperStatus.THINKING->tr("Обдумывал поручение","Thinking about assignment")
                WorkHelperStatus.WRITING->tr("Готовил результат","Preparing result")
                WorkHelperStatus.COMPLETE->tr("Завершил поручение","Completed assignment")
                WorkHelperStatus.FAILED->tr("Не завершил поручение","Assignment incomplete")
                WorkHelperStatus.STOPPED->tr("Остановлен","Stopped")
            }
            val item=row().apply{gravity=Gravity.TOP;setPadding(0,dp(2),0,dp(2))}
            item.addView(label(timestamp,11f,colors.muted).apply{setPadding(0,0,dp(6),0)},lp(-2,-2))
            item.addView(label(action,12f,colors.ink),lp(0,-2,1f))
            detail.addView(item,ww())
        }
    }

    /** Each actual helper remains inspectable inside the task-actions sheet.
     * Expanding a worker is a local read action, never another model request. */
    private fun renderHelperPresence(body:LinearLayout,task:WorkTask){
        val team=workTeamPresence(task)
        if(team.isNotEmpty()){
            renderTeamPresence(body,task,team);return
        }
        val projected=WorkHelperCardProjection.from(task) ?:return
        val helper=projected.helper
        val effort=if(helper.effort.isBlank()||helper.effort=="default")tr("Авто","Auto") else SparkLocale.reasoningLabel(this,helper.effort,ReasoningProfiles.label(helper.effort))
        val effortShort=effort
        val state=when(helper.status){
            WorkHelperStatus.RUNNING->tr("Работает","Working")
            WorkHelperStatus.THINKING->tr("Обдумывает","Thinking")
            WorkHelperStatus.WRITING->tr("Готовит результат","Writing")
            WorkHelperStatus.COMPLETE->tr("Готово","Done")
            WorkHelperStatus.FAILED->tr("Не завершил","Failed")
            WorkHelperStatus.STOPPED->tr("Остановлен","Stopped")
        }
        val assignment=helper.task
        val panel=col().apply{setPadding(dp(2),0,dp(2),0)}
        val head=row().apply{
            minimumHeight=dp(48);setPadding(dp(5),dp(4),dp(3),dp(4))
            background=tap(Color.TRANSPARENT,10);isFocusable=true
        }
        head.addView(helperGlyph(),lp(dp(26),dp(26)))
        val names=col().apply{setPadding(dp(6),0,dp(1),0)}
        names.addView(label(tr("Агент · ","Agent · ")+effortShort+" · "+state,12.5f,colors.ink,bold()).apply{
            maxLines=1;ellipsize=TextUtils.TruncateAt.END;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },ww())
        names.addView(label(assignment,12f,colors.muted).apply{
            maxLines=1;ellipsize=TextUtils.TruncateAt.END;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },ww())
        head.addView(names,lp(0,-2,1f))
        val chevron=label("⌄",17f,colors.muted).apply{gravity=Gravity.CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
        head.addView(chevron,lp(dp(20),dp(34)));panel.addView(head,ww())
        val detail=col().apply{setPadding(dp(9),dp(4),dp(9),dp(8));visibility=View.GONE}
        panel.addView(detail,ww())
        fun refreshExpanded(){
            val expanded=task.id in expandedHelperDetails
            detail.visibility=if(expanded)View.VISIBLE else View.GONE
            chevron.rotation=if(expanded)180f else 0f
            head.contentDescription=tr("Агент. Запрошенный уровень ","Agent. Requested level ")+effort+". "+state+tr(". Поручение: ",". Assignment: ")+assignment+
                if(expanded)tr(". Свернуть подробности.",". Collapse details.") else tr(". Показать подробности.",". Show details.")
            if(expanded&&detail.childCount==0){
                detail.addView(label(tr("Поручение","Assignment"),11f,colors.muted,bold()),ww())
                detail.addView(label(assignment,13f).apply{setTextIsSelectable(true)},ww())
                gap(detail,4)
                detail.addView(label(tr("Запрошенный уровень: ","Requested level: ")+effort,11f,colors.muted),ww())
                gap(detail,7)
                renderHelperTimeline(detail,projected.timeline)
                gap(detail,7)
                detail.addView(label(tr("Результат агента","Agent result"),11f,colors.muted,bold()),ww())
                val notes=projected.result
                if(notes!=null){
                    // The actual persisted final response is displayed as
                    // selectable text. Never execute HTML or show a raw think stream.
                    detail.addView(label(notes,13f).apply{setTextIsSelectable(true)},ww())
                    if(notes.length>600)detail.addView(label(tr("Свернуть","Collapse"),12f,colors.muted).apply{
                        gravity=Gravity.CENTER;minHeight=dp(48);background=tap();isFocusable=true
                        setOnClickListener{expandedHelperDetails.remove(task.id);refreshExpanded()}
                    },ww())
                }else detail.addView(label(when(helper.status){
                    WorkHelperStatus.RUNNING,WorkHelperStatus.THINKING,WorkHelperStatus.WRITING->tr("Результат пока не сохранён.","Result not saved yet.")
                    WorkHelperStatus.COMPLETE->tr("Сохранённый результат недоступен.","Saved result unavailable.")
                    WorkHelperStatus.FAILED,WorkHelperStatus.STOPPED->tr("Результат этого запуска не сохранён.","No result saved for this run.")
                },13f,colors.muted),ww())
            }
        }
        head.setOnClickListener{
            if(!expandedHelperDetails.add(task.id))expandedHelperDetails.remove(task.id)
            refreshExpanded()
        }
        body.addView(panel,ww());gap(body,4);refreshExpanded()
    }

    private fun renderTeamPresence(body:LinearLayout,task:WorkTask,team:List<WorkTeamPresence>){
        team.forEach{member->
            val key=task.id+":${member.worker}:${member.round}"
            val effort=if(member.effort.isBlank()||member.effort=="default")tr("Авто","Auto")
                else SparkLocale.reasoningLabel(this,member.effort,ReasoningProfiles.label(member.effort))
            val status=when(member.status){
                WorkHelperStatus.RUNNING->tr("Работает","Working")
                WorkHelperStatus.THINKING->tr("Обдумывает","Thinking")
                WorkHelperStatus.WRITING->tr("Готовит результат","Writing")
                WorkHelperStatus.COMPLETE->tr("Готово","Done")
                WorkHelperStatus.FAILED->tr("Не завершил","Failed")
                WorkHelperStatus.STOPPED->tr("Остановлен","Stopped")
            }
            val caption=tr("Агент","Agent")+" "+member.worker+
                if(member.round==2)" · "+tr("Уточнение","Follow-up") else ""
            val panel=col().apply{setPadding(dp(2),0,dp(2),0)}
            val head=row().apply{minimumHeight=dp(52);background=tap();isFocusable=true;setPadding(dp(6),dp(3),dp(6),dp(3))}
            head.addView(helperGlyph(),lp(dp(26),dp(26)))
            val texts=col().apply{setPadding(dp(6),0,dp(1),0)}
            texts.addView(label("$caption · $effort · $status",12f,colors.muted,bold()).apply{
                maxLines=2;ellipsize=TextUtils.TruncateAt.END
            },ww())
            texts.addView(label(member.assignment,13f,colors.ink).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END},ww())
            head.addView(texts,lp(0,-2,1f))
            val arrow=label("⌄",17f,colors.muted).apply{
                gravity=Gravity.CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            head.addView(arrow,lp(dp(24),dp(40)));panel.addView(head,ww())
            val details=col().apply{setPadding(dp(7),dp(4),dp(7),dp(9));visibility=View.GONE}
            panel.addView(details,ww())
            fun paint(){
                val expanded=key in expandedHelperDetails
                arrow.rotation=if(expanded)180f else 0f
                details.visibility=if(expanded)View.VISIBLE else View.GONE
                head.contentDescription="$caption · $effort · $status. "+member.assignment+
                    if(expanded)tr(". Свернуть подробности.",". Collapse details.") else tr(". Показать подробности.",". Show details.")
                if(expanded&&details.childCount==0){
                    details.addView(label(tr("Поручение основной модели","Primary model assignment"),11f,colors.muted),ww())
                    details.addView(label(member.assignment,13f).apply{setTextIsSelectable(true)},ww());gap(details,6)
                    renderHelperTimeline(details,member.timeline)
                    gap(details,6)
                    val result=member.result
                    details.addView(label(tr("Результат агента","Agent result"),11f,colors.muted),ww())
                    val contents=result?:when(member.status){
                        WorkHelperStatus.RUNNING,WorkHelperStatus.THINKING,WorkHelperStatus.WRITING->
                            tr("Результат пока не сохранён.","Result not saved yet.")
                        else->tr("У этого запуска нет сохранённого итога.","This attempt has no saved result.")
                    }
                    details.addView(label(contents,13f,if(result==null)colors.muted else colors.ink)
                        .apply{setTextIsSelectable(result!=null)},ww())
                    if(result!=null&&result.length>600)details.addView(label(tr("Свернуть","Collapse"),12f,colors.muted).apply{
                        gravity=Gravity.CENTER;minHeight=dp(48);background=tap();isFocusable=true
                        setOnClickListener{expandedHelperDetails.remove(key);paint()}
                    },ww())
                }
            }
            head.setOnClickListener{if(!expandedHelperDetails.add(key))expandedHelperDetails.remove(key);paint()}
            body.addView(panel,ww());gap(body,3);paint()
        }
    }

    private fun updateWorkClock(){
        val trail=activeWorkTrail?:return
        val task=activeWorkTrailTask?:return
        if(selected!=task.id)return
        val stopping=WorkCoordinator.isStopping(task.id)
        val live=WorkCoordinator.liveProgress(task.id)
        val current=when {
            stopping->SparkActivityTrail.Step(SparkActivityTrail.Kind.STOP,"Останавливаю…","Stopping…")
            live==null->activeWorkTrailFallback
            live.phase==WorkLivePhase.WAITING->SparkActivityTrail.waiting
            live.phase==WorkLivePhase.RECEIVING->when(live.modelActivity){
                WorkLiveModelActivity.REASONING->SparkActivityTrail.reasoning
                WorkLiveModelActivity.OUTPUT->when(live.stage){
                    "План"->SparkActivityTrail.Step(SparkActivityTrail.Kind.WRITE,"Готовлю план","Preparing a plan")
                    "Поисковый запрос"->SparkActivityTrail.Step(SparkActivityTrail.Kind.SEARCH,"Готовлю запрос","Preparing a search query")
                    "Проверка"->SparkActivityTrail.Step(SparkActivityTrail.Kind.CHECK,"Проверяю результат","Checking the result")
                    "Работа с кодом","Продолжение кода"->SparkActivityTrail.Step(SparkActivityTrail.Kind.CODE,"Готовлю следующий шаг","Preparing the next step")
                    else->SparkActivityTrail.writing
                }
                null->SparkActivityTrail.Step(SparkActivityTrail.Kind.WAIT,"Получаю ответ","Receiving the reply")
            }
            else->SparkActivityTrail.workLocalStage(live.stage)?:activeWorkTrailFallback
        }
        val running=live!=null&&!stopping
        val steps=if(!running||activeWorkTrailSteps.isEmpty())activeWorkTrailSteps
            else SparkActivityTrail.activeStep(current,activeWorkTrailSteps)
        val elapsed=if(running)SparkActivityTrail.elapsed(live!!.elapsedSeconds,SparkLocale.isEnglish(this)) else ""
        val changed=trail.update(current,running,steps,task.id in expandedWorkActivity,elapsed,
            if(activeWorkTrailHasDetails){{showWorkDetails(tasks.firstOrNull{it.id==task.id}?:task)}} else null)
        if(changed)trail.refreshMotion()
    }

    private fun receiptTitle(receipt:WorkCodingReceipt)=when(receipt.tool){
        "files_list"->tr("Список файлов","File list")
        "file_read"->tr("Чтение файла","Read file")
        "file_write"->tr("Запись файла","Write file")
        "files_create"->tr("Запись группы файлов","Write file bundle")
        "file_patch"->tr("Правка файла","Edit file")
        "terminal"->tr("Терминал","Terminal")
        "web_search"->tr("Поиск в интернете","Web search")
        "web_read"->tr("Чтение страницы","Page read")
        else->tr("Действие инструмента","Tool action")
    }
    private fun receiptState(receipt:WorkCodingReceipt):String {
        val recovery=receipt.result?.let{runCatching{org.json.JSONObject(it).optString("recovery")}.getOrNull()}
        return when(recovery){
            "verified_current"->tr("Текущая версия подтверждена","Current version verified")
            "preimage_current"->tr("Предыдущая версия сохранилась","Previous version remains")
            "revision_conflict"->tr("Версия изменилась","Version changed")
            else->when(receipt.success){
                true->tr("Подтверждено","Confirmed")
                false->tr("Не выполнено","Failed")
                null->tr("Нет результата","No result")
            }
        }
    }
    // Translate known app-owned journal projections at display time; never translate
    // model titles, filenames, code, stdout or provider errors. Persisted facts unchanged.
    private fun displayWorkEvent(value:String):String? {
        if(!SparkLocale.isEnglish(this))return value
        WorkUiDiagnostics.error(value)?.let{return it}
        WorkUiDiagnostics.repairEvent(value)?.let{return it}
        val exact=when(value){
            "Открыта рабочая папка этого чата."->"Workspace for this chat opened."
            "Ответ готов.","Текстовый ответ готов."->"Response ready."
            "Основная модель выбрала рабочую папку для кода."->"Primary model selected the code workspace."
            "Использую сохранённый результат агента."->"Using the saved agent result."
            "Основная модель сформулировала поручения команде."->"Primary model assigned tasks to the team."
            "Сформирован запрос для новой темы поиска."->"Search query prepared for the new topic."
            "Ищу источники в интернете."->"Searching for sources on the web."
            "Простой документ: подготовка текста и локальная запись."->"Simple document: preparing text and saving locally."
            "Первая часть сохранена локально; файл ещё не готов."->"First section saved locally; the file is not ready yet."
            else->null
        }
        if(exact!=null)return exact
        val actionLabels=mapOf("Список файлов" to "File list","Чтение файла" to "Read file","Запись файла" to "Write file",
            "Правка файла" to "Edit file","Локальный терминал" to "Terminal","Поиск в интернете" to "Web search")
        actionLabels.forEach{(ru,en)->when(value){
            "$ru: начато."->return "$en: started."
            "$ru: завершено."->return "$en: completed."
            "$ru: не выполнено."->return "$en: failed."
        }}
        if(value.startsWith("Выполняется: "))return "Running: "+value.removePrefix("Выполняется: ")
        val ms=Regex("Время ответа модели \\(с сетью\\): ([0-9]+) мс\\.").matchEntire(value)
        if(ms!=null)return "Model response time (including network): ${ms.groupValues[1]} ms."
        val sources=Regex("Найдено источников: ([0-9]+)\\.").matchEntire(value)
        if(sources!=null)return "Sources found: ${sources.groupValues[1]}."
        val file=Regex("Файл сохранён: (.+) · ([0-9]+) байт\\.").matchEntire(value)
        if(file!=null)return "File saved: ${file.groupValues[1]} · ${file.groupValues[2]} B."
        // Unknown producer or technical detail remains available verbatim,
        // behind a translated action instead of mixing languages in UI chrome.
        return value.takeUnless{it.any{c->c in 'А'..'я'||c=='Ё'||c=='ё'}}
    }
    /** One transcript row, with the same details entry for historical and
     * active turns. Tool output never takes over the conversation. */
    private fun renderWorkProgress(body:LinearLayout,task:WorkTask,latest:Boolean,
        state:WorkTurnPresentation.State,failure:String?){
        val events=visibleWorkEvents(task.events)
        val hasDetails=events.isNotEmpty()||task.steps.isNotEmpty()||task.codingReceipts.isNotEmpty()||
            workHelperPresence(task)!=null||workTeamPresence(task).isNotEmpty()||failure!=null
        if(!hasDetails&&state in setOf(WorkTurnPresentation.State.READY,WorkTurnPresentation.State.QUESTION))return
        val activeJob=state==WorkTurnPresentation.State.ACTIVE
        val running=task.steps.firstOrNull{it.status==WorkStepStatus.RUNNING}
        fun stage(kind:SparkActivityTrail.Kind,ru:String,en:String)=SparkActivityTrail.Step(kind,ru,en)
        val initial=when(state){
            WorkTurnPresentation.State.ACTIVE->when{
                workHelperPresence(task)?.status in setOf(WorkHelperStatus.RUNNING,WorkHelperStatus.THINKING,WorkHelperStatus.WRITING)||
                    workTeamPresence(task).any{it.status in setOf(WorkHelperStatus.RUNNING,WorkHelperStatus.THINKING,WorkHelperStatus.WRITING)}->
                    stage(SparkActivityTrail.Kind.TEAM,"Агенты выполняют поручения","Agents working")
                running!=null->when{
                    WorkPlan.documentSection(running)=="first"->stage(SparkActivityTrail.Kind.WRITE,"Готовлю первую часть","Writing first section")
                    WorkPlan.documentSection(running)=="second"&&task.addenda.size>task.appliedAddenda->
                        stage(SparkActivityTrail.Kind.WRITE,"Учитываю дополнения","Incorporating changes")
                    WorkPlan.documentSection(running)=="second"->stage(SparkActivityTrail.Kind.WRITE,"Готовлю вторую часть","Writing second section")
                    else->when(running.tool){
                        WorkTool.READ_DOCUMENT->stage(SparkActivityTrail.Kind.READ,"Читаю документ","Reading a document")
                        WorkTool.COMPOSE->if(task.steps.any{it.tool==WorkTool.SAVE_ARTIFACT})
                            stage(SparkActivityTrail.Kind.WRITE,"Готовлю файлы","Preparing files") else SparkActivityTrail.writing
                        WorkTool.REVIEW->stage(SparkActivityTrail.Kind.CHECK,"Проверяю результат","Checking the result")
                        WorkTool.SAVE_ARTIFACT->stage(SparkActivityTrail.Kind.FILE,"Сохраняю файл","Saving a file")
                        WorkTool.CALCULATE->stage(SparkActivityTrail.Kind.CALCULATE,"Вычисляю","Calculating")
                    }
                }
                else->SparkActivityTrail.preparing
            }
            WorkTurnPresentation.State.STOPPING->stage(SparkActivityTrail.Kind.STOP,"Останавливаю…","Stopping…")
            WorkTurnPresentation.State.SAVED->stage(SparkActivityTrail.Kind.FILE,"Запрос сохранён","Request saved")
            WorkTurnPresentation.State.QUESTION->stage(SparkActivityTrail.Kind.CHECK,"Действия","Actions")
            WorkTurnPresentation.State.READY->if(WorkFollowupContext.visibleAnswer(task).isNotBlank())
                stage(SparkActivityTrail.Kind.CHECK,"Ответ готов · Действия","Answer ready · Actions")
                else stage(SparkActivityTrail.Kind.CHECK,"Действия","Actions")
            WorkTurnPresentation.State.FAILED->stage(SparkActivityTrail.Kind.ERROR,"Не удалось завершить","Could not finish")
            WorkTurnPresentation.State.COMMAND_REJECTED->stage(SparkActivityTrail.Kind.ERROR,"Команда не выполнена","Command did not run")
            WorkTurnPresentation.State.PAUSED->stage(SparkActivityTrail.Kind.STOP,"Работа на паузе","Work paused")
            WorkTurnPresentation.State.STOPPED->stage(SparkActivityTrail.Kind.STOP,"Работа остановлена","Work stopped")
            WorkTurnPresentation.State.INTERRUPTED->stage(SparkActivityTrail.Kind.STOP,"Работа прервана","Work interrupted")
            WorkTurnPresentation.State.UNCONFIRMED->stage(SparkActivityTrail.Kind.WAIT,"Выполнение не подтверждено","No active run confirmed")
        }
        val steps=SparkActivityTrail.compact(events.mapNotNull { event->
            SparkActivityTrail.workEvent(event.text)?.copy(at=event.at)
        })
        val trail=SparkActivityTrailView(this,colors.ink,colors.muted,colors.line,dark,
            motionAllowed={resumed&&isVisible&&activityMotionFromHost()},onExpand={opening->
                if(opening){
                    expandedWorkActivity.add(task.id)
                    if(expandedWorkActivity.size>48)expandedWorkActivity.remove(expandedWorkActivity.first())
                }else expandedWorkActivity.remove(task.id)
            })
        body.addView(trail,ww().apply{topMargin=dp(1)})
        if(activeJob&&latest){
            activeWorkTrail=trail;activeWorkTrailTask=task;activeWorkTrailSteps=steps
            activeWorkTrailFallback=initial;activeWorkTrailHasDetails=hasDetails
            updateWorkClock()
        }else trail.update(initial,false,steps,task.id in expandedWorkActivity,detailAction=
            if(hasDetails){{showWorkDetails(tasks.firstOrNull{it.id==task.id}?:task)}}else null)
        if(!activeJob&&state in setOf(WorkTurnPresentation.State.FAILED,WorkTurnPresentation.State.COMMAND_REJECTED,
                WorkTurnPresentation.State.PAUSED,WorkTurnPresentation.State.INTERRUPTED,WorkTurnPresentation.State.UNCONFIRMED)){
            // Keep the actionable, translated reason in the transcript.
            // Full original diagnostics remain in the details panel; never
            // claim an old failed turn has been repaired or hide its cause.
            val known=failure?.let{WorkUiDiagnostics.error(it)}
            val message=when {
                state==WorkTurnPresentation.State.COMMAND_REJECTED->if(canResume(task))
                    tr("Отклонённая команда не выполнялась. Можно продолжить или уточнить запрос.",
                        "The rejected command was not run. You can continue or clarify the task.")
                    else tr("Отклонённая команда не выполнялась. Начни новое сообщение в Work.",
                        "The rejected command was not run. Start a new Work message.")
                state==WorkTurnPresentation.State.PAUSED->tr("Достигнут лимит одного запуска. Продолжение только вручную.",
                    "The run reached its limit. Continue manually.")
                known!=null&&failure!=null->tr(failure,known)
                else->tr("Открой действия, чтобы увидеть причину.","Open actions for the reason.")
            }
            body.addView(label(message,13f,colors.muted).apply{
                maxLines=3;ellipsize=TextUtils.TruncateAt.END;setPadding(0,0,dp(4),dp(6))
            },ww())
        }
    }

    /** Read-only snapshot. Steps have plan order; tool receipts have attempt
     * order; journal rows use real timestamps. No invented cross-section dates. */
    private fun showWorkDetails(task:WorkTask){
        val panel=codingDialog(tr("Действия по задаче","Task actions"))
        fun section(title:String){
            panel.body.addView(label(title,12f,colors.muted,sans).apply{
                setPadding(0,dp(8),0,dp(4))
                if(Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
            },ww())
        }
        val active=WorkCoordinator.activeTaskId()==task.id
        val live=WorkCoordinator.liveProgress(task.id).takeIf{active}
        if(live!=null){
            val signal=live.secondsSinceSignal.takeIf{live.phase==WorkLivePhase.RECEIVING}
            val time=projectWorkClock(live.elapsedSeconds,live.stageSeconds,signal,
                live.phase==WorkLivePhase.WAITING||live.phase==WorkLivePhase.RECEIVING)
            val summary=when(time.signal){
                WorkClockSignal.NOT_EXPECTED->tr("Прошло ","Elapsed ")+time.elapsed
                WorkClockSignal.WAITING->tr("Жду ответа ","Waiting for reply ")+time.quiet+
                    tr(" · всего "," · total ")+time.elapsed
                WorkClockSignal.RECEIVED->tr("Последний отклик ","Last activity ")+time.quiet+
                    tr(" назад · всего "," ago · total ")+time.elapsed
            }
            panel.body.addView(label(summary,12f,colors.muted),ww())
        }
        val failure=task.error?.takeIf{it.isNotBlank()&&task.openQuestion==null&&!it.startsWith("Нужно уточнить:")}
        if(failure!=null){
            section(tr("Причина","Reason"))
            val localized=if(SparkLocale.isEnglish(this))WorkUiDiagnostics.error(failure) else failure
            panel.body.addView(label(localized?:tr("Причина доступна в исходном виде.","The original error is available."),13f).apply{setTextIsSelectable(true)},ww())
            if(localized==null)panel.body.addView(codingAction(tr("Исходное сообщение","Original message")){
                previewText(tr("Причина","Reason"),failure)
            },ww())
        }
        if(task.steps.isNotEmpty()){
            section(tr("Шаги","Steps"))
            task.steps.forEachIndexed{i,step->
                val item=row().apply{setPadding(0,dp(5),0,dp(5));gravity=Gravity.TOP}
                item.addView(label(if(done(step))"✓" else if(active&&step.status==WorkStepStatus.RUNNING)"●" else "○",13f,colors.muted)
                    .apply{gravity=Gravity.CENTER},lp(dp(22),-2))
                val names=col()
                val title=if(step.title=="Работа с кодом")tr("Работа с кодом","Working on code") else step.title
                names.addView(label("${i+1}. $title",13f,colors.ink,sans),ww())
                val status=if(!active&&step.status==WorkStepStatus.RUNNING)tr("Последняя отметка: выполнялся","Last recorded as running") else stepStatus(step)
                names.addView(label(status+(step.outputTarget?.let{" · "+it.name}.orEmpty()),12f,colors.muted),ww())
                item.addView(names,lp(0,-2,1f))
                panel.body.addView(item,ww())
            }
        }
        if(workHelperPresence(task)!=null||workTeamPresence(task).isNotEmpty()){
            section(tr("Агенты","Helpers"))
            renderHelperPresence(panel.body,task)
        }
        val receipts=task.codingReceipts
        if(receipts.isNotEmpty()){
            section(tr("Инструменты","Tools"))
            receipts.forEach { receipt->
                val details=col().apply{
                    setPadding(dp(7),dp(3),dp(3),dp(7))
                    visibility=View.GONE
                }
                val status=receiptState(receipt)
                val title=receiptTitle(receipt)
                panel.body.addView(codingAction(title,status){
                    val opening=details.visibility!=View.VISIBLE
                    if(opening&&details.childCount==0)renderCodingReceipt(details,receipt)
                    details.visibility=if(opening)View.VISIBLE else View.GONE
                },ww())
                panel.body.addView(details,ww())
            }
        }
        val events=visibleWorkEvents(task.events)
        if(events.isNotEmpty()){
            section(tr("Журнал","Log"))
            renderWorkEvents(panel.body,events)
        }
        showCodingPanel(panel)
    }

    private fun renderWorkEvents(entries:LinearLayout,events:List<WorkEvent>){
        val dateFormat=DateFormat.getDateInstance(DateFormat.MEDIUM,displayLocale())
        val clockFormat=DateFormat.getTimeInstance(DateFormat.SHORT,displayLocale())
        val today=dateFormat.format(Date())
        var lastDay:String?=null
        events.forEach{event->
            val day=dateFormat.format(Date(event.at))
            if(day!=lastDay&&day!=today)entries.addView(label(day,12f,colors.muted,sans).apply{
                setPadding(0,dp(5),0,dp(2))
            },ww())
            lastDay=day
            val entry=row().apply{gravity=Gravity.TOP;setPadding(0,dp(4),0,dp(4))}
            entry.addView(label(clockFormat.format(Date(event.at)),12f,colors.muted,sans).apply{
                setPadding(0,0,dp(6),0)
            },lp(-2,-2))
            val shown=displayWorkEvent(event.text)
            if(shown!=null)entry.addView(label(shown,13f,colors.ink,sans).apply{
                setLineSpacing(dp(1).toFloat(),1.05f);setTextIsSelectable(true)
            },lp(0,-2,1f))
            else entry.addView(codingAction(tr("Подробности события","Event details")){
                previewText(tr("Подробности события","Event details"),event.text)
            },lp(0,-2,1f))
            entries.addView(entry,ww())
        }
    }

    /** Reuse the native final text/math and real table presentation; no HTML
     * execution and no hidden provider/tool envelope in Work. */
    private fun renderWorkAnswer(body:LinearLayout,answer:String){
        val prefs=getSharedPreferences("MainActivity",MODE_PRIVATE)
        val book=ChatMessagePresentation.answerStyle(prefs.getString("answer_font",AnswerSizePreview.DEFAULT_STYLE))=="book"
        val fontSize=prefs.getInt("answer_size",AnswerSizePreview.DEFAULT_SP).coerceIn(AnswerSizePreview.MIN_SP,AnswerSizePreview.MAX_SP).toFloat()
        val regular=if(book)serif else readingSans
        WorkAnswerRenderer.add(this,body,answer,dark,fontSize,book,regular,colors.ink,colors.muted,colors.soft){source->
            val clipboard=getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(tr("Код","Code"),source));toast(tr("Скопировано","Copied"))
        }
    }

    private fun refreshDetailSendState(text:String){
        detailRetry?.visibility=if(text.isBlank()||detailEditor?.visibility!=View.VISIBLE)View.VISIBLE else View.GONE
        detailSend?.apply{
            isEnabled=detailSendAllowed&&text.isNotBlank()
            alpha=if(isEnabled)1f else .45f
        }
    }

    private fun updateDetailComposer(task:WorkTask,staged:PendingAddendum?){
        val actions=detailActions ?:return
        val editor=detailEditor ?:return
        val hint=detailHint ?:return
        val active=WorkCoordinator.activeTaskId()==task.id
        val stopping=WorkCoordinator.isStopping(task.id)
        val continuing=continuationSend?.taskId==task.id
        // An exhausted coding turn keeps its true failure/stop status, but a
        // new explicit message gets its own finite budget in the same folder.
        val nextTurn=workCanHaveSuccessor(task)
        val remaining=if(nextTurn)4000 else (16000-task.addenda.sumOf{it.text.length}).coerceIn(0,4000)
        val canAmend=!nextTurn&&staged==null&&!continuing&&task.modelCalls<WorkRunner.modelCallLimit(task)&&task.addenda.size<8&&remaining>0
        val canFollowup=nextTurn&&!continuing&&canFollowup(task)
        editor.visibility=if(canAmend||canFollowup)View.VISIBLE else View.GONE
        editor.isEnabled=(canAmend||canFollowup)&&!writing
        editor.hint=when{
            nextTurn->tr("Сообщение","Message Work")
            task.openQuestion!=null->tr("Свой ответ","Your answer")
            else->tr("Дополнить задачу","Add to task")
        }
        editor.filters=arrayOf(InputFilter.LengthFilter(remaining))
        hint.text=when{
            nextTurn&&!canFollowup->tr("Лимит или повреждение истории · начни новый чат","History limit or damaged record · start a new chat")
            nextTurn&&draftParentId==task.id->tr("Есть черновик с вложениями","Draft has attachments")
            nextTurn&&workExhaustedCodingTask(task)->tr("Лимит работы исчерпан. Продолжи задачу или отправь новую.","Task limit reached. Continue it or send a new task.")
            nextTurn->""
            writing->tr("Сохраняю сообщение…","Saving message…")
            continuing->tr("Уточнение сохранено · продолжу после остановки","Clarification saved · continuing after stop")
            staged!=null->tr("Сообщение сохранено локально","Message saved locally")
            task.modelCalls>=WorkRunner.modelCallLimit(task)&&canFinishLocally(task)->tr("Доступно локальное сохранение","Local save available")
            task.modelCalls>=WorkRunner.modelCallLimit(task)->tr("Лимит запросов · начни новый чат","Request limit · start a new chat")
            task.addenda.size>=8||remaining==0->tr("Лимит сообщений достигнут","Message limit reached")
            stopping->tr("Останавливаю…","Stopping…")
            task.openQuestion!=null->""
            task.error?.startsWith("Нужно уточнить:")==true->tr("Ответь на вопрос Spark.","Answer Spark’s question.")
            active->tr("Уточнение прервёт текущий шаг","Clarification stops the current step")
            else->""
        }
        hint.visibility=if(hint.text.isEmpty())View.GONE else View.VISIBLE
        detailContext?.apply{
            removeAllViews();visibility=View.GONE
            if(canFollowup){
                val context=WorkFollowupContext.material(task)
                if(context!=null&&draftParentId!=task.id&&includePrevious(task)){
                    visibility=View.VISIBLE
                    // This visible chip means previous context IS attached to the next message.
                    // Tap for preview/removal. No full-width extra composer row.
                    addView(label(tr("↶ Ответ","↶ Prev."),12f,colors.ink,sans).apply{
                        gravity=Gravity.CENTER;minHeight=dp(48);isFocusable=true;background=tap(colors.soft,14)
                        setPadding(dp(4),0,dp(4),0);maxLines=2;ellipsize=TextUtils.TruncateAt.END
                        contentDescription=tr("Предыдущий ответ приложен к следующему сообщению","Previous response attached to next message")+
                            if(context.truncated)tr(" · часть"," · excerpt") else ""
                        setOnClickListener{sheet(tr("Предыдущий ответ","Previous response"),tr("Приложен к следующему сообщению","Attached to next message"),listOf(
                            tr("Посмотреть","View") to {previewText(tr("Предыдущий ответ","Previous response"),context.text,tr("Контекст следующего сообщения","Context for the next message"))},
                            tr("Убрать","Remove") to {if(!writing&&!importing){additionPrefs().edit().putBoolean(task.id+":context",false).apply();updateDetailComposer(task,staged)}}
                        ))}
                    }.apply{minimumWidth=dp(48);maxWidth=dp(72)},lp(-2,-2))
                }
            }
        }
        actions.removeAllViews();detailRecovery?.removeAllViews();detailRetry=null;detailSend=null;detailSendAllowed=false
        if(nextTurn){
            if(!canFollowup)return
            if(workExhaustedCodingTask(task)&&!workLegacyContinuationRejected(task)){
                detailRecovery?.addView(button(tr("Продолжить задачу","Continue task")){sendFollowup(task,continueExhausted=true)}.apply{
                    textSize=12f;maxLines=2;ellipsize=TextUtils.TruncateAt.END;isEnabled=!writing&&!importing
                },lp(-2,-2))
            }
            val attach=composerAction("plus",tr("Вложения и уровень рассуждений","Attachments and reasoning")){
                val context=WorkFollowupContext.material(task)
                if(context!=null&&sameProviderModel(task)&&!includePrevious(task)&&draftParentId!=task.id){
                    sheet(tr("Добавить","Add"),"",listOf(
                        tr("Предыдущий ответ","Previous response") to {
                            if(!writing&&!importing){additionPrefs().edit().putBoolean(task.id+":context",true).apply();updateDetailComposer(task,staged)}
                        },
                        tr("Вложения и уровень рассуждений","Attachments and reasoning") to {prepareFollowup(task,additionText(task.id))}
                    ))
                }else prepareFollowup(task,additionText(task.id))
            }.apply{isEnabled=!writing&&!importing}
            detailContext?.apply{visibility=View.VISIBLE;addView(attach,0,lp(dp(48),dp(48)))}
            detailSendAllowed=!writing&&!importing
            detailSend=composerAction("send",if(workExhaustedCodingTask(task))tr("Отправить новую задачу","Send new task")
                else tr("Отправить сообщение","Send Work follow-up")){sendFollowup(task)}
            actions.addView(detailSend,lp(dp(48),dp(48)))
            refreshDetailSendState(additionText(task.id));return
        }
        if(active||continuing){
            actions.addView(composerAction("stop",if(stopping&&!continuing)tr("Работа останавливается","Stopping") else tr("Остановить работу","Stop Work")){
                if(continuationSend?.taskId==task.id){
                    continuationSend=null
                    toast(tr("Следующий ответ не запустится. Сообщение сохранено.","Next reply will not start. Message saved."))
                }
                if(active&&!stopping)WorkCoordinator.cancel(task.id)
                render();refresh()
            }.apply{
                isEnabled=!stopping||continuing;alpha=if(isEnabled)1f else .45f
            },lp(dp(48),dp(48)))
        }else if(task.status in setOf(WorkStatus.DRAFT,WorkStatus.FAILED,WorkStatus.STOPPED,WorkStatus.INTERRUPTED)&&canResume(task)&&staged==null&&
            task.openQuestion==null&&task.error?.startsWith("Нужно уточнить:")!=true){
            detailRetry=button(when{
                task.status==WorkStatus.DRAFT->tr("Запустить","Start")
                canFinishLocally(task)->tr("Завершить","Finish")
                WorkHistoryState.from(task)==WorkHistoryState.PAUSED||task.codingReceipts.isNotEmpty()->tr("Продолжить","Continue")
                task.status==WorkStatus.FAILED&&task.steps.none(::done)&&task.artifacts.isEmpty()->tr("Повторить","Retry")
                else->tr("Продолжить","Continue")
            }){
                if(additionText(task.id).isBlank()||!canAmend)resumeTask(task)
            }.apply{
                textSize=12f;maxWidth=dp(112);maxLines=2;ellipsize=TextUtils.TruncateAt.END
                contentDescription=text;setPadding(dp(7),dp(4),dp(7),dp(4))
            }
            detailRecovery?.addView(detailRetry,lp(-2,-2))
        }
        if(canAmend){
            detailSendAllowed=task.modelCalls<WorkRunner.modelCallLimit(task)&&!writing
            detailSend=composerAction("send",tr("Отправить сообщение","Send Work message")) send@{
                val text=additionText(task.id).trim()
                if(text.isBlank()){toast(tr("Напиши сообщение","Write a message"));return@send}
                if(text.length>remaining){toast(tr("Сообщение превышает допустимый объём","Message exceeds the size limit"));return@send}
                stageAddendum(task,text)
            }
            actions.addView(detailSend,lp(dp(48),dp(48)))
        }
        refreshDetailSendState(additionText(task.id))
    }

    private fun pendingPrefs()=applicationContext.getSharedPreferences("spark_work_pending_addenda",MODE_PRIVATE)
    private fun pendingAddendum(taskId:String):PendingAddendum?=runCatching{
        val value=pendingPrefs().getString(taskId,null) ?:return null
        val obj=org.json.JSONObject(value)
        val id=obj.getString("id");val text=obj.getString("text")
        if(validLocalId(id)&&text.isNotBlank()&&text.length<=4000)PendingAddendum(id,text) else null
    }.getOrNull()

    /** Separate durable staging survives an Activity/process restart while a worker is
     * stopping. A fixed addendum ID makes the later CAS+preference cleanup idempotent.
     * This routine never starts or resumes a paid request. */
    private fun applyPendingAddenda(history:List<WorkTask>):List<WorkTask> = history.map{task->
        val staged=pendingAddendum(task.id) ?:return@map task
        if(WorkCoordinator.activeTaskId()==task.id||task.status !in setOf(WorkStatus.DRAFT,WorkStatus.FAILED,WorkStatus.STOPPED,WorkStatus.INTERRUPTED))return@map task
        val saved=runCatching{repository.appendAddendum(task.id,task.revision,staged.text,staged.id)}.getOrNull() ?:return@map task
        if(saved.addenda.any{it.id==staged.id})pendingPrefs().edit().remove(task.id).commit()
        saved
    }.sortedByDescending{it.updatedAt}

    /** Main-thread only, called after the repository returned a fresh durable
     * task list. Consume the explicit Send before attempting exactly one launch.
     * Recovery/polling may append an already staged message, never authorize one. */
    private fun maybeContinueAfterSend(){
        val send=continuationSend ?:return
        if(!resumed||destroyed||isFinishing||page!="detail"||selected!=send.taskId){
            continuationSend=null;return
        }
        if(writing)return
        val task=tasks.firstOrNull{it.id==send.taskId}
        if(task==null||workCanHaveSuccessor(task)){continuationSend=null;return}
        if(WorkCoordinator.activeTaskId()==task.id||task.status in setOf(WorkStatus.PLANNING,WorkStatus.RUNNING))return
        if(pendingAddendum(task.id)!=null)return
        continuationSend=null
        if(task.addenda.none{it.id==send.addendumId})return
        if(!canResume(task)){
            toast(tr("Сообщение сохранено. Лимит работы исчерпан или задачу нельзя продолжить.","Message saved. Work limit reached or the task cannot continue."));return
        }
        if(!canLaunch())return
        if(!WorkCoordinator.start(this,task.id))toast(tr("Сообщение сохранено. Не удалось продолжить; воспользуйся кнопкой в чате.","Message saved. Could not continue; use the chat button."))
    }

    /** Recovery for a staged message that could not be appended. This is local
     * only and never authorizes a paid continuation. Copy to durable draft first. */
    private fun restoreStagedDraft(task:WorkTask,staged:PendingAddendum){
        if(writing||!resumed||WorkCoordinator.activeTaskId()==task.id)return
        if(additionText(task.id).isNotBlank()&&additionText(task.id)!=staged.text){
            toast(tr("Сначала сохрани или очисти текущий черновик.","Save or clear the current draft first."));return
        }
        writing=true
        disk.execute{
            val result=runCatching{
                val current=repository.get(task.id)?:error("task missing")
                val pending=pendingAddendum(task.id)
                val already=current.addenda.any{it.id==staged.id}
                check(WorkCoordinator.activeTaskId()!=task.id)
                if(already){
                    if(pending?.id==staged.id)check(pendingPrefs().edit().remove(task.id).commit())
                }else{
                    check(pending?.id==staged.id)
                    check(additionPrefs().edit().putString(task.id,staged.text).commit())
                    check(pendingPrefs().edit().remove(task.id).commit())
                }
                already
            }
            main{
                writing=false
                result.onSuccess{already->
                    continuationSend=null
                    if(!already){additionDrafts[task.id]=staged.text;if(detailLayoutTask==task.id)detailEditor?.setText(staged.text)}
                    else toast(tr("Сообщение уже сохранено в задаче.","Message is already saved in the task."))
                    refresh();render()
                }.onFailure{toast(tr("Не удалось вернуть сообщение. Оно сохранено локально.","Could not return the message. It is saved locally."));refresh()}
            }
        }
    }

    private fun stageAddendum(task:WorkTask,text:String){
        if(!resumed||page!="detail"||selected!=task.id||writing||continuationSend!=null||
            pendingAddendum(task.id)!=null||workCanHaveSuccessor(task))return
        val limit=(16000-task.addenda.sumOf{it.text.length}).coerceIn(0,4000)
        if(text.isBlank()||text.length>limit||task.addenda.size>=8||task.modelCalls>=WorkRunner.modelCallLimit(task)){
            toast(tr("Достигнут лимит сообщений или вызовов модели.","Message or model-call limit reached."));return
        }
        writing=true
        val staged=PendingAddendum(newLocalId(),text)
        continuationSend=AddendumSend(task.id,staged.id)
        updateDetailComposer(task,null)
        disk.execute{
            val result=runCatching{
                val value=org.json.JSONObject().put("id",staged.id).put("text",staged.text).toString()
                check(pendingPrefs().edit().putString(task.id,value).commit())
                // Stage first, even if the task finishes in the meantime, so the
                // message remains available to copy. Stop only that exact task.
                if(WorkCoordinator.activeTaskId()==task.id)WorkCoordinator.cancel(task.id)
                readHistory()
            }
            main{
                writing=false
                result.onSuccess{
                    tasks=it.tasks;presentation=it.presentation;readError=historyWarning(it.unreadable);changeAddition(task.id,"")
                    if(detailLayoutTask==task.id)detailEditor?.setText("")
                    maybeContinueAfterSend();render()
                }.onFailure{
                    continuationSend=null;toast(tr("Не удалось записать сообщение. Проверь состояние задачи.","Could not save message. Check task status."));render()
                }
                refresh()
            }
        }
    }

    private fun codingTurn(id:String):WorkTask? =
        conversation(id)?.turns?.lastOrNull{it.codingMode}

    /** Re-resolve the exact authorized turn from private storage for each IO.
     * View arguments and the picker result do not grant any filesystem scope. */
    private fun checkedCodingWorkspace(taskId:String,workId:String):CodingWorkspace {
        val record=repository.get(taskId)
        check(record?.codingMode==true&&record.conversationId==workId)
        return checkNotNull(repository.openCodingWorkspace(taskId))
    }
    private fun codingGlyph(shape:String,description:String,action:()->Unit)=object:View(this){
        private val pen=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=colors.ink}
        init{
            isFocusable=true;background=tap();contentDescription=description
            setOnClickListener{action()}
        }
        override fun onDraw(canvas:android.graphics.Canvas){
            super.onDraw(canvas)
            canvas.save();canvas.translate(width/2f,height/2f)
            val scale=if(shape in setOf("history","folder","new","more"))resources.displayMetrics.density else dp(22)/24f
            canvas.scale(scale,scale)
            if(!SparkIconGlyphs.draw(canvas,shape,pen)&&shape=="history"){
                pen.style=android.graphics.Paint.Style.STROKE;pen.strokeWidth=1.65f;pen.strokeCap=android.graphics.Paint.Cap.ROUND
                canvas.drawLine(-8f,-4f,8f,-4f,pen);canvas.drawLine(-8f,3f,4f,3f,pen)
            }else if(shape=="more"){
                pen.style=android.graphics.Paint.Style.FILL
                for(x in listOf(-5.4f,0f,5.4f))canvas.drawCircle(x,0f,1.35f,pen)
            }else if(shape=="attachment"){
                pen.style=android.graphics.Paint.Style.STROKE;pen.strokeWidth=1.7f;pen.strokeCap=android.graphics.Paint.Cap.ROUND
                val clip=android.graphics.Path().apply{moveTo(-3f,3.8f);lineTo(4.5f,-3.7f);cubicTo(7f,-6.2f,3f,-10.1f,.5f,-7.7f)
                    lineTo(-7f,-.2f);cubicTo(-11f,3.8f,-5.5f,9.3f,-1.5f,5.3f);lineTo(7f,-3.2f)}
                canvas.drawPath(clip,pen)
            }
            canvas.restore()
        }
    }

    /** The shell owns the single overlay and swipe policy. Work contributes
     * actual, scoped local files only, and returns a native pane. */
    fun openFiles(){if(isVisible&&ready)navigate(WorkDestination.FILES,null)}
    fun filesPane(onClose:()->Unit):View {
        val pane=col().apply{setBackgroundColor(colors.surface);setPadding(dp(12),dp(4),dp(10),dp(8));isFocusableInTouchMode=true}
        val head=row().apply{minimumHeight=dp(48)}
        head.addView(label(tr("Вложения и файлы","Attachments and files"),17f,face=bold()).apply{
            if(Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true;setPadding(dp(3),0,dp(3),0)
        },lp(0,-2,1f))
        head.addView(label("×",21f,colors.muted).apply{
            contentDescription=tr("Закрыть файлы","Close files");isFocusable=true;background=tap();gravity=Gravity.CENTER
            setOnClickListener{onClose()}
        },lp(dp(48),dp(48)));pane.addView(head,ww())
        val items=col()
        val viewport=ScrollView(this).apply{isFillViewport=true;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(items,ViewGroup.LayoutParams(-1,-2))}
        pane.addView(viewport,lp(-1,0,1f))
        val scope=routeKey();val draftRoute=page=="compose";val draftOwner=draftId
        val turns=if(page=="detail")conversation(selected)?.turns?:tasks.filter{it.id==selected} else emptyList()
        val coding=turns.lastOrNull{it.codingMode}
        fun live()=isVisible&&pane.isAttachedToWindow&&routeKey()==scope&&page==(if(draftRoute)"compose" else "detail")
        fun group(title:String){items.addView(label(title,12f,colors.muted,bold()).apply{
            setPadding(dp(4),dp(9),dp(4),dp(3));if(Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
        },ww())}
        if(draftRoute){
            group(tr("Контекст нового сообщения","New message context"))
            contextLine(items,draftPrompt,draftFiles,null)
            group(tr("К отправке","To send"))
            if(draftFiles.isEmpty())items.addView(label(tr("Пока нет вложений","No attachments yet"),13f,colors.muted).apply{setPadding(dp(4),dp(6),0,dp(6))},ww())
            draftFiles.forEach{file->
                val name=if(draftParentId!=null&&file.name==WorkFollowupContext.DISPLAY_NAME)tr("Предыдущий ответ","Previous response") else file.name
                val row=row().apply{minimumHeight=dp(48)}
                row.addView(codingAction(name,tr("${file.text.length} символов","${file.text.length} characters")+if(file.truncated)tr(" · часть"," · excerpt") else ""){
                    if(live()&&draftId==draftOwner&&draftFiles.any{it.id==file.id}){onClose();previewText(name,file.text,documentPreviewNote(file))}
                },lp(0,-2,1f))
                row.addView(label("×",19f,colors.muted).apply{
                    contentDescription=tr("Убрать $name","Remove $name");isFocusable=true;gravity=Gravity.CENTER;background=tap()
                    setOnClickListener{if(live()&&!writing&&!importing&&draftId==draftOwner){
                        draftFiles=draftFiles.filterNot{it.id==file.id};drafts[draftId]=draftFiles;queueDraftSave(true);onClose();renderCompose()
                    }}
                },lp(dp(48),dp(48)))
                items.addView(row,ww())
            }
            items.addView(codingAction(tr("Прикрепить документ","Attach document")){
                if(live()){onClose();pickFile()}
            },ww())
            return pane
        }
        if(turns.isEmpty()){
            items.addView(label(tr("Нет файлов рабочего чата","No Work chat files"),13f,colors.muted),ww())
            return pane
        }
        val current=turns.last()
        group(tr("Контекст текущей задачи","Current task context"))
        contextLine(items,current.prompt,current.files,current)
        val docs=turns.flatMap{it.files}.distinctBy{it.id}
        if(docs.isNotEmpty()){
            group(tr("Входные документы · ${docs.size}","Input documents · ${docs.size}"))
            docs.forEach{file->items.addView(codingAction(file.name,
                tr("Извлечённый текст","Extracted text")+if(file.truncated)tr(" · часть"," · excerpt") else ""){
                if(live()){onClose();previewText(file.name,file.text,documentPreviewNote(file))}
            },ww())}
        }
        val artifacts=turns.flatMap{task->task.artifacts.map{task to it}}
        val output=col()
        if(artifacts.isNotEmpty()){
            group(tr("Созданные файлы · ${artifacts.size}","Generated files · ${artifacts.size}"));items.addView(output,ww())
            output.addView(label(tr("Проверяю файлы…","Checking files…"),12f,colors.muted),ww())
        }
        val workspaceItems=col()
        if(coding!=null){
            group(tr("Рабочая папка","Workspace files"))
            items.addView(codingAction(tr("Терминал","Terminal"),tr("Локальные команды","Local commands")){
                if(live()){onClose();openCodingTerminal(coding)}
            },ww())
            if(!WorkCoordinator.isActive())items.addView(codingAction(tr("Импортировать файл","Import a file"),tr("Копия в эту рабочую папку","Copy into this workspace")){
                if(live()){onClose();pickCodingFile(coding)}
            },ww())
            items.addView(workspaceItems,ww());workspaceItems.addView(label(tr("Открываю список…","Opening files…"),12f,colors.muted),ww())
        }
        if(docs.isEmpty()&&artifacts.isEmpty()&&coding==null)items.addView(label(tr("В этом чате пока нет файлов","No files in this chat yet"),13f,colors.muted).apply{setPadding(dp(4),dp(8),0,0)},ww())
        if(artifacts.isNotEmpty()||coding!=null)disk.execute{
            val availability=artifacts.map{(task,artifact)->runCatching{repository.openArtifact(task.id,artifact.id)?.use{true}?:false}.getOrDefault(false)}
            val localFiles=coding?.let{task->runCatching{checkedCodingWorkspace(task.id,task.conversationId).list()}}
            main{
                if(!live())return@main
                output.removeAllViews()
                artifacts.forEachIndexed{i,(task,artifact)->
                    val available=availability[i]
                    output.addView(outputFileRow(artifact.name,if(available)size(artifact.sizeBytes) else tr("Файл недоступен","File unavailable"),artifact.format.extension,
                        if(available){{if(live()){onClose();openArtifact(task,artifact)}}} else null,
                        if(available){{if(live()){onClose();export(task,artifact)}}} else null),ww())
                }
                if(coding!=null){
                    workspaceItems.removeAllViews()
                    val files=localFiles?.getOrNull()
                    if(files==null)workspaceItems.addView(label(tr("Папка недоступна","Workspace unavailable"),12f,colors.muted),ww())
                    else if(files.isEmpty())workspaceItems.addView(label(tr("Пока нет файлов","No files yet"),12f,colors.muted),ww())
                    else workspaceFileTree(workspaceItems,files,
                        {file->if(live()){onClose();openCodingSource(coding,file.path,file.sha256)}},
                        {file->if(live()){onClose();exportCodingFile(CodingFileTarget(coding.id,coding.conversationId,file.path,file.sha256))}})
                }
            }
        }
        return pane
    }

    /** Not a provider usage meter. Show only user input/attachments estimate
     * and actual durable reservations; historical calls are never replayed. */
    private fun contextLine(parent:LinearLayout,prompt:String,files:List<WorkInput>,task:WorkTask?){
        val estimate=WorkContextProjection.inputTokenEstimate(prompt,files.map{it.text},task?.addenda.orEmpty().map{it.text})
        val formatted=java.text.NumberFormat.getIntegerInstance(displayLocale()).format(estimate)
        parent.addView(label(tr("Ввод ≈ $formatted ток. · текст и вложения","Input ≈ $formatted tokens · text & attachments"),12f,colors.muted).apply{
            setPadding(dp(4),dp(2),dp(4),dp(2))
        },ww())
        parent.addView(label(tr("Оценка без служебного контекста и инструментов","Estimate excludes system context and tools"),11f,colors.muted).apply{
            setPadding(dp(4),0,dp(4),dp(3))
        },ww())
        if(task!=null){
            val limit=WorkRunner.modelCallLimit(task)
            val summary=tr("Попытки модели: ${task.modelCalls}/$limit","Model attempts: ${task.modelCalls}/$limit")
            val line=row().apply{setPadding(dp(4),dp(2),dp(4),dp(3))}
            line.addView(label(summary,12f,colors.muted),lp(0,-2,1f))
            line.addView(SparkContextMeter(this,SparkAccent.color(this,dark,SparkVisualStyle.palette(this,dark).accent),colors.line).apply{
                progress=(task.modelCalls.toLong()*1000/limit.coerceAtLeast(1)).coerceIn(0,1000).toInt()
            },lp(dp(36),dp(9)))
            parent.addView(line,ww())
        }
    }

    /** Scoped real directory tree, collapsed by default; flexible depth avoids
     * pushing text/download targets off narrow phone screens. */
    private fun workspaceFileTree(parent:LinearLayout,files:List<CodingWorkspace.FileInfo>,
                                  open:(CodingWorkspace.FileInfo)->Unit,save:(CodingWorkspace.FileInfo)->Unit){
        fun indent(view:View,depth:Int){
            val p=ww();p.marginStart=dp(depth.coerceAtMost(2)*9);view.layoutParams=p
        }
        fun render(nodes:List<WorkContextProjection.Node>,host:LinearLayout,depth:Int){
            nodes.forEach{node->
                val file=node.file
                if(file!=null){
                    val item=outputFileRow(file.path,size(file.sizeBytes.toLong()),file.path.substringAfterLast('.',""),{open(file)},{save(file)},node.name)
                    indent(item,depth);host.addView(item)
                }else{
                    val group=col()
                    val child=col().apply{visibility=View.GONE}
                    val folder=row().apply{minimumHeight=dp(48);setPadding(dp(6),0,dp(4),0);background=tap();isFocusable=true}
                    val title=label(node.name,14f,colors.ink,bold()).apply{maxLines=3;ellipsize=TextUtils.TruncateAt.END}
                    val arrow=label("›",18f,colors.muted).apply{gravity=Gravity.CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
                    folder.addView(arrow,lp(dp(20),dp(32)))
                    folder.addView(title,lp(0,-2,1f))
                    folder.addView(label(node.fileCount.toString(),12f,colors.muted,SparkTypography.mono(this)).apply{
                        setPadding(dp(4),0,dp(4),0)
                    },lp(-2,-2))
                    fun description(expanded:Boolean)=node.path+". "+tr("Файлов: ${node.fileCount}","Files: ${node.fileCount}")+". "+
                        if(expanded)tr("Свернуть папку","Collapse folder") else tr("Раскрыть папку","Expand folder")
                    folder.contentDescription=description(false)
                    folder.setOnClickListener{
                        val opening=child.visibility!=View.VISIBLE
                        if(opening&&child.childCount==0)render(node.children,child,depth+1)
                        child.visibility=if(opening)View.VISIBLE else View.GONE
                        arrow.rotation=if(opening)90f else 0f
                        folder.contentDescription=description(opening)
                    }
                    indent(folder,depth);group.addView(folder);group.addView(child,ww());host.addView(group,ww())
                }
            }
        }
        render(WorkContextProjection.tree(files),parent,0)
    }

    private fun codingAction(title:String,note:String="",action:()->Unit):LinearLayout=col().apply{
        gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(48);isFocusable=true;background=tap(Color.TRANSPARENT,12)
        setPadding(dp(7),dp(6),dp(7),dp(6))
        addView(label(title,14f,colors.ink,bold()).apply{
            setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE)
        },ww())
        if(note.isNotBlank())addView(label(note,12f,colors.muted),ww())
        setOnClickListener{action()}
    }

    private class CodingPanel(val sheet:Dialog,val body:LinearLayout,val viewport:ScrollView)
    private fun codingDialog(title:String):CodingPanel {
        val dialog=Dialog(host).also(::rememberDialog)
        val frame=col().apply{background=card(colors.surface,18);setPadding(dp(12),dp(6),dp(12),dp(10))}
        val head=row()
        head.addView(label(title,17f,face=bold()).apply{
            maxLines=3;ellipsize=TextUtils.TruncateAt.END
            if(Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
        },lp(0,-2,1f))
        head.addView(label("×",21f,colors.muted).apply{
            contentDescription=tr("Закрыть","Close");gravity=Gravity.CENTER;isFocusable=true
            background=tap();setOnClickListener{dialog.dismiss()}
        },lp(dp(48),dp(48)))
        frame.addView(head,ww())
        val content=col()
        frame.addView(content,ww())
        val sc=ScrollView(this).apply{
            isFillViewport=false;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(frame,ViewGroup.LayoutParams(-1,-2))
        }
        dialog.setContentView(sc)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply{
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT));setGravity(Gravity.BOTTOM);setDimAmount(.35f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        return CodingPanel(dialog,content,sc)
    }
    private fun showCodingPanel(panel:CodingPanel){
        if(!isVisible){activeDialogs.remove(panel.sheet);return}
        panel.sheet.show()
        panel.sheet.window?.setLayout(minOf(resources.displayMetrics.widthPixels-dp(18),dp(520)),-2)
    }

    private fun newSourceFile(task:WorkTask){
        val panel=codingDialog(tr("Новый файл","New file"))
        val path=edit("",tr("Путь, например src/main.js","Path, e.g. src/main.js"),false,256){}.apply{
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val body=edit("",tr("Исходный текст","Source"),true,CodingWorkspace.MAX_FILE_BYTES){}.apply{
            typeface=SparkTypography.mono(this@WorkController)
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        panel.body.addView(path,ww());gap(panel.body,8);panel.body.addView(body,ww());gap(panel.body,8)
        var saving=false
        panel.body.addView(button(tr("Создать","Create"),true){
            if(saving||WorkCoordinator.isActive())return@button
            val filename=path.text.toString().trim()
            val source=body.text.toString()
            if(!CodingWorkspace.validRelativePath(filename)||source.toByteArray().size>CodingWorkspace.MAX_FILE_BYTES){
                toast(tr("Проверь путь и размер файла (до 256 КиБ).","Check the path and size (up to 256 KiB)."));return@button
            }
            saving=true;body.isEnabled=false;path.isEnabled=false
            disk.execute{
                val lease=Any()
                val created=runCatching{
                    check(WorkExecutionLease.tryAcquireEditor(lease){true})
                    try{checkedCodingWorkspace(task.id,task.conversationId).write(filename,source,expectedSha256=null)}
                    finally{WorkExecutionLease.releaseEditor(lease)}
                }
                main{
                    if(!panel.sheet.isShowing)return@main
                    saving=false;body.isEnabled=true;path.isEnabled=true
                    created.onSuccess{
                        panel.sheet.dismiss()
                        if(isVisible&&page=="detail"&&(selected==task.id||selectedWorkId==task.conversationId)){
                            render();openCodingSource(task,it.path,it.sha256)
                        }
                    }.onFailure{
                        toast(tr("Файл не создан. Проверь имя, доступность папки и лимит.","Could not create file. Check name, workspace and quota."))
                    }
                }
            }
        },ww())
        showCodingPanel(panel)
    }
    private fun openCodingWorkspace(task:WorkTask){
        val panel=codingDialog(tr("Рабочая папка","Workspace files"))
        panel.body.addView(codingAction(tr("Терминал","Terminal"),tr("Только файлы этого чата","Only files in this chat")){
            panel.sheet.dismiss();openCodingTerminal(task)
        },ww())
        if(!WorkCoordinator.isActive())panel.body.addView(codingAction(tr("Новый файл","New file"),tr("Создать в папке проекта","Create in the project folder")){
            panel.sheet.dismiss();newSourceFile(task)
        },ww())
        if(!WorkCoordinator.isActive())panel.body.addView(codingAction(tr("Импортировать файл","Import a file"),
            tr("Текст UTF‑8, до 256 КБ","UTF-8 text, up to 256 KB")){
            panel.sheet.dismiss();pickCodingFile(task)
        },ww())
        val listing=col()
        panel.body.addView(listing,ww())
        fun load(){
            listing.removeAllViews()
            listing.addView(label(tr("Открываю список…","Opening files…"),13f,colors.muted),ww())
            disk.execute{
                val files=runCatching{checkedCodingWorkspace(task.id,task.conversationId).list()}
                main{
                    if(!panel.sheet.isShowing)return@main
                    listing.removeAllViews()
                    files.onSuccess{stored->
                        if(stored.isEmpty())listing.addView(label(tr("В этой папке пока нет файлов.","This workspace is empty."),13f,colors.muted),ww())
                        if(stored.isNotEmpty()){
                            val revision=ProjectArchive.revision(stored)
                            listing.addView(label("Monolith Code · "+revision.take(10),12f,colors.muted),ww())
                            if(stored.any{it.path=="index.html"}){
                                listing.addView(codingAction(tr("Собрать APK из HTML · эксперимент","Build HTML APK · experimental"),
                                    tr("Локальная игра без сетевых разрешений. Отдельный пакет для каждого проекта.",
                                       "Offline game without network permissions. One package per project.")){
                                    panel.sheet.dismiss()
                                    fun exportGame(sign:Boolean){
                                        val name=if(sign)"Monolith-game.apk" else "Monolith-unsigned.apk"
                                        exportCodingFile(CodingFileTarget(task.id,task.conversationId,name,revision,offline=true,signedGame=sign))
                                    }
                                    sheet(tr("Подпись игры","Game signing"),
                                        tr("Для этого проекта будет создан ключ в Android Keystore. После удаления Monolith ключ пропадёт. Установку выполняешь отдельно. Подписывай только проверенный код.",
                                           "A project key will be stored in Android Keystore. Uninstalling Monolith removes it. Installation is separate. Only sign code you trust."),
                                        listOf(tr("Подписать на устройстве","Sign on device") to {exportGame(true)},
                                            tr("Без подписи","Unsigned") to {exportGame(false)},tr("Отмена","Cancel") to {}))
                                },ww())
                            }
                            listing.addView(codingAction(tr("Сохранить исходники в ZIP","Export sources as ZIP"),
                                tr("Все файлы этой папки (${stored.size}). Для Kotlin и Java нужен Android SDK.",
                                   "All files in this workspace (${stored.size}). Kotlin and Java require an external Android SDK.")){
                                panel.sheet.dismiss()
                                exportCodingFile(CodingFileTarget(task.id,task.conversationId,"sources.zip",revision,true))
                            },ww())
                        }
                        workspaceFileTree(listing,stored,
                            {file->panel.sheet.dismiss();openCodingSource(task,file.path,file.sha256)},
                            {file->panel.sheet.dismiss();exportCodingFile(CodingFileTarget(task.id,task.conversationId,file.path,file.sha256))})
                    }.onFailure{listing.addView(label(tr("Папка недоступна","Workspace unavailable"),13f,colors.muted),ww())}
                    listing.addView(codingAction(tr("Обновить список","Refresh files")){load()},ww())
                }
            }
        }
        showCodingPanel(panel);load()
    }

    private fun pickCodingFile(task:WorkTask){
        if(codingImport!=null||codingExport!=null||exportTask!=null)return
        codingImport=CodingImportTarget(task.id,task.conversationId)
        try{
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{
                addCategory(Intent.CATEGORY_OPENABLE);type="*/*"
            },CODING_IMPORT)
        }catch(_:Exception){codingImport=null;toast(tr("Не удалось открыть выбор файла","Could not open the file picker"))}
    }

    private fun importCodingFile(target:CodingImportTarget,uri:Uri){
        if(uri.scheme!="content")return
        terminalDisk.execute{
            val copied=runCatching{
                // Only the URI selected by the user. No path is taken from it.
                val name=contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use{cursor->
                    if(cursor.moveToFirst())cursor.getString(0) else null
                }?.let{java.text.Normalizer.normalize(it,java.text.Normalizer.Form.NFC)}
                check(!name.isNullOrBlank()&&name.length<=64&&name.none{it=='/'||it=='\\'}){"name"}
                val bytes=checkNotNull(contentResolver.openInputStream(uri)).use{input->
                    val out=java.io.ByteArrayOutputStream()
                    val buffer=ByteArray(8192)
                    while(true){
                        check(!Thread.currentThread().isInterrupted)
                        val read=input.read(buffer)
                        if(read<0)break
                        check(read>0&&out.size()+read<=CodingWorkspace.MAX_FILE_BYTES){"size"}
                        out.write(buffer,0,read)
                    }
                    out.toByteArray()
                }
                val source=Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
                val lease=Any()
                check(WorkExecutionLease.tryAcquireEditor(lease){true}){"busy"}
                try{
                    checkedCodingWorkspace(target.taskId,target.workId).write(name,source,expectedSha256=null)
                }finally{WorkExecutionLease.releaseEditor(lease)}
            }
            main{
                copied.onSuccess{
                    toast(tr("Копия добавлена в рабочую папку","Copy added to workspace"))
                    if(resumed&&page=="detail")codingTurn(selected.orEmpty())?.takeIf{it.conversationId==target.workId}
                        ?.let{openFiles()}
                }.onFailure{error->
                    val message=when{
                        error is CodingWorkspaceException&&error.code=="exists"->tr("Файл с таким именем уже есть. Копии не заменены.","That name already exists. Nothing was replaced.")
                        error.message=="busy"->tr("Рабочая папка занята. Попробуй после завершения.","Workspace is busy. Try again after the task finishes.")
                        else->tr("Не удалось импортировать. Нужен текст UTF‑8 до 256 КБ и простое имя.","Could not import. Use UTF-8 text up to 256 KB with a simple name.")
                    }
                    toast(message)
                }
            }
        }
    }

    private fun codingDigest(bytes:ByteArray):String =
        CodingWorkspace.sha256(bytes)

    private fun openCodingSource(task:WorkTask,path:String,expectedSha256:String?=null,problemLine:Int?=null){
        disk.execute{
            val data=runCatching{checkedCodingWorkspace(task.id,task.conversationId).readBytes(path).also{bytes->
                check(expectedSha256==null||codingDigest(bytes)==expectedSha256)
            }}
            main{
                if(!isVisible||page!="detail"||selected!=task.id&&selectedWorkId!=task.conversationId)return@main
                data.onFailure{toast(tr("Файл изменился или недоступен","File changed or unavailable"))}
                data.onSuccess{bytes->
                    val source=bytes.toString(Charsets.UTF_8)
                    val target=CodingFileTarget(task.id,task.conversationId,path,codingDigest(bytes))
                    if(problemLine!=null && !WorkCoordinator.isActive()){
                        editCodingFile(task,target,source,problemLine)
                        return@onSuccess
                    }
                    val panel=codingDialog(path)
                    val cap=16_000
                    val clipped=source.take(cap).let{if(it.lastOrNull()?.isHighSurrogate()==true)it.dropLast(1) else it}
                    panel.body.addView(label(size(bytes.size.toLong())+
                        if(source.length>clipped.length)tr(" · часть текста"," · partial preview") else "",12f,colors.muted),ww())
                    val web=isCodingWebFile(path)
                    val stackActions=resources.configuration.fontScale>1.3f||
                        resources.displayMetrics.widthPixels<dp(320)
                    val actions=if(stackActions)col() else row()
                    fun action(title:String,run:()->Unit){
                        actions.addView(button(title){panel.sheet.dismiss();run()}.apply{
                            textSize=13f;minimumHeight=dp(48);setPadding(dp(3),dp(7),dp(3),dp(7))
                        },if(stackActions)ww() else lp(0,-2,1f))
                    }
                    if(web&&InlineWidgetMarkup.supported(source))action(tr("Просмотр","Preview")){previewCodingWeb(task,target)}
                    if(!WorkCoordinator.isActive())action(tr("Править","Edit")){editCodingFile(task,target,source)}
                    action(tr("Сохранить","Save copy")){exportCodingFile(target)}
                    panel.body.addView(actions,ww())
                    val initial=WorkContextProjection.preview(clipped,10,1200)
                    val code=label(if(source.isEmpty())tr("Пустой файл","Empty file") else if(initial.shortened)initial.text+"\n…" else clipped,
                        13f,colors.ink,SparkTypography.mono(this)).apply{
                        setTextIsSelectable(true);setPadding(dp(9),dp(7),dp(9),dp(7));background=card(colors.soft,10)
                    }
                    panel.body.addView(code,ww())
                    if(initial.shortened){
                        var expanded=false
                        panel.body.addView(button(tr("Развернуть исходник","Expand source")){
                            // Replaced below with a listener on the actual toggle.
                        }.apply{
                            textSize=13f
                            setOnClickListener{
                                expanded=!expanded
                                code.text=if(expanded)clipped else initial.text+"\n…"
                                text=if(expanded)tr("Свернуть исходник","Collapse source") else tr("Развернуть исходник","Expand source")
                            }
                        },ww())
                    }
                    showCodingPanel(panel)
                }
            }
        }
    }

    private fun previewCodingWeb(task:WorkTask,target:CodingFileTarget,sourceFallback:Boolean=false){
        disk.execute{
            val data=runCatching{
                val workspace=checkedCodingWorkspace(task.id,task.conversationId)
                if(target.path.endsWith(".svg",true)){
                    val bytes=workspace.readBytes(target.path)
                    check(codingDigest(bytes)==target.sha256)
                    val content=bytes.toString(Charsets.UTF_8)
                    check(InlineWidgetMarkup.supported(content))
                    CodingPreview.Result(content,emptyList())
                }else CodingPreview.bundle(workspace,target.path,target.sha256)
            }
            main{
                if(!isVisible||page!="detail"||selected!=task.id&&selectedWorkId!=task.conversationId)return@main
                data.onFailure{
                    toast(tr("Не удалось открыть предпросмотр","Could not open preview"))
                    if(sourceFallback)openCodingSource(task,target.path,target.sha256)
                }
                data.onSuccess{prepared->
                    val panel=codingDialog(target.path.substringAfterLast('/'))
                    val viewer=InlineWidgets(this,sparkDefaults=false)
                    val widgetKey="work-file:"+codingDigest(prepared.html.toByteArray())
                    val holder=FrameLayout(this)
                    panel.body.addView(label(if(prepared.warnings.isNotEmpty())tr("Предпросмотр ограничен: не все стили и скрипты подключены.","Preview limited: not all styles and scripts were loaded.")
                        else tr("Локальный предпросмотр · без сети","Local preview · offline"),12f,colors.muted),ww());gap(panel.body,5)
                    if(!WorkCoordinator.isActive())for(n in prepared.problemLines){
                        panel.body.addView(codingAction(tr("Проверить подключение · строка $n","Check resource · line $n")){
                            panel.sheet.dismiss()
                            openCodingSource(task,target.path,target.sha256,n)
                        },ww())
                    }
                    panel.body.addView(holder,lp(-1,dp(viewer.heightDp(widgetKey))))
                    panel.body.addView(codingAction(tr("Исходник","Source")){panel.sheet.dismiss();openCodingSource(task,target.path,target.sha256)},ww())
                    panel.body.addView(codingAction(tr("Сохранить копию","Save a copy")){panel.sheet.dismiss();exportCodingFile(target)},ww())
                    panel.sheet.setOnDismissListener{
                        viewer.clear()
                        if(activeCodingPreview?.first===viewer)activeCodingPreview=null
                    }
                    activeCodingPreview?.first?.clear()
                    activeCodingPreview=viewer to panel.viewport
                    viewer.begin(widgetKey);viewer.add(widgetKey,prepared.html,dark,holder)
                    showCodingPanel(panel)
                    panel.viewport.post{if(panel.sheet.isShowing){
                        viewer.end(panel.viewport);if(resumed)viewer.resume(panel.viewport)else viewer.pause()
                    }}
                }
            }
        }
    }

    private fun editCodingFile(task:WorkTask,target:CodingFileTarget,source:String,problemLine:Int?=null){
        val panel=codingDialog(tr("Редактировать файл","Edit file"))
        panel.body.addView(label(target.path,13f,colors.muted),ww());gap(panel.body,6)
        var value=source
        val editor=edit(source,tr("Исходный текст","Source text"),true,CodingWorkspace.MAX_FILE_BYTES){value=it}.apply{
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface=SparkTypography.mono(this@WorkController);textSize=14f;minLines=4;maxLines=12
        }
        panel.body.addView(editor,ww());gap(panel.body,6)
        if(problemLine!=null){
            val offset=source.lineSequence().take(problemLine-1).sumOf{it.length+1}
            editor.post{
                editor.requestFocus()
                editor.setSelection(offset.coerceIn(0,editor.length()))
            }
        }
        var saving=false
        var control:TextView?=null
        val save=button(tr("Сохранить","Save"),true){
            if(saving||value==source)return@button
            val fixed=value
            saving=true;editor.isEnabled=false;control?.isEnabled=false
            disk.execute{
                val lease=Any()
                val saved=runCatching{
                    check(WorkExecutionLease.tryAcquireEditor(lease){true}){"busy"}
                    try{checkedCodingWorkspace(target.taskId,target.workId).write(target.path,fixed,target.sha256)}
                    finally{WorkExecutionLease.releaseEditor(lease)}
                }
                main{
                    // A local edit does not change the durable task revision. Refresh
                    // visible evidence even when the editor was dismissed mid-write;
                    // a previously matching receipt must not retain an export button.
                    val stillInScope=isVisible&&page=="detail"&&(selected==target.taskId||conversation(selected)?.id==target.workId)
                    if(saved.isSuccess){
                        if(stillInScope)render()
                        if(panel.sheet.isShowing){
                            panel.sheet.dismiss()
                            if(stillInScope)openCodingSource(task,target.path,saved.getOrThrow().sha256)
                        }
                    }else if(panel.sheet.isShowing){
                        saving=false;editor.isEnabled=true;control?.isEnabled=true
                        toast(tr("Не сохранено: файл изменился, занят или превышен лимит","Not saved: changed, busy or outside limits"))
                    }
                }
            }
        }.apply{textSize=14f}
        control=save
        panel.body.addView(codingAction(tr("Сравнить с оригиналом","Compare with original")){
            if(value==source)toast(tr("Нет изменений","No changes"))
            else{
                val change=SourceChange.between(source,value)
                val title=tr("Строка ","Line ")+change.line+" · −"+change.removed.length+" / +"+change.added.length
                sheet(title,target.path,listOf(tr("Вернуться","Back") to {}),change.preview())
            }
        },ww())
        panel.body.addView(save,ww())
        showCodingPanel(panel)
    }
    private fun exportCodingFile(target:CodingFileTarget){
        if(codingExport!=null||exportTask!=null)return
        codingExport=target
        try{
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
                addCategory(Intent.CATEGORY_OPENABLE);type=if(target.offline)"application/vnd.android.package-archive" else if(target.archive)"application/zip" else "application/octet-stream"
                putExtra(Intent.EXTRA_TITLE,target.path.substringAfterLast('/'))
            },CODING_EXPORT)
        }catch(_:Exception){codingExport=null;toast(tr("Не удалось выбрать место сохранения","Could not choose a save location"))}
    }
    private fun saveCodingFile(target:CodingFileTarget,uri:Uri){
        if(uri.scheme!="content")return
        disk.execute{
            val saved=runCatching{
                val workspace=checkedCodingWorkspace(target.taskId,target.workId)
                val bytes=if(target.offline)OfflineApk.create(workspace,target.sha256){path->
                    host.assets.open(path).use{it.readBytes()}
                }.let{unsigned->
                    val apk=if(target.signedGame)GameKey.sign(workspace.offlineProjectId,unsigned) else unsigned
                    check(ProjectArchive.revision(workspace.list())==target.sha256)
                    apk
                } else if(target.archive)ProjectArchive.create(workspace,target.sha256)
                    else workspace.readBytes(target.path).also{check(codingDigest(it)==target.sha256)}
                ExportStaging.writeVerifiedBytes(bytes,openDestination={contentResolver.openOutputStream(uri,"wt")},
                    readDestination={contentResolver.openInputStream(uri)})
            }
            main{
                toast(if(target.offline && target.signedGame && saved.isSuccess)tr("APK подписан и сохранён. Запуск не проверен.","Signed APK saved. Launch untested.")
                    else if(target.offline && target.signedGame)tr("Сборка, подпись или запись не подтверждены. Проверь ресурсы и ключ.","Build, signing or export not confirmed. Check resources and key.")
                    else if(target.offline && saved.isSuccess)tr("APK сохранён без подписи. Установка пока недоступна.","Unsigned APK saved. Signing required.")
                    else if(target.offline)tr("APK не подтверждён. Проверь ресурсы и обнови список файлов.","APK unverified. Check resources and refresh files.")
                    else if(saved.isSuccess)tr("Копия сохранена","Copy saved")
                    else tr("Запись копии не подтверждена. Проверь выбранный файл.","Copy could not be verified. Check the selected file."))
            }
        }
    }

    private fun terminalOutput(body:LinearLayout,receipt:CodingTerminal.Result){
        val suffix=if(receipt.truncated)tr(" · вывод сокращён"," · output truncated") else ""
        body.addView(label(tr("Код выхода: ","Exit code: ")+receipt.exitCode+suffix,12f,colors.muted),ww())
        fun outputBlock(name:String,value:String){
            if(value.isEmpty())return
            gap(body,6);body.addView(label(name,12f,colors.muted),ww())
            body.addView(label(value,13f,colors.ink,SparkTypography.mono(this)).apply{
                setTextIsSelectable(true);setPadding(dp(7),dp(5),dp(7),dp(5));background=card(colors.soft,10)
            },ww())
        }
        outputBlock("stdout",receipt.stdout);outputBlock("stderr",receipt.stderr)
    }

    private fun renderCodingReceipt(body:LinearLayout,receipt:WorkCodingReceipt){
        if(receipt.tool in setOf("web_search","web_read")){
            val sources=WorkResultProjection.sources(listOf(receipt))
            if(sources.isNotEmpty()){renderCodingSources(body,sources);return}
        }
        val parsed=receipt.result?.let{runCatching{org.json.JSONObject(it)}.getOrNull()}
        fun line(value:String,color:Int=colors.ink){
            body.addView(label(value,13f,color).apply{setTextIsSelectable(true)},ww())
        }
        val payload=parsed?.optJSONObject("data")
        if(parsed?.opt("recovery")=="verified_current")
            line(tr("Подтверждена текущая версия после прерывания. Повторной записи не было.",
                "Current version verified after interruption. Nothing was written again."),colors.muted)
        when{
            receipt.tool=="terminal"->WorkResultProjection.terminals(listOf(receipt)).firstOrNull()?.let{
                terminalOutput(body,it.result)
            }?:line(tr("Подтверждённый вывод недоступен","Verified output unavailable"),colors.muted)
            parsed?.has("result")==true->line(tr("Результат не отображён. Статус действия сохранён.","Output was withheld; the action status was saved."),colors.muted)
            receipt.success==false->{
                line(tr("Действие не выполнено","Action failed"),colors.muted)
                parsed?.optString("message")?.takeIf{it.isNotBlank()}?.let{line(it)}
            }
            receipt.tool in setOf("web_search","web_read")->line(tr("Подтверждённые ссылки недоступны","Verified links unavailable"),colors.muted)
            payload!=null&&receipt.tool=="files_list"->{
                val files=payload.optJSONArray("files")
                if(files==null||files.length()==0)line(tr("Нет файлов","No files"),colors.muted)
                else for(i in 0 until files.length()){
                    files.optJSONObject(i)?.optString("path")?.takeIf{it.isNotBlank()}?.let{line(it)}
                }
                if(payload.optBoolean("truncated"))line(tr("Список сокращён","List truncated"),colors.muted)
            }
            payload!=null->{
                payload.optString("path").takeIf{it.isNotBlank()}?.let{line(it)}
                if(payload.has("sizeBytes"))line(size(payload.optLong("sizeBytes").coerceAtLeast(0)),colors.muted)
                if(receipt.tool=="file_read"&&payload.optInt("endLine")>0){
                    line(tr("Прочитаны строки ","Read lines ")+payload.optInt("startLine")+"–"+payload.optInt("endLine"),colors.muted)
                    if(payload.optBoolean("truncated"))line(tr("Доступна часть текста; чтение можно продолжить.","Text excerpt; reading can continue."),colors.muted)
                }
            }
            else->line(tr("Вывод не сохранён","Output was not saved"),colors.muted)
        }
    }

    private fun openCodingTerminal(task:WorkTask){
        val panel=codingDialog(tr("Терминал","Terminal"))
        panel.body.addView(label(tr("Локально, без сети. Список команд: help.","Local, offline. Type help for commands."),12f,colors.muted),ww())
        gap(panel.body,5)
        val input=row()
        val field=edit("",tr("Команда","Command"),false,CodingTerminal.MAX_COMMAND_CHARS){}.apply{
            typeface=SparkTypography.mono(this@WorkController);textSize=14f;minimumHeight=dp(48)
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_GO
        }
        input.addView(field,lp(0,-2,1f))
        val cancelled=AtomicBoolean(false)
        var busy=false
        val result=col()
        var runButton:TextView?=null
        fun run(){
            val command=field.text.toString().trim()
            if(command.isBlank()||busy||cancelled.get())return
            busy=true;runButton?.isEnabled=false
            result.removeAllViews()
            result.addView(label(tr("Выполняю команду…","Running command…"),13f,colors.muted),ww())
            terminalDisk.execute{
                val output=runCatching{
                    val workspace=checkedCodingWorkspace(task.id,task.conversationId)
                    val check: () -> Unit = {
                        if(cancelled.get()||Thread.currentThread().isInterrupted)throw CancellationException()
                    }
                    CodingTerminal.run(workspace,command,{ source -> QuickJsSandbox.run(host,source,check) },check)
                }
                main{
                    if(!panel.sheet.isShowing)return@main
                    busy=false;runButton?.isEnabled=true;result.removeAllViews()
                    output.onFailure{result.addView(label(tr("Не удалось выполнить команду","Could not run command"),13f,colors.muted),ww())}
                    output.onSuccess{receipt->terminalOutput(result,receipt)}
                }
            }
        }
        runButton=label("↵",21f,colors.ink,bold()).apply{
            gravity=Gravity.CENTER;isFocusable=true;background=tap();contentDescription=tr("Выполнить команду","Run command")
            setOnClickListener{run()}
        }
        input.addView(runButton,lp(dp(48),dp(48)))
        field.setOnEditorActionListener{_,action,_->
            if(action==android.view.inputmethod.EditorInfo.IME_ACTION_GO){run();true}else false
        }
        panel.body.addView(input,ww());gap(panel.body,7);panel.body.addView(result,ww())
        panel.sheet.setOnDismissListener{cancelled.set(true)}
        showCodingPanel(panel)
    }

    private fun size(bytes:Long)=if(bytes<1024)tr("$bytes Б","$bytes B") else tr("${bytes/1024} КБ","${bytes/1024} KB")
    private fun openArtifact(task:WorkTask,artifact:WorkArtifact){
        if(WorkDocumentText.document(artifact.format)){DocumentEditorActivity.launchWork(host,task.id,artifact.id);return}
        val textual=artifact.format in setOf(ArtifactFormat.TXT,ArtifactFormat.MD,ArtifactFormat.CSV,ArtifactFormat.JSON,ArtifactFormat.HTML)
        if(textual)disk.execute{
            val result=runCatching{
                val input=checkNotNull(repository.openArtifact(task.id,artifact.id))
                input.use{
                    val out=java.io.ByteArrayOutputStream()
                    val buffer=ByteArray(8192)
                    while(out.size()<80_001){
                        val n=it.read(buffer,0,minOf(buffer.size,80_001-out.size()))
                        if(n<=0)break
                        out.write(buffer,0,n)
                    }
                    val bytes=out.toByteArray()
                    String(bytes.copyOf(minOf(bytes.size,80_000)),Charsets.UTF_8)+if(bytes.size>80_000)tr("\n\n… Предпросмотр сокращён.","\n\n… Preview truncated.") else ""
                }
            }
            main{
                if(!isVisible||page!="detail"||selected!=task.id&&selectedWorkId!=task.conversationId)return@main
                result.onSuccess{previewText(artifact.name,it,if(artifact.format==ArtifactFormat.HTML)tr("HTML: только исходный текст, без выполнения","HTML: source only, no execution") else artifact.format.label,
                    tr("Сохранить файл","Save file") to {export(task,artifact)})}.onFailure{toast(tr("Файл недоступен","File unavailable"))}
            }
        }else export(task,artifact)
    }
    private fun export(task:WorkTask,artifact:WorkArtifact){
        if(exportTask!=null||codingExport!=null)return
        exportTask=task.id;exportArtifact=artifact.id
        try{
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
                addCategory(Intent.CATEGORY_OPENABLE);type=artifact.mime;putExtra(Intent.EXTRA_TITLE,artifact.name)
            },EXPORT)
        }catch(_:Exception){exportTask=null;exportArtifact=null;toast(tr("Нет системного выбора папки","No system save picker available"))}
    }
    private fun saveArtifact(taskId:String,artifactId:String,uri:Uri){
        if(uri.scheme!="content")return
        val app=applicationContext
        disk.execute{
            val result=runCatching{
                val artifact=checkNotNull(repository.getWorkTask(taskId)?.artifacts?.firstOrNull{it.id==artifactId})
                val staged=ExportStaging.stageOwnedStream(app,artifact.name,artifact.format,artifact.sizeBytes){
                    repository.openArtifact(taskId,artifactId)
                }
                try{
                    check(repository.getWorkTask(taskId)?.artifacts?.singleOrNull{it.id==artifactId}==artifact)
                    ExportStaging.commit(app,staged,openDestination={app.contentResolver.openOutputStream(uri,"wt")},
                        readDestination={app.contentResolver.openInputStream(uri)})
                }finally{ExportStaging.release(app,staged)}
                artifact
            }
            main{
                result.onSuccess{artifact->
                    sheet(tr("Файл сохранён","File saved"),artifact.name,listOf(tr("Готово","Done") to {},tr("Открыть файл","Open file") to {
                        try{startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,artifact.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}
                        catch(_:Exception){toast(tr("Нет приложения для открытия этого формата","No app available for this format"))}
                    }))
                }.onFailure{toast(tr("Запись не подтверждена. Проверь выбранный файл.","Save could not be verified. Check the selected file."))}
            }
        }
    }
    private fun documentPreviewNote(file:WorkInput)=when{
        file.original!=null&&file.text.isBlank()->tr("Исходник сохранён; нет текста в предпросмотре.","Original retained; no extracted preview text.")
        file.original!=null&&file.truncated->tr("Исходник сохранён; здесь только предварительный фрагмент.","Original retained; only a preview excerpt is shown.")
        file.original!=null->tr("Исходник сохранён · извлечённый текст","Original retained · extracted text")
        file.truncated->tr("Сохранена только часть текста; исходник недоступен.","Only an extracted excerpt was saved; original unavailable.")
        else->tr("Извлечённый текст","Extracted text")
    }
    private fun previewText(title:String,text:String,subtitle:String="",extra:Pair<String,()->Unit>?=null){
        val actions=mutableListOf(tr("Закрыть","Close") to {})
        extra?.let{actions.add(it)}
        sheet(title,subtitle,actions,text.ifBlank{tr("Пусто","Empty")})
    }
    private fun sheet(title:String,message:String,actions:List<Pair<String,()->Unit>>,document:String?=null){
        if(!isVisible)return
        val dialog=Dialog(host).also(::rememberDialog)
        val panel=col().apply{background=card(colors.surface,18);setPadding(dp(15),dp(10),dp(15),dp(12))}
        val head=row();head.addView(label(title,17f,face=bold()).apply{maxLines=3;ellipsize=TextUtils.TruncateAt.END},lp(0,-2,1f))
        head.addView(label("×",21f,colors.muted,bold()).apply{gravity=Gravity.CENTER;background=tap();isFocusable=true
            contentDescription=tr("Закрыть","Close");setOnClickListener{dialog.dismiss()}},lp(dp(48),dp(48)))
        panel.addView(head,ww())
        if(message.isNotBlank()){gap(panel,3);panel.addView(label(message,13f,colors.muted),ww())}
        if(document!=null){
            gap(panel,10)
            val sc=ScrollView(this).apply{addView(label(document,13f,face=sans).apply{
                setTextIsSelectable(true);setPadding(dp(8),dp(7),dp(8),dp(7))
            });background=card(colors.soft,14)}
            panel.addView(sc,lp(-1,minOf(dp(310),(resources.displayMetrics.heightPixels*.45).toInt())))
        }
        val visibleActions=actions.filterNot{it.first==tr("Закрыть","Close")}
        if(visibleActions.isNotEmpty())gap(panel,8)
        visibleActions.forEachIndexed{i,(name,action)->
            if(i>0)gap(panel,3)
            panel.addView(button(name,i==visibleActions.lastIndex&&actions.size>1){dialog.dismiss();action()}.apply{textSize=14f},ww())
        }
        val outer=ScrollView(this).apply{addView(panel,ViewGroup.LayoutParams(-1,-2))}
        dialog.setContentView(outer);dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply{setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT));setGravity(Gravity.BOTTOM);setDimAmount(.42f)}
        dialog.show();dialog.window?.setLayout(minOf(resources.displayMetrics.widthPixels-dp(32),dp(520)), -2)
    }
    companion object{
        const val EXTRA_HISTORY="spark_work_history"
        private const val EXTRA_SCOPE_BASE="spark_work_scope_base"
        private const val EXTRA_SCOPE_MODEL="spark_work_scope_model"
        private const val EXTRA_CONFIGURED_EFFORT="spark_work_configured_effort"
        private const val EXTRA_WEB_SEARCH_PROVIDER="spark_work_web_search_provider"
        private const val EXTRA_REASON_IDS="spark_work_reason_ids"
        private const val EXTRA_REASON_LABELS="spark_work_reason_labels"
        private const val EXTRA_REASON_SOURCES="spark_work_reason_sources"
        internal fun intent(context:android.content.Context,options:ChatSettings,choices:List<ReasoningChoice>)=
            Intent(context,WorkActivity::class.java).apply{
                val actual=choices.distinctBy{it.id}.take(16)
                putExtra(EXTRA_SCOPE_BASE,options.baseUrl.trimEnd('/'))
                putExtra(EXTRA_SCOPE_MODEL,options.model)
                putExtra(EXTRA_CONFIGURED_EFFORT,options.reasoning)
                putExtra(EXTRA_WEB_SEARCH_PROVIDER,options.webSearchProvider.id)
                putStringArrayListExtra(EXTRA_REASON_IDS,ArrayList(actual.map{it.id}))
                putStringArrayListExtra(EXTRA_REASON_LABELS,ArrayList(actual.map{it.label}))
                putStringArrayListExtra(EXTRA_REASON_SOURCES,ArrayList(actual.map{it.source.name}))
            }
        private const val IMPORT=91
        private const val EXPORT=92
        private const val CODING_EXPORT=93
        private const val CODING_IMPORT=94
        private val drafts=ConcurrentHashMap<String,List<WorkInput>>()
        private val composeDraftLock=WorkSourceLifecycle.lock
        private val retiredDraftSources=HashSet<String>()
        private var latestComposeDraft:ComposeDraft?=null
        private var activeComposeOwner:String?=null
        private var composeDraftVersion=0L
        private val deletedDraftParents=HashSet<String>()

        /** Called only by the coordinator after confirmed local chat deletion.
         * The global unsent editor may reference one exact deleted parent;
         * an unrelated new-chat draft must survive even during recovery. */
        internal fun clearLinkedComposeDraft(context:android.content.Context,taskId:String):Boolean=synchronized(composeDraftLock){
            runCatching{
                deletedDraftParents.add(taskId)
                val memory=latestComposeDraft?.takeIf{it.parentId==taskId}
                val retired=memory?.files.orEmpty().filter{it.original!=null}.map{it.id}.toSet()
                check(WorkspaceRepository(context).clearSourceDraftForParent(taskId,retired))
                if(memory!=null){
                    latestComposeDraft?.id?.let{drafts.remove(it)}
                    latestComposeDraft=null;++composeDraftVersion
                }
                true
            }.getOrDefault(false)
        }
    }
}

/** Backward-compatible notification/old launcher destination. New Spark uses
 * MainActivity's retained controller; this Activity never presents Work content. */
class WorkActivity : Activity(){
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        startActivity(Intent(this,MainActivity::class.java).apply{
            putExtras(intent);putExtra(MainActivity.EXTRA_MODE,"work")
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
        finish();overridePendingTransition(0,0)
    }
    companion object {
        const val EXTRA_HISTORY=WorkController.EXTRA_HISTORY
        internal fun intent(context:android.content.Context,options:ChatSettings,choices:List<ReasoningChoice>)=WorkController.intent(context,options,choices)
        internal fun clearLinkedComposeDraft(context:android.content.Context,taskId:String)=WorkController.clearLinkedComposeDraft(context,taskId)
    }
}
