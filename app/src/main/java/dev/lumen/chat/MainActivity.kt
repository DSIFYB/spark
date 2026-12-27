package dev.lumen.chat

import android.app.Activity
import android.app.Dialog
import android.content.DialogInterface
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.net.URI
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private data class Palette(val bg:Int,val surface:Int,val soft:Int,val line:Int,val ink:Int,val muted:Int,val accent:Int,val paper:Int)
    private lateinit var colors:Palette
    private lateinit var sans:Typeface
    private lateinit var readingSans:Typeface
    private lateinit var serif:Typeface
    private lateinit var mediumFace:Typeface
    private val ui = Handler(Looper.getMainLooper())
    private val disk = Executors.newSingleThreadExecutor()
    private val net = Executors.newCachedThreadPool()
    private lateinit var store:ChatStore
    private var imageSettings=SparkImageSettings()
    private var imageSettingsUnreadable=false
    private var imageSettingsSaving=false
    private val generatedImageThumbs=lazy(LazyThreadSafetyMode.NONE){SparkGeneratedImageThumbs(applicationContext)}
    private var pendingImageExport:SparkImageTarget?=null
    private lateinit var importer:AttachmentImporter
    private lateinit var settings:ChatSettings
    private var key = ""
    private var memory = ""
    private var memoryScope:String?=null
    private var memoryChatId:String?=null
    private var profileMemory=ProfileMemorySnapshot()
    private var memoryEndpoint=""
    private var memoryReady=false
    private var memoryLoadSerial=0L
    private var reloadAgentMemoryOnLoad=false
    private var reloadProfileMemoryOnLoad=false
    private var projects:List<ChatProject> = emptyList()
    private var projectBusy=false
    private var pendingProjectImportId:String?=null
    private var pendingProjectResult:Pair<String,android.net.Uri>?=null
    private var agentProfile:AgentProfile?=null
    private var agentProject:ChatProject?=null
    private var chats:List<ChatThread> = emptyList()
    private var active:ChatThread? = null
    private var models:List<ModelInfo> = emptyList()
    private var catalogFromPreset=false
    private var page = "loading"
    private val startupRoutes=SparkStartupRoutes()
    private var workController:WorkController?=null
    private var pendingWorkHostState:Bundle?=null
    private var pendingWorkActivityResult:Triple<Int,Int,Intent?>?=null
    private var settingsReturnWork=false
    private var unifiedWorkOwner:String?=null
    private var unifiedWorkGroups:List<WorkConversation> = emptyList()
    private var unifiedWorkSerial=0L
    private var observedWorkRevision=0L
    private var unifiedWorkStatus:TextView?=null
    private var unifiedWorkStatusTask:String?=null
    private data class UnifiedExport(val owner:String,val task:String,val file:String,val original:Boolean)
    private var pendingUnifiedArtifact:UnifiedExport?=null
    private val modeBodyMount=SparkModeBodyMount(::motionOn,::dp)
    private fun finishModeMotion()=modeBodyMount.finish()
    private fun mountConversationBody(host:FrameLayout,incoming:View)=
        modeBodyMount.mount(host,incoming,appBody,drawer==null)
    private var pendingAlarmReceiptAnimation:String?=null
    private val navigationModeChat=SparkNavigation.Mode.CHAT
    private val conversationViewport=SparkConversationViewport(
        currentView={threadScroll},currentContent={content},currentChatId={active?.id},inChat={page=="chat"},
        endThreshold={dp(56)},motionOn=::motionOn,recentTrailToggle={activityTrailToggledAt},jumpChanged=::updateJump
    )
    private fun readAnchor(view:ScrollView)=conversationViewport.readAnchor(view)
    private fun rememberChatViewport(){
        if(page!="chat")return
        val chat=active?.takeIf{!it.temporary} ?:return
        val view=threadScroll?.takeIf{chatViewId==chat.id&&it.isAttachedToWindow} ?:return
        val anchor=readAnchor(view)
        val field=input
        SparkNavigationSession.dispatch(SparkNavigation.Event.Snapshot(SparkNavigation.Route(navigationModeChat,chat.id),
            SparkNavigation.ViewState(anchor,SparkNavigation.Draft(chat.draft,field?.selectionStart?:chat.draft.length,field?.selectionEnd?:chat.draft.length))))
        getPreferences(MODE_PRIVATE).edit().putInt("spark_read_"+chat.id,anchor.absoluteY)
            .putString("spark_read_item_"+chat.id,anchor.itemId).putInt("spark_read_offset_"+chat.id,anchor.offsetPx)
            .putBoolean("spark_follow_"+chat.id,anchor.followingEnd).apply()
    }
    private fun chatReadAnchor(chat:ChatThread):SparkNavigation.ScrollAnchor?{
        if(chat.temporary)return null
        SparkNavigationSession.view(navigationModeChat,chat.id)?.scroll?.let{return it}
        val prefs=getPreferences(MODE_PRIVATE)
        return if(prefs.contains("spark_read_"+chat.id))SparkNavigation.ScrollAnchor(itemId=prefs.getString("spark_read_item_"+chat.id,null),
            offsetPx=prefs.getInt("spark_read_offset_"+chat.id,0),absoluteY=prefs.getInt("spark_read_"+chat.id,0),followingEnd=prefs.getBoolean("spark_follow_"+chat.id,true)) else null
    }
    private fun historyScope():String?=if(page=="work"||isAgentChat())null else active?.projectId
    private fun inConversation()=page=="chat"||page=="work"
    private fun leaveWorkHost(){
        if(workController?.isVisible==true)workController?.hide()
    }
    private fun attachWorkContent(view:View){
        if(page!="work")return
        val route=SparkNavigation.Route(SparkNavigation.Mode.WORK,workController?.selectedWorkId)
        if(SparkNavigationSession.state().route!=route||SparkNavigationSession.state().agent)SparkNavigationSession.dispatch(SparkNavigation.Event.Open(route))
        val existing=appHost?.takeIf{it.isAttachedToWindow}
        val host=existing?:DrawerHost().apply{setBackgroundColor(colors.bg)}
        mountConversationBody(host,view)
        appBody=view as? LinearLayout
        if(drawer!=null)appBody?.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        appHost=host
        if(existing==null)setContentView(host)
    }
    private fun work():WorkController=workController?:WorkController(this,::attachWorkContent,
        activityMotionFromHost={page=="work"&&drawer==null&&motionOn()}){destination,id->
        when(destination){
            WorkDestination.CHAT->openOrdinaryChats(forceChat=true)
            WorkDestination.AGENT->openAgent()
            WorkDestination.CHAT_ID->chats.firstOrNull{it.id==id}?.let{browseChat(it)}
            WorkDestination.HISTORY->openHistory()
            WorkDestination.FILES->openWorkFiles()
            WorkDestination.PROJECTS->openProjects()
            WorkDestination.SETTINGS->openSettings()
            WorkDestination.NEW_CHAT->newChat(null)
        }
    }.also{workController=it}
    private fun returnFromSettings(){if(settingsReturnWork){settingsReturnWork=false;openAdvancedWork()}else openChat()}

    // Observation only: GenerationService owns the request, cancellation and all generated writes.
    private val running=LinkedHashMap<String,GenerationSnapshot>()
    private val seenRevisions=HashMap<String,Long>()
    private val observedTerminals=HashMap<String,Long>()
    private val unsavedGenerations=HashMap<String,GenerationSnapshot>()
    private val invalidating=HashSet<String>()
    private val run:GenerationSnapshot? get()=active?.id?.let{running[it]}
    private val requestBusy:Boolean get()=run?.committed==false
    private var resumed=false
    private val generationPoll=object:Runnable {
        override fun run() {
            if(destroyed||!resumed)return
            if(active!=null)syncGeneration()
            val work=WorkCoordinator.activeTaskId()
            val workRevision=WorkCoordinator.revision()
            if(work!=observedWorkId||workRevision!=observedWorkRevision){
                observedWorkId=work;observedWorkRevision=workRevision
                if(page=="chat")refreshUnifiedWork()

                if(inConversation())drawerRefresh?.invoke()
                else if(page=="settings")refreshSettingsGenerationNotice()
            }
            updateUnifiedWorkStatus()
            if(active==null||running.isNotEmpty()||GenerationCoordinator.activeCount()>0||work!=null){
                // Only an opt-in pending visible tail requests faster UI frames.
                // Service streaming and ordinary snapshot cadence are unchanged.
                val delay=if(replyRevealRun?.reveal?.hasPending==true&&page=="chat"&&drawer==null)48L
                    else if(work!=null&&running.isEmpty())250L else 85L
                ui.postDelayed(this,delay)
            }
        }
    }
    private var modelBusy = false
    private var connectionBusy = false
    private var error = ""
    private var stopNote = ""
    private var usageNote = ""
    private var contextNote = ""
    /** In-memory permission continuation from a visible, explicit Send. Never
     * persisted, restored, or reconstructed from assistant messages. */
    private data class PendingAlarm(
        val chatId:String,val draft:String,val message:ChatMessage,val command:AgentAlarmIntent.Command,
        var access:SparkAlarms.Access?=null,var waiting:Boolean=false,var returned:Boolean=false,
        var notificationAsked:Boolean=false
    )
    private var pendingAgentAlarm:PendingAlarm?=null
    private var alarmNotice:View?=null
    private var modeBadge:FrameLayout?=null
    private var modeBadgeText:TextView?=null
    private var skillBadgeSerial=0L
    private var skillBadgeName:String?=null
    private var skillBadgeId:String?=null
    private var pendingSkillSelection:SkillSelection?=null
    private data class PendingArtifactExport(val chatId:String,val messageId:String,val cacheId:String,val hash:String)
    private var pendingArtifactExport:PendingArtifactExport?=null
    private data class PendingWidgetExport(val chatId:String,val messageId:String,val start:Int,val hash:String,val extension:String)
    private var pendingWidgetExport:PendingWidgetExport?=null
    private var widgetExportPreparing=false
    private data class PendingOriginalExport(val scopeId:String,val project:Boolean,val attachmentId:String,val hash:String)
    private var pendingOriginalExport:PendingOriginalExport?=null
    private var originalExportPreparing=false
    private fun ChatAttachment.hasLocalBlob()=imagePath.isNotEmpty()||originalPath.isNotEmpty()
    private val temporaryEndpointConsent=temporaryProviderConsent
    private var pendingChatImportId:String?=null
    private var pendingChatResult:Pair<String,android.net.Uri>?=null
    private val importingChats=HashSet<String>()
    private val importingProjects=HashSet<String>()
    private val pendingReviews=HashMap<String,ChatAttachment>()
    private val importInProgress:Boolean get()=active?.id?.let(::chatImporting)==true
    private var destroyed = false
    private var content:LinearLayout? = null
    private var threadScroll:ScrollView? = null
    private var chatViewId:String?=null
    private var observedWorkId:String?=null
    private var streamText:TextView? = null
    private var waitingRow:SparkActivityTrailView?=null
    private var liveProgressEvents:List<GenerationProgress> = emptyList()
    private var expandedProgressJobId:Long?=null
    private val expandedChatActivity=LinkedHashSet<String>()
    private var activityTrailToggledAt:Long?=null
    private var headerMascot:SparkMascotView?=null
    private var agentIdentityRow:LinearLayout?=null
    private var liveAgentMascot:SparkMascotView?=null
    private var homeAgentMascot:SparkMascotView?=null
    private var pendingAgentTerminal:Pair<Long,SparkMascotView.State>?=null
    private var pendingAgentSendAck:Long?=null
    // Only the fresh turn accepted by the generation coordinator may animate.
    // This marker is never persisted or derived from restored history.
    private var pendingSentBubble:Pair<String,String>?=null
    private val replyMotion=ReplyMotionGate()
    private var pendingReplyMotion:Triple<String,String,ReplyMotionGate.Terminal>?=null
    private fun clearReplyMotion(){
        replyMotion.clear();pendingReplyMotion=null;conversationViewport.cancelFollow()
        replyRevealRun=null;savedReplyReveal=null
    }
    private fun replyMotionAllowed():Boolean{
        val scroll=threadScroll as? SparkConversationScroll?:return false
        return resumed&&page=="chat"&&drawer==null&&motionOn()&&scroll.isAttachedToWindow&&
            atBottom()&&scroll.canFollow(scroll.touchEpoch,scroll.scrollY)
    }
    // A small finishing motion, not a reveal mask: text remains immediately
    // readable and measured layout/accessibility bounds are unchanged.
    private fun animateReplyView(view:View){
        if(!resumed||drawer!=null||!motionOn()||!view.isAttachedToWindow)return
        view.animate().cancel();view.alpha=.94f;view.translationY=dp(3).toFloat()
        view.animate().alpha(1f).translationY(0f).setDuration(160L)
            .setInterpolator(android.view.animation.PathInterpolator(.22f,.72f,.24f,1f)).start()
    }
    private var composerToolsPopup:android.widget.PopupWindow?=null
    private var terminalMascotView:SparkMascotView?=null
    private var syncingComposer=false
    private var renderedStreamRaw:String?=null
    private var renderedStreamKey:StreamPreviewKey?=null
    private var renderedStreamProjection:StreamPresentation.Rendered?=null
    private var paintedStreamProjection:StreamPresentation.Rendered?=null
    private var paintedStreamPrefix:String?=null
    private var paintedStreamEnd=0
    private data class ReplyRevealRun(val chatId:String,val jobId:Long,val speed:ReplyRevealSpeed,val reveal:SmoothReplyReveal)
    private data class SavedReplyReveal(val chatId:String,val messageId:String,val speed:ReplyRevealSpeed,val reveal:SmoothReplyReveal)
    private var replyRevealRun:ReplyRevealRun?=null
    private var savedReplyReveal:SavedReplyReveal?=null
    private var renderedStreamAt=0L
    private var observedLiveJob:Long?=null
    private var observedLiveOutput:String?=null
    private var observedLiveOutputAt=0L
    private var streamIntentMessages:List<ChatMessage>?=null
    private var streamWidgetExpected=false
    private var streamSourceOnly=false
    private var streamChartExpected=false
    private data class StreamPreviewKey(val prefix:String,val webCitations:Map<String,WebSource>,val widgetExpected:Boolean,val sourceOnly:Boolean,val chartExpected:Boolean)
    private fun resetStreamPresentation(){
        renderedStreamRaw=null;renderedStreamKey=null;renderedStreamProjection=null;renderedStreamAt=0L
        paintedStreamProjection=null;paintedStreamPrefix=null;paintedStreamEnd=0
        streamIntentMessages=null;observedLiveJob=null;observedLiveOutput=null;observedLiveOutputAt=0L
    }
    private var send:SparkComposerAction? = null
    private var input:EditText? = null
    private var fileStrip:LinearLayout? = null
    // Deliberately non-persistent, one explicitly armed new message only.
    private var researchModeNext=ResearchMode.OFF
    // Explicit, reversible, process-local composer choice. Never inherited by another chat.
    private val imageComposerMode=ImageComposerMode()
    private var modelControl:Glyph?=null
    private var imageModeControl:Glyph?=null
    private var imageRouteChip:TextView?=null
    private val researchJobs=HashMap<String,Long>()
    private var researchStrip:LinearLayout?=null
    private var jump:View? = null
    private val inlineWidgets by lazy { InlineWidgets(this) }
    private val widgetAnchors=HashMap<String,View>()
    private data class MathSlot(val host:LinearLayout,val raw:String)
    private val mathSlots=ArrayList<MathSlot>()
    private val renderedMath=java.util.ArrayDeque<MathSlot>()
    private var appHost:FrameLayout? = null
    private var appBody:LinearLayout? = null
    private var drawer:FrameLayout? = null
    private var drawerPane:View?=null
    private var drawerScrim:View?=null
    private var filesDrawer=false
    private var drawerMenuAnchor:View?=null
    private var chatHeaderTitle:TextView?=null
    private var drawerRefresh:(()->Unit)?=null
    private data class HistoryDrawerState(val scope:String?,val query:String,val scroll:Int,val searching:Boolean)
    private var captureHistoryDrawer:(()->HistoryDrawerState)?=null
    // Work's UI metadata has its own durable store and task-level mutation guard.
    private val workHistoryMutating=HashSet<String>()
    private var composerSelections:LinearLayout?=null
    private var effortChip:TextView? = null
    private var effortControl:View?=null
    private var darkMode=false
    private val persistDraft = Runnable { active?.let(::persist) }

    /** Intercept only a deliberate horizontal swipe that starts at the right
     * edge of Chat or closes an existing drawer. Android's system Back gesture
     * retains priority, and child widgets can disallow native interception. */
    private inner class DrawerHost:FrameLayout(this@MainActivity){
        private var candidate:DrawerSwipe.Action?=null
        private var startX=0f
        private var startY=0f
        private var captured=false
        private fun reset(){candidate=null;captured=false}
        private fun ownsHorizontalGesture(view:View,x:Int,y:Int):Boolean {
            if(view.visibility!=View.VISIBLE)return false
            val bounds=android.graphics.Rect()
            if(!view.getGlobalVisibleRect(bounds)||!bounds.contains(x,y))return false
            if(view is EditText||view is android.webkit.WebView||view is android.widget.HorizontalScrollView||
                view is android.widget.SeekBar||view is TextView&&view.isTextSelectable)return true
            if(view is ViewGroup)for(i in view.childCount-1 downTo 0)if(ownsHorizontalGesture(view.getChildAt(i),x,y))return true
            return false
        }
        override fun onInterceptTouchEvent(event:android.view.MotionEvent):Boolean{
            when(event.actionMasked){
                android.view.MotionEvent.ACTION_DOWN->{
                    reset();startX=event.x;startY=event.y
                    val side=if(drawer==null)null else if(filesDrawer)DrawerSwipe.Action.CLOSE_FILES else DrawerSwipe.Action.CLOSE_START
                    // Gesture-first opens drawers only from its explicit
                    // lanes. Content and the system Back edges stay native.
                    if(side==null&&gestureNavigationHere())return super.onInterceptTouchEvent(event)
                    val owner=drawerPane?:appBody
                    if(owner!=null&&ownsHorizontalGesture(owner,event.rawX.toInt(),event.rawY.toInt()))return false
                    candidate=DrawerSwipe.candidate(side,startX,width,dp(36).toFloat(),inConversation()&&active?.temporary!=true,layoutDirection==View.LAYOUT_DIRECTION_RTL)
                }
                android.view.MotionEvent.ACTION_POINTER_DOWN,android.view.MotionEvent.ACTION_CANCEL,
                android.view.MotionEvent.ACTION_UP->reset()
                android.view.MotionEvent.ACTION_MOVE->{
                    val action=candidate?:return super.onInterceptTouchEvent(event)
                    if(event.pointerCount!=1){reset();return false}
                    val dx=event.x-startX;val dy=event.y-startY
                    if(kotlin.math.abs(dy)>dp(14)&&kotlin.math.abs(dy)>kotlin.math.abs(dx)){reset();return false}
                    if(DrawerSwipe.accepts(action,dx,dy,dp(30).toFloat(),layoutDirection==View.LAYOUT_DIRECTION_RTL)){
                        captured=true;return true
                    }
                }
            }
            return super.onInterceptTouchEvent(event)
        }
        override fun onTouchEvent(event:android.view.MotionEvent):Boolean{
            if(!captured)return super.onTouchEvent(event)
            if(event.actionMasked==android.view.MotionEvent.ACTION_UP){
                val action=candidate
                val accept=action!=null&&DrawerSwipe.accepts(action,event.x-startX,event.y-startY,dp(48).toFloat(),layoutDirection==View.LAYOUT_DIRECTION_RTL)
                reset()
                if(accept&&appHost===this)when(action){
                    DrawerSwipe.Action.OPEN_FILES->if(drawer==null&&inConversation()){if(page=="work")openWorkFiles()else openChatFiles()}
                    DrawerSwipe.Action.OPEN_START->if(drawer==null&&inConversation())openHistory()
                    DrawerSwipe.Action.CLOSE_FILES->if(drawer!=null&&filesDrawer)closeDrawer()
                    DrawerSwipe.Action.CLOSE_START->if(drawer!=null&&!filesDrawer)closeDrawer()
                    null->Unit
                }
            }else if(event.actionMasked==android.view.MotionEvent.ACTION_CANCEL||
                event.actionMasked==android.view.MotionEvent.ACTION_POINTER_DOWN)reset()
            return true
        }
    }

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        pendingWorkHostState=savedInstanceState?.getBundle("spark_work_state")
        settingsReturnWork=savedInstanceState?.getBoolean("spark_settings_return_work")?:false
        val restoredPage=savedInstanceState?.getString("spark_host_mode")
        val restoredSettingsOwner=settingsReturnWork
        val initialRoute=readLaunchRoute(intent)
        startupRoutes.arrive(SparkLaunchRoute.parse(savedInstanceState?.getString("launch_mode"),
            savedInstanceState?.getString("launch_chat"),savedInstanceState?.getString("launch_work"))
            ?:initialRoute.takeIf{restoredPage=="loading"})
        pendingProjectImportId=savedInstanceState?.getString("pending_project_import")?.takeIf(::validLocalId)
        pendingChatImportId=savedInstanceState?.getString("pending_chat_import")?.takeIf(::validLocalId)
        pendingImageExport=SparkImageTarget.parse(savedInstanceState?.getStringArray("image_export"))
        val workExport=savedInstanceState?.getStringArray("unified_artifact_export")
        if(workExport?.size==3&&workExport.all(::validLocalId))pendingUnifiedArtifact=UnifiedExport(workExport[0],workExport[1],workExport[2],savedInstanceState?.getBoolean("unified_export_original")==true)
        val exportChat=savedInstanceState?.getString("artifact_export_chat")?.takeIf(::validLocalId)
        val exportMessage=savedInstanceState?.getString("artifact_export_message")?.takeIf(::validLocalId)
        val exportCacheId=savedInstanceState?.getString("artifact_export_file")?.takeIf(::validLocalId)
        val exportHash=savedInstanceState?.getString("artifact_export_hash")?.takeIf{it.matches(Regex("[0-9a-f]{64}"))}
        if(exportChat!=null&&exportMessage!=null&&exportCacheId!=null&&exportHash!=null)
            pendingArtifactExport=PendingArtifactExport(exportChat,exportMessage,exportCacheId,exportHash)
        val widgetChat=savedInstanceState?.getString("widget_export_chat")?.takeIf(::validLocalId)
        val widgetMessage=savedInstanceState?.getString("widget_export_message")?.takeIf(::validLocalId)
        val widgetStart=savedInstanceState?.getInt("widget_export_start",-1)?:-1
        val widgetHash=savedInstanceState?.getString("widget_export_hash")?.takeIf{it.matches(Regex("[0-9a-f]{64}"))}
        val widgetExtension=savedInstanceState?.getString("widget_export_extension")?.takeIf{it=="svg"||it=="html"}
        if(widgetChat!=null&&widgetMessage!=null&&widgetStart>=0&&widgetHash!=null&&widgetExtension!=null)
            pendingWidgetExport=PendingWidgetExport(widgetChat,widgetMessage,widgetStart,widgetHash,widgetExtension)
        val originalScope=savedInstanceState?.getString("original_export_scope")?.takeIf(::validLocalId)
        val originalId=savedInstanceState?.getString("original_export_id")?.takeIf(::validLocalId)
        val originalHash=savedInstanceState?.getString("original_export_hash")?.takeIf{it.matches(Regex("[0-9a-f]{64}"))}
        if(originalScope!=null&&originalId!=null&&originalHash!=null)
            pendingOriginalExport=PendingOriginalExport(originalScope,savedInstanceState?.getBoolean("original_export_project")==true,originalId,originalHash)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        sans = SparkTypography.ui(this)
        readingSans = SparkTypography.reading(this)
        serif = SparkTypography.book(this)
        mediumFace=SparkTypography.ui(this,SparkDesignTokens.Type.MEDIUM)
        settings = ChatSettings()
        paintSystem()
        val frame = base()
        frame.addView(label("Monolith",34f,face=headingFace()).apply { gravity=Gravity.CENTER }, ww())
        runCatching{SparkTimerOperations.restoreOnAppEntry(applicationContext)}
        ChatUiStateQueue.execute {
            try {
                // Re-arm only previously authorized, still-future saved alarms;
                // this does not replay a pending chat command.
                runCatching{SparkAlarms.restoreOnAppEntry(applicationContext)}
                store=ChatStore(applicationContext)
                val partialRecovery=GenerationCoordinator.recoverPartials(store)
                importer=AttachmentImporter(applicationContext)
                val s=store.settings()
                val secret=store.apiKeyFor(s.baseUrl)
                val loadedImageSettings=runCatching{store.imageSettings()}
                // Read revision before disk history: a result committed between these
                // two reads will be reconciled from the coordinator on the UI thread.
                val loadedRevisions=GenerationCoordinator.snapshots().associate{it.chatId to it.revision}
                val loadedAgent=store.getAgentProfile()
                val loadedAgentProject=loadedAgent?.projectId?.let(store::getProject)
                val workRepo=WorkspaceRepository(applicationContext)
                val workSubmission=UnifiedWorkSubmission(store,workRepo,importer)
                // Interrupted Work is first marked locally, then the exact
                // draft marker is reconciled. This path cannot launch a task.
                runCatching{WorkCoordinator.recover(applicationContext)}
                val ordinaryHistory=store.listChats().map{thread->
                    if(thread.pendingWorkSubmission==null)thread else runCatching{workSubmission.recover(thread)}.getOrDefault(thread)
                }
                val history=ordinaryHistory+listOfNotNull(loadedAgent?.chatId?.let(store::getChat))
                val loadedProjects=store.listProjects()
                val savedId=(if(restoredPage==null)initialRoute?.chatId else savedInstanceState?.getString("spark_host_chat_id")?.takeIf(::validLocalId))
                    ?: when(initialRoute?.mode.takeIf{restoredPage==null}){
                        SparkLaunchRoute.Mode.AGENT->loadedAgent?.chatId
                        SparkLaunchRoute.Mode.HISTORY->ordinaryHistory.firstOrNull{it.projectId==null}?.id
                        SparkLaunchRoute.Mode.WORK->getPreferences(MODE_PRIVATE).getString("ordinary_chat",null)
                        SparkLaunchRoute.Mode.CHAT->getPreferences(MODE_PRIVATE).getString("ordinary_chat",null)
                            ?.takeIf{id->ordinaryHistory.any{it.id==id}}
                        else->getPreferences(MODE_PRIVATE).getString("active_chat",null)
                    }
                // Only an in-process configuration recreation may restore a
                // temporary session. No ID or chat is written to preferences.
                val temporary=temporaryRecreationId?.takeIf{savedInstanceState!=null}
                    ?.let(store::getChat)?.takeIf{it.temporary}
                temporaryRecreationId=null
                val preferred=temporary?:history.firstOrNull { it.id==savedId } ?: ordinaryHistory.firstOrNull() ?: store.newChat()
                val loadedMemory=store.requestMemoryFor(s.baseUrl,preferred.id)
                main {
                    settings=s.copy(reasoning=storedEffort(s.baseUrl,s.model,s.reasoning)); key=secret
                    imageSettings=loadedImageSettings.getOrDefault(SparkImageSettings())
                    imageSettingsUnreadable=loadedImageSettings.isFailure
                    models=TookenCatalog.models(s.baseUrl);catalogFromPreset=models.isNotEmpty()
                    memory=loadedMemory.context;profileMemory=loadedMemory.profile;memoryScope=preferred.projectId
                    memoryChatId=preferred.id;memoryEndpoint=s.baseUrl;memoryReady=true
                    agentProfile=loadedAgent;agentProject=loadedAgentProject
                    projects=loadedProjects;chats=if(preferred.temporary||history.any{it.id==preferred.id})history else history+preferred;active=preferred
                    seenRevisions.putAll(loadedRevisions)
                    paintSystem()
                    syncGeneration(repaint=false)
                    val newerRoute=startupRoutes.finish()
                    if(newerRoute!=null){
                        if(!openExternalRoute(newerRoute)||page=="loading")openChat()
                    }else if(restoredPage!=null){
                        when(restoredPage){
                            "work"->openAdvancedWork()
                            "settings","connection"->{settingsReturnWork=restoredSettingsOwner;openSettings();if(restoredPage=="connection")openConnection()}
                            else->openChat()
                        }
                    }else when(initialRoute?.mode){
                        SparkLaunchRoute.Mode.AGENT->{openChat();if(!isAgentChat())openAgent()}
                        SparkLaunchRoute.Mode.HISTORY->{openChat();openUnifiedHistoryFromWork()}
                        SparkLaunchRoute.Mode.WORK->openWorkConversation(initialRoute.taskId)
                        else->openChat()
                    }
                    pendingProjectResult?.let{(id,uri)->pendingProjectResult=null;importProjectFile(id,uri)}
                    pendingChatResult?.let{(id,uri)->pendingChatResult=null;importChatFile(id,uri)}
                    if(partialRecovery.unreadable>0)
                        toast(tr("Часть прерванных ответов не удалось восстановить. Исходные записи сохранены.",
                            "Some interrupted replies could not be recovered. Their records were retained."))
                    pendingSkillSelection?.let{selection->
                        pendingSkillSelection=null
                        applySkillSelection(selection)
                    }
                    if(reloadAgentMemoryOnLoad){
                        reloadAgentMemoryOnLoad=false
                        if(isAgentChat())reloadScopedMemory(force=true)
                    }
                    if(reloadProfileMemoryOnLoad){reloadProfileMemoryOnLoad=false;reloadScopedMemory(force=true)}
                    pollGeneration()
                    if (key.isNotEmpty()) refreshModels(null)
                }
            } catch (_:Exception) {
                main {
                    val out=base()
                    out.addView(label("Хранилище не открылось",25f,face=serif))
                    out.addView(label("Попробуй перезапустить приложение. Данные не удалены.",15f,colors.muted))
                }
            }
        }
    }

    override fun onSaveInstanceState(outState:Bundle) {
        rememberChatViewport()
        outState.putString("spark_host_mode",page)
        startupRoutes.pending?.let{
            outState.putString("launch_mode",it.mode?.id)
            // Temporary generation notifications can also carry a chat ID;
            // preserve the same process-only rule as the active chat state.
            val savedChatId=it.chatId?.takeUnless{id->
                temporaryRecreationId==id||active?.let{chat->chat.id==id&&chat.temporary}==true||
                    GenerationCoordinator.snapshot(id)?.thread?.temporary==true
            }
            outState.putString("launch_chat",savedChatId)
            outState.putString("launch_work",it.taskId)
        }
        active?.takeIf{!it.temporary}?.id?.let{outState.putString("spark_host_chat_id",it)}
        outState.putBoolean("spark_settings_return_work",settingsReturnWork)
        val workState=Bundle()
        workController?.saveState(workState)
        (if(workController==null)pendingWorkHostState else workState)?.let{outState.putBundle("spark_work_state",it)}
        pendingProjectImportId?.let{outState.putString("pending_project_import",it)}
        pendingChatImportId?.let{outState.putString("pending_chat_import",it)}
        pendingImageExport?.let{outState.putStringArray("image_export",it.values())}
        pendingUnifiedArtifact?.let{
            outState.putStringArray("unified_artifact_export",arrayOf(it.owner,it.task,it.file))
            outState.putBoolean("unified_export_original",it.original)
        }
        pendingArtifactExport?.let{pending->
            outState.putString("artifact_export_chat",pending.chatId);outState.putString("artifact_export_message",pending.messageId)
            outState.putString("artifact_export_file",pending.cacheId);outState.putString("artifact_export_hash",pending.hash)
        }
        pendingWidgetExport?.let{pending->
            outState.putString("widget_export_chat",pending.chatId);outState.putString("widget_export_message",pending.messageId)
            outState.putInt("widget_export_start",pending.start);outState.putString("widget_export_hash",pending.hash)
            outState.putString("widget_export_extension",pending.extension)
        }
        pendingOriginalExport?.let{pending->
            outState.putString("original_export_scope",pending.scopeId);outState.putBoolean("original_export_project",pending.project)
            outState.putString("original_export_id",pending.attachmentId);outState.putString("original_export_hash",pending.hash)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        resumed=true
        workController?.hostResume()
        inlineWidgets.resume(threadScroll?.takeIf { page == "chat" })
        waitingRow?.refreshMotion()
        updateAgentMascot()
        if(active!=null)syncGeneration()
        if(page=="chat"&&observedWorkRevision!=WorkCoordinator.revision())refreshUnifiedWork()
        pollGeneration()
        active?.id?.let(::showPendingReview)
        if(page=="chat")renderChatModeBadge(forceSkillReload=true)
        if(page=="settings"&&::store.isInitialized)openSettings()
        finishAlarmPermissionReturn()
    }

    override fun onPause() {
        rememberChatViewport();workController?.hostPause();finishModeMotion();pendingAlarmReceiptAnimation=null
        resumed=false
        headerMascot?.setReducedMotion(true)
        liveAgentMascot?.setReducedMotion(true)
        homeAgentMascot?.setReducedMotion(true)
        pendingAgentTerminal=null;pendingAgentSendAck=null;pendingSentBubble=null;clearReplyMotion()
        composerToolsPopup?.dismiss();composerToolsPopup=null
        ui.removeCallbacks(generationPoll)
        super.onPause()
        inlineWidgets.pause()
        if (::store.isInitialized) {
            ui.removeCallbacks(persistDraft)
            // Never flush an Activity's old chat over a running/completed foreground job.
            if(!projectBusy)active?.let(::persist)
        }
    }

    override fun onDestroy() {
        active?.takeIf{it.temporary}?.let{temp->
            if(isChangingConfigurations)temporaryRecreationId=temp.id
            else if(::store.isInitialized)retireTemporary(temp.id)
        }
        ui.removeCallbacks(persistDraft)
        ui.removeCallbacks(generationPoll)
        destroyed=true
        finishModeMotion();pendingAlarmReceiptAnimation=null
        workController?.destroy();workController=null
        inlineWidgets.clear();conversationViewport.clear()
        // These executors only hold UI-owned reads/settings. Service has its own worker.
        net.shutdownNow()
        if(generatedImageThumbs.isInitialized())generatedImageThumbs.value.close()
        pendingReviews.values.forEach{file->if(file.hasLocalBlob()&&::importer.isInitialized)
            disk.execute{runCatching{importer.removeImage(file)}}}
        pendingReviews.clear()
        disk.shutdown()
        super.onDestroy()
    }

    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val route=startupRoutes.arrive(readLaunchRoute(intent))?:return
        syncGeneration()
        pollGeneration()
        openExternalRoute(route)
    }

    private fun readLaunchRoute(intent:Intent?):SparkLaunchRoute?=runCatching{
        SparkLaunchRoute.parse(intent?.getStringExtra(EXTRA_MODE),intent?.getStringExtra(GenerationCoordinator.EXTRA_CHAT_ID),
            intent?.getStringExtra(WorkCoordinator.EXTRA_TASK_ID))
    }.getOrNull()

    private fun openExternalRoute(route:SparkLaunchRoute):Boolean {
        when(route.mode){
            SparkLaunchRoute.Mode.WORK->openWorkConversation(route.taskId)
            SparkLaunchRoute.Mode.AGENT->openAgent()
            SparkLaunchRoute.Mode.CHAT->openOrdinaryChats(forceChat=true)
            SparkLaunchRoute.Mode.HISTORY->openUnifiedHistoryFromWork()
            null->{
                val target=route.chatId?:return false
                if(active?.id==target&&page=="chat"&&drawer==null)return true
                val chat=chats.firstOrNull{it.id==target}?:return false
                browseChat(chat)
            }
        }
        return true
    }

    @Deprecated("Compatibility with the native activity result protocol")
    override fun onBackPressed() {
        if(projectBusy){toast("Дождись сохранения");return}
        if(drawer!=null){ closeDrawer();return }
        when (page) {
            "connection" -> openSettings()
            "settings" -> returnFromSettings()
            "work" -> if(workController?.back()!=true)openOrdinaryChats(forceChat=true)
            else -> if(active?.temporary==true||isAgentChat())openOrdinaryChats() else super.onBackPressed()
        }
    }

    private fun main(f:()->Unit) = ui.post { if (!destroyed && !isFinishing) f() }
    private fun dp(value:Int)=(value*resources.displayMetrics.density+0.5f).toInt()
    private fun lp(w:Int,h:Int, weight:Float=0f)=LinearLayout.LayoutParams(w,h,weight)
    private fun ww()=lp(-1,-2)
    private fun parse(c:String)=Color.parseColor(c)
    private fun paintSystem() {
        val dark= when(settings.theme) {
            "dark" -> true
            "light" -> false
            else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES
        }
        darkMode=dark
        val p=SparkVisualStyle.palette(this,dark)
        val monochrome=Palette(p.bg,p.surface,p.soft,p.line,p.ink,p.muted,p.accent,p.paper)
        colors=monochrome.copy(accent=SparkAccent.color(this,dark,monochrome.accent))
        window.statusBarColor=colors.bg; window.navigationBarColor=colors.bg
        window.decorView.systemUiVisibility=if(dark) 0 else (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)
    }
    private fun vbox()=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun row()=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
    private fun label(text:String,sp:Float=16f, color:Int=colors.ink, face:Typeface=sans):TextView =
        TextView(this).apply {
            this.text=text; textSize=sp; setTextColor(color); typeface=face
            includeFontPadding=false; setLineSpacing(dp(3).toFloat(),1.08f)
        }
    private fun medium()=mediumFace
    private fun headingFace(classic:Typeface=mediumFace)=SparkTypography.heading(this,classic)
    private fun tr(ru:String,en:String)=SparkLocale.t(this,ru,en)
    private fun card(fill:Int, radius:Int, stroke:Int?=null)=GradientDrawable().apply {
        setColor(fill); cornerRadius=dp(radius).toFloat()
        if(stroke!=null) setStroke(dp(1),stroke)
    }
    private fun tap(fill:Int=Color.TRANSPARENT, radius:Int=12):RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(if (darkMode) 0x28FFFFFF else 0x17000000),
            card(fill,radius), card(Color.WHITE,radius))
    private fun space(parent:LinearLayout,n:Int) { parent.addView(View(this),lp(1,dp(n))) }
    private fun hspace(parent:LinearLayout,n:Int) { parent.addView(View(this),lp(dp(n),1)) }
    private fun line(parent:LinearLayout) { parent.addView(View(this).apply{setBackgroundColor(colors.line)},lp(-1,dp(1))) }
    private fun button(text:String, filled:Boolean=false, action:()->Unit):TextView =
        label(text,15f,if(filled) colors.paper else colors.ink,medium()).apply {
            gravity=Gravity.CENTER; minHeight=dp(48); setPadding(dp(14),dp(10),dp(14),dp(10))
            background=tap(if(filled) colors.ink else colors.soft,24)
            isFocusable=true; setOnClickListener{action()}
        }
    private fun buttonLink(text:String, action:()->Unit):TextView =
        label(text,14f,colors.accent,medium()).apply {
            minHeight=dp(48); gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(8),dp(8),dp(8),dp(8)); background=tap()
            isFocusable=true; setOnClickListener{action()}
        }
    private fun toast(text:String) { Toast.makeText(this,text,Toast.LENGTH_SHORT).show() }
    private fun hideIme() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(currentFocus?.windowToken ?: window.decorView.windowToken,0)
        currentFocus?.clearFocus()
    }
    private fun base(reuseChatHost:Boolean=false):LinearLayout {
        if(page!="chat"){inlineWidgets.clear();pendingAgentSendAck=null;pendingSentBubble=null;clearReplyMotion();composerToolsPopup?.dismiss()}
        val reusable=appHost?.takeIf{it.isAttachedToWindow}
        if(drawer!=null)closeDrawer(false)
        drawer=null;drawerPane=null;drawerScrim=null;filesDrawer=false;drawerMenuAnchor=null;drawerRefresh=null;captureHistoryDrawer=null;chatHeaderTitle=null;headerMascot=null
        liveAgentMascot=null;homeAgentMascot=null;terminalMascotView=null;agentIdentityRow=null
        mathSlots.clear();renderedMath.clear();widgetAnchors.clear()
        val host=(reusable?:DrawerHost()).apply { setBackgroundColor(colors.bg) }
        val outer=vbox().apply { setBackgroundColor(colors.bg); isFocusableInTouchMode=true }
        mountConversationBody(host,outer)
        appHost=host; appBody=outer
        if(reusable==null)setContentView(host)
        return outer
    }
    private fun gestureNavigationPreferred():Boolean=runCatching{
        getPreferences(MODE_PRIVATE).getBoolean(SparkGestureNavigation.PREFERENCE,false)
    }.getOrDefault(false)

    private fun gestureNavigationHere()=SparkGestureNavigation.enabled(
        gestureNavigationPreferred(),page=="chat",active?.temporary!=false)

    private fun saveGestureNavigation(enabled:Boolean):Boolean=runCatching{
        getPreferences(MODE_PRIVATE).edit().putBoolean(SparkGestureNavigation.PREFERENCE,enabled).commit()
    }.getOrDefault(false)

    /** Both the delayed menu and a completed swipe are bound to the exact
     * visible conversation root. Reuse the ordinary navigation entry points. */
    private fun gestureOwnerCurrent(owner:String,root:LinearLayout):Boolean=
        gestureNavigationHere()&&active?.id==owner&&chatViewId==owner&&appBody===root&&
            root.isAttachedToWindow&&drawer==null&&!destroyed&&!isFinishing

    private fun gestureDestination()=
        if(isAgentChat())SparkGestureNavigation.Destination.AGENT else SparkGestureNavigation.Destination.CHAT

    private fun gestureAction(owner:String,root:LinearLayout,action:SparkGestureNavigation.Action):Boolean {
        if(!gestureOwnerCurrent(owner,root)||localBusy())return false
        when(action){
            SparkGestureNavigation.Action.CHAT->{rememberChatViewport();hideIme();openOrdinaryChats(forceChat=true)}
            SparkGestureNavigation.Action.AGENT->{rememberChatViewport();hideIme();openAgent()}
            SparkGestureNavigation.Action.HISTORY->openHistory()
            SparkGestureNavigation.Action.FILES->openChatFiles()
            SparkGestureNavigation.Action.MENU->showGestureMenu(owner,root)
        }
        return true
    }

    private fun showGestureMenu(owner:String,root:LinearLayout){
        if(!gestureOwnerCurrent(owner,root)||localBusy())return
        rememberChatViewport();hideIme()
        val entries=SparkGestureNavigation.menu(gestureDestination())
        fun name(entry:SparkGestureNavigation.Menu)=when(entry){
            SparkGestureNavigation.Menu.CHAT->tr("Перейти в чаты","Switch to chats")
            SparkGestureNavigation.Menu.AGENT->tr("Перейти к агенту","Switch to Agent")
            SparkGestureNavigation.Menu.HISTORY->tr("История чатов","Chat history")
            SparkGestureNavigation.Menu.FILES->if(isAgentChat())tr("Файлы агента","Agent files")else tr("Файлы чата","Chat files")
            SparkGestureNavigation.Menu.NEW_CHAT->tr("Новый чат","New chat")
            SparkGestureNavigation.Menu.PROJECTS->tr("Проекты","Projects")
            SparkGestureNavigation.Menu.AGENT_MEMORY->tr("Память и расписание агента","Agent memory and schedule")
            SparkGestureNavigation.Menu.SETTINGS->tr("Настройки","Settings")
            SparkGestureNavigation.Menu.NORMAL_CHROME->tr("Вернуть обычные кнопки","Restore ordinary buttons")
        }
        dialog().setTitle(tr("Навигация","Navigation"))
            .setMessage(tr("Свайп вбок по полосе: Чат ↔ Агент. Вниз сверху — история, вверх снизу — файлы. Можно пользоваться этим меню.","Swipe sideways on a lane: Chat ↔ Agent. Down from the top: history; up from the bottom: files. You can always use this menu."))
            .setItems(entries.map(::name).toTypedArray()){_,index->
                if(!gestureOwnerCurrent(owner,root)||localBusy())return@setItems
                when(entries.getOrNull(index)){
                    SparkGestureNavigation.Menu.CHAT->openOrdinaryChats(forceChat=true)
                    SparkGestureNavigation.Menu.AGENT->openAgent()
                    SparkGestureNavigation.Menu.HISTORY->openHistory()
                    SparkGestureNavigation.Menu.FILES->openChatFiles()
                    SparkGestureNavigation.Menu.NEW_CHAT->if(isAgentChat())newChat(null)else newChat()
                    SparkGestureNavigation.Menu.PROJECTS->openProjects()
                    SparkGestureNavigation.Menu.AGENT_MEMORY->if(isAgentChat())openHistoryPanel(true,agentOnly=true)
                    SparkGestureNavigation.Menu.SETTINGS->openSettings()
                    SparkGestureNavigation.Menu.NORMAL_CHROME->{
                        rememberChatViewport()
                        if(!saveGestureNavigation(false))toast(tr("Не удалось сохранить режим","Could not save navigation mode"))
                        openChat()
                    }
                    null->Unit
                }
            }.show()
    }

    private fun gesturePad(root:LinearLayout,surface:SparkGestureNavigation.Surface,owner:String)=
        SparkGesturePad(this,surface,gestureDestination(),{action->gestureAction(owner,root,action)}){showGestureMenu(owner,root)}
            .apply{background=tap(Color.TRANSPARENT,14)}

    /** Compact, wide title is a dedicated safe gesture lane, not an
     * interception layer over selectable messages. The one visible more
     * glyph and labelled click are always-available alternative navigation. */
    private fun renderGestureHeader(parent:LinearLayout,title:String,sub:String?,agentHeader:Boolean){
        val owner=active?.id?:return
        val pad=gesturePad(parent,SparkGestureNavigation.Surface.HEADER,owner)
        val lane=SparkGestureLane(this,pad).apply{setBackgroundColor(colors.bg)}
        val contentRow=row().apply{
            setPaddingRelative(dp(4),dp(4),dp(4),dp(4))
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val names=vbox().apply{gravity=Gravity.CENTER_VERTICAL}
        val displayTitle=label(title,18f,face=SparkTypography.title(this)).apply{
            maxLines=if(resources.configuration.fontScale>1.3f)2 else 1
            ellipsize=TextUtils.TruncateAt.END;includeFontPadding=true
        }
        chatHeaderTitle=displayTitle
        names.addView(displayTitle,ww())
        if(!sub.isNullOrBlank())names.addView(label(sub,11f,colors.muted).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END},ww())
        names.addView(label(tr("↔ Переключение · ↓ История","↔ Switch · ↓ History"),11f,colors.muted).apply{
            maxLines=2;ellipsize=TextUtils.TruncateAt.END
        },ww())
        contentRow.addView(names,lp(0,-2,1f))
        if(agentHeader&&resources.configuration.fontScale<=1.3f&&resources.configuration.screenWidthDp>=340){
            headerMascot=agentMascot(agentOperationalState()).also{contentRow.addView(it,lp(dp(32),dp(32)))}
        }
        contentRow.addView(decorative("more").apply{glyphColor=colors.muted},lp(dp(28),dp(32)))
        pad.addView(contentRow,FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_VERTICAL))
        fun describe(){
            pad.contentDescription=tr("${displayTitle.text}. Меню навигации. Нажмите, чтобы открыть меню.",
                "${displayTitle.text}. Navigation menu. Activate to open menu.")
        }
        describe()
        displayTitle.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int)=describe()
            override fun afterTextChanged(s:Editable?)=Unit
        })
        drawerMenuAnchor=pad
        parent.addView(lane,ww());line(parent)
    }

    private fun renderGestureDock(root:LinearLayout){
        val owner=active?.id?:return
        val current=if(isAgentChat())tr("Агент","Agent")else tr("Чат","Chat")
        val pad=gesturePad(root,SparkGestureNavigation.Surface.DOCK,owner)
        val lane=SparkGestureLane(this,pad).apply{setBackgroundColor(colors.bg)}
        val rail=vbox().apply{
            gravity=Gravity.CENTER;setPadding(dp(4),dp(4),dp(4),dp(4))
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        rail.addView(View(this).apply{background=card(colors.muted,2)},lp(dp(28),dp(2)))
        space(rail,4)
        rail.addView(label(tr("$current · ↔ Свайп · ↑ Файлы","$current · ↔ Swipe · ↑ Files"),12f,colors.muted,medium()).apply{
            gravity=Gravity.CENTER;maxLines=2;ellipsize=TextUtils.TruncateAt.END
        },ww())
        pad.addView(rail,FrameLayout.LayoutParams(-1,-2,Gravity.CENTER))
        pad.contentDescription=tr("$current. Меню навигации. Нажмите, чтобы открыть меню.",
            "$current. Navigation menu. Activate to open menu.")
        root.addView(lane,ww())
        SparkCompactNavigation.hideWhileKeyboard(root,lane)
    }

    /** One shared shell for the two conversations and the persistent Agent.
     * Ordinary chrome is unchanged; optional gestures use dedicated lanes. */
    private fun header(parent:LinearLayout,title:String,sub:String?=null,
                       back:Boolean=false,left:()->Unit={openHistory()},right:(()->Unit)?=null,agentHeader:Boolean=false,
                       temporaryHeader:Boolean=false) {
        if(!back&&!temporaryHeader&&gestureNavigationHere()){
            renderGestureHeader(parent,title,sub,agentHeader);return
        }
        val bar=SparkCompactNavigation.headerBar(this,colors.bg,colors.line)
        val navigation=icon(if(back)"back" else "history",if(back)tr("Назад","Back") else tr("История чатов","Chat history"),
            action=left)
        if(!back)drawerMenuAnchor=navigation
        bar.addView(navigation,lp(dp(48),dp(48)))
        val names=vbox().apply{gravity=Gravity.CENTER_VERTICAL;setPaddingRelative(dp(4),dp(5),dp(2),dp(5))}
        val displayTitle=label(title,if(back)20f else 18f,face=if(back)headingFace() else SparkTypography.title(this)).apply{
            gravity=Gravity.START or Gravity.CENTER_VERTICAL
            maxLines=if(resources.configuration.fontScale>1.3f)2 else 1
            ellipsize=TextUtils.TruncateAt.END;accessibilityHeadingCompat();includeFontPadding=true
        }
        names.addView(displayTitle,ww())
        if(!back)chatHeaderTitle=displayTitle
        if(!sub.isNullOrBlank()){
            names.addView(label(sub,11f,colors.muted).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END},ww())
        }
        if(agentHeader&&resources.configuration.fontScale<=1.3f&&resources.configuration.screenWidthDp>=340){
            val mascot=agentMascot(agentOperationalState()).apply{setPlayfulTouchEnabled(true)}
            headerMascot=mascot
            bar.addView(mascot,lp(dp(48),dp(48)))
        }
        bar.addView(names,lp(0,-2,1f))
        if(!back&&!temporaryHeader){
            bar.addView(icon("folder",if(agentHeader)tr("Файлы агента","Agent files") else tr("Файлы чата","Chat files")){openChatFiles()},lp(dp(48),dp(48)))
        }
        if(agentHeader){
            bar.addView(icon("temporary",tr("Память и расписание агента","Agent memory and schedule")){openHistoryPanel(true,agentOnly=true)},lp(dp(48),dp(48)))
        }else if(right!=null){
            bar.addView(icon(if(temporaryHeader)"close" else "new",
                if(temporaryHeader)tr("Закрыть временный чат","Close temporary chat") else tr("Новый чат","New chat"),action=right),lp(dp(48),dp(48)))
        }
        parent.addView(bar,ww())
    }
    private fun TextView.accessibilityHeadingCompat() { if (Build.VERSION.SDK_INT>=28) isAccessibilityHeading=true }
    private inner class Glyph(kind:String):View(this) {
        var shape=kind; set(value) { field=value; invalidate() }
        var stronger=false; set(value) { field=value; invalidate() }
        var visualScale=1f;set(value){field=value.coerceIn(.75f,1f);invalidate()}
        var diskColor:Int?=null
        var glyphColor:Int?=null
        private val pen=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas:Canvas) {
            super.onDraw(canvas)
            val scale=resources.displayMetrics.density
            canvas.save(); canvas.translate(width/2f,height/2f); canvas.scale(scale*visualScale,scale*visualScale)
            diskColor?.let{pen.style=Paint.Style.FILL;pen.color=it;canvas.drawCircle(0f,0f,15f,pen)}
            pen.color=glyphColor ?: colors.ink; pen.strokeWidth=1.65f; pen.strokeCap=Paint.Cap.ROUND; pen.strokeJoin=Paint.Join.ROUND
            pen.style=Paint.Style.STROKE
            if(SparkIconGlyphs.draw(canvas,shape,pen)){canvas.restore();return}
            fun l(x:Float,y:Float,a:Float,b:Float)=canvas.drawLine(x,y,a,b,pen)
            fun path(vararg points:Float){
                val p=android.graphics.Path();p.moveTo(points[0],points[1])
                for(i in 2 until points.size step 2)p.lineTo(points[i],points[i+1])
                canvas.drawPath(p,pen)
            }
            when(shape) {
                "history" -> { l(-8f,-4f,8f,-4f); l(-8f,3f,4f,3f) }
                "home" -> {
                    path(-8.5f,-1f,0f,-8.5f,8.5f,-1f)
                    path(-6.5f,-2.5f,-6.5f,7.5f,-2f,7.5f,-2f,2f,2f,2f,2f,7.5f,6.5f,7.5f,6.5f,-2.5f)
                }
                "new" -> {canvas.drawRoundRect(-8.5f,-8.5f,8.5f,8.5f,4f,4f,pen);l(-4f,0f,4f,0f);l(0f,-4f,0f,4f)}
                "copy" -> {
                    val back=android.graphics.Path().apply{moveTo(-5f,4f);lineTo(-6f,4f);quadTo(-8f,4f,-8f,2f)
                        lineTo(-8f,-6f);quadTo(-8f,-8f,-6f,-8f);lineTo(2f,-8f);quadTo(4f,-8f,4f,-6f);lineTo(4f,-5f)}
                    canvas.drawPath(back,pen);canvas.drawRoundRect(-4f,-4f,8f,8f,2.4f,2.4f,pen)
                }
                "retry" -> {
                    canvas.drawArc(-7.5f,-7.5f,7.5f,7.5f,0f,-315f,false,pen)
                    path(7.5f,-5f,7.5f,0f,2.5f,0f)
                }
                "edit" -> {path(-7.5f,7.5f,-6f,2.3f,3.8f,-7.5f,7.5f,-3.8f,-2.3f,6f,-7.5f,7.5f);l(1.7f,-5.4f,5.4f,-1.7f)}
                "check" -> path(-6f,0f,-2f,4f,6f,-4f)
                "down" -> path(-4.5f,-2f,0f,2.5f,4.5f,-2f)
                "image" -> {canvas.drawRoundRect(-8f,-7f,8f,7f,2f,2f,pen);canvas.drawCircle(-3.2f,-2.8f,1.3f,pen);path(-6.5f,5f,-1f,0f,2f,2.7f,5f,-.2f,8f,3.8f)}
                "download" -> {l(0f,-8f,0f,4f);path(-5f,-1f,0f,4f,5f,-1f);path(-7f,4f,-7f,8f,7f,8f,7f,4f)}
                "share" -> {l(-7f,1f,5f,-6f);l(-7f,1f,5f,7f);pen.style=Paint.Style.FILL;canvas.drawCircle(-7f,1f,2.1f,pen);canvas.drawCircle(5f,-6f,2.1f,pen);canvas.drawCircle(5f,7f,2.1f,pen)}
                "settings" -> {canvas.drawCircle(0f,0f,5.3f,pen);canvas.drawCircle(0f,0f,2.0f,pen);l(0f,-8f,0f,-5.7f);l(0f,5.7f,0f,8f);l(-8f,0f,-5.7f,0f);l(5.7f,0f,8f,0f);l(4f,4f,6f,6f);l(-4f,-4f,-6f,-6f);l(4f,-4f,6f,-6f);l(-4f,4f,-6f,6f)}
                "key" -> {canvas.drawCircle(-3f,-2f,4f,pen);l(0f,1f,7f,8f);l(4f,5f,7f,2f);l(6f,7f,8f,5f)}
                "layers" -> {l(-8f,-2f,0f,-7f);l(0f,-7f,8f,-2f);l(8f,-2f,0f,3f);l(0f,3f,-8f,-2f);l(-8f,2f,0f,7f);l(0f,7f,8f,2f)}
                "spark" -> {l(0f,-8f,0f,8f);l(-8f,0f,8f,0f);l(-5f,-5f,5f,5f);l(-5f,5f,5f,-5f)}
                "tune" -> {l(-8f,-5f,8f,-5f);l(-8f,0f,8f,0f);l(-8f,5f,8f,5f);l(3f,-7f,3f,-3f);l(-3f,-2f,-3f,2f);l(4f,3f,4f,7f)}
                "passport" -> {canvas.drawRoundRect(-6.5f,-8f,6.5f,8f,2f,2f,pen);canvas.drawCircle(0f,-2.8f,2.1f,pen);l(-3.5f,2f,3.5f,2f);l(-3.5f,5f,1.5f,5f)}
                "note" -> {canvas.drawRoundRect(-6f,-8f,6f,8f,2f,2f,pen);l(-3f,-3f,3f,-3f);l(-3f,1f,3f,1f);l(-3f,5f,1f,5f)}
                "text" -> {l(-7f,-6f,7f,-6f);l(0f,-6f,0f,7f);l(-3f,7f,3f,7f)}
                "size" -> {l(-8f,6f,-4f,-5f);l(-4f,-5f,0f,6f);l(-6f,2f,-2f,2f);l(0f,6f,4f,-3f);l(4f,-3f,8f,6f);l(2f,2f,6f,2f)}
                "theme" -> {canvas.drawCircle(0f,0f,7f,pen);pen.style=Paint.Style.FILL;canvas.drawArc(-7f,-7f,7f,7f,90f,180f,true,pen)}
                "chevron" -> {l(-2f,-5f,3f,0f);l(3f,0f,-2f,5f)}
                "folder" -> {path(-8f,6f,-8f,-5f,-3f,-5f,-1f,-2f,8f,-2f,8f,6f,-8f,6f)}
                "pin", "pinned" -> {
                    val mark=android.graphics.Path().apply{moveTo(-4f,-7f);lineTo(6f,-7f);lineTo(4f,-3f);lineTo(4f,1f);lineTo(7f,4f);lineTo(-7f,4f);lineTo(-4f,1f);lineTo(-4f,-3f);close()}
                    if(shape=="pinned")pen.style=Paint.Style.FILL
                    canvas.drawPath(mark,pen);pen.style=Paint.Style.STROKE;l(0f,4f,0f,8.5f)
                }
                "search" -> {canvas.drawCircle(-1.5f,-1.5f,5f,pen);l(2f,2f,7f,7f)}
                "attachment" -> {
                    val clip=android.graphics.Path().apply{
                        moveTo(-3f,3.8f);lineTo(3.7f,-3f);quadTo(6f,-5.3f,3.6f,-7.2f)
                        quadTo(1.7f,-9.1f,-.5f,-6.9f);lineTo(-7.3f,0f)
                        quadTo(-10.2f,3.1f,-7.2f,6.1f);quadTo(-4.3f,9f,-1.2f,6f);lineTo(6.7f,-1.9f)
                    };canvas.drawPath(clip,pen)
                }
                "temporary" -> {
                    canvas.drawArc(-8f,-8f,8f,8f,25f,80f,false,pen)
                    canvas.drawArc(-8f,-8f,8f,8f,125f,65f,false,pen)
                    canvas.drawArc(-8f,-8f,8f,8f,210f,60f,false,pen)
                    canvas.drawArc(-8f,-8f,8f,8f,290f,75f,false,pen)
                    path(0f,-4f,0f,0f,3.8f,2.4f)
                }
                "more" -> {pen.style=Paint.Style.FILL;for(x in listOf(-5.4f,0f,5.4f))canvas.drawCircle(x,0f,1.35f,pen)}
                "globe" -> {
                    canvas.drawCircle(0f,0f,8.5f,pen)
                    canvas.drawOval(-3.8f,-8.5f,3.8f,8.5f,pen)
                    l(-8.2f,0f,8.2f,0f)
                }
                "back" -> { l(-8f,0f,7f,0f); l(-8f,0f,-2f,-6f); l(-8f,0f,-2f,6f) }
                "plus" -> { l(-7f,0f,7f,0f); l(0f,-7f,0f,7f) }
                "close" -> { l(-5f,-5f,5f,5f); l(5f,-5f,-5f,5f) }
                "send", "stop" -> {
                    pen.style=Paint.Style.FILL
                    if(stronger||shape=="stop"){
                        pen.color=colors.accent;canvas.drawCircle(0f,0f,15f,pen)
                    }
                    pen.color=if(stronger||shape=="stop") SparkDesignTokens.contrastInk(colors.accent) else colors.muted
                    if (shape=="stop") canvas.drawRoundRect(-5f,-5f,5f,5f,1.3f,1.3f,pen)
                    else { pen.style=Paint.Style.STROKE; l(0f,7f,0f,-7f); l(0f,-7f,-5f,-2f); l(0f,-7f,5f,-2f) }
                }
            }
            canvas.restore()
        }
    }
    private fun icon(kind:String,desc:String,fill:Int=Color.TRANSPARENT, drawInsetCircle:Boolean=false,
                     tint:Int?=null,action:()->Unit)=Glyph(kind).apply{
        contentDescription=desc;isFocusable=true;isClickable=true
        background=tap(if(drawInsetCircle) Color.TRANSPARENT else fill,24)
        if(drawInsetCircle)diskColor=fill
        glyphColor=tint
        if(Build.VERSION.SDK_INT>=26)tooltipText=desc
        setOnClickListener{action()}
    }
    private fun decorative(kind:String)=Glyph(kind).apply{
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        glyphColor=colors.muted
    }
    private fun watch(field:EditText,change:(String)->Unit) {
        field.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?, start:Int, count:Int, after:Int) {}
            override fun onTextChanged(s:CharSequence?, start:Int, before:Int, count:Int) { change(s?.toString().orEmpty()) }
            override fun afterTextChanged(s:Editable?) {}
        })
    }
    private fun edit(value:String,hint:String,multi:Boolean=false,type:Int?=null):EditText =
        EditText(this).apply {
            setTextColor(colors.ink); setHintTextColor(colors.muted); textSize=16f; typeface=sans
            highlightColor=if(darkMode)0x4CFFFFFF else 0x30000000
            inputType=type ?: if(multi) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES else InputType.TYPE_CLASS_TEXT
            if(!multi) isSingleLine=true
            minHeight=dp(48); maxLines=if(multi) 6 else 1
            background=card(colors.surface,17)
            setPadding(dp(12),dp(10),dp(12),dp(10)); this.hint=hint
            setText(value)
        }
    private fun persist(thread:ChatThread) {
        val revision=seenRevisions[thread.id] ?: GenerationCoordinator.revision(thread.id)
        if(projectBusy||chatBusy(thread.id)||thread.id in invalidating||revision!=GenerationCoordinator.revision(thread.id))return
        ChatUiStateQueue.execute {
            // Only epochs for this chat invalidate its queued draft. Other jobs are independent.
            try { GenerationCoordinator.saveIfCurrent(thread.id,revision) { check(store.saveDraftIfCurrent(thread)) } }
            catch (_:Exception) { main { if(page=="chat") toast("Не удалось сохранить чат") } }
        }
    }
    private fun rememberHistory(thread:ChatThread) {
        if(thread.temporary)return
        val prev=chats.indexOfFirst { it.id==thread.id }
        chats=if(prev<0) chats+thread else chats.toMutableList().apply { set(prev,thread) }
    }
    private fun remember(thread:ChatThread) {
        active=thread
        rememberHistory(thread)
    }
    private fun markActive(thread:ChatThread) {
        if(active?.id!=thread.id)rememberChatViewport()
        val previous=active
        if(previous?.temporary==true&&previous.id!=thread.id){
            // Explicitly leaving an ephemeral conversation also stops its own
            // request. The next chat opens immediately; exact retirement waits
            // for that one service reservation to release, never other chats.
            retireTemporary(previous.id)
        }
        if(active?.id!=thread.id||active?.projectId!=thread.projectId){
            pendingAgentAlarm=null;alarmNotice=null
            pendingAgentTerminal=null;terminalMascotView=null;pendingAgentSendAck=null;pendingAlarmReceiptAnimation=null;pendingSentBubble=null;clearReplyMotion()
            researchModeNext=ResearchMode.OFF
            imageComposerMode.clear()
            // Research authorization is one-shot and tied to the selected draft.
        }
        remember(thread)
        reloadScopedMemory()
        if(!thread.temporary)getPreferences(MODE_PRIVATE).edit().apply{
            putString("active_chat",thread.id)
            if(!isAgentChat(thread.id))putString("ordinary_chat",thread.id)
        }.apply()
    }
    private fun generationActive():Boolean=running.isNotEmpty()||GenerationCoordinator.activeCount()>0
    private fun chatBusy(id:String):Boolean=running.containsKey(id)||GenerationCoordinator.isBusy(id)
    private fun runningHere():Boolean=active?.id?.let(::chatBusy)==true
    private fun chatImporting(id:String):Boolean=id in importingChats||pendingChatImportId==id
    private fun projectImporting(id:String?):Boolean=id!=null&&(id in importingProjects||pendingProjectImportId==id)
    private fun projectRunning(id:String?):Boolean=GenerationCoordinator.activeSnapshots().any{it.thread.projectId==id}
    private fun localBusy():Boolean {
        if(!projectBusy)return false
        toast("Сохраняю изменения");return true
    }
    private fun inFlight(chatId:String?=active?.id):Boolean {
        if(localBusy())return true
        if(chatId==null)return false
        if(chatImporting(chatId)){toast(tr("Дождись загрузки файла в этом чате","Wait for this chat's file to finish loading"));return true}
        if(projectImporting(chats.firstOrNull{it.id==chatId}?.projectId)){toast(tr("Дождись загрузки файла в проект","Wait for the project file to finish loading"));return true}
        if(chatId in invalidating){toast(tr("Обновляю данные этого чата","Refreshing this chat"));return true}
        if(chats.firstOrNull{it.id==chatId}?.pendingWorkSubmission!=null){
            toast(tr("Проверяю сохранение задачи","Checking saved task"));return true
        }
        if(chatBusy(chatId)){toast(tr("Сначала останови или дождись ответа в этом чате","Stop or wait for this chat's answer"));return true}
        return false
    }
    /** Only actual shared credential changes are locked while paid jobs use them.
     * Browsing settings, Arena and the editor never acquires the paid lease. */
    private fun credentialMutationBlocked():Boolean{
        if(localBusy())return true
        if(generationActive()){toast("Сначала дождись всех ответов в чатах");return true}
        if(ArenaActivity.hasActiveComparison()){toast("Сначала дождись сравнения моделей в Арене");return true}
        if(WorkCoordinator.isActive()){toast(tr("Сначала дождись завершения рабочей задачи","Wait for the Work task to finish first"));return true}
        if(WorkExecutionLease.isBusy()){toast("Редактор использует текущее подключение");return true}
        return false
    }
    private fun projectMutationBlocked(id:String?):Boolean{
        if(localBusy())return true
        if(projectImporting(id)){toast("Дождись загрузки файла в проект");return true}
        if(projectRunning(id)){toast("Сначала дождись ответов в этом проекте");return true}
        return false
    }
    private fun revisionOf(chatId:String):Long=seenRevisions[chatId] ?: GenerationCoordinator.revision(chatId)

    private fun retireTemporary(id:String){
        GenerationCoordinator.snapshot(id)?.takeIf{it.busy&&it.thread.temporary}?.let{GenerationCoordinator.cancel(id,it.id)}
        temporaryEndpointConsent.remove(id);running.remove(id);unsavedGenerations.remove(id);seenRevisions.remove(id);observedTerminals.remove(id)
        val app=applicationContext
        val handler=Handler(Looper.getMainLooper())
        fun retire(retries:Int=180){
            // Owner may still be unwinding cancellation. The ID is never
            // reused and its snapshots are ignored by normal history.
            if(GenerationCoordinator.forgetChat(id))runCatching{ChatStore(app).discardTemporaryChat(id)}
            else if(retries>0)handler.postDelayed({retire(retries-1)},500L)
        }
        retire()
    }

    /** Switch visible chat only; jobs and draft persistence are independent. */
    private fun browseChat(thread:ChatThread,reuseChatHost:Boolean=false){
        if(localBusy())return
        if(page=="chat"&&active?.id==thread.id){closeDrawer();return}
        syncGeneration(repaint=false)
        ui.removeCallbacks(persistDraft)
        if(active?.id!=thread.id)active?.let(::persist)
        val current=GenerationCoordinator.snapshot(thread.id)?.takeIf{it.busy}
        val latest=chats.firstOrNull{it.id==thread.id} ?:return
        markActive(current?.thread ?: latest)
        showGenerationNotes(GenerationCoordinator.snapshot(thread.id))
        closeDrawer(false)
        openChat(reuseChatHost=reuseChatHost)
        showPendingReview(thread.id)
    }

    private fun returnToGeneration(){
        val jobs=GenerationCoordinator.activeSnapshots().filter{!it.thread.temporary||it.chatId==active?.id}.sortedBy{it.id}
        if(jobs.isEmpty())return
        val other=jobs.filter{it.chatId!=active?.id}
        val choices=if(page=="chat")other.ifEmpty{jobs} else jobs
        if(choices.size==1){browseChat(choices[0].thread);return}
        dialog().setTitle("Ответы готовятся").setItems(choices.map{it.thread.title}.toTypedArray()){_,i->
            browseChat(choices[i].thread)
        }.show()
    }

    private fun newChat(projectId:String?=active?.projectId,openHistoryAfter:Boolean=false) {
        if(localBusy())return
        if(agentProfile!=null&&projectId==agentProfile?.projectId){toast("У Agent один постоянный диалог");return}
        hideIme()
        mutateProjectData(emptySet(),{store.newChat(projectId)}){made->
            markActive(made);error="";usageNote="";contextNote="";stopNote="";openChat(reuseChatHost=openHistoryAfter)
            if(openHistoryAfter)openHistoryPanel(false)
        }
    }

    private fun newTemporaryChat(){
        if(localBusy())return
        if(active?.temporary==true){closeDrawer(false);return}
        hideIme()
        mutateProjectData(emptySet(),{store.newTemporaryChat()}){made->
            markActive(made);error="";usageNote="";contextNote="";stopNote="";openChat()
        }
    }

    private fun isAgentChat(id:String?=active?.id):Boolean=agentProfile?.chatId?.let{it==id}==true
    private fun chatChromeTitle(chat:ChatThread)=if(chat.temporary)tr("Временный чат","Temporary chat")
        else if(chat.messages.isEmpty()&&chat.projectId==null&&(chat.title.isBlank()||chat.title=="Новый чат"||chat.title=="New chat"))"Monolith"
        else listOfNotNull(
        chat.title.takeUnless{chat.messages.isEmpty()&&it=="Новый чат"}.orEmpty().ifBlank{tr("Новый чат","New chat")},projects.firstOrNull{it.id==chat.projectId}?.name).joinToString(" · ")
    private fun currentProject():ChatProject?=if(isAgentChat())agentProject else projects.firstOrNull{it.id==active?.projectId}
    private fun projectLabel(id:String?):String=
        if(agentProfile?.projectId?.let{it==id}==true)tr("Агент","Agent") else projects.firstOrNull{it.id==id}?.name ?: tr("Обычные чаты","Chats")
    private fun allChatHistory():List<ChatThread> =
        store.listChats()+listOfNotNull(store.getAgentProfile()?.chatId?.let(store::getChat))

    private fun openAgent(){
        if(localBusy())return
        if(isAgentChat()){closeDrawer(false);if(page!="chat")openChat();return}
        val existing=agentProfile?.chatId?.let{id->chats.firstOrNull{it.id==id}}
        if(existing!=null){browseChat(existing);return}
        mutateProjectData(emptySet(),{
            val profile=store.getOrCreateAgentProfile()
            Triple(profile,checkNotNull(store.getProject(profile.projectId)),checkNotNull(store.getChat(profile.chatId)))
        }){(profile,project,chat)->
            agentProfile=profile;agentProject=project;markActive(chat)
            error="";stopNote="";contextNote="";usageNote="";closeDrawer(false);openChat()
        }
    }

    private fun openOrdinaryChats(forceChat:Boolean=false){
        if(localBusy())return
        if(active!=null&&!isAgentChat()&&active?.temporary!=true){closeDrawer(false);if(page!="chat")openChat();return}
        val last=getPreferences(MODE_PRIVATE).getString("ordinary_chat",null)
        val ordinary=chats.filterNot{isAgentChat(it.id)}
        val selected=ordinary.firstOrNull{it.id==last} ?: ordinary.maxByOrNull{it.updatedAt}
        if(selected!=null)browseChat(selected) else newChat(null)
    }

    /** Work's menu returns to the general, merged history rather than a separate task list. */
    private fun openUnifiedHistoryFromWork(){
        if(localBusy())return
        if(active?.projectId!=null||isAgentChat()||active?.temporary==true){
            val general=chats.filter{it.projectId==null&&!isAgentChat(it.id)}.maxByOrNull{it.updatedAt}
            if(general!=null)browseChat(general) else {newChat(null,openHistoryAfter=true);return}
        }else if(page!="chat")openChat()
        if(drawer==null)openHistory()
    }

    /** Work's legacy task details remain available for tool receipts,
     * recovery, terminal and saved unsent drafts; not another main tab. */
    private fun openAdvancedWork(taskId:String?=null,retainedDraft:Boolean=false){
        if(providerSwitchBusy())return
        if(localBusy()||active?.temporary==true)return
        if(taskId!=null&&!validLocalId(taskId))return
        val fromChat=page=="chat"&&!isAgentChat()
        rememberChatViewport();closeDrawer(false);hideIme();active?.let(::persist)
        if(fromChat)modeBodyMount.direction=1 else if(page!="work")modeBodyMount.direction=0
        inlineWidgets.clear();page="work";settingsReturnWork=false;getPreferences(MODE_PRIVATE).edit().putBoolean("spark_last_chats_work",true).apply();headerMascot=null;liveAgentMascot=null;homeAgentMascot=null
        val carrier=WorkActivity.intent(this,settings,effortChoices(settings)).apply{
            taskId?.let{putExtra(WorkCoordinator.EXTRA_TASK_ID,it)}
            if(retainedDraft)putExtra(EXTRA_RETAINED_DRAFT,true)
        }
        val state=pendingWorkHostState;pendingWorkHostState=null
        work().show(carrier,state,currentSettings=settings)
        pendingWorkActivityResult?.let{result->pendingWorkActivityResult=null;workController?.activityResult(result.first,result.second,result.third)}
        if(resumed)workController?.hostResume()
    }

    /** Chat and Agent are the only top-level destinations. */
    private fun renderBottomNavigation(root:LinearLayout){
        if(gestureNavigationHere()){renderGestureDock(root);return}
        val bar=SparkCompactNavigation.bottomBar(this,isAgentChat(),darkMode,colors.ink,colors.muted,colors.bg,medium(),
            onChats={openOrdinaryChats(forceChat=true)},onAgent={openAgent()})
        root.addView(bar,ww())
        SparkCompactNavigation.hideWhileKeyboard(root,bar)
    }

    private fun openWorkConversation(taskId:String?){
        if(taskId==null){openOrdinaryChats(forceChat=true);return}
        if(!validLocalId(taskId)||localBusy())return
        if(page=="loading")openChat()
        mutateProjectData(emptySet(),{
            val repo=WorkspaceRepository(applicationContext)
            val requested=checkNotNull(repo.getWorkTask(taskId))
            val rows=repo.listWorkHistory().rows
            val row=rows.firstOrNull{it.id==taskId}?:rows.firstOrNull{
                it.latestTaskId==taskId||it.id==requested.conversationId
            }?:error("Work не найден")
            val chat=if(row.unifiedChatId==null)store.openLegacyWorkChat(row)
                else checkNotNull(store.getChat(checkNotNull(row.unifiedChatId))).also{check(UnifiedConversation.matches(it,row))}
            chat
        }){chat->
            markActive(chat);closeDrawer(false)
            error="";stopNote="";contextNote="";usageNote="";openChat()
        }
    }

    private fun linkedWork(chat:ChatThread):List<WorkConversation> =
        if(unifiedWorkOwner==chat.id&&UnifiedConversation.eligible(chat))unifiedWorkGroups else emptyList()

    private fun refreshUnifiedWork(){
        val chat=active?.takeIf{page=="chat"&&UnifiedConversation.eligible(it)&&(it.hasUnifiedWork||it.legacyWorkRootId!=null)}
        if(chat==null){unifiedWorkOwner=null;unifiedWorkGroups=emptyList();unifiedWorkSerial++;return}
        val serial=++unifiedWorkSerial
        if(unifiedWorkOwner!=chat.id){unifiedWorkOwner=chat.id;unifiedWorkGroups=emptyList()}
        disk.execute{
            val loaded=runCatching{WorkspaceRepository(applicationContext).listUnifiedWork(chat)}.getOrNull()
            main{
                if(loaded==null||page!="chat"||active?.id!=chat.id||unifiedWorkSerial!=serial)return@main
                val changed=loaded.map{g->g.turns.map{it.id to it.revision}}!=unifiedWorkGroups.map{g->g.turns.map{it.id to it.revision}}
                unifiedWorkGroups=loaded
                if(changed){
                    refreshGenerationChat(stick=atBottom(),preserveScroll=true)
                    drawerRefresh?.invoke()
                }
                updateUnifiedWorkStatus()
            }
        }
    }

    private fun unifiedWorkLabel(task:WorkTask)=when(WorkHistoryState.from(task)){
        WorkHistoryState.DRAFT->tr("Не запущено","Not started")
        WorkHistoryState.PLANNING->tr("Составляет план","Planning")
        WorkHistoryState.RUNNING->tr("Работает над задачей","Working")
        WorkHistoryState.READY->tr("Завершено","Complete")
        WorkHistoryState.QUESTION->tr("Ждёт уточнения","Needs clarification")
        WorkHistoryState.PAUSED->tr("На паузе","Paused")
        WorkHistoryState.COMMAND_REJECTED->tr("Действие не выполнено","Action not run")
        WorkHistoryState.FAILED->tr("Не завершено","Incomplete")
        WorkHistoryState.STOPPED->tr("Остановлено","Stopped")
        WorkHistoryState.INTERRUPTED->tr("Прервано","Interrupted")
    }

    private fun updateUnifiedWorkStatus(){
        if(page!="chat")return
        val id=unifiedWorkStatusTask?:return
        val status=unifiedWorkStatus?:return
        val live=WorkCoordinator.liveProgress(id)?:return
        val phase=when{
            live.modelActivity==WorkLiveModelActivity.OUTPUT->tr("Получаю результат","Receiving result")
            live.modelActivity==WorkLiveModelActivity.REASONING->tr("Модель обдумывает задачу","Model is working")
            live.phase==WorkLivePhase.LOCAL->tr("Обрабатываю результат на устройстве","Processing result on device")
            live.phase==WorkLivePhase.STARTING->tr("Запускаю задачу","Starting task")
            else->tr("Жду ответа модели","Awaiting model")
        }
        status.text=phase+" · "+live.elapsedSeconds+tr(" с"," s")
    }

    private fun addUnifiedWorkTurn(parent:LinearLayout,chat:ChatThread,task:WorkTask,attachedToMessage:Boolean){
        val tools=vbox().apply{setPadding(dp(7),dp(6),dp(7),dp(9))}
        parent.addView(tools,ww())
        val header=label(unifiedWorkLabel(task),12f,colors.muted,medium()).apply{
            setPadding(0,0,0,dp(5));accessibilityHeadingCompat()
        }
        tools.addView(header,ww())
        if(WorkCoordinator.activeTaskId()==task.id){
            unifiedWorkStatus=header;unifiedWorkStatusTask=task.id
            updateUnifiedWorkStatus()
        }
        if(!attachedToMessage)tools.addView(label(task.prompt,16f).apply{setTextIsSelectable(true)},ww())
        if(!attachedToMessage)task.files.filter{it.name!=WorkFollowupContext.DISPLAY_NAME||it.original!=null}.forEach{file->
            tools.addView(buttonLink("↳ "+file.name){openUnifiedInput(chat.id,task.id,file.id)},ww())
        }
        task.addenda.forEach{note->
            tools.addView(label(note.text,15f).apply{setPadding(dp(10),dp(4),0,dp(4));setTextIsSelectable(true)},ww())
        }
        val answer=WorkFollowupContext.visibleAnswer(task)
        if(answer.isNotBlank()){
            space(tools,6)
            WorkAnswerRenderer.add(this,tools,answer,darkMode,fontSize().toFloat(),fontStyle()=="book",
                answerFont(),colors.ink,colors.muted,colors.soft,::copyText)
        }
        val open=task.openQuestion
        if(open!=null)tools.addView(label(open.question,15f).apply{setTextIsSelectable(true)},ww())
        task.artifacts.forEach{artifact->
            resultFile(tools,artifact.name,artifact.format,artifact.sizeBytes,
                {openUnifiedArtifact(chat.id,task.id,artifact.id)},
                {requestUnifiedArtifactExport(chat.id,task.id,artifact.id,artifact.mime,artifact.name)})
        }
        tools.addView(buttonLink(
            if(task.status==WorkStatus.DRAFT||task.status==WorkStatus.INTERRUPTED||task.openQuestion!=null)
                tr("Открыть задачу","Open task") else tr("Действия и файлы","Actions and files")
        ){openAdvancedWork(task.id)},lp(-2,-2))
    }

    private fun unifiedFileOwner(owner:String,taskId:String,onResult:(WorkTask,WorkspaceRepository)->Unit){
        val thread=active?.takeIf{it.id==owner&&UnifiedConversation.eligible(it)}?:return
        val repo=WorkspaceRepository(applicationContext)
        disk.execute{
            val actual=runCatching{repo.unifiedWorkTask(thread,taskId)}.getOrNull()
            main{
                if(active?.id!=owner||page!="chat")return@main
                if(actual==null)toast(tr("Файл больше недоступен","File is no longer available"))
                else onResult(actual,repo)
            }
        }
    }

    private fun openUnifiedInput(owner:String,taskId:String,inputId:String)=unifiedFileOwner(owner,taskId){task,_->
        val file=task.files.singleOrNull{it.id==inputId}?:return@unifiedFileOwner
        val note=if(file.truncated)tr("Извлечённый фрагмент","Extracted excerpt")else tr("Извлечённый текст","Extracted text")
        val viewer=ScrollView(this).apply{
            addView(label(file.text.ifBlank{tr("Предпросмотр недоступен","Preview unavailable")},15f).apply{
                setPadding(dp(18),dp(8),dp(18),dp(12));setTextIsSelectable(true)
            },ViewGroup.LayoutParams(-1,-2))
        }
        val modal=dialog().setTitle(file.name).setMessage(note).setView(viewer)
            .setNegativeButton(tr("Закрыть","Close"),null)
            .setPositiveButton(tr("Добавить в запрос","Add to message")){_,_->attachUnifiedInput(owner,taskId,inputId)}
        if(file.original!=null)modal.setNeutralButton(tr("Сохранить оригинал","Save original")){_,_->
            requestUnifiedArtifactExport(owner,taskId,file.id,file.mime,file.name,original=true)
        }
        modal.show()
    }

    private fun attachUnifiedInput(owner:String,taskId:String,inputId:String){
        if(inFlight(owner)||active?.id!=owner)return
        val frame=active?:return
        disk.execute{
            val copied=runCatching{
                val repo=WorkspaceRepository(applicationContext)
                val task=checkNotNull(repo.unifiedWorkTask(frame,taskId))
                val file=task.files.single{it.id==inputId}
                val bytes=if(file.original!=null)checkNotNull(repo.openWorkOriginal(taskId,inputId)) else null
                importer.copyWorkInputToChat(file,bytes)
            }.getOrNull()
            main{
                if(copied==null){toast(tr("Исходник задачи недоступен","Task source unavailable"));return@main}
                if(active?.id!=owner||page!="chat"||inFlight(owner)||active?.draftAttachments?.size==4){
                    if(copied.hasLocalBlob())disk.execute{runCatching{importer.removeImage(copied)}}
                    return@main
                }
                previewAttachment(copied,true,targetChatId=owner)
            }
        }
    }

    private fun openUnifiedArtifact(owner:String,taskId:String,artifactId:String)=unifiedFileOwner(owner,taskId){task,repo->
        val artifact=task.artifacts.singleOrNull{it.id==artifactId}?:return@unifiedFileOwner
        if(WorkDocumentText.document(artifact.format)){
            DocumentEditorActivity.launchWork(this,task.id,artifact.id);return@unifiedFileOwner
        }
        disk.execute{
            val text=runCatching{
                checkNotNull(repo.openArtifact(task.id,artifact.id)).use{stream->
                    val out=java.io.ByteArrayOutputStream()
                    val buffer=ByteArray(8192)
                    while(out.size()<80_001){
                        val n=stream.read(buffer,0,minOf(buffer.size,80_001-out.size()))
                        if(n<=0)break
                        out.write(buffer,0,n)
                    }
                    val bytes=out.toByteArray()
                    String(bytes.copyOf(minOf(bytes.size,80_000)),Charsets.UTF_8)+
                        if(bytes.size>80_000)tr("\n\nПредпросмотр сокращён.","\n\nPreview truncated.") else ""
                }
            }.getOrNull()
            main{
                if(active?.id!=owner||page!="chat")return@main
                if(text==null){toast(tr("Файл недоступен","File unavailable"));return@main}
                val scroll=ScrollView(this).apply{
                    addView(label(text,15f).apply{setPadding(dp(18),dp(7),dp(18),dp(12));setTextIsSelectable(true)},
                        ViewGroup.LayoutParams(-1,-2))
                }
                dialog().setTitle(artifact.name).setView(scroll).setNegativeButton(tr("Закрыть","Close"),null)
                    .setPositiveButton(tr("Сохранить","Save")){_,_->requestUnifiedArtifactExport(owner,taskId,artifact.id,artifact.mime,artifact.name)}.show()
            }
        }
    }

    private fun requestUnifiedArtifactExport(owner:String,task:String,file:String,mime:String,name:String,original:Boolean=false){
        if(pendingImageExport!=null||pendingUnifiedArtifact!=null||pendingArtifactExport!=null||pendingWidgetExport!=null||pendingOriginalExport!=null)return
        pendingUnifiedArtifact=UnifiedExport(owner,task,file,original)
        try{
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
                addCategory(Intent.CATEGORY_OPENABLE);type=mime.ifBlank{"application/octet-stream"};putExtra(Intent.EXTRA_TITLE,name)
            },UNIFIED_ARTIFACT_REQUEST)
        }catch(_:Exception){pendingUnifiedArtifact=null;toast(tr("Нет системного выбора папки","No system save picker available"))}
    }

    private fun exportUnifiedArtifact(target:UnifiedExport,uri:android.net.Uri){
        if(uri.scheme!="content")return
        val app=applicationContext
        disk.execute{
            val success=runCatching{
                val repo=WorkspaceRepository(app)
                val chat=checkNotNull(ChatStore(app).getChat(target.owner))
                val task=checkNotNull(repo.unifiedWorkTask(chat,target.task))
                if(target.original){
                    val file=task.files.single{it.id==target.file&&it.original!=null}
                    val bytes=checkNotNull(repo.openWorkOriginal(task.id,file.id))
                    ExportStaging.writeVerifiedBytes(bytes,openDestination={app.contentResolver.openOutputStream(uri,"wt")},
                        readDestination={app.contentResolver.openInputStream(uri)})
                }else{
                    val file=task.artifacts.single{it.id==target.file}
                    val staged=ExportStaging.stageOwnedStream(app,file.name,file.format,file.sizeBytes){repo.openArtifact(task.id,file.id)}
                    try{
                        check(repo.unifiedWorkTask(chat,task.id)?.artifacts?.singleOrNull{it.id==file.id}==file)
                        ExportStaging.commit(app,staged,openDestination={app.contentResolver.openOutputStream(uri,"wt")},
                            readDestination={app.contentResolver.openInputStream(uri)})
                    }finally{ExportStaging.release(app,staged)}
                }
            }.isSuccess
            main{toast(if(success)tr("Файл сохранён","File saved")else tr("Не удалось сохранить файл","Could not save file"))}
        }
    }

    private fun agentMascot(state:SparkMascotView.State,fullBody:Boolean=false)=SparkMascotView(this,fullBody=fullBody).apply{
        setDarkMode(darkMode);setDecorative(true);setReducedMotion(!motionOn()||!resumed);setState(state)
    }
    private fun agentOperationalState(snapshot:GenerationSnapshot?=run ?:active?.id?.let(GenerationCoordinator::snapshot)):SparkMascotView.State{
        if(!isAgentChat())return SparkMascotView.State.READY
        if(projectBusy&&pendingAgentAlarm?.let{it.chatId==active?.id&&it.access==null}==true)
            return SparkMascotView.State.WORKING
        if(snapshot?.busy!=true)return SparkMascotView.State.READY
        return if(snapshot.text.isNotBlank()||snapshot.searching||visibleGenerationProgress(snapshot.progress).isNotEmpty())
            SparkMascotView.State.WORKING else SparkMascotView.State.PREPARING
    }
    private fun updateAgentMascot(){
        if(headerMascot==null&&liveAgentMascot==null&&homeAgentMascot==null)return
        val live=agentOperationalState()
        val busy=live==SparkMascotView.State.PREPARING||live==SparkMascotView.State.WORKING
        val reduced=!motionOn()||!resumed||drawer!=null
        liveAgentMascot?.apply{setReducedMotion(reduced||headerMascot!=null);setState(live)}
        homeAgentMascot?.apply{setReducedMotion(reduced);setState(if(busy)live else SparkMascotView.State.IDLE)}
        headerMascot?.apply{
            // The large, empty-home mascot is the sole moving instance while
            // present. The header takes over when the first reply starts.
            setReducedMotion(reduced||homeAgentMascot!=null)
            if(busy){
                pendingAgentTerminal=null;terminalMascotView=null
                setState(live)
                // Accepted foreground launch is not a message receipt. Wait for
                // this exact job's durable user-message commit before the ACK.
                val acknowledged=run?.takeIf{it.busy&&it.committed&&it.id==pendingAgentSendAck}
                if(acknowledged!=null){
                    pendingAgentSendAck=null
                    if(isAgentChat(acknowledged.chatId)&&page=="chat"&&resumed&&drawer==null&&motionOn())
                        react(SparkMascotView.UserAction.MESSAGE_ACCEPTED,acknowledged.id)
                }
            }else{
                val terminal=pendingAgentTerminal
                if(terminal!=null&&isAgentChat()&&page=="chat"&&resumed&&drawer==null){
                    // One observed terminal event, one visible header instance. The
                    // mascot owns its bounded one-shot motion; re-render never replays it.
                    pendingAgentTerminal=null;terminalMascotView=this
                    playVerifiedTerminal(terminal.second)
                }else if(terminalMascotView!==this){
                    setState(SparkMascotView.State.READY)
                }
            }
        }
    }

    private fun reloadScopedMemory(force:Boolean=false) {
        if(!::store.isInitialized||active==null)return
        val chat=active?:return
        val scope=active?.projectId
        val id=chat.id
        val endpoint=settings.baseUrl
        if(!force&&memoryReady&&memoryChatId==id&&memoryScope==scope&&memoryEndpoint==endpoint)return
        memory="";profileMemory=ProfileMemorySnapshot();memoryReady=false
        val serial=++memoryLoadSerial
        if(chat.temporary){
            // A fresh temporary conversation cannot read profile or project memory.
            memoryChatId=id;memoryScope=null;memoryEndpoint=endpoint;memoryReady=true
            updateSend();showContext();return
        }
        updateSend()
        disk.execute{
            val value=runCatching{store.requestMemoryFor(endpoint,id)}
            main{
                if(serial!=memoryLoadSerial||active?.id!=id||active?.projectId!=scope||settings.baseUrl!=endpoint)return@main
                value.onSuccess{memory=it.context;profileMemory=it.profile;memoryChatId=id;memoryScope=scope;memoryEndpoint=endpoint;memoryReady=true}
                    .onFailure{toast(tr("Не удалось прочитать память","Couldn't read memory"))}
                updateSend();showContext()
                if(page=="settings")openSettings()
            }
        }
    }

    /** Serialize local project/chat metadata writes with the foreground generation owner.
     * Flush the outgoing draft first and disallow Send/navigation mutations while saving.
     */
    private fun <T:Any> mutateProjectData(affected:Set<String> = setOfNotNull(active?.id),operation:()->T,completed:(T)->Unit) {
        if(localBusy()||affected.any{inFlight(it)})return
        ui.removeCallbacks(persistDraft)
        val outgoing=active?.takeIf{!chatBusy(it.id)&&it.id !in invalidating}
        val guards=(affected+listOfNotNull(outgoing?.id)).associateWith(::revisionOf)
        projectBusy=true;updateSend()
        ChatUiStateQueue.execute{
            var flushed=false
            val result=runCatching{
                var value:T?=null
                check(GenerationCoordinator.mutateIfCurrent(guards){
                    outgoing?.let{check(store.saveDraftIfCurrent(it))}
                    flushed=true
                    value=operation()
                })
                checkNotNull(value)
            }
            // Read epochs before the durable history; if a background job finishes
            // during this read, its newer snapshot wins on the UI thread.
            val loadedRevs=GenerationCoordinator.snapshots().associate{it.chatId to it.revision}
            val loaded=if(flushed)runCatching{store.listProjects() to allChatHistory()}.getOrNull() else null
            main{
                projectBusy=flushed&&loaded==null
                if(projectBusy){
                    toast("Не удалось обновить хранилище. Перезапусти приложение.")
                    updateSend();return@main
                }
                if(loaded!=null){
                    projects=loaded.first
                    val jobs=GenerationCoordinator.snapshots().associateBy{it.chatId}
                    chats=loaded.second.map{stored->
                        val job=jobs[stored.id]
                        if(job!=null&&!job.scopeInvalidated&&(job.busy||job.revision>(loadedRevs[stored.id] ?:0L)))job.thread else stored
                    }
                    active?.let{old->chats.firstOrNull{it.id==old.id}?.let(::markActive)}
                }
                if(result.isSuccess&&loaded!=null){
                    completed(result.getOrThrow());drawerRefresh?.invoke()
                }else{
                    if(flushed&&loaded!=null&&active?.temporary!=true&&active?.id?.let{id->chats.none{it.id==id}}==true){
                        active=null
                        val replacement=chats.firstOrNull{!isAgentChat(it.id)}
                        if(replacement!=null){markActive(replacement);if(page=="chat")openChat()}
                        else if(page=="chat")newChat(null)
                    }else if(loaded!=null){
                        refreshProjectChrome()
                    }
                    toast("Не удалось сохранить изменения. Попробуй ещё раз.")
                }
                syncGeneration()
                updateSend();showContext()
                active?.id?.let(::showPendingReview)
            }
        }
    }
    private fun openChat(preserveScroll:Boolean=false,reuseChatHost:Boolean=false) {
        val offset=if(preserveScroll && page=="chat") threadScroll?.scrollY else null
        if(page=="work"&&!isAgentChat())modeBodyMount.direction=-1 else if(page!="work")modeBodyMount.direction=0
        leaveWorkHost();settingsReturnWork=false
        page="chat"; streamText=null;waitingRow=null;resetStreamPresentation()
        val chat=active?.let(::displayedChat) ?: return
        if(!chat.temporary&&!isAgentChat(chat.id)){
            SparkNavigationSession.route(navigationModeChat,chat.id)
            getPreferences(MODE_PRIVATE).edit().putBoolean("spark_last_chats_work",false).apply()
        }else if(isAgentChat(chat.id))SparkNavigationSession.dispatch(SparkNavigation.Event.Agent)
        val savedAnchor=chatReadAnchor(chat)
        chatViewId=chat.id
        val root=base(reuseChatHost)
        if(isAgentChat(chat.id)){
            header(root,tr("Агент","Agent"),agentHeader=true)
            if(headerMascot==null&&!gestureNavigationHere()){
                // Keep the title/action geometry independent of accessible
                // font scale, without losing the same native animated mascot.
                val identity=row().apply{setPaddingRelative(dp(22),0,dp(22),0)}
                val mascot=agentMascot(agentOperationalState()).apply{setPlayfulTouchEnabled(true)}
                headerMascot=mascot;agentIdentityRow=identity
                identity.addView(mascot,lp(dp(48),dp(48)))
                identity.addView(label(tr("Личный помощник","Personal assistant"),13f,colors.muted),lp(0,-2,1f))
                root.addView(identity,ww())
            }
        }
        else if(chat.temporary)header(root,chatChromeTitle(chat),sub=tr("Не сохраняется в истории","Not saved to history"),
            right={openOrdinaryChats()},temporaryHeader=true)
        else header(root,chatChromeTitle(chat),right={newChat()})
        val viewport=FrameLayout(this)
        val scrolling=SparkConversationScroll(this).apply {
            isFillViewport=true; clipToPadding=false
            overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        threadScroll=scrolling
        val gutter=if(resources.configuration.screenWidthDp<340)16 else 22
        val story=vbox().apply { setPadding(dp(gutter),dp(20),dp(gutter),dp(12)) }
        content=story
        scrolling.addView(story,ViewGroup.LayoutParams(-1,-2))
        viewport.addView(scrolling,FrameLayout.LayoutParams(-1,-1))
        // Float the small return-to-latest affordance over the viewport;
        // it must not allocate a blank 48dp strip above the composer.
        val go=icon("down",tr("К последнему сообщению","Jump to latest"),fill=colors.soft,drawInsetCircle=true,tint=colors.muted){scrollEnd(true)}.apply{
            visibility=View.GONE
        }
        viewport.addView(go,FrameLayout.LayoutParams(dp(48),dp(48),Gravity.BOTTOM or Gravity.END).apply{
            marginEnd=dp(8);bottomMargin=dp(4)
        })
        jump=go
        scrolling.setOnScrollChangeListener { _,_,_,_,_ ->
            if(threadScroll===scrolling&&chatViewId==chat.id){
                updateJump();inlineWidgets.update(scrolling);waitingRow?.refreshMotion()
            }
        }
        scrolling.addOnLayoutChangeListener { _,_,top,_,bottom,_,oldTop,_,oldBottom ->
            if(threadScroll!==scrolling||chatViewId!=chat.id)return@addOnLayoutChangeListener
            // IME/rotation or multiline composer resize: retain bottom only if
            // the prior viewport was already following the latest message.
            val oldHeight=oldBottom-oldTop
            if(oldHeight>0&&bottom-top!=oldHeight&&
                story.height-oldHeight-scrolling.scrollY<dp(56)&&threadScroll===scrolling)
                scrollEnd(automatic=true)
            inlineWidgets.update(scrolling);updateJump();waitingRow?.refreshMotion()
        }
        story.addOnLayoutChangeListener{_,_,top,_,bottom,_,oldTop,_,oldBottom->
            if(threadScroll!==scrolling||chatViewId!=chat.id)return@addOnLayoutChangeListener
            val oldHeight=oldBottom-oldTop
            if(oldHeight>0&&bottom-top!=oldHeight&&scrolling.height>0&&threadScroll===scrolling&&
                oldHeight-scrolling.height-scrolling.scrollY<dp(56))scrollEnd(automatic=true)
            updateJump()
        }
        root.addView(viewport,lp(-1,0,1f))
        renderThread()
        renderComposer(root,chat)
        refreshUnifiedWork()
        renderBottomNavigation(root)
        if(offset!=null)restoreReadOffset(scrolling,chat.id,offset)
        else if(savedAnchor!=null&&!savedAnchor.followingEnd)restoreReadAnchor(scrolling,chat.id,savedAnchor)
        else scrollEnd()
        if(resumed)showPendingReview(chat.id)
    }

    private fun fontStyle()=ChatMessagePresentation.answerStyle(getPreferences(MODE_PRIVATE).getString("answer_font",AnswerSizePreview.DEFAULT_STYLE))
    private fun fontSize()=getPreferences(MODE_PRIVATE).getInt("answer_size",AnswerSizePreview.DEFAULT_SP).coerceIn(AnswerSizePreview.MIN_SP,AnswerSizePreview.MAX_SP)
    private fun answerFont()=if(fontStyle()=="book") serif else readingSans
    /** One focusable action per row. Suggestions only populate the current editor. */
    private var studioTab=0
    private fun startRow(symbol:String,title:String,note:String="",action:()->Unit)=row().apply {
        val p=SparkVisualStyle.palette(this@MainActivity,darkMode)
        val accent=SparkAccent.color(this@MainActivity,darkMode,p.highlight)
        minimumHeight=dp(64)
        background=RippleDrawable(ColorStateList.valueOf(p.press),GlassSurface.panel(p.surface,accent,darkMode,dp(22),dp(1)),card(Color.WHITE,22))
        setPaddingRelative(dp(13),dp(12),dp(12),dp(12))
        isFocusable=true;contentDescription=if(note.isBlank())title else "$title. $note"
        addView(decorative(symbol).apply{
            glyphColor=accent;background=card(SettingsChrome.mix(p.surface,accent,if(darkMode).11f else .07f),13)
        },lp(dp(40),dp(40)))
        val copy=vbox().apply{
            setPaddingRelative(dp(12),0,dp(6),0)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(label(title,16f,p.ink,SparkTypography.ui(this@MainActivity,650)).apply{letterSpacing=-.017f},ww())
            if(note.isNotBlank())addView(label(note,13f,p.muted).apply{setPadding(0,dp(3),0,0)},ww())
        }
        addView(copy,lp(0,-2,1f))
        addView(decorative("chevron").apply{glyphColor=p.muted;visualScale=.8f},lp(dp(20),dp(24)))
        setOnClickListener{action()}
    }

    private fun openStudio(chat:ChatThread){
        if(page!="chat"||active?.id!=chat.id||chat.temporary||localBusy())return
        hideIme()
        val body=vbox()
        var window:Dialog?=null
        fun item(symbol:String,title:String,note:String,run:()->Unit){
            body.addView(startRow(symbol,title,note){
                window?.dismiss()
                if(page=="chat"&&active?.id==chat.id&&!localBusy())run()
            },ww())
            space(body,7)
        }
        item("folder",tr("Библиотека чата","Chat library"),tr("Вложения и готовые файлы","Attachments and results")){openChatFiles()}
        item("work",tr("Проекты","Projects"),tr("Файлы и общий контекст","Files and shared context")){openProjects()}
        item("new",tr("Редактор","Editor"),tr("Текст и код на устройстве","Local text and code")){WorkspaceActivity.launch(this)}
        item("spark",tr("Изображения","Images"),tr("Режим создания и правки","Creation and editing mode")){
            if(imageComposerMode.current(chat)==null)toggleImageMode()
        }
        item("memory",tr("Память профиля","Profile memory"),tr("Настроить или удалить факты","Manage saved facts")){
            startActivityForResult(ProfileMemoryActivity.intent(this,settings.baseUrl,darkMode),ProfileMemoryActivity.REQUEST_CODE)
        }
        item("reasoning",tr("Навыки","Skills"),tr("Свои инструкции для модели","Custom instructions")){openSkills()}
        if(!isAgentChat(chat.id))item("notification",tr("Агент","Agent"),tr("Задачи, напоминания и заметки","Tasks, reminders and notes")){openAgent()}
        window=dialog().setTitle(tr("Студия","Studio")).setView(body).setNegativeButton(tr("Закрыть","Close"),null).show()
    }

    private fun studioHome(chat:ChatThread,connected:Boolean,compact:Boolean):LinearLayout{
        val p=SparkVisualStyle.palette(this,darkMode)
        val accent=SparkAccent.color(this,darkMode,p.highlight)
        val welcome=vbox()
        val brand=row()
        brand.addView(MonolithMark(this,p.ink,accent),lp(dp(33),dp(33)))
        brand.addView(View(this),lp(0,1,1f))
        brand.addView(label(tr("Студия","Studio"),14f,accent,medium()).apply{
            gravity=Gravity.CENTER;minimumHeight=dp(48);isFocusable=true
            setPadding(dp(9),0,dp(9),0);background=tap(Color.TRANSPARENT,16)
            setOnClickListener{openStudio(chat)}
        },lp(-2,-2))
        welcome.addView(brand,ww())
        space(welcome,if(compact)12 else 20)
        welcome.addView(label(tr("Что создадим?","What shall we make?"),if(compact)28f else 34f,p.ink,SparkTypography.ui(this@MainActivity,750)).apply{
            letterSpacing=-.04f;accessibilityHeadingCompat();setLineSpacing(0f,1f)
        },ww())
        space(welcome,if(compact)14 else 20)
        val tabs=row().apply{background=GlassSurface.panel(p.soft,accent,darkMode,dp(20),dp(1));setPadding(dp(3),dp(3),dp(3),dp(3))}
        val items=vbox()
        val labels=listOf(tr("Текст","Write"),tr("Код","Code"),tr("Поиск","Explore"))
        val buttons=labels.map{title->label(title,14f,p.muted,medium()).apply{
            gravity=Gravity.CENTER;minimumHeight=dp(48);isFocusable=true
            setPadding(dp(2),dp(4),dp(2),dp(4))
            tabs.addView(this,lp(0,-2,1f))
        }}
        fun show(index:Int,animate:Boolean){
            studioTab=index
            buttons.forEachIndexed{i,v->
                v.isSelected=i==index
                v.setTextColor(if(v.isSelected)p.ink else p.muted)
                v.background=tap(if(v.isSelected)p.surface else Color.TRANSPARENT,16)
            }
            items.removeAllViews()
            fun add(icon:String,title:String,note:String,run:()->Unit){
                if(items.childCount>0)space(items,8)
                items.addView(startRow(icon,title,note,run),ww())
            }
            when(index){
                0->{
                    add("file",tr("Открыть файл","Attach a file"),tr("Документ, фото или таблица","Document, photo or spreadsheet")){pickAttachment()}
                    add("new",tr("Подготовить отчёт","Prepare a report"),tr("Word и PDF с таблицами","Word and PDF with tables")){
                        suggestDraft(chat.id,tr("Подготовь отчёт по моим материалам. Выдели выводы, включи таблицу результатов и предоставь DOCX и PDF. Тема — ","Prepare a report with findings and a results table. Provide DOCX and PDF. Topic — "))
                    }
                    add("folder",tr("Мои проекты","My projects"),tr("Продолжить работу с файлами","Continue working with files")){openProjects()}
                }
                1->{
                    add("work",tr("Создать веб-проект","Build a web project"),tr("HTML, CSS и JavaScript","HTML, CSS and JavaScript")){
                        suggestDraft(chat.id,tr("Создай проект из index.html, style.css и game.js. Подключи обычный скрипт в конце body. Проверь check-web index.html. Задача — ","Create index.html, style.css and game.js. Load the classic script at the end of body. Run check-web index.html. Goal — "))
                    }
                    add("new",tr("Редактор кода","Code editor"),tr("Работает без подключения","Available offline")){WorkspaceActivity.launch(this)}
                    add("file",tr("Разобрать код","Review code"),tr("Прикрепить исходник","Attach a source file")){pickAttachment()}
                }
                else->{
                    add("globe",tr("Веб-поиск","Web search"),tr("Источники для следующего ответа","Sources for the next answer")){
                        if(researchModeNext!=ResearchMode.WEB)toggleResearchMode(ResearchMode.WEB)
                    }
                    add("search",tr("Исследование","Research"),tr("План и сопоставление источников","Plan and compare sources")){
                        if(researchModeNext!=ResearchMode.DEEP)toggleResearchMode(ResearchMode.DEEP)
                    }
                    add("chat",tr("Учебный режим","Study mode"),tr("Объяснения и практика","Explanations and practice")){chooseStudyMode()}
                }
            }
            items.animate().cancel();items.alpha=1f;items.translationY=0f
            if(animate&&motionOn()){
                items.alpha=.5f;items.translationY=dp(5).toFloat()
                items.animate().alpha(1f).translationY(0f).setDuration(160).start()
            }
        }
        buttons.forEachIndexed{i,v->v.setOnClickListener{if(i!=studioTab)show(i,true)}}
        welcome.addView(tabs,ww());space(welcome,12);welcome.addView(items,ww())
        show(studioTab,false)
        if(!connected){
            space(welcome,10)
            welcome.addView(label(tr("Для ответов ИИ подключи модель. Редактор доступен офлайн.","Connect a model for AI replies. The editor works offline."),13f,p.muted),ww())
        }
        return welcome
    }

    private fun suggestDraft(id:String,example:String) {
        val chat=active ?:return
        val field=input ?:return
        if(chat.id!=id || chatViewId!=id || !field.isEnabled || inFlight(id))return
        if(chat.draft.isNotEmpty() || field.text.isNotEmpty() || chat.draftAttachments.isNotEmpty()){
            toast(tr("Сначала отправь или очисти черновик.","Send or clear your draft first."))
            return
        }
        applyEditableDraft(id,example)
    }

    private fun renderThread() {
        val story=content ?: return
        if(page!="chat") return
        inlineWidgets.begin(active?.id)
        story.removeAllViews();conversationViewport.clearMessageStarts();streamText=null;waitingRow=null;liveAgentMascot=null;homeAgentMascot=null;alarmNotice=null
        liveProgressEvents=emptyList()
        resetStreamPresentation();mathSlots.clear();renderedMath.clear();widgetAnchors.clear()
        val chat=active?.let(::displayedChat) ?: return
        val workTurns=linkedWork(chat).flatMap{it.turns}.sortedWith(compareBy<WorkTask>{it.createdAt}.thenBy{it.id})
        val userMessages=chat.messages.asSequence().filter{it.role=="user"}.associateBy{it.id}
        val attachedWork=workTurns.filter{UnifiedWorkspaceDispatch.links(it,userMessages[it.id])}.associateBy{it.id}
        val legacyWork=workTurns.filter{it.id !in attachedWork}
        unifiedWorkStatus=null;unifiedWorkStatusTask=null
        agentIdentityRow?.visibility=if(chat.messages.isEmpty()&&run?.chatId!=chat.id)View.GONE else View.VISIBLE
        if(chat.messages.isEmpty()&&workTurns.isEmpty()&&run?.chatId!=chat.id) {
            val empty=vbox().apply { gravity=Gravity.CENTER; setPadding(dp(12),dp(14),dp(12),dp(14)) }
            if(isAgentChat(chat.id)){
                val hero=agentMascot(SparkMascotView.State.IDLE,fullBody=true).apply{setPlayfulTouchEnabled(true)}
                homeAgentMascot=hero
                if(hero.isAlternateArtwork){
                    val size=SparkAlternateMascotLayout.heroSize(resources.configuration.screenWidthDp,resources.configuration.fontScale)
                    empty.addView(hero,lp(dp(size.widthDp),dp(size.heightDp)))
                }else{
                    val heroSize=if(resources.configuration.screenWidthDp<320)92 else 112
                    empty.addView(hero,lp(dp(heroSize),dp(heroSize)))
                }
                space(empty,12)
                empty.addView(label(tr("Твой Агент","Your Agent"),30f,face=headingFace()).apply{
                    gravity=Gravity.CENTER;accessibilityHeadingCompat()
                },ww())
                space(empty,7)
                empty.addView(label(tr("Личные задачи, погода, будильники и заметки в одном постоянном диалоге.","Personal tasks, weather, alarms and notes in one ongoing conversation."),14f,colors.muted).apply{
                    gravity=Gravity.CENTER;setPadding(dp(12),0,dp(12),0)
                },ww())
                space(empty,15)
                val example=tr("Присылай погоду в Москве каждый день в 07:00","Send me the weather in Moscow every day at 07:00")
                empty.addView(startRow("notification",example){
                    suggestDraft(chat.id,example)
                },ww())
            }else if(chat.temporary){
                empty.addView(label(tr("Временный чат","Temporary chat"),24f,face=headingFace(answerFont())).apply{gravity=Gravity.CENTER;accessibilityHeadingCompat()},ww())
                space(empty,7)
                empty.addView(label(tr("Без сохранения истории и памяти. Сообщения отправляются выбранной модели. При выходе чат исчезнет.","No saved history or memory. Messages still go to your selected model. The chat disappears when you leave."),13f,colors.muted).apply{gravity=Gravity.CENTER;setPadding(dp(8),0,dp(8),0)},ww())
            }else{
                val connected=key.isNotBlank() && settings.model.isNotBlank()
                val compact=resources.configuration.screenWidthDp<360 || resources.configuration.fontScale>1.3f
                val welcome=studioHome(chat,connected,compact)
                empty.addView(welcome,lp(if(resources.configuration.screenWidthDp>=500)dp(420) else -1,-2))
            }
            if(key.isBlank() || settings.model.isBlank()) {
                space(empty,9)
                val help=if(chat.temporary)tr("Подключи модель для временного диалога.","Connect a model for a temporary conversation.")
                    else tr("Без подключённой модели можно узнать погоду, маршрут или попросить посчитать.","Weather, routes and calculations work without a connected model.")
                if(chat.temporary||isAgentChat(chat.id))empty.addView(label(help,13f,colors.muted).apply{
                    gravity=Gravity.CENTER;setPadding(dp(6),0,dp(6),0)
                },ww())
                space(empty,11)
                empty.addView(button(if(key.isBlank())tr("Подключить API","Connect API")else tr("Выбрать модель","Choose model"),true){if(key.isBlank())openConnection() else openSettings()},lp(-2,-2))
            }
            story.gravity=Gravity.CENTER
            story.addView(empty,ww())
        } else {
            story.gravity=Gravity.TOP
            var workIndex=0
            fun addWork(task:WorkTask,attachedToMessage:Boolean=false){
                val first=story.childCount
                addUnifiedWorkTurn(story,chat,task,attachedToMessage)
                story.getChildAt(first)?.let{conversationViewport.recordMessageStart("work:"+task.id,it)}
            }
            chat.messages.forEachIndexed { index,message ->
                while(workIndex<legacyWork.size&&legacyWork[workIndex].createdAt<=message.createdAt)addWork(legacyWork[workIndex++])
                val first=story.childCount
                addMessage(story,message,index,chat.messages.lastIndex)
                story.getChildAt(first)?.let{conversationViewport.recordMessageStart(message.id,it)}
                attachedWork[message.id]?.let{addWork(it,true)}
            }
            while(workIndex<legacyWork.size)addWork(legacyWork[workIndex++])
            // If durable final persistence failed, expose the received answer without
            // adding fake history or permitting onPause to overwrite the durable chat.
            unsavedGenerations[chat.id]?.let { unsaved ->
                addGenerationProgress(story,unsaved.progress)
                addResearchPlan(story,unsaved.researchPlan)
                val widgetExpected=ChatCapabilities.shouldPresentWidget(unsaved.thread.messages)
                val sourceOnly=ChatCapabilities.sourceOnly(unsaved.thread.messages)
                val bindings=unsaved.webCitations
                val localChart=LocalAffineChart.matchesReply(unsaved.thread.messages,unsaved.text)
                val refs=addMarkdown(story,unsaved.text,"unsaved-${unsaved.id}",widgetExpected,sourceOnly,
                    bindings.mapValues{WebCitationEvidence.label(it.value,bindings)},bindings,
                    chartExpected=localChart||OptionalNativeChart.requested(unsaved.thread.messages),inspectChart=localChart)
                val actions=row()
                actions.addView(icon("copy",tr("Копировать несохранённый ответ","Copy unsaved answer"),tint=colors.muted){copyText(unsaved.text)},lp(dp(48),dp(48)))
                if(!chat.temporary)actions.addView(icon("note",tr("Исходник и рабочее пространство","Source and workspace"),tint=colors.muted){openAnswerWorkspace(unsaved.text,widgetExpected,sourceOnly)},lp(dp(48),dp(48)))
                actions.addView(icon("share",tr("Поделиться несохранённым ответом","Share unsaved answer"),tint=colors.muted){shareText(unsaved.text)},lp(dp(48),dp(48)))
                story.addView(actions,ww())
                if(bindings.isNotEmpty())story.addView(buttonLink(tr("Источники","Sources")){
                    showWebSources(bindings.values.toList(),refs,bindings)
                },lp(-2,-2))
            }
            mathSlots.takeLast(4).forEach(::renderMathSlot)
        }
        run?.takeIf{it.chatId==chat.id}?.let { job ->
            val progress=activityTrail { expanded ->
                activityTrailToggledAt=android.os.SystemClock.uptimeMillis()
                expandedProgressJobId=if(expanded)job.id else null
            }
            waitingRow=progress
            val transient=label("",fontSize().toFloat(),face=answerFont()).apply {
                setTextIsSelectable(false)
                applyAnswerBodyRhythm()
                accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_NONE
            }
            streamText=transient
            // Waiting state remains just below arriving text. A truthful
            // resumed/quiet indicator must not shift lines the reader already
            // sees when a long partial answer pauses mid-stream.
            story.addView(transient,ww())
            story.addView(progress,ww())
            renderTransient(job)
            space(story,12)
        }
        if(error.isNotBlank()) {
            space(story,8)
            val notice=vbox().apply { setPadding(dp(0),dp(7),dp(0),dp(3)) }
            notice.addView(View(this).apply{setBackgroundColor(colors.line)},lp(-1,dp(1)))
            space(notice,7)
            notice.addView(label(error,13f,colors.muted),ww())
            // Preparation/search errors retain the new draft, never retry an old message by mistake.
            val retainedPartial=chat.messages.lastOrNull()?.let{it.role=="assistant"&&it.text.isNotBlank()&&
                it.answerPassport?.status?.lowercase() in setOf("partial","interrupted","error","failed","stopped","cancelled","canceled")}==true
            if(!retainedPartial&&chat.messages.any { it.role=="user" } && run==null &&
                chat.draft.isBlank()&&chat.draftAttachments.isEmpty()) {
                val lastUserIndex=chat.messages.indexOfLast{it.role=="user"}
                val lastUser=chat.messages.getOrNull(lastUserIndex)
                val local=isAgentChat(chat.id)&&lastUser?.let{it.attachments.isEmpty()&&
                    (AgentAlarmIntent.resolve(chat,chat.messages.take(lastUserIndex+1))!=null||AgentActionIntent.parse(it.text)!=null||
                        AgentTimerIntent.resolve(chat,chat.messages.take(lastUserIndex+1))!=null)}==true
                if(local&&lastUser!=null)notice.addView(buttonLink(tr("Вернуть команду в поле ввода","Restore command to input")){
                    if(active?.id==chat.id&&active?.draft.isNullOrBlank())applyEditableDraft(chat.id,lastUser.text)
                },lp(-2,-2))
                else notice.addView(buttonLink(tr("Повторить запрос","Retry request")){retryLast()},lp(-2,-2))
            }
            if(error.contains("Для повторного поиска включи режим заново"))
                notice.addView(buttonLink(tr("Настройки поиска","Search settings")){openSettings()},lp(-2,-2))
            story.addView(notice,ww())
        } else if(stopNote.isNotBlank()) story.addView(label(stopNote,13f,colors.muted),ww())
        currentAlarmRequest()?.takeIf{it.access!=null}?.let{pending->
            val access=pending.access?:return@let
            if(access!=SparkAlarms.Access.READY){
                space(story,8)
                val panel=vbox().apply{background=card(colors.soft,14);setPadding(dp(12),dp(10),dp(12),dp(10))}
                val explanation=when(access){
                    SparkAlarms.Access.EXACT_PERMISSION->"Для точного будильника Android требуется разрешение на будильники. Пока он не установлен."
                    SparkAlarms.Access.NOTIFICATION_PERMISSION->"Разреши уведомления, чтобы будильник Spark смог сработать. Пока он не установлен."
                    SparkAlarms.Access.NOTIFICATIONS_BLOCKED->"Уведомления Spark отключены. Включи их, чтобы установить будильник."
                    SparkAlarms.Access.READY->""
                }
                panel.addView(label(explanation,14f,colors.muted),ww())
                if(!pending.waiting)panel.addView(buttonLink("Разрешить"){requestAlarmPermission(pending)},lp(-2,-2))
                story.addView(panel,ww());alarmNotice=panel
            }
        }
        inlineWidgets.end(threadScroll)
    }

    private fun activityTrail(expanded:(Boolean)->Unit)=SparkActivityTrailView(
        this,colors.ink,colors.muted,colors.line,darkMode,
        motionAllowed={resumed&&drawer==null&&page=="chat"&&motionOn()},onExpand=expanded
    )

    private fun renderLiveProgress(snapshot:GenerationSnapshot,events:List<GenerationProgress>,quiet:Boolean):Boolean{
        val latest=events.lastOrNull()?.label
        val current=when {
            quiet&&!ChatMessagePresentation.isToolProgress(latest)&&!snapshot.searching ->
                SparkActivityTrail.quiet
            else -> latest?.let(SparkActivityTrail::generation)
                ?:if(snapshot.text.isNotBlank())SparkActivityTrail.writing else SparkActivityTrail.preparing
        }
        liveProgressEvents=events
        val history=events.mapNotNull { event->SparkActivityTrail.generation(event.label)?.copy(at=event.at) }
        val actual=if(history.isEmpty())history else SparkActivityTrail.activeStep(current,history)
        val changed=waitingRow?.update(current,true,actual,expandedProgressJobId==snapshot.id)==true
        updateAgentMascot()
        return changed
    }

    private fun rememberActivityDisclosure(key:String,expanded:Boolean){
        if(!expanded){expandedChatActivity.remove(key);return}
        expandedChatActivity.add(key)
        if(expandedChatActivity.size>48)expandedChatActivity.remove(expandedChatActivity.first())
    }

    /** Do not clutter an ordinary completed text answer. A real tool/plan
     * history gets a small inline disclosure, not a second result bubble. */
    private fun addGenerationProgress(parent:LinearLayout,raw:List<GenerationProgress>,messageId:String?=null){
        val events=visibleGenerationProgress(raw)
        if(!ChatMessagePresentation.showHistoryStages(events.map{it.label}))return
        val steps=events.mapNotNull { event->SparkActivityTrail.generation(event.label)?.copy(at=event.at) }
        if(steps.isEmpty())return
        val summary=steps.lastOrNull { it.mark in setOf(SparkActivityTrail.Mark.DONE,SparkActivityTrail.Mark.FAILED) }
            ?:SparkActivityTrail.Step(SparkActivityTrail.Kind.CHECK,"Ход работы","Activity")
        val key=messageId?.let { id->active?.id?.let { owner->"$owner:$id" } }
        val panel=activityTrail { opening ->
            activityTrailToggledAt=android.os.SystemClock.uptimeMillis()
            if(key!=null)rememberActivityDisclosure(key,opening)
        }
        val elapsed=(steps.last().at!!-steps.first().at!!).coerceAtLeast(0L)/1000L
        panel.update(summary,false,steps,key!=null&&key in expandedChatActivity,if(elapsed>0)
            SparkActivityTrail.elapsed(elapsed,SparkLocale.isEnglish(this)) else "")
        parent.addView(panel,ww())
    }

    /** Switch the fixed waiting row only on real state changes, not animation frames.
     * Raw stream/plan snapshots remain untouched; only rendered TextView gets a projection. */
    private fun renderTransient(snapshot:GenerationSnapshot):Boolean {
        val waiting=snapshot.text.isBlank()&&!snapshot.searching&&snapshot.researchPlan.isBlank()&&snapshot.researchStatus.isBlank()
        val indicator=waitingRow
        val textView=streamText
        val now=android.os.SystemClock.uptimeMillis()
        if(observedLiveJob!=snapshot.id||observedLiveOutput!=snapshot.text){
            observedLiveJob=snapshot.id;observedLiveOutput=snapshot.text;observedLiveOutputAt=now
        }
        val events=visibleGenerationProgress(snapshot.progress)
        val quiet=ChatMessagePresentation.streamQuiet(snapshot.text.isNotBlank(),observedLiveOutputAt,now)
        val toolProgress=ChatMessagePresentation.isToolProgress(events.lastOrNull()?.label)
        var changed=renderLiveProgress(snapshot,events,quiet)
        val b=if(waiting)View.GONE else View.VISIBLE
        if(textView!=null&&textView.visibility!=b){textView.visibility=b;changed=true}
        if(!waiting&&textView!=null){
            // Only the exact retained answering-round bindings participate.
            // A mere search count never licenses presentation of a citation.
            val raw=snapshot.text
            if(streamIntentMessages!==snapshot.thread.messages){
                streamIntentMessages=snapshot.thread.messages
                streamWidgetExpected=ChatCapabilities.shouldPresentWidget(snapshot.thread.messages)
                streamSourceOnly=ChatCapabilities.sourceOnly(snapshot.thread.messages)
                streamChartExpected=OptionalNativeChart.requested(snapshot.thread.messages)
            }
            val prefix=generationPrefix(snapshot)
            val next=StreamPreviewKey(prefix,snapshot.webCitations,streamWidgetExpected,streamSourceOnly,streamChartExpected)
            val previous=renderedStreamKey
            val rawChanged=raw!=renderedStreamRaw
            val bodyContextChanged=previous==null||previous.webCitations!=next.webCitations||
                previous.widgetExpected!=next.widgetExpected||previous.sourceOnly!=next.sourceOnly||previous.chartExpected!=next.chartExpected
            // Poll/reconcile remains at the regular rate. Coalesce only expensive
            // long-body layout while tokens arrive; prefix/source changes and the
            // first visible output remain immediate. Final history never uses this budget.
            if(StreamRefreshPolicy.shouldProject(rawChanged,next!=previous,
                    renderedStreamRaw?.length?:0,raw.length,now-renderedStreamAt)){
                val oldProjection=renderedStreamProjection
                val preview=if(!rawChanged&&!bodyContextChanged)oldProjection else if(raw.isNotBlank()){
                    val containsBare=next.widgetExpected&&WidgetProtocol.responseBlocks(raw.take(160_000),true).any{it.raw}
                    // Citation projection must see original table/fence
                    // boundaries even when the answer has no named bindings.
                    // Flattening a table first would turn a protected literal
                    // protocol-shaped cell into an ordinary prose marker.
                    StreamPresentation.parse(raw,next.widgetExpected,next.sourceOnly,
                        next.webCitations.mapValues{WebCitationEvidence.label(it.value,next.webCitations)},
                        tr("источник недоступен","source unavailable"),
                        tableProjection=if(!next.sourceOnly&&!containsBare)MarkdownTables::preview else null,chartExpected=next.chartExpected)
                }else null
                renderedStreamProjection=preview
                renderedStreamKey=next;renderedStreamRaw=raw;renderedStreamAt=now
            }
            // Animate only sanitized, already received answering text. The
            // parser is never fed partial local reveals or made to re-run each frame.
            val preview=renderedStreamProjection
            val visibleText=preview?.text.orEmpty()
            val pacing=replyRevealRun?.takeIf{it.jobId==snapshot.id&&it.chatId==snapshot.chatId}
            val animate=pacing!=null&&snapshot.busy&&snapshot.committed&&!snapshot.searching&&!toolProgress&&
                events.lastOrNull()?.label=="Формирую ответ"&&!next.widgetExpected&&!next.sourceOnly&&
                replyMotionAllowed()&&ReplyRevealPreferences.motionAllowed(this)
            val through=pacing?.reveal?.project(visibleText,now,pacing.speed.takeIf{animate})?:visibleText.length
            // Status-only updates and hidden protocol fragments never redraw an unchanged prefix.
            if(paintedStreamPrefix!=prefix||preview!=paintedStreamProjection||through!=paintedStreamEnd){
                val body=SpannableStringBuilder(prefix)
                if(preview!=null&&through>0){
                    if(prefix.isNotBlank())body.append("\n\n")
                    val offset=body.length;body.append(preview.text,0,through)
                    preview.spans.forEach{span->
                        val from=offset+span.start;val to=offset+minOf(span.end,through)
                        if(from>=offset&&to<=body.length&&to>from){
                            fun applySpan(value:Any){body.setSpan(value,from,to,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)}
                            when(span.style){
                                StreamPresentation.Style.BOLD -> applySpan(StyleSpan(Typeface.BOLD))
                                StreamPresentation.Style.ITALIC -> applySpan(StyleSpan(Typeface.ITALIC))
                                StreamPresentation.Style.CODE -> {applySpan(SparkTypography.monoSpan(this@MainActivity));applySpan(BackgroundColorSpan(colors.soft))}
                                StreamPresentation.Style.HEADING -> {applySpan(SparkTypography.headingSpan(this@MainActivity));applySpan(RelativeSizeSpan(if(span.level==1)1.18f else 1.08f))}
                                StreamPresentation.Style.MATH -> applySpan(TypefaceSpan("serif"))
                            }
                        }
                    }
                }
                textView.text=body
                if(replyMotion.firstBody(snapshot.id,snapshot.chatId,through>0,replyMotionAllowed()&&!animate))
                    animateReplyView(textView)
                paintedStreamPrefix=prefix;paintedStreamProjection=preview;paintedStreamEnd=through
                changed=true
            }
        }
        // The text view also contains a published plan/search summary, which
        // must never hide busy status while the final answering round is pending.
        val hasBody=renderedStreamProjection?.text?.isNotBlank()==true
        val showStatus=ChatMessagePresentation.showLiveStatus(hasBody,snapshot.searching,expandedProgressJobId==snapshot.id,quiet,toolProgress)||
            events.lastOrNull()?.label=="Формирую ответ"
        val a=if(showStatus)View.VISIBLE else View.GONE
        if(indicator!=null&&indicator.visibility!=a){indicator.visibility=a;changed=true}
        return changed
    }

    private fun addMessage(parent:LinearLayout,msg:ChatMessage,index:Int,last:Int) {
        val available=(parent.width.takeIf{it>0}?:resources.displayMetrics.widthPixels)-parent.paddingLeft-parent.paddingRight
        /** Native direct controls stay reachable even on a split-screen or
         * oversized accessibility-font viewport. No clipping or tiny hit area. */
        fun addActions(actions:LinearLayout){
            actions.measure(View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
            if(actions.measuredWidth<=available)parent.addView(actions,ww())
            else parent.addView(android.widget.HorizontalScrollView(this).apply{
                isHorizontalScrollBarEnabled=false;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
                addView(actions,ViewGroup.LayoutParams(-2,-2))
            },ww())
        }
        val user=msg.role=="user"
        if(user) {
            val bubble=vbox().apply {
                background=GradientDrawable().apply{
                    setColor(SparkDesignTokens.palette(darkMode).user)
                    cornerRadius=dp(21).toFloat()
                }
                setPadding(dp(15),dp(11),dp(15),dp(11))
            }
            val chatId=active?.id
            val mayEdit=index>=last-1&&run==null
            val editAction=if(!mayEdit)null else {
                {
                    val current=active?.takeIf{it.id==chatId&&page=="chat"}
                    val at=current?.messages?.indexOfFirst{it.id==msg.id&&it.role=="user"} ?: -1
                    if(current!=null&&at>=0&&at>=current.messages.lastIndex-1&&run==null)editMessage(at)
                }
            }
            val copyAction=msg.text.takeIf{it.isNotBlank()}?.let{original->{copyText(original)}}
            if(msg.text.isNotBlank()) bubble.addView(label(msg.text,fontSize().toFloat(),face=readingSans).apply {
                setTextIsSelectable(true);applyAnswerBodyRhythm()
                enableQuoteSelection(this,copyAction,editAction)
                maxWidth=((available*0.87).toInt()-dp(30)).coerceAtLeast(dp(48))
            },lp(-2,-2))
            msg.attachments.forEach { attachment->
                if(bubble.childCount>0)space(bubble,6)
                if(attachment.imagePath.isNotEmpty())bubble.addView(imageThumbnail(attachment),lp(-2,-2))
                else bubble.addView(documentChip(attachment),lp(-2,-2))
            }
            // Native long-press selection owns copy/quote/edit for text. For an
            // attachment-only message, keep the same edit action on its bubble.
            if(msg.text.isBlank()&&editAction!=null) {
                val showEdit={showUserMessageActions(null,editAction)}
                bubble.setOnLongClickListener{showEdit();true}
                for(i in 0 until bubble.childCount)
                    bubble.getChildAt(i).takeIf{it.isClickable}?.setOnLongClickListener{showEdit();true}
            }
            parent.addView(bubble,lp(-2,-2).apply{gravity=Gravity.END})
            // Animate the one new, accepted Send presentation, not refreshed
            // history, a draft edit, scroll restoration or background replies.
            if(pendingSentBubble==(active?.id to msg.id)){
                pendingSentBubble=null
                if(resumed&&drawer==null&&motionOn()){
                    bubble.translationY=dp(8).toFloat();bubble.translationX=dp(5).toFloat();bubble.alpha=.84f
                    bubble.animate().translationY(0f).translationX(0f).alpha(1f).setDuration(180)
                        .setInterpolator(android.view.animation.PathInterpolator(.22f,.72f,.24f,1f)).start()
                }
            }
        } else {
            val replyPhase=pendingReplyMotion?.takeIf{it.first==active?.id&&it.second==msg.id&&index==last}?.third
            if(replyPhase!=null)pendingReplyMotion=null
            val smoothReply=savedReplyReveal?.takeIf{it.chatId==active?.id&&it.messageId==msg.id&&index==last}
            if(smoothReply!=null)savedReplyReveal=null
            val replyStart=parent.childCount
            val preceding=active?.messages?.let{it.subList(0,index.coerceIn(0,it.size))}.orEmpty()
            val widgetExpected=ChatCapabilities.shouldPresentWidget(preceding)
            val sourceOnly=ChatCapabilities.sourceOnly(preceding)
            val sources=validatedWebSources(msg.webSources)
            val bindings=if(msg.boundWebEvidence&&!sourceOnly)WebCitationEvidence.bindings(sources) else emptyMap()
            val citationLabels=bindings.mapValues{WebCitationEvidence.label(it.value,bindings)}
            val cited=linkedSetOf<String>()
            fun showAnswer(){
                val localChart=msg.answerPassport==null&&LocalAffineChart.matchesReply(preceding,msg.text)
                cited.addAll(addMarkdown(parent,msg.text,msg.id,widgetExpected,sourceOnly,citationLabels,bindings,smoothReply,
                    chartExpected=localChart||OptionalNativeChart.requested(preceding),inspectChart=localChart))
            }
            fun textForCopy()=CitationPresentation.markdown(msg.text,citationLabels,widgetExpected,
                unavailable=tr("источник недоступен","source unavailable"),projectUnknown=!sourceOnly).text
            addResearchPlan(parent,msg.researchPlan)
            val weather=validatedWeatherCard(msg.weatherCard)
            val route=validatedRouteCard(msg.routeCard)
            val generated=msg.generatedChatArtifacts()
            val image=validatedGeneratedImage(msg.generatedImage)
            val alarm=msg.alarmReceipt?.takeIf{isAgentChat()}
            val timer=msg.timerReceipt?.takeIf{isAgentChat()}
            when{
                timer!=null->parent.addView(SparkTimerReceiptCard(this,timer,darkMode,!motionOn(),SparkLocale.isEnglish(this)){resumed&&drawer==null&&page=="chat"},ww())
                alarm!=null->{
                    val animate=pendingAlarmReceiptAnimation==msg.id&&index==last&&resumed&&drawer==null&&motionOn()
                    if(pendingAlarmReceiptAnimation==msg.id)pendingAlarmReceiptAnimation=null
                    parent.addView(SparkAlarmReceiptCard(this,alarm,darkMode,!motionOn(),SparkLocale.isEnglish(this),animate),ww())
                }
                image!=null->active?.id?.let{chatId->addGeneratedImage(parent,available,chatId,msg.id,image)}
                generated.isNotEmpty()->active?.id?.let{chatId->generated.forEach{addChatArtifact(parent,chatId,msg.id,it)}}
                weather!=null->{
                    // A real combined schedule + current forecast has two independent receipts.
                    // Never hide the local schedule's success/refusal just because a weather card exists.
                    val scheduled=if(isAgentChat())preceding.lastOrNull()?.takeIf{it.role=="user"&&it.attachments.isEmpty()}
                        ?.let{(AgentActionIntent.parse(it.text) as? AgentActionIntent.ScheduleWeather)
                            ?:WeatherScheduleFlow.followup(preceding.dropLast(1),it)} else null
                    val scheduleReceipt=scheduled?.takeIf{it.currentWeather}?.let{msg.text.substringBefore("\n\n").trim()}.orEmpty()
                    if(scheduleReceipt.isNotBlank())addMarkdown(parent,scheduleReceipt,msg.id+"-schedule",false,false)
                    parent.addView(WeatherForecastCard.make(this,weather,darkMode,sans),ww())
                    if(scheduleReceipt.isBlank()&&msg.text.isNotBlank()&&msg.generationProgress.any{it.label=="Формирую ответ"})
                        showAnswer()
                }
                route!=null->{
                    parent.addView(RouteChatCardView.make(this,route,darkMode,sans),ww())
                    if(msg.text.isNotBlank()&&msg.generationProgress.any{it.label=="Формирую ответ"})
                        showAnswer()
                }
                else->showAnswer()
            }
            addGenerationProgress(parent,msg.generationProgress,msg.id)
            // Only a locally generated, persisted schedule clarification may offer
            // the confirmation screen. Ordinary model text cannot create a schedule.
            val precedingUser=preceding.lastOrNull()?.takeIf{it.role=="user"}
            if(msg.answerPassport==null&&weather==null&&route==null&&
                msg.text.startsWith("Для регулярного прогноза нужно подтвердить город и время.")&&
                msg.generationProgress.any{it.label=="Выполняю запрос к инструменту"}&&precedingUser!=null){
                WeatherIntent.schedulePrefill(precedingUser.text)?.let{prefill->
                    parent.addView(buttonLink("Настроить этот прогноз"){
                        hideIme()
                        startActivity(Intent(this,AgentWeatherActivity::class.java).putExtra("darkMode",darkMode)
                            .putExtra("prefillCity",prefill.city.orEmpty()).putExtra("prefillHour",prefill.hour ?: -1)
                            .putExtra("prefillMinute",prefill.minute ?: -1).putExtra("prefillWeekdays",prefill.weekdaysMask))
                    },lp(-2,-2))
                }
            }
            if(index==last&&isAgentChat()&&msg.answerPassport==null&&msg.weatherCard==null&&
                precedingUser?.let{it.attachments.isEmpty()&&AgentActionIntent.parse(it.text) is AgentActionIntent.ScheduleWeather}==true&&
                msg.text.startsWith("Прогноз не назначен: Android не разрешает уведомления Spark.")){
                parent.addView(buttonLink("Разрешения уведомлений"){
                    startActivity(SparkAlarms.notificationsIntent(this))
                },lp(-2,-2))
            }
            val actions=row()
            val hasText=msg.text.isNotBlank()
            val primaryReceipt=timer!=null||alarm!=null
            if(hasText&&!primaryReceipt)
                actions.addView(icon("copy",tr("Копировать ответ","Copy response"),tint=colors.muted){copyText(textForCopy())}.apply{visualScale=.72f},lp(dp(48),dp(48)))
            val localTimer=active?.let{AgentTimerIntent.resolve(it,preceding)}!=null
            val localAlarm=primaryReceipt||localTimer||isAgentChat()&&preceding.lastOrNull()?.let{
                it.role=="user"&&it.attachments.isEmpty()&&(active?.let{ownerThread->AgentAlarmIntent.resolve(ownerThread,preceding)}!=null||AgentActionIntent.parse(it.text)!=null)
            }==true
            val partial=msg.text.isNotBlank()&&msg.answerPassport?.status?.lowercase() in setOf("partial","interrupted","error","failed","stopped","cancelled","canceled")
            if(msg.answerPassport?.status=="interrupted")
                parent.addView(label(tr("Восстановлен фрагмент: ответ прерван, завершение действий не подтверждено.",
                    "Recovered fragment: response interrupted; action completion is unconfirmed."),13f,colors.muted),ww())
            if(index==last&&run==null&&partial&&!localAlarm)
                parent.addView(buttonLink(tr("Продолжить ответ","Continue answer")){continuePartial(msg.id)},lp(-2,-2))
            val canRetry=index==last&&run==null&&!localAlarm&&!partial&&image==null
            val owner=active?.id
            actions.addView(icon("more",tr("Действия с ответом","Response actions"),tint=colors.muted){
                val entries=mutableListOf<Pair<String,()->Unit>>()
                if(hasText&&primaryReceipt)entries.add(tr("Копировать ответ","Copy response") to {copyText(textForCopy())})
                entries.add(tr("Поделиться ответом","Share response") to {shareText(textForCopy())})
                if(canRetry)entries.add(tr("Сгенерировать заново","Regenerate") to {
                    if(run==null&&active?.messages?.lastOrNull()?.id==msg.id)retryLast()
                })
                if(generated.isEmpty()&&image==null&&active?.temporary!=true)entries.add(tr("Исходник и рабочее пространство","Source and workspace") to {openAnswerWorkspace(msg.text,widgetExpected,sourceOnly)})
                msg.answerPassport?.let{passport->entries.add(tr("Паспорт ответа","Response details") to {showAnswerPassport(passport)})}
                dialog().setTitle(tr("Действия с ответом","Response actions")).setItems(entries.map{it.first}.toTypedArray()){_,choice->
                    if(page=="chat"&&active?.id==owner&&active?.messages?.any{it.id==msg.id}==true)entries.getOrNull(choice)?.second?.invoke()
                }.show()
            }.apply{visualScale=.72f},lp(dp(48),dp(48)))
            if(sources.isNotEmpty()){
                val sourceButton=label(tr("Источники · ${sources.size}","Sources · ${sources.size}"),12f,colors.muted,medium()).apply{
                    gravity=Gravity.CENTER;minHeight=dp(48);setPadding(dp(6),0,dp(6),0)
                    background=tap();isFocusable=true
                    contentDescription=tr("Источники поиска: ${sources.size}","Search sources: ${sources.size}")
                    setOnClickListener{showWebSources(sources,cited,bindings)}
                }
                sourceButton.measure(View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
                val fits=ChatChromeSizing.fitSourceAction(available,dp(48)*actions.childCount,sourceButton.measuredWidth)
                if(fits)actions.addView(sourceButton,lp(-2,dp(48)))
                addActions(actions)
                if(!fits){
                    val sourceRow=row().apply{gravity=Gravity.START or Gravity.CENTER_VERTICAL}
                    sourceButton.maxWidth=available.coerceAtLeast(dp(48));sourceButton.maxLines=2
                    sourceRow.addView(sourceButton,lp(-2,-2));addActions(sourceRow)
                }
            }else{
                addActions(actions)
            }
            if(replyPhase!=null){
                // If text already streamed, never replay the entire finished answer.
                if(replyPhase==ReplyMotionGate.Terminal.FIRST_AND_ACTIONS&&smoothReply==null){
                    (replyStart until parent.childCount).asSequence().map{parent.getChildAt(it)}
                        .filterIsInstance<TextView>().firstOrNull{it.text.isNotBlank()}?.let(::animateReplyView)
                }
                animateReplyView(actions)
            }
        }
        space(parent,if(user)16 else 8)
    }

    /** Durable verified artifact metadata is a real file attachment, not raw model JSON.
     * Actual bytes are regenerated/verified only when the user explicitly saves a file. */
    private fun fileBadge(extension:String):TextView {
        val style=FilePresentation.badge(extension,darkMode)
        return label(style.text,12f,style.ink,medium()).apply{
            background=card(style.fill,12);gravity=Gravity.CENTER
            setSingleLine();setPadding(dp(3),0,dp(3),0)
            setAutoSizeTextTypeUniformWithConfiguration(9,12,1,android.util.TypedValue.COMPLEX_UNIT_DIP)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    private fun fileSizeText(bytes:Long)=FilePresentation.size(bytes,SparkLocale.isEnglish(this))

    private fun resultFile(parent:LinearLayout,name:String,format:ArtifactFormat,bytes:Long,
                           preview:()->Unit,save:()->Unit){
        val edit=WorkDocumentText.document(format)
        val action=if(edit)tr("Редактировать","Edit") else tr("Открыть","Open")
        val size=fileSizeText(bytes)
        val meta=listOf(size,action).filter{it.isNotBlank()}.joinToString("  ·  ")
        val cardRow=row().apply{
            setPaddingRelative(dp(6),dp(6),dp(4),dp(6))
            background=card(colors.surface,19,colors.line)
        }
        val open=row().apply{
            minimumHeight=dp(56);background=tap(radius=14);isFocusable=true
            setPaddingRelative(dp(5),dp(4),dp(2),dp(4))
            contentDescription=listOf(action,name,format.label,size).filter{it.isNotBlank()}.joinToString(", ")
            setOnClickListener{preview()}
        }
        open.addView(fileBadge(format.extension),lp(dp(48),dp(44)));hspace(open,11)
        val details=vbox().apply{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS}
        details.addView(label(name,16f,face=medium()).apply{
            maxLines=2;ellipsize=TextUtils.TruncateAt.END;setLineSpacing(0f,1.08f)
        },ww())
        space(details,4)
        details.addView(label(meta,13f,colors.muted),ww())
        open.addView(details,lp(0,-2,1f));cardRow.addView(open,lp(0,-2,1f))
        cardRow.addView(icon("download",tr("Сохранить файл ","Save file ")+name,
            fill=colors.soft,drawInsetCircle=true,tint=colors.ink,action=save),lp(dp(48),dp(48)))
        space(parent,6);parent.addView(cardRow,ww());space(parent,4)
    }

    private fun addChatArtifact(parent:LinearLayout,chatId:String,messageId:String,artifact:ChatArtifactDescriptor){
        val format=ArtifactFormat.entries.firstOrNull{it.extension==artifact.format} ?:return
        resultFile(parent,artifact.name,format,artifact.sizeBytes,
            {previewChatArtifact(chatId,messageId,artifact,format)},
            {saveChatArtifact(chatId,messageId,artifact,format)})
    }

    /** Preview the validated immutable file source as plain text, never executable
     * HTML or an automatically shared document. The editor receives a separate copy. */
    private fun previewChatArtifact(chatId:String,messageId:String,artifact:ChatArtifactDescriptor,format:ArtifactFormat){
        val record=currentChatArtifact(chatId,messageId,artifact)?:return
        if(WorkDocumentText.document(format)){hideIme();DocumentEditorActivity.launchChat(this,chatId,messageId,record.cacheId);return}
        if(format==ArtifactFormat.HTML&&WidgetProtocol.renderableHtml(record.content)&&InlineWidgetMarkup.supported(record.content)){
            // Same isolated, bounded widget renderer used in ordinary replies.
            // The explicitly accessible source remains plain text; no opening
            // a downloaded HTML file in an external browser.
            val viewer=InlineWidgets(this,sparkDefaults=false)
            val widgetId="artifact:$messageId:${record.cacheId}"
            val holder=FrameLayout(this)
            val body=vbox()
            body.addView(holder,lp(-1,dp(viewer.heightDp(widgetId))))
            val sc=ScrollView(this).apply{isFillViewport=false;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
                addView(body,ViewGroup.LayoutParams(-1,-2))}
            viewer.begin(widgetId);viewer.add(widgetId,record.content,darkMode,holder)
            inlineWidgets.pause()
            val shown=dialog().setTitle(record.name).setView(sc)
                .setNeutralButton(tr("Исходник","Source")){_,_->showWidgetSource(record.content)}
                .setNegativeButton(tr("Закрыть","Close"),null)
                .setPositiveButton(tr("Сохранить","Save")){_,_->saveChatArtifact(chatId,messageId,record,format)}
                .setOnDismissListener{viewer.clear();if(resumed&&page=="chat")inlineWidgets.resume(threadScroll)}
                .show()
            sc.post{if(shown.isShowing){viewer.end(sc);viewer.resume(sc)}}
            return
        }
        val note=if(format==ArtifactFormat.HTML)"Исходный HTML · код не выполняется."
            else if(format==ArtifactFormat.PDF||format==ArtifactFormat.DOCX)"Текст документа без оформления."
            else null
        val preview=vbox().apply{
            setPadding(dp(12),dp(5),dp(12),dp(5))
            if(note!=null){addView(label(note,12f,colors.muted),ww());space(this,5)}
            addView(label(record.content,fontSize().toFloat(),face=if(format==ArtifactFormat.HTML||format==ArtifactFormat.JSON)SparkTypography.mono(this@MainActivity) else answerFont()).apply{
                setTextIsSelectable(true)
            },ww())
        }
        val sc=ScrollView(this).apply{
            overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(preview,ViewGroup.LayoutParams(-1,-2))
        }
        dialog().setTitle(record.name).setView(sc)
            .setNeutralButton("Редактор"){_,_->hideIme();WorkspaceActivity.launch(this,record.content)}
            .setNegativeButton(tr("Закрыть","Close"),null)
            .setPositiveButton(tr("Сохранить","Save")){_,_->saveChatArtifact(chatId,messageId,record,format)}.show()
    }

    private fun currentChatArtifact(chatId:String,messageId:String,artifact:ChatArtifactDescriptor):ChatArtifactDescriptor?{
        val thread=active?.takeIf{it.id==chatId}?.let(::displayedChat)
        val record=thread?.let{ChatFileProjection.resolveGenerated(it,messageId,artifact.cacheId)}?.takeIf{it==artifact}
        if(record==null)toast(tr("Файл больше недоступен","File is no longer available"))
        return record
    }

    private fun saveChatArtifact(chatId:String,messageId:String,artifact:ChatArtifactDescriptor,format:ArtifactFormat){
        if(pendingImageExport!=null||pendingArtifactExport!=null||widgetExportPreparing||pendingWidgetExport!=null||originalExportPreparing||pendingOriginalExport!=null){toast(tr("Выбор места сохранения уже открыт","Save location picker is already open"));return}
        val record=currentChatArtifact(chatId,messageId,artifact)?.takeIf{it.format==format.extension}?:return
        pendingArtifactExport=PendingArtifactExport(chatId,messageId,record.cacheId,record.fileSha256)
        try{
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
                addCategory(Intent.CATEGORY_OPENABLE);type=format.mime
                putExtra(Intent.EXTRA_TITLE,artifact.name)
            },75)
        }catch(_:Exception){pendingArtifactExport=null;toast("Не удалось открыть сохранение файла")}
    }

    private fun exportChatArtifact(target:PendingArtifactExport,uri:android.net.Uri){
        if(uri.scheme!="content"){toast("Выбери папку через системный диалог");return}
        val app=applicationContext
        disk.execute{
            val result=runCatching{
                val thread=checkNotNull(ChatStore(app).getChat(target.chatId))
                val record=checkNotNull(ChatFileProjection.resolveGenerated(thread,target.messageId,target.cacheId)
                    ?.takeIf{it.fileSha256==target.hash})
                val saved=ChatArtifact.materialize(app,record)
                val staged=ExportStaging.stage(app,saved)
                try{
                    ExportStaging.commit(app,staged,openDestination={app.contentResolver.openOutputStream(uri,"wt")},
                        readDestination={app.contentResolver.openInputStream(uri)})
                }finally{ExportStaging.release(app,staged)}
            }
            main{toast(if(result.isSuccess)"Файл сохранён" else "Не удалось подтвердить запись. Проверь выбранный файл.")}
        }
    }

    private data class WidgetFileBytes(val extension:String,val mime:String,val bytes:ByteArray,val hash:String)
    /** Re-resolve the exact completed, durable widget in its original message.
     * No generated path, unsaved stream, ordinary source block or raw external
     * URI is trusted. The sandboxed HTML shell is the downloaded document. */
    private fun resolveWidgetExport(thread:ChatThread,messageId:String,start:Int):WidgetFileBytes?{
        if(thread.temporary||start<0)return null
        val at=thread.messages.indexOfFirst{it.id==messageId&&it.role=="assistant"}
        if(at<0)return null
        val before=thread.messages.take(at);val raw=thread.messages[at].text
        val expected=ChatCapabilities.shouldPresentWidget(before)
        if(ChatCapabilities.sourceOnly(before))return null
        val block=WidgetProtocol.responseBlocks(raw,expected,false).firstOrNull{it.start==start&&it.closed}?:return null
        if(!WidgetProtocol.isWidgetOpening(block.header,block.code,0,expected,false,false))return null
        val file=WidgetProtocol.exportFile(block.code)?:return null
        val content=when(file.extension){
            "svg"->file.content
            "html"->InlineWidgetMarkup.page(file.content,dark=false)
            else->return null
        }
        val bytes=content.toByteArray(Charsets.UTF_8)
        if(bytes.size !in 1..2_000_000)return null
        val hash=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
        return WidgetFileBytes(file.extension,file.mime,bytes,hash)
    }

    private fun beginWidgetExport(messageId:String,blockStart:Int){
        val owner=active?.takeUnless{it.temporary}?.id?:return
        if(!validLocalId(messageId)||blockStart<0||pendingArtifactExport!=null||pendingWidgetExport!=null||widgetExportPreparing||
            pendingOriginalExport!=null||originalExportPreparing)return
        widgetExportPreparing=true
        disk.execute{
            val candidate=runCatching{store.getChat(owner)?.let{resolveWidgetExport(it,messageId,blockStart)}}.getOrNull()
            main{
                widgetExportPreparing=false
                if(active?.id!=owner||page!="chat")return@main
                if(candidate==null){toast(tr("Рисунок недоступен для сохранения","Drawing is unavailable for saving"));return@main}
                if(pendingArtifactExport!=null||pendingWidgetExport!=null)return@main
                val pending=PendingWidgetExport(owner,messageId,blockStart,candidate.hash,candidate.extension)
                pendingWidgetExport=pending
                try{startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
                    addCategory(Intent.CATEGORY_OPENABLE);type=candidate.mime
                    putExtra(Intent.EXTRA_TITLE,"Spark-visual-${pending.start}.${pending.extension}")
                },WIDGET_EXPORT_REQUEST)}catch(_:Exception){
                    pendingWidgetExport=null;toast(tr("Не удалось открыть сохранение","Couldn't open save picker"))
                }
            }
        }
    }

    private fun exportWidget(pending:PendingWidgetExport,uri:android.net.Uri){
        if(uri.scheme!="content")return
        val app=applicationContext
        disk.execute{
            val result=runCatching{
                val thread=checkNotNull(ChatStore(app).getChat(pending.chatId))
                val actual=checkNotNull(resolveWidgetExport(thread,pending.messageId,pending.start))
                check(actual.hash==pending.hash&&actual.extension==pending.extension)
                ExportStaging.writeVerifiedBytes(actual.bytes,openDestination={app.contentResolver.openOutputStream(uri,"wt")},
                    readDestination={app.contentResolver.openInputStream(uri)})
            }
            main{toast(if(result.isSuccess)tr("Файл сохранён","File saved")else tr("Не удалось подтвердить запись. Проверь выбранный файл.","Could not verify the saved file. Check the selected file."))}
        }
    }

    private fun resolveOriginal(chatStore:ChatStore,pending:PendingOriginalExport):ChatAttachment?{
        val candidates=if(pending.project)chatStore.getProject(pending.scopeId)?.files.orEmpty()
            else chatStore.getChat(pending.scopeId)?.takeUnless{it.temporary}?.let{chat->
                chat.draftAttachments+chat.messages.flatMap{it.attachments}
            }.orEmpty()
        return candidates.firstOrNull{it.id==pending.attachmentId&&it.originalPath==it.id&&it.originalSha256==pending.hash}
    }

    private fun beginOriginalExport(file:ChatAttachment,chatId:String?,projectId:String?=null){
        if(active?.temporary==true||file.originalPath!=file.id||!validLocalId(file.id)||
            !file.originalSha256.matches(Regex("[0-9a-f]{64}"))||pendingArtifactExport!=null||pendingWidgetExport!=null||
            widgetExportPreparing||pendingOriginalExport!=null||originalExportPreparing)return
        val scope=projectId?:chatId?:return
        if(!validLocalId(scope))return
        val owner=active?.id
        val pending=PendingOriginalExport(scope,projectId!=null,file.id,file.originalSha256)
        originalExportPreparing=true
        disk.execute{
            val actual=runCatching{
                resolveOriginal(store,pending)?.takeIf{importer.hasOriginal(it)}?.also{importer.loadOriginal(it)}
            }.getOrNull()
            main{
                originalExportPreparing=false
                if(active?.id!=owner)return@main
                if(actual==null){toast(tr("Исходный файл недоступен","Original file unavailable"));return@main}
                if(pendingArtifactExport!=null||pendingWidgetExport!=null||pendingOriginalExport!=null)return@main
                pendingOriginalExport=pending
                try{startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
                    addCategory(Intent.CATEGORY_OPENABLE);type=actual.mime.ifBlank{"application/octet-stream"}
                    putExtra(Intent.EXTRA_TITLE,actual.name)
                },ORIGINAL_EXPORT_REQUEST)}catch(_:Exception){
                    pendingOriginalExport=null;toast(tr("Не удалось открыть сохранение","Couldn't open save picker"))
                }
            }
        }
    }

    private fun exportOriginal(pending:PendingOriginalExport,uri:android.net.Uri){
        if(uri.scheme!="content")return
        val app=applicationContext
        disk.execute{
            val result=runCatching{
                val file=checkNotNull(resolveOriginal(ChatStore(app),pending))
                val bytes=AttachmentImporter(app).loadOriginal(file)
                ExportStaging.writeVerifiedBytes(bytes,openDestination={app.contentResolver.openOutputStream(uri,"wt")},
                    readDestination={app.contentResolver.openInputStream(uri)})
            }
            main{toast(if(result.isSuccess)tr("Исходный файл сохранён","Original file saved")else tr("Не удалось подтвердить запись. Проверь выбранный файл.","Could not verify the saved file. Check the selected file."))}
        }
    }

    private fun showAnswerPassport(passport:AnswerPassport){
        val rows=vbox()
        fun entry(name:String,value:String?){
            val group=vbox().apply{setPadding(dp(6),dp(7),dp(6),dp(9))}
            group.addView(label(name,12f,colors.muted,medium()),ww())
            space(group,3)
            group.addView(label(value?.takeIf{it.isNotBlank()} ?: tr("Не сообщено","Not reported"),15f).apply{setTextIsSelectable(true)},ww())
            if(rows.childCount>0)line(rows)
            rows.addView(group,ww())
        }
        fun time(ms:Long?):String?=ms?.let{
            if(it<1000)tr("$it мс","$it ms") else String.format(java.util.Locale.getDefault(),tr("%.1f с","%.1f s"),it/1000.0)
        }
        entry(tr("Запрошенная модель","Requested model"),passport.requestedModel)
        entry(tr("Модель по данным API","Model reported by API"),passport.reportedModel)
        if(passport.reportedModelConflict)entry(tr("Предупреждение","Warning"),tr("API сообщил противоречивые имена модели","API reported conflicting model names"))
        entry(tr("Провайдер","Provider"),passport.providerHost)
        entry(tr("Запрошенные рассуждения","Requested reasoning"),passport.requestedReasoning ?: tr("По умолчанию","Default"))
        entry(tr("Рассуждения по данным API","Reasoning reported by API"),passport.reportedReasoning)
        entry(tr("Переданная температура","Sent temperature"),passport.requestedTemperature?.toString() ?: tr("По умолчанию","Default"))
        entry(tr("Входные токены · API","Input tokens · API"),passport.inputTokens?.toString())
        entry(tr("Выходные токены · API","Output tokens · API"),passport.outputTokens?.toString())
        entry(tr("Кешированные токены · API","Cached tokens · API"),passport.cachedTokens?.toString())
        entry(tr("Оценка контекста · Monolith","Context estimate · Monolith"),passport.estimatedContextTokens?.toString())
        entry(tr("Бюджет контекста","Context budget"),passport.contextBudget?.toString())
        entry(tr("Начало ответа · локальное время","Response started · local time"),passport.startedAtMillis?.let{
            java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it))
        })
        entry(tr("До первого текста · локальный замер","Time to first text · local measurement"),time(passport.firstOutputMillis))
        entry(tr("Время ответа · локальный замер","Response time · local measurement"),time(passport.durationMillis))
        entry(tr("Статус","Status"),when(passport.status.lowercase()){
            "complete","completed","success"->tr("Завершён","Completed")
            "stopped","cancelled","canceled"->tr("Остановлен","Stopped")
            "error","failed","partial"->tr("Не завершён","Incomplete")
            "interrupted"->tr("Прерван · восстановлен фрагмент","Interrupted · fragment recovered")
            "unknown"->null
            else->passport.status
        })
        entry(tr("Интернет-поиск","Web search"),when(passport.researchMode?.lowercase()){
            "off"->tr("Выключен","Off")
            "web"->tr("Поиск","Search")
            "deep"->"Deep Research"
            else->passport.researchMode
        })
        entry(tr("Идентификатор сервера по данным API","Server fingerprint reported by API"),passport.reportedFingerprint)
        val sc=ScrollView(this).apply{addView(rows,ViewGroup.LayoutParams(-1,-2));overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS}
        dialog().setTitle(tr("Паспорт ответа","Response details"))
            .setMessage(tr("Данные конкретного запроса. Имя модели, сообщённое API, не подтверждает её подлинность. Spark не выдумывает отсутствующую статистику.","Data from this request. A model name reported by the API does not authenticate it. Spark does not invent missing statistics."))
            .setView(sc).setNegativeButton(tr("Закрыть","Close"),null).show()
    }

    private val thumbnails=object:android.util.LruCache<String,android.graphics.Bitmap>(5*1024*1024){
        override fun sizeOf(key:String,value:android.graphics.Bitmap)=value.allocationByteCount
    }
    private fun addGeneratedImage(parent:LinearLayout,available:Int,owner:String,messageId:String,receipt:GeneratedChatImage){
        val target=SparkImageTarget.of(owner,messageId,receipt)?:return
        val maxWidth=minOf(available.coerceAtLeast(1),dp(480))
        val area=SparkImagePresentation.fit(receipt.width,receipt.height,maxWidth,dp(360))
        // The picture itself always fits without clipping or stretching. An
        // unusually thin PNG keeps an independent reachable controls row.
        val panelWidth=maxOf(area.width,dp(144)).coerceAtMost(maxWidth)
        val panel=vbox().apply{background=card(colors.surface,18);clipToOutline=true}
        val size=label("PNG · ${receipt.width} × ${receipt.height}",12f,colors.muted,medium()).apply{
            gravity=Gravity.CENTER_VERTICAL;maxLines=2;ellipsize=TextUtils.TruncateAt.END
        }
        fun open(){
            if(!currentGeneratedImage(target,receipt))return
            hideIme()
            try{SparkImageViewerActivity.launch(this,target,motionOn())}
            catch(_:Exception){toast(tr("Не удалось открыть изображение","Could not open image"))}
        }
        val image=SparkGeneratedImageThumb(this,receipt,area.longEdge,generatedImageThumbs.value){
            size.text=tr("Изображение недоступно","Image unavailable")
        }.apply{
            scaleType=android.widget.ImageView.ScaleType.FIT_CENTER
            isFocusable=true
            contentDescription=tr("Открыть на весь экран","Open image fullscreen")
            setOnClickListener{open()}
        }
        panel.addView(image,lp(area.width,area.height).apply{gravity=Gravity.CENTER_HORIZONTAL})
        val footer=row().apply{setPaddingRelative(dp(8),0,0,0);gravity=Gravity.CENTER_VERTICAL}
        size.apply{
            isFocusable=true
            minHeight=dp(48)
            setOnClickListener{open()}
        }
        footer.addView(size,lp(0,-2,1f))
        footer.addView(icon("download",tr("Сохранить PNG","Save PNG"),tint=colors.muted){
            beginGeneratedImageExport(target,receipt)
        },lp(dp(48),dp(48)))
        panel.addView(footer,ww())
        parent.addView(panel,lp(panelWidth,-2))
    }

    private fun currentGeneratedImage(target:SparkImageTarget,receipt:GeneratedChatImage):Boolean =
        target.receipt(active?.takeIf{it.id==target.owner}?.let(::displayedChat))==receipt

    private fun beginGeneratedImageExport(target:SparkImageTarget,receipt:GeneratedChatImage){
        if(pendingImageExport!=null||pendingUnifiedArtifact!=null||pendingArtifactExport!=null||
            pendingWidgetExport!=null||pendingOriginalExport!=null||widgetExportPreparing||originalExportPreparing)return
        if(!currentGeneratedImage(target,receipt))return
        pendingImageExport=target
        try{
            startActivityForResult(SparkGeneratedImageActions.saveIntent(),IMAGE_EXPORT_REQUEST)
        }catch(_:Exception){
            pendingImageExport=null
            toast(tr("Не удалось открыть сохранение изображения","Could not open image export"))
        }
    }

    private fun exportGeneratedImage(target:SparkImageTarget,uri:android.net.Uri){
        if(uri.scheme!="content")return
        val app=applicationContext
        disk.execute{
            val success=runCatching{SparkGeneratedImageActions.save(app,target,uri)}.isSuccess
            main{toast(if(success)tr("Изображение сохранено","Image saved")else tr("Не удалось сохранить изображение","Could not save image"))}
        }
    }

    private fun imageThumbnail(attachment:ChatAttachment):FrameLayout{
        val size=dp(176).coerceAtMost((resources.displayMetrics.widthPixels*0.68).toInt())
        val aspect=if(attachment.height>0)attachment.width.toFloat()/attachment.height else 1f
        val w=if(aspect>=1)size else (size*aspect).toInt().coerceAtLeast(dp(70))
        val h=if(aspect<=1)size else (size/aspect).toInt().coerceAtLeast(dp(70))
        val holder=FrameLayout(this).apply{
            background=card(colors.surface,15);clipToOutline=true;isFocusable=true
            contentDescription="Изображение: "+attachment.name
            setOnClickListener{previewAttachment(attachment,false)}
        }
        val picture=android.widget.ImageView(this).apply{
            scaleType=android.widget.ImageView.ScaleType.FIT_CENTER
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        holder.addView(picture,FrameLayout.LayoutParams(w,h))
        val cached=thumbnails.get(attachment.imagePath)
        if(cached!=null)picture.setImageBitmap(cached)
        else disk.execute{
            val bmp=runCatching{
                val bytes=importer.loadImage(attachment)
                val longer=maxOf(attachment.width,attachment.height)
                val options=android.graphics.BitmapFactory.Options()
                var sample=1
                while(longer/sample>2*size)sample*=2
                options.inSampleSize=sample
                android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
            }.getOrNull()
            if(bmp!=null)main{
                thumbnails.put(attachment.imagePath,bmp)
                if(picture.isAttachedToWindow)picture.setImageBitmap(bmp)
            }
        }
        return holder
    }
    private fun documentChip(attachment:ChatAttachment):LinearLayout =
        row().apply{
            minimumHeight=dp(54);background=tap(colors.surface,15)
            setPaddingRelative(dp(6),dp(6),dp(12),dp(6))
            isFocusable=true;contentDescription=tr("Открыть документ ","Open document ")+attachment.name
            setOnClickListener{previewAttachment(attachment,false)}
            addView(fileBadge(attachment.name.substringAfterLast('.', "")),lp(dp(46),dp(40)))
            hspace(this,9)
            addView(label(attachment.name,14f,colors.ink,medium()).apply{
                maxLines=2;ellipsize=TextUtils.TruncateAt.END
                maxWidth=(resources.displayMetrics.widthPixels*0.49).toInt()
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },lp(-2,-2))
        }
    private fun shareText(text:String) {
        if(text.isBlank())return
        val intent=Intent(Intent.ACTION_SEND).apply{type="text/plain";putExtra(Intent.EXTRA_TEXT,text)}
        try{startActivity(Intent.createChooser(intent,tr("Поделиться ответом","Share response")))}catch(_:Exception){toast(tr("Нет приложения для отправки","No sharing app available"))}
    }

    /** Preserve planning metadata as plain selectable text, never executable markup. */
    private fun addResearchPlan(parent:LinearLayout,plan:String){
        if(plan.isBlank())return
        val body=label(plan,14f,colors.muted,answerFont()).apply{
            setPadding(0,0,0,dp(9));setTextIsSelectable(true);visibility=View.GONE
        }
        val chevron=decorative("down")
        val toggle=row().apply{
            minimumHeight=dp(48);background=tap();isFocusable=true
            contentDescription=tr("Показать план исследования","Show research plan")
            addView(chevron,lp(dp(24),dp(48)))
            addView(label(tr("План исследования","Research plan"),13f,colors.muted,medium()),lp(0,-2,1f))
            setOnClickListener{
                val expanded=body.visibility!=View.VISIBLE
                body.visibility=if(expanded)View.VISIBLE else View.GONE
                chevron.rotation=if(expanded)180f else 0f
                contentDescription=if(expanded)tr("Свернуть план исследования","Collapse research plan") else tr("Показать план исследования","Show research plan")
            }
        }
        parent.addView(toggle,ww());parent.addView(body,ww());space(parent,4)
    }
    private fun showWebSources(sources:List<WebSource>,cited:Set<String> = emptySet(),bindings:Map<String,WebSource> = emptyMap()){
        val valid=validatedWebSources(sources)
        if(valid.isEmpty())return
        val list=vbox()
        valid.forEachIndexed{i,source->
            val host=WebCitationEvidence.host(source)
            val id=WebCitationEvidence.id(source)
            val isCited=id in cited&&bindings[id]?.url==source.url
            val note=if(isCited)tr("Упомянут в ответе: ","Referenced in answer: ")+WebCitationEvidence.label(source,bindings) else host
            val item=vbox().apply{
                background=tap();isFocusable=true
                setPadding(dp(12),dp(11),dp(12),dp(11))
                contentDescription=tr("Открыть источник: ${source.title}, $note","Open source: ${source.title}, $note")
                setOnClickListener{openWebSource(source)}
            }
            val title=source.title.ifBlank{host}
            item.addView(label(if(bindings.isEmpty())"${i+1}. $title" else title,15f,face=medium()).apply{
                maxLines=3;ellipsize=TextUtils.TruncateAt.END
            },ww())
            space(item,4)
            item.addView(label(note,12f,colors.muted),ww())
            if(source.snippet.isNotBlank()){
                space(item,4)
                item.addView(label(source.snippet,13f,colors.muted).apply{
                    maxLines=4;ellipsize=TextUtils.TruncateAt.END
                },ww())
            }
            list.addView(item,ww())
            if(i<valid.lastIndex)line(list)
        }
        val sc=ScrollView(this).apply{
            addView(list,ViewGroup.LayoutParams(-1,-2))
            overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        dialog().setTitle(tr("Источники поиска · ${valid.size}","Search sources · ${valid.size}"))
            .setMessage(tr("Ссылки и фрагменты переданы модели. Не все обязательно процитированы в ответе. Нажми на источник, чтобы открыть его.","Links and excerpts were sent to the model. Not every result was necessarily cited. Tap a source to open it."))
            .setView(sc).setNegativeButton(tr("Закрыть","Close"),null).show()
    }

    private fun openWebSource(source:WebSource){
        val checked=validatedWebSources(listOf(source)).firstOrNull() ?: return
        val uri=android.net.Uri.parse(checked.url)
        if(!uri.scheme.equals("https",ignoreCase=true)||uri.host.isNullOrBlank())return
        try{
            startActivity(Intent(Intent.ACTION_VIEW,uri).addCategory(Intent.CATEGORY_BROWSABLE))
        }catch(_:Exception){toast(tr("Не удалось открыть браузер","Could not open browser"))}
    }

    private fun addCodeBlock(parent:LinearLayout,header:String,source:String){
        val code=vbox().apply{background=card(colors.soft,14);setPadding(dp(10),0,dp(8),dp(6))}
        val tools=row()
        tools.addView(label(header.ifBlank{tr("Код","Code")},12f,colors.muted,medium()),lp(0,-2,1f))
        tools.addView(icon("copy",tr("Копировать код","Copy code"),tint=colors.muted){copyText(source)},lp(dp(48),dp(48)))
        code.addView(tools,ww())
        val scroll=android.widget.HorizontalScrollView(this).apply{
            isFillViewport=true;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
            contentDescription=tr("Код, прокрутка по горизонтали","Code, horizontal scrolling")
        }
        scroll.addView(label(source,13f,face=SparkTypography.mono(this@MainActivity)).apply{
            setTextIsSelectable(true);setHorizontallyScrolling(true)
        },ViewGroup.LayoutParams(-2,-2))
        code.addView(scroll,ww())
        parent.addView(code,ww());space(parent,5)
    }

    private fun addWidgetStatus(parent:LinearLayout,message:String){
        parent.addView(label(message,13f,colors.muted).apply{setPadding(0,dp(3),0,dp(4))},ww())
    }

    private fun addMarkdown(parent:LinearLayout,text:String,messageId:String,widgetExpected:Boolean=false,sourceOnly:Boolean=false,
                            citationLabels:Map<String,String> = emptyMap(),
                            citationBindings:Map<String,WebSource> = emptyMap(),
                            smoothReply:SavedReplyReveal?=null,chartExpected:Boolean=false,inspectChart:Boolean=false):Set<String>{
        val citations=linkedSetOf<String>()
        fun prose(raw:String,reveal:SavedReplyReveal?=null){
            val part=CitationPresentation.prose(raw,if(sourceOnly)emptyMap() else citationLabels,
                unavailable=tr("источник недоступен","source unavailable"),projectUnknown=!sourceOnly)
            citations.addAll(part.used)
            val styled=SpannableStringBuilder(part.text)
            val owner=active?.id
            val limit=((parent.width.takeIf{it>0}?:resources.displayMetrics.widthPixels)-parent.paddingLeft-parent.paddingRight-dp(12)).coerceAtLeast(dp(48))
            for(link in part.links){
                // Offsets and source identities originate only in protocol
                // projection, never from a title/url typed by a model.
                val source=citationBindings[link.id]?:continue
                if(link.start<0||link.end>styled.length||link.end<=link.start)continue
                styled.setSpan(CitationChipSpan(medium(),colors.muted,colors.soft,limit,resources.displayMetrics.density),link.start,link.end,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                styled.setSpan(CitationLinkSpan(source){
                    if(page=="chat"&&active?.id==owner)openWebSource(source)
                },link.start,link.end,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val first=styled.indexOfFirst{!it.isWhitespace()}
            if(first>=0){
                val end=styled.indexOfLast{!it.isWhitespace()}+1
                addParagraph(parent,styled.subSequence(first,end),reveal)
            }
        }
        val matches=WidgetProtocol.responseBlocks(text,widgetExpected,sourceOnly)
        val seenCharts=HashSet<NativeChartProtocol.Chart>()
        var offset=0
        matches.forEach{block->
            prose(text.substring(offset,block.start))
            val widget=WidgetProtocol.isWidgetOpening(block.header,block.code,0,widgetExpected,!block.closed,sourceOnly)
            if(chartExpected&&!sourceOnly&&OptionalNativeChart.isFence(block.header)){
                val chart=if(block.closed)OptionalNativeChart.safely{NativeChartProtocol.parse(block.code)} else null
                if(chart==null)addWidgetStatus(parent,if(block.closed)tr("График недоступен: неверные данные","Chart unavailable: invalid data") else tr("График не завершён","Chart incomplete"))
                else if(seenCharts.add(chart)){
                    val plot=OptionalNativeChart.safely{NativeChartView.make(this,chart,darkMode,inspectChart)}
                    if(plot==null)addWidgetStatus(parent,tr("График недоступен","Chart unavailable"))
                    else parent.addView(plot,ww())
                }
            }else if(widget){
                if(!block.closed||block.code.isBlank())addWidgetStatus(parent,WidgetProtocol.INCOMPLETE)
                else if(WidgetProtocol.renderableHtml(block.code)&&InlineWidgetMarkup.supported(block.code))
                    {
                    addInlineWidget(parent,block.code,if(block.raw&&block.start==0)"$messageId:raw" else "$messageId:${block.start}")
                    if(validLocalId(messageId)&&active?.temporary!=true){
                        val exportRow=row().apply{gravity=Gravity.END}
                        exportRow.addView(icon("download",tr("Сохранить рисунок или интерактив","Save drawing or widget"),tint=colors.muted){
                            beginWidgetExport(messageId,block.start)
                        },lp(dp(48),dp(48)))
                        parent.addView(exportRow,ww())
                    }
                }
                else addWidgetStatus(parent,"Интерактив недоступен")
            }else addCodeBlock(parent,block.header,block.code)
            offset=block.end
        }
        if(matches.isEmpty()){
            // A bare HTML mention without actual interactive intent is source,
            // not an implicit instruction to execute it.
            if(WidgetProtocol.looksLikeBareHtml(text,true))addCodeBlock(parent,if(text.trimStart().startsWith("<svg",true))"SVG" else "HTML",text)
            else prose(text,smoothReply.takeUnless{widgetExpected||sourceOnly})
        }else prose(text.substring(offset))
        return citations
    }
    /** Widget itself occupies the same width as the prose; no frame, label or preview action. */
    private fun addInlineWidget(parent:LinearLayout,html:String,id:String){
        val host=FrameLayout(this).apply{
            setBackgroundColor(Color.TRANSPARENT)
            clipToOutline=false
        }
        parent.addView(host,lp(-1,dp(inlineWidgets.heightDp(id))))
        widgetAnchors[id]=host
        inlineWidgets.add(id,html,darkMode,host)
        space(parent,4)
    }
    private fun openAnswerWorkspace(text:String,widgetExpected:Boolean=false,sourceOnly:Boolean=false){
        val html=WidgetProtocol.responseBlocks(text,widgetExpected,sourceOnly)
            .filter{WidgetProtocol.isWidgetOpening(it.header,it.code,0,widgetExpected,!it.closed,sourceOnly)}
            .map{it.code}.filter{it.isNotBlank()}
        if(html.isEmpty()){
            hideIme();WorkspaceActivity.launch(this,text);return
        }
        val choices=(html.indices.map{if(html.size==1)tr("Исходник","Source") else tr("Исходник ${it+1}","Source ${it+1}")}+
            "Весь ответ в рабочем пространстве").toTypedArray()
        dialog().setTitle("Рабочее пространство").setItems(choices){_,i->
            if(i<html.size)showWidgetSource(html[i]) else {hideIme();WorkspaceActivity.launch(this,text)}
        }.show()
    }
    private fun showWidgetSource(html:String){
        val sc=ScrollView(this)
        sc.addView(label(html,13f,face=SparkTypography.mono(this@MainActivity)).apply{
            setPadding(dp(12),dp(6),dp(12),dp(6));setTextIsSelectable(true)
        })
        dialog().setTitle(if(html.trimStart().startsWith("<svg",true))"SVG" else "HTML").setView(sc).setNegativeButton(tr("Закрыть","Close"),null)
            .setNeutralButton("Редактор"){_,_->hideIme();WorkspaceActivity.launch(this,html)}
            .setPositiveButton("Копировать"){_,_->copyText(html)}.show()
    }
    private fun addParagraph(parent:LinearLayout,raw:CharSequence,smoothReply:SavedReplyReveal?=null) {
        if(raw.isBlank()) return
        val plain=raw.toString()
        val segments=MarkdownTables.split(plain)
        if(segments.any{it is MarkdownTableSegment.Table}){
            var cursor=0
            segments.forEach{segment->when(segment){
                is MarkdownTableSegment.Text->{
                    // Table segments contain no trusted projected markers.
                    // Preserve existing spans through the exact prose slice;
                    // a failed textual match must not invent a link.
                    val at=plain.indexOf(segment.text,cursor)
                    if(at>=0){addParagraph(parent,raw.subSequence(at,at+segment.text.length));cursor=at+segment.text.length}
                    else addParagraph(parent,segment.text)
                }
                is MarkdownTableSegment.Table->{
                    parent.addView(MarkdownTableView.make(this,segment.table,darkMode,answerFont(),fontSize().toFloat()),ww())
                    space(parent,5)
                }
            }}
            return
        }
        if(MathRender.hasMath(plain)){
            val slot=MathSlot(vbox(),plain)
            mathSlots.add(slot);showMathSource(slot);parent.addView(slot.host,ww())
            // The TeX renderer uses a separate measured view. Keep the real
            // sources reachable from its compact local source-list affordance
            // instead of passing executable links to a math WebView.
            val links=(raw as? android.text.Spanned)?.getSpans(0,raw.length,CitationLinkSpan::class.java).orEmpty().distinctBy{it.source.url}
            if(links.isNotEmpty()){
                parent.addView(buttonLink(tr("Источники · ${links.size}","Sources · ${links.size}")){showWebSources(links.map{it.source})},lp(-2,-2))
            }
            space(parent,4);return
        }
        val body=SpannableStringBuilder()
        fun appendLine(line:CharSequence,index:Int){
            if(index>0)body.append('\n')
            val trimmed=line.trimStart()
            val heading=trimmed.takeWhile{it=='#'}.length.takeIf{it in 1..6&&trimmed.getOrNull(it)==' '}?:0
            val start=body.length
            val normalized:CharSequence=when{
                line.trim().matches(Regex("(?:-{3,}|_{3,}|\\*{3,})")) -> ""
                heading in 1..6->{
                    val contentStart=line.length-trimmed.length+heading
                    val textStart=(contentStart until line.length).firstOrNull{!line[it].isWhitespace()}?:line.length
                    line.subSequence(textStart,line.length)
                }
                line.startsWith("- ")||line.startsWith("* ")->SpannableStringBuilder("• ").append(line,2,line.length)
                else -> line
            }
            formatInline(body,normalized)
            if(heading in 1..6&&body.length>start){
                body.setSpan(SparkTypography.headingSpan(this@MainActivity),start,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                body.setSpan(RelativeSizeSpan(if(heading==1)1.18f else 1.08f),start,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        var from=0;var lineIndex=0
        Regex("\r\n|\n|\r").findAll(plain).forEach{delimiter->
            appendLine(raw.subSequence(from,delimiter.range.first),lineIndex++)
            from=delimiter.range.last+1
        }
        appendLine(raw.subSequence(from,raw.length),lineIndex)
        val hasLinks=body.getSpans(0,body.length,CitationLinkSpan::class.java).isNotEmpty()
        val paragraph=if(hasLinks)CitationSelectableTextView(this) else label("",fontSize().toFloat(),face=answerFont())
        paragraph.apply{
            textSize=fontSize().toFloat();typeface=answerFont();setTextColor(colors.ink);includeFontPadding=false
            text=body;setTextIsSelectable(true);enableQuoteSelection(this);applyAnswerBodyRhythm()
        }
        parent.addView(paragraph,ww())
        if(!hasLinks&&smoothReply!=null)animateSavedReplyParagraph(paragraph,body,smoothReply.reveal,smoothReply.speed,
            allowed={
                resumed&&page=="chat"&&drawer==null&&active?.id==smoothReply.chatId&&
                    active?.messages?.lastOrNull()?.id==smoothReply.messageId&&!GenerationCoordinator.isBusy(smoothReply.chatId)&&
                    ReplyRevealPreferences.motionAllowed(this)
            },follow={if(atBottom())scrollEnd(automatic=true)})
        space(parent,8)
    }
    // Real Markdown spans own emphasis. Ordinary prose keeps the selected
    // regular reading face and the same rhythm before and after streaming.
    private fun TextView.applyAnswerBodyRhythm(){
        SparkTypography.applyAnswerRhythm(this)
    }
    private fun showMathSource(slot:MathSlot){
        slot.host.removeAllViews()
        slot.host.addView(MathRender.fallbackView(this,slot.raw,darkMode,fontSize().toFloat(),book=fontStyle()!="sans"),ww())
    }
    private fun renderMathSlot(slot:MathSlot){
        if(renderedMath.remove(slot)){renderedMath.addLast(slot);return}
        val visual=runCatching{MathRender.view(this,slot.raw,darkMode,fontSize().toFloat(),book=fontStyle()!="sans")}.getOrNull()
        if(visual==null){showMathSource(slot);return}
        if(renderedMath.size>=5)renderedMath.pollFirst()?.let(::showMathSource)
        slot.host.removeAllViews();slot.host.addView(visual,ww());renderedMath.addLast(slot)
    }
    private fun formatInline(body:SpannableStringBuilder,text:CharSequence) {
        val tick="\u0060"
        var offset=0
        val tokens=Regex("\\*\\*([^*]+)\\*\\*|"+tick+"([^"+tick+"]+)"+tick+"|\\*([^*]+)\\*")
        tokens.findAll(text).forEach { token->
            body.append(text,offset,token.range.first)
            val start=body.length
            val code=token.groups[2]
            val inner=token.groups[1]?:code?:token.groups[3]
            if(inner!=null)body.append(text,inner.range.first,inner.range.last+1)
            if(code==null)body.setSpan(StyleSpan(if(token.groups[1]!=null)Typeface.BOLD else Typeface.ITALIC),start,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            else{
                body.setSpan(SparkTypography.monoSpan(this@MainActivity),start,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                body.setSpan(BackgroundColorSpan(colors.soft),start,body.length,Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            offset=token.range.last+1
        }
        body.append(text,offset,text.length)
    }
    /** Native selection toolbar on actual prose only, not a WebView, structured
     * widget payload or incomplete streamed text. All existing copy actions remain. */
    private fun showUserMessageActions(copy:(()->Unit)?,edit:(()->Unit)?){
        val entries=mutableListOf<Pair<String,()->Unit>>()
        if(copy!=null)entries.add(tr("Копировать сообщение","Copy message") to copy)
        if(edit!=null)entries.add(tr("Изменить сообщение","Edit message") to edit)
        if(entries.isEmpty())return
        dialog().setTitle(tr("Сообщение","Message")).setItems(entries.map{it.first}.toTypedArray()){_,which->
            entries.getOrNull(which)?.second?.invoke()
        }.show()
    }
    private fun enableQuoteSelection(view:TextView,copy:(()->Unit)?=null,edit:(()->Unit)?=null){
        val chatId=active?.id ?:return
        val actionId=View.generateViewId()
        val messageActionId=View.generateViewId()
        val copyActionId=View.generateViewId()
        val editActionId=View.generateViewId()
        if(copy!=null||edit!=null){
            view.accessibilityDelegate=object:View.AccessibilityDelegate(){
                override fun onInitializeAccessibilityNodeInfo(host:View,info:android.view.accessibility.AccessibilityNodeInfo){
                    super.onInitializeAccessibilityNodeInfo(host,info)
                    info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                        messageActionId,tr("Действия с сообщением","Message actions")))
                }
                override fun performAccessibilityAction(host:View,action:Int,args:Bundle?):Boolean{
                    if(action==messageActionId&&page=="chat"&&active?.id==chatId){
                        showUserMessageActions(copy,edit);return true
                    }
                    return super.performAccessibilityAction(host,action,args)
                }
            }
        }
        view.customSelectionActionModeCallback=object:android.view.ActionMode.Callback{
            override fun onCreateActionMode(mode:android.view.ActionMode,menu:android.view.Menu):Boolean{
                if(page=="chat"&&active?.id==chatId&&!chatBusy(chatId)&&!projectBusy&&chatId !in invalidating)
                    menu.add(android.view.Menu.NONE,actionId,android.view.Menu.NONE,tr("Ответить","Quote")).setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM)
                if(page=="chat"&&active?.id==chatId){
                    if(edit!=null)menu.add(android.view.Menu.NONE,editActionId,android.view.Menu.NONE,tr("Изменить сообщение","Edit message"))
                        .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM)
                    if(copy!=null)menu.add(android.view.Menu.NONE,copyActionId,android.view.Menu.NONE,tr("Копировать сообщение","Copy message"))
                        .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_NEVER)
                }
                return true
            }
            override fun onPrepareActionMode(mode:android.view.ActionMode,menu:android.view.Menu):Boolean=false
            override fun onActionItemClicked(mode:android.view.ActionMode,item:android.view.MenuItem):Boolean{
                val messageAction=when(item.itemId){copyActionId->copy;editActionId->edit;else->null}
                if(messageAction!=null&&page=="chat"&&active?.id==chatId){
                    mode.finish();messageAction();return true
                }
                if(item.itemId!=actionId)return false
                val chat=active
                if(chat?.id!=chatId||page!="chat"||inFlight(chatId))return true
                val lo=minOf(view.selectionStart,view.selectionEnd)
                val hi=maxOf(view.selectionStart,view.selectionEnd)
                if(lo<0||hi>view.text.length||hi<=lo)return true
                val fragment=view.text.subSequence(lo,hi).toString()
                if(fragment.isBlank()){toast(tr("Выдели текст сообщения","Select message text"));return true}
                val prepared=ChatQuoteDraft.prepare(fragment,chat.draft)
                if(prepared==null){toast(tr("Выдели не более ${ChatQuoteDraft.MAX_SELECTION} символов.","Select at most ${ChatQuoteDraft.MAX_SELECTION} characters."));return true}
                mode.finish()
                applyEditableDraft(chat.id,prepared)
                return true
            }
            override fun onDestroyActionMode(mode:android.view.ActionMode)=Unit
        }
    }

    private fun copyText(value:String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Monolith",value))
        if(Build.VERSION.SDK_INT<33) toast(tr("Скопировано","Copied"))
    }
    private fun editMessage(index:Int) {
        if(inFlight())return
        val c=active ?: return
        val message=c.messages.getOrNull(index) ?: return
        if(message.role!="user") return
        if(c.draft.isNotBlank() || c.draftAttachments.isNotEmpty()) { toast(tr("Сначала отправь или очисти черновик","Send or clear your draft first"));return }
        dialog().setTitle(tr("Изменить сообщение?","Edit message?"))
            .setMessage(tr("Сообщения после него будут заменены новым ответом.","The messages after it will be replaced by a new response."))
            .setNegativeButton(tr("Отмена","Cancel"),null)
            .setPositiveButton(tr("Изменить","Edit")){_,_->
                val latest=active ?: return@setPositiveButton
                if(inFlight()||latest.id!=c.id)return@setPositiveButton
                val kept=latest.messages.take(index)
                val keptIds=kept.map{it.id}.toSet()
                val changed=latest.copy(messages=kept,draft=message.text,draftAttachments=message.attachments,
                    pinnedMessageIds=latest.pinnedMessageIds.filter{it in keptIds})
                mutateProjectData(setOf(c.id),{
                    store.saveChat(changed)
                    store.pruneGeneratedImages(latest.generatedImageIds()-changed.generatedImageIds())
                    changed
                }){
                    error="";stopNote="";openChat();input?.requestFocus()
                }
            }.show()
    }

    private var researchControl:Glyph?=null
    private var contextLabel:TextView?=null
    private var contextMeter:SparkContextMeter?=null
    private fun renderComposer(root:LinearLayout,chat:ChatThread) {
        val footer=vbox().apply{setPadding(dp(13),dp(4),dp(13),dp(8))}
        val panel=vbox().apply{
            background=SparkComposerDock.surface(this@MainActivity,darkMode)
        }
        fileStrip=vbox().apply{setPadding(dp(8),dp(3),dp(8),0)}
        panel.addView(fileStrip,ww());renderFiles()
        researchStrip=vbox().apply{setPadding(dp(8),dp(3),dp(8),0)}
        panel.addView(researchStrip,ww());renderResearchMode()
        val field=EditText(this).apply{
            hint=if(isAgentChat(chat.id))tr("Задача для агента…","Ask your agent…") else tr("Сообщение…","Message…");setHintTextColor(colors.muted);setTextColor(colors.ink);textSize=16f
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            typeface=readingSans;highlightColor=if(darkMode)0x4CFFFFFF else 0x30000000
            setText(chat.draft)
            val snapshot=SparkNavigationSession.view(navigationModeChat,chat.id)?.draft?.takeIf{it.text==chat.draft}?.normalized()
            if(snapshot!=null)setSelection(snapshot.selectionStart,snapshot.selectionEnd) else setSelection(text.length)
            contentDescription=tr("Сообщение","Message");isEnabled=!chatBusy(chat.id)&&!projectBusy&&chat.id !in invalidating
        }
        SparkComposerDock.prepareEditor(field,5)
        input=field
        val badge=FrameLayout(this).apply{
            minimumHeight=dp(48);isFocusable=true
            background=tap(Color.TRANSPARENT,13)
            setOnClickListener{active?.let{changeChatMode(it.id,null)}}
        }
        val badgeStyle=SparkAccent.current(this)
        val badgeInk=badgeStyle.color(darkMode,colors.ink)
        val badgeVisual=row().apply{
            background=card(badgeStyle.surface(darkMode,colors.surface),12);setPadding(dp(6),0,dp(5),0)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val badgeHeight=(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,11.5f,resources.displayMetrics)
            .toInt()+dp(12)).coerceIn(dp(26),dp(44))
        val badgeWidth=dp((86*resources.configuration.fontScale).toInt().coerceIn(86,148))
        val badgeLabel=label("",11.5f,badgeInk,medium()).apply{
            maxLines=1;ellipsize=TextUtils.TruncateAt.END;includeFontPadding=false
            gravity=Gravity.CENTER_VERTICAL
        }
        badgeVisual.addView(badgeLabel,lp(0,-2,1f))
        badgeVisual.addView(decorative("close").apply{glyphColor=badgeStyle.color(darkMode,colors.muted)},lp(dp(20),badgeHeight))
        badge.addView(badgeVisual,FrameLayout.LayoutParams(-1,badgeHeight,Gravity.CENTER))
        modeBadge=badge;modeBadgeText=badgeLabel
        // Only active choices take space. Two optional chips share one row,
        // leaving the actual editor alone while composing and resizing.
        val selections=row().apply{setPaddingRelative(dp(8),0,dp(8),0)}
        composerSelections=selections
        selections.addView(badge,lp(badgeWidth,dp(48)))
        val imageRoute=label("",12f,colors.ink,medium()).apply{
            gravity=Gravity.CENTER;isSingleLine=true;ellipsize=TextUtils.TruncateAt.END
            minHeight=dp(48);minWidth=dp(48);setPaddingRelative(dp(9),0,dp(9),0)
            background=tap();isFocusable=true;visibility=View.GONE
            setOnClickListener{
                val current=active?:return@setOnClickListener
                if(page=="chat"&&!inFlight(current.id)&&imageComposerMode.current(current)!=null){
                    imageComposerMode.switch(current);refreshImageMode();updateSend()
                }
            }
        }
        imageRouteChip=imageRoute;selections.addView(imageRoute,lp(-2,dp(48)))
        panel.addView(selections,ww())
        renderChatModeBadge(forceSkillReload=true)
        // One attention reaction per actual input session; neither the request
        // text nor per-keystroke data is passed to the mascot.
        var reactedToInput=false
        fun reactToInput(action:SparkMascotView.UserAction){
            if(reactedToInput||!isAgentChat(chat.id)||active?.id!=chat.id||chatBusy(chat.id)||
                page!="chat"||!resumed||drawer!=null||!field.isEnabled)return
            val mascot=(homeAgentMascot?:headerMascot) ?:return
            reactedToInput=motionOn()&&mascot.react(action)
        }
        if(isAgentChat(chat.id)){
            field.setOnTouchListener{_,event->
                if(event.actionMasked==android.view.MotionEvent.ACTION_DOWN)reactToInput(SparkMascotView.UserAction.INPUT_FOCUS)
                false // ordinary focus, cursor and selection keep their native handling
            }
        }
        field.setOnFocusChangeListener{_,hasFocus->
            if(isAgentChat(chat.id)){
                if(hasFocus)reactToInput(SparkMascotView.UserAction.INPUT_FOCUS) else reactedToInput=false
            }
        }
        val toolsTitle=if(chat.temporary)tr("Параметры сообщения","Message controls") else tr("Вложения и инструменты","Attachments and tools")
        val attach=SparkComposerAction(this,"plus",toolsTitle,darkMode,colors.accent,colors.ink,colors.muted){}.apply{
            setOnClickListener{openComposerTools(this)}
            if(!chat.temporary){
                setOnLongClickListener{pickAttachment();true}
                tooltipText=tr("Вложения и инструменты · удерживай для выбора файла","Attachments and tools · hold to choose a file")
            }
        }
        val effort=label("",12f,colors.ink,medium()).apply{
            gravity=Gravity.CENTER;isSingleLine=true;ellipsize=TextUtils.TruncateAt.END
            minHeight=dp(48);minWidth=dp(48);maxWidth=dp(124);setPaddingRelative(dp(9),0,dp(9),0)
            background=tap();isFocusable=true
            setOnClickListener{openEffortMenu()}
        }
        effortChip=effort;effortControl=effort;refreshEffortChip()
        selections.addView(effort,lp(-2,dp(48)))
        researchControl=if(chat.temporary)null else icon("globe",tr("Поиск в интернете","Web search"),tint=colors.muted){toggleResearchMode(ResearchMode.WEB)}
        researchControl?.layoutParams=lp(dp(48),dp(48))
        imageModeControl=if(chat.temporary)null else icon("image",tr("Image: выключено","Image: off"),tint=colors.muted){toggleImageMode()}
        val picker=icon("model",tr("Выбрать модель","Select model"),tint=colors.muted){
            if(page=="chat"&&active?.id==chat.id&&!inFlight(chat.id)&&!connectionBusy){
                if(key.isBlank())openSettings() else chooseModel()
            }
        }
        modelControl=picker
        val toolRow=row().apply{
            addView(picker,lp(dp(48),dp(48)))
            researchControl?.let{addView(it,lp(dp(48),dp(48)))}
            imageModeControl?.let{addView(it,lp(dp(48),dp(48)))}
        }
        refreshResearchIcon();refreshImageMode()
        val sendControl=SparkComposerAction(this,if(runningHere())"stop" else "send",
            if(runningHere())tr("Остановить","Stop")else tr("Отправить","Send"),
            darkMode,colors.accent,colors.ink,colors.muted) {
            val work=active?.let(::activeUnifiedWork)
            if(runningHere())stopGeneration()
            else if(work!=null)WorkCoordinator.cancel(work.id)
            else if(!inFlight())sendDraft()
        }
        send=sendControl
        refreshModelControl()
        panel.addView(SparkComposerDock(this,field,attach,toolRow,sendControl),ww())
        footer.addView(panel,ww())
        root.addView(footer,ww())
        watch(field){text->
            if(syncingComposer||active?.id!=chat.id||chatBusy(chat.id)||projectBusy||chat.id in invalidating)return@watch
            if(field.hasFocus())reactToInput(SparkMascotView.UserAction.COMPOSING_STARTED)
            active?.let{remember(it.copy(draft=text))}
            if(pendingAgentAlarm?.draft!=text){pendingAgentAlarm=null;alarmNotice?.visibility=View.GONE;alarmNotice=null}
            ui.removeCallbacks(persistDraft);ui.postDelayed(persistDraft,350)
            updateSend();showContext()
        }
        updateSend();showContext()
    }
    private fun refreshModelControl(){
        modelControl?.apply{
            contentDescription=tr("Выбрать модель","Select model")+settings.model.takeIf{it.isNotBlank()}?.let{" · $it"}.orEmpty()
            tooltipText=contentDescription
        }
    }
    private fun refreshEffortChip(){
        refreshModelControl()
        effortChip?.let{
            val automatic=settings.reasoning.isBlank()||settings.reasoning=="default"
            val value=if(automatic)tr("Авто","Auto")else effortLabel(settings.reasoning)
            it.text=value
            it.visibility=if(automatic||imageComposerMode.current(active)!=null)View.GONE else View.VISIBLE
            updateComposerSelections()
            it.setTextColor(colors.muted)
            effortControl?.apply{contentDescription=tr("Уровень рассуждений: ","Reasoning level: ")+value;tooltipText=contentDescription}
        }
    }
    private fun updateComposerSelections(){
        composerSelections?.visibility=if(modeBadge?.visibility==View.VISIBLE||effortChip?.visibility==View.VISIBLE||imageRouteChip?.visibility==View.VISIBLE)View.VISIBLE else View.GONE
    }
    private fun toggleImageMode(){
        val chat=active?:return
        if(page!="chat"||chat.temporary||inFlight(chat.id))return
        if(imageComposerMode.current(chat)!=null)imageComposerMode.clear()
        else{
            if(chat.modeSelection!=null){toast(tr("Выключи навык или режим перед Image.","Turn off the selected skill or mode before Image."));return}
            if(chat.draftAttachments.isNotEmpty()){toast(tr("Image принимает только текст. Убери вложения.","Image accepts text only. Remove attachments."));return}
            imageComposerMode.activate(chat)
            researchModeNext=ResearchMode.OFF;renderResearchMode()
            pendingAgentAlarm=null;alarmNotice?.visibility=View.GONE;alarmNotice=null
        }
        refreshEffortChip();refreshImageMode();updateSend()
    }
    private fun refreshImageMode(){
        val chat=active
        val choice=imageComposerMode.current(chat)
        val stale=choice?.route is ImageRoute.Edit&&chat!=null&&ExplicitImageMode.latest(chat)!=choice.route
        val modeLabel=when{
            stale||choice?.route==ImageRoute.Unavailable->tr("Источник недоступен","Source unavailable")
            choice?.route is ImageRoute.Edit->tr("Правка последней","Edit latest")
            choice?.route==ImageRoute.New->tr("Новое","New")
            else->tr("Выключено","Off")
        }
        val enabled=choice!=null
        imageModeControl?.apply{
            glyphColor=if(enabled)colors.paper else colors.muted
            diskColor=if(enabled)SparkAccent.color(this@MainActivity,darkMode,colors.ink) else null
            background=tap(Color.TRANSPARENT,24)
            contentDescription="Image: $modeLabel"+if(enabled)tr(". Нажми, чтобы выключить.",". Tap to turn off.")else tr(". Нажми, чтобы включить.",". Tap to turn on.")
            tooltipText=contentDescription;isSelected=enabled;invalidate()
        }
        imageRouteChip?.apply{
            visibility=if(enabled)View.VISIBLE else View.GONE
            text="$modeLabel ▾"
            val canSwitch=choice?.route!=ImageRoute.New||chat?.let{ExplicitImageMode.latest(it) is ImageRoute.Edit}==true
            isEnabled=enabled&&canSwitch;alpha=if(isEnabled)1f else .65f
            contentDescription="Image: $modeLabel"+if(canSwitch)tr(". Нажми, чтобы выбрать другой вариант.",". Tap to change the route.")else ""
            tooltipText=contentDescription
        }
        updateComposerSelections()
    }
    private fun openEffortMenu(){
        if(settings.model.isBlank()){openSettings();return}
        chooseEffort(quick=true)
    }
    private fun updateSend() {
        val chat=active
        val own=chat?.id?.let(::chatBusy)==true
        val ownedWork=chat?.let(::activeUnifiedWork)!=null
        updateAgentMascot()
        val blocked=chat==null||projectBusy||chat.id in invalidating||chatImporting(chat.id)||projectImporting(chat.projectId)||
            chat.pendingWorkSubmission!=null
        val cap=chat!=null&&!own&&!GenerationCoordinator.canStart(chat.id)
        // The third chat can draft/attach; only launching its request is blocked.
        input?.isEnabled=!own&&!projectBusy&&chat!=null&&chat.id !in invalidating&&chat.pendingWorkSubmission==null
        modeBadge?.apply{isEnabled=!own&&!blocked;alpha=if(isEnabled)1f else .45f}
        refreshImageMode()
        modelControl?.apply{
            visibility=if(imageComposerMode.current(chat)==null)View.VISIBLE else View.GONE
            isEnabled=!own&&!blocked&&!ownedWork
            alpha=if(isEnabled)1f else .45f
        }
        imageModeControl?.apply{isEnabled=!own&&!blocked&&!ownedWork;alpha=if(isEnabled)1f else .45f}
        imageRouteChip?.apply{isEnabled=isEnabled&&!own&&!blocked&&!ownedWork;alpha=if(isEnabled)1f else .65f}
        send?.apply {
            shape=if(own||ownedWork) "stop" else "send"
            contentDescription=if(ownedWork)tr("Остановить задачу","Stop task")else if(own)tr("Остановить ответ в этом чате","Stop this answer")else if(cap)tr("Два ответа уже готовятся","Two answers are already running")else tr("Отправить","Send")
            tooltipText=contentDescription
            stronger=own||ownedWork||(!blocked&&!cap&&(chat?.draft?.isNotBlank()==true||chat?.draftAttachments?.isNotEmpty()==true))
            // Allow tapping a capped send to explain the limit; the draft remains.
            isEnabled=own||ownedWork||(!blocked&&(chat?.draft?.isNotBlank()==true||chat?.draftAttachments?.isNotEmpty()==true))
        }
    }
    private fun showContext() {
        val display=contextLabel ?: return // no per-keystroke budget estimate in the idle composer
        val c=active ?: return
        val estimatingDraft=c.draft.isNotBlank()||c.draftAttachments.isNotEmpty()
        val messages=if(estimatingDraft)c.messages+ChatMessage("user",c.draft,attachments=c.draftAttachments) else c.messages
        val tokens=quickContextEstimate(messages,settings)
        val budget=budget(settings)
        val notedBudget=contextNote.substringAfter(" / ","").substringBefore(' ').toIntOrNull()
        val currentNote=contextNote.isNotBlank()&&!estimatingDraft&&notedBudget==budget
        val used=if(!currentNote)tokens else contextNote.substringAfter("≈ ").substringBefore(" /").toIntOrNull() ?: tokens
        val groupedUsed=SettingsControlScale.grouped(used);val groupedBudget=SettingsControlScale.grouped(budget)
        val suffix=if(currentNote&&contextNote.contains("есть резюме"))tr(" · резюме"," · summary") else if(currentNote&&contextNote.contains("только свежие"))tr(" · свежие"," · recent") else ""
        val stat="≈ $groupedUsed / $groupedBudget "+tr("ток.","tokens")+suffix
        contextMeter?.progress=((used.toLong()*1000)/budget.coerceAtLeast(1)).coerceIn(0,1000).toInt()
        display.text=listOf(stat,usageNote).filter{it.isNotBlank()}.joinToString("  ·  ")
    }
    private fun openContextSummary(){
        val information=label("",14f,colors.ink)
        val meter=SparkContextMeter(this,colors.accent,colors.line)
        val details=vbox().apply{
            setPaddingRelative(dp(24),dp(9),dp(24),dp(6))
            addView(information,ww());space(this,10);addView(meter,lp(dp(76),dp(10)))
        }
        contextLabel=information;contextMeter=meter;showContext()
        dialog().setTitle(tr("Контекст чата","Chat context")).setView(details)
            .setOnDismissListener{if(contextLabel===information){contextLabel=null;contextMeter=null}}.show()
    }
    // Configured 1M ceiling is not evidence that the chosen provider/model accepts 1M.
    private fun modelBudget(s:ChatSettings):Int? =
        modelInfo(s.model)?.contextWindow?.toLong()?.let{(it-1024L).coerceIn(0L,ContextBuilder.MAX_BUDGET.toLong()).toInt()}
    private fun budget(s:ChatSettings):Int =
        minOf(s.contextTokens.coerceIn(ContextBuilder.MIN_BUDGET,ContextBuilder.MAX_BUDGET),modelBudget(s) ?: ContextBuilder.MAX_BUDGET)
    private fun quickContextEstimate(messages:List<ChatMessage>,s:ChatSettings):Int {
        val chars=messages.sumOf { msg->
            val fileChars=if(msg.role=="assistant"){
                // Only an estimate; do not rehash all historical file bodies on every refresh.
                val single=msg.chatArtifact?.let{it.content.length.toLong()+it.name.length+76L}?:0L
                single+msg.chatArtifactBatch.sumOf{it.content.length.toLong()+it.name.length+76L}
            }else 0L
            msg.text.length.toLong()+fileChars+msg.attachments.sumOf { a->if(a.imagePath.isNotEmpty())3072L else a.text.length.toLong() }
        }+projectSystemPrompt(BehaviorPreferences.merge(s.systemPrompt,BehaviorPreferences.load(this)),currentProject()?.instructions.orEmpty()).length+
            (if(s.memoryEnabled&&memoryReady&&memoryChatId==active?.id)memory.length+profileMemory.contextText().length else 0)
        return (chars/3+messages.size.toLong()*6L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }
    private fun atBottom()=conversationViewport.atBottom()
    private val mathRefresh = Runnable {
        if(page=="chat" && !destroyed) {
            // Promote formulas in older visible answers without requiring any action.
            mathSlots.asSequence().filter { it.host.isAttachedToWindow && it.host.getGlobalVisibleRect(android.graphics.Rect()) }
                .take(4).toList().forEach(::renderMathSlot)
        }
    }
    private fun updateJump() {
        jump?.let{control->
            val desired=if(atBottom())View.GONE else View.VISIBLE
            if(control.visibility!=desired)control.visibility=desired
        }
        ui.removeCallbacks(mathRefresh);ui.postDelayed(mathRefresh,160)
    }
    private fun restoreReadOffset(view:ScrollView,chatId:String,y:Int)=
        restoreReadAnchor(view,chatId,SparkNavigation.ScrollAnchor(absoluteY=y))
    private fun restoreReadAnchor(view:ScrollView,chatId:String,anchor:SparkNavigation.ScrollAnchor)=
        conversationViewport.restoreReadAnchor(view,chatId,anchor)
    private fun scrollEnd(smooth:Boolean=false,automatic:Boolean=false)=conversationViewport.scrollEnd(smooth,automatic)

    /** A view-only pending Send presentation. GenerationCoordinator owns the
     * actual writable thread; the original draft returns on a pre-commit failure. */
    private fun displayedChat(thread:ChatThread):ChatThread {
        val snapshot=running[thread.id]?:GenerationCoordinator.snapshot(thread.id)
        return snapshot?.takeIf{it.busy&&!it.committed&&it.chatId==thread.id}
            ?.pendingPresentation?.takeIf{it.id==thread.id&&it.projectId==thread.projectId}?:thread
    }

    private fun openWorkFiles(){
        if(page!="work"||localBusy())return
        if(drawer!=null){if(filesDrawer){closeDrawer();return}else closeDrawer(false)}
        val host=appHost?:return
        val controller=workController?:return
        hideIme()
        val overlay=FrameLayout(this);drawer=overlay;filesDrawer=true
        overlay.accessiblePane(tr("Файлы текущего чата","Conversation files"))
        appBody?.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val available=host.width.takeIf{it>0}?:resources.displayMetrics.widthPixels
        val width=minOf((available*.86f).toInt(),dp(336)).coerceAtLeast(dp(160)).coerceAtMost(available)
        val backdrop=View(this).apply{setBackgroundColor(if(darkMode)0x66000000 else 0x59000000);contentDescription=tr("Закрыть файлы","Close files");setOnClickListener{closeDrawer()}}
        drawerScrim=backdrop;overlay.addView(backdrop,FrameLayout.LayoutParams(-1,-1))
        val pane=controller.filesPane{closeDrawer()}.apply{setBackgroundColor(colors.bg);isClickable=true;isFocusableInTouchMode=true}
        drawerPane=pane
        if(motionOn()){backdrop.alpha=0f;pane.translationX=width.toFloat()}
        overlay.addView(pane,FrameLayout.LayoutParams(if(width==available)-1 else width,-1,Gravity.RIGHT))
        host.addView(overlay,FrameLayout.LayoutParams(-1,-1))
        if(motionOn()){pane.animate().translationX(0f).setDuration(280).setInterpolator(android.view.animation.PathInterpolator(0.2f,0.8f,0.2f,1f)).start();backdrop.animate().alpha(1f).setDuration(280).start()}
        pane.requestFocus()
    }
    private fun openChatFiles(){
        if(page!="chat"||localBusy()||active?.temporary==true)return
        val owner=active?.id?:return
        if(drawer!=null){if(filesDrawer){closeDrawer();return}else closeDrawer(false)}
        val host=appHost?:return
        hideIme()
        val overlay=FrameLayout(this);drawer=overlay;filesDrawer=true
        overlay.accessiblePane(tr("Файлы чата","Chat files"));updateAgentMascot()
        appBody?.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val backdrop=View(this).apply{
            setBackgroundColor(if(darkMode)0x66000000 else 0x59000000)
            contentDescription=tr("Закрыть файлы чата","Close chat files");isFocusable=true
            setOnClickListener{closeDrawer()}
        }
        drawerScrim=backdrop
        overlay.addView(backdrop,FrameLayout.LayoutParams(-1,-1))
        val pane=vbox().apply{
            setBackgroundColor(colors.bg);setPadding(dp(16),dp(6),dp(16),dp(8))
            isClickable=true;isFocusableInTouchMode=true
        }
        drawerPane=pane
        val available=host.width.takeIf{it>0}?:resources.displayMetrics.widthPixels
        val width=minOf((available*.86f).toInt(),dp(336)).coerceAtLeast(dp(160)).coerceAtMost(available)
        if(width==available){backdrop.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO;backdrop.isFocusable=false}
        if(motionOn()){backdrop.alpha=0f;pane.translationX=width.toFloat()}
        overlay.addView(pane,FrameLayout.LayoutParams(if(width==available)-1 else width,-1,Gravity.RIGHT))
        host.addView(overlay,FrameLayout.LayoutParams(-1,-1))
        if(motionOn()){
            pane.animate().translationX(0f).setDuration(210).setInterpolator(android.view.animation.PathInterpolator(.2f,.8f,.2f,1f)).start()
            backdrop.animate().alpha(1f).setDuration(210).start()
        }
        val header=row().apply{minimumHeight=dp(48);setPadding(dp(4),0,0,0)}
        header.addView(label(tr("Файлы чата","Chat files"),20f,face=headingFace()).apply{accessibilityHeadingCompat()},lp(0,-2,1f))
        header.addView(icon("close",tr("Закрыть файлы","Close files"),tint=colors.muted){closeDrawer()},lp(dp(48),dp(48)))
        pane.addView(header,ww());space(pane,4)
        val filter=EditText(this).apply{
            setSingleLine(true);hint=tr("Найти по имени","Find by name")
            setTextColor(colors.ink);setHintTextColor(colors.muted);textSize=15f
            typeface=sans;background=card(colors.soft,15);minimumHeight=dp(48)
            setPadding(dp(13),0,dp(13),0)
            filters=arrayOf(android.text.InputFilter.LengthFilter(120))
        }
        pane.addView(filter,ww());space(pane,5)
        val scroll=ScrollView(this).apply{isFillViewport=false;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS}
        val list=vbox()
        scroll.addView(list,ViewGroup.LayoutParams(-1,-2));pane.addView(scroll,lp(-1,0,1f))
        var limit=100
        var refreshSerial=0L
        fun render(){
            val chat=active?.takeIf{it.id==owner}?.let(::displayedChat)?:return
            if(drawer!==overlay||!filesDrawer)return
            val serial=++refreshSerial
            val old=scroll.scrollY
            val needle=filter.text.toString().trim()
            disk.execute{
                val entries=runCatching{ChatFileProjection.list(chat).filter{it.name.contains(needle,true)}}.getOrNull()
                main{
            if(drawer!==overlay||active?.id!=owner||serial!=refreshSerial||!filesDrawer)return@main
            list.removeAllViews()
            if(entries==null){
                list.addView(label(tr("Не удалось прочитать список файлов.","Couldn't read chat files."),14f,colors.muted),ww())
                list.addView(buttonLink(tr("Обновить","Refresh")){render()},ww());return@main
            }
            val workFiles=linkedWork(chat).flatMap{it.turns}.sortedByDescending{it.updatedAt}
            fun matches(name:String)=name.contains(needle,true)
            val hasWorkFiles=workFiles.any{task->
                task.files.any{matches(it.name)&&(it.name!=WorkFollowupContext.DISPLAY_NAME||it.original!=null)}||
                task.artifacts.any{matches(it.name)}||task.codingMode&&matches(task.title)
            }
            if(entries.isEmpty()&&!hasWorkFiles)list.addView(label(if(needle.isEmpty())tr("В этом чате пока нет файлов.","No files in this chat yet.") else tr("Совпадений нет","No matches"),14f,colors.muted).apply{
                setPadding(dp(6),dp(18),dp(6),dp(8))
            },ww())
            for(entry in entries.take(limit)){
                val displayName=if(entry is ChatFileRef.Widget)tr("Интерактив · сообщение ","Interactive · message ")+(entry.messageIndex+1)else entry.name
                val detail=when(entry){
                    is ChatFileRef.Uploaded->{
                        val type=if(entry.file.imagePath.isNotEmpty())tr("Фото","Photo") else if(entry.file.originalPath.isNotEmpty())tr("Исходный файл","Original file")else tr("Извлечённый текст","Extracted text")
                        if(entry.draft)type+" · "+tr("Черновик","Draft")else type
                    }
                    is ChatFileRef.Generated->entry.record.format.uppercase(java.util.Locale.ROOT)
                    is ChatFileRef.Widget->tr("В сообщении","In conversation")
                }
                val open=row().apply{
                    minimumHeight=dp(52);setPadding(dp(4),dp(6),dp(4),dp(6));background=tap(Color.TRANSPARENT,8)
                    isFocusable=true;contentDescription=displayName+". "+detail
                    addView(decorative(if(entry is ChatFileRef.Uploaded)"attachment"else "note").apply{glyphColor=colors.muted},lp(dp(32),dp(36)))
                    val names=vbox().apply{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS}
                    names.addView(label(displayName,15f).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END},ww())
                    names.addView(label(detail,12f,colors.muted),ww())
                    addView(names,lp(0,-2,1f))
                    setOnClickListener{
                        val current=active?.takeIf{it.id==owner}?.let(::displayedChat)
                        val actual=current?.let{ChatFileProjection.resolve(it,entry)}
                        if(drawer!==overlay||actual==null){toast(tr("Файл больше недоступен","File is no longer available"));return@setOnClickListener}
                        closeDrawer(false)
                        when(actual){
                            is ChatFileRef.Uploaded->previewAttachment(actual.file,false,targetChatId=owner)
                            is ChatFileRef.Generated->{
                                val record=validatedChatArtifact(actual.record)?:run{toast(tr("Файл повреждён","File is invalid"));return@setOnClickListener}
                                val format=ArtifactFormat.entries.firstOrNull{it.extension==record.format}?:return@setOnClickListener
                                previewChatArtifact(owner,actual.messageId,record,format)
                            }
                            is ChatFileRef.Widget->jumpToWidget(owner,actual)
                        }
                    }
                }
                if(entry is ChatFileRef.Widget){
                    val actions=row()
                    actions.addView(open,lp(0,-2,1f))
                    actions.addView(icon("download",tr("Сохранить рисунок","Save drawing"),tint=colors.muted){
                        val current=active?.takeIf{it.id==owner}?:return@icon
                        if(drawer===overlay&&ChatFileProjection.resolve(current,entry)!=null)beginWidgetExport(entry.messageId,entry.start)
                    },lp(dp(48),dp(48)))
                    list.addView(actions,ww())
                }else if(entry is ChatFileRef.Uploaded&&entry.file.originalPath.isNotEmpty()){
                    val actions=row()
                    actions.addView(open,lp(0,-2,1f))
                    actions.addView(icon("download",tr("Сохранить оригинал","Save original"),tint=colors.muted){
                        if(drawer===overlay&&active?.id==owner)beginOriginalExport(entry.file,owner)
                    },lp(dp(48),dp(48)))
                    list.addView(actions,ww())
                }else list.addView(open,ww())
            }
            if(hasWorkFiles){
                list.addView(label(tr("Файлы задач","Task files"),13f,colors.muted,medium()).apply{
                    setPadding(dp(5),dp(10),dp(5),dp(4));accessibilityHeadingCompat()
                },ww())
                var shown=0
                val seenWorkInputs=HashSet<String>()
                workFiles.forEach{task->
                    task.artifacts.forEach{file->if(matches(file.name)&&shown++<limit)list.addView(buttonLink(file.name){
                        closeDrawer(false);openUnifiedArtifact(owner,task.id,file.id)
                    },ww())}
                    task.files.filter{(it.name!=WorkFollowupContext.DISPLAY_NAME||it.original!=null)&&matches(it.name)&&seenWorkInputs.add(it.id)}
                        .forEach{file->if(shown++<limit)list.addView(buttonLink(file.name){
                            closeDrawer(false);openUnifiedInput(owner,task.id,file.id)
                        },ww())}
                    if(task.codingMode&&matches(task.title)&&shown++<limit)list.addView(buttonLink(tr("Рабочая папка · ","Workspace · ")+task.title){
                        closeDrawer(false);openAdvancedWork(task.id)
                    },ww())
                }
                if(shown>limit)list.addView(buttonLink(tr("Ещё файлы задач","More task files")){limit+=100;render()},ww())
            }
            if(entries.size>limit)list.addView(buttonLink(tr("Показать ещё","Show more")){limit+=100;render()},ww())
            scroll.post{if(drawer===overlay&&active?.id==owner)scroll.scrollTo(0,old)}
                }
            }
        }
        list.addView(label(tr("Загружаю файлы…","Loading files…"),13f,colors.muted),ww())
        val refilter=Runnable{if(drawer===overlay){limit=100;scroll.scrollTo(0,0);render()}}
        watch(filter){refreshSerial++;filter.removeCallbacks(refilter);filter.postDelayed(refilter,180)}
        drawerRefresh={render()};render();pane.requestFocus()
    }

    private fun jumpToWidget(chatId:String,reference:ChatFileRef.Widget){
        if(active?.id!=chatId)return
        val anchor=widgetAnchors["${reference.messageId}:${reference.start}"]
            ?:if(reference.start==0)widgetAnchors["${reference.messageId}:raw"]else null
        val story=content;val scrolling=threadScroll
        if(anchor==null||story==null||scrolling==null||!anchor.isAttachedToWindow){
            toast(tr("Интерактив недоступен","Interactive is unavailable"));return
        }
        scrolling.post{
            if(active?.id!=chatId||threadScroll!==scrolling||!anchor.isAttachedToWindow)return@post
            val rect=android.graphics.Rect(0,0,anchor.width,anchor.height)
            story.offsetDescendantRectToMyCoords(anchor,rect)
            val y=(rect.top-dp(6)).coerceAtLeast(0)
            if(motionOn())scrolling.smoothScrollTo(0,y)else scrolling.scrollTo(0,y)
            inlineWidgets.update(scrolling)
        }
    }

    private fun closeDrawer(animated:Boolean=true){
        val overlay=drawer ?:return
        val pane=drawerPane
        val scrim=drawerScrim
        val host=appHost
        val anchor=drawerMenuAnchor
        val wasFiles=filesDrawer
        hideIme();drawer=null;drawerPane=null;drawerScrim=null;drawerRefresh=null;captureHistoryDrawer=null;filesDrawer=false
        pane?.animate()?.cancel();scrim?.animate()?.cancel()
        fun removal(){
            host?.removeView(overlay)
            if(appHost===host&&drawer==null){
                appBody?.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                waitingRow?.refreshMotion()
                updateAgentMascot()
                anchor?.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED)
            }
        }
        if(animated&&motionOn()&&pane!=null&&scrim!=null){
            overlay.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            pane.animate().translationX(if(wasFiles||pane.layoutDirection==View.LAYOUT_DIRECTION_RTL)pane.width.toFloat() else -pane.width.toFloat())
                .setDuration(175).setInterpolator(android.view.animation.PathInterpolator(0.4f,0f,1f,1f)).withEndAction{removal()}.start()
            scrim.animate().alpha(0f).setDuration(175).start()
        }else removal()
    }
    private fun openHistory(){openHistoryPanel(true)}
    private fun openHistoryPanel(animated:Boolean,restore:HistoryDrawerState?=null,agentOnly:Boolean=false){
        if(!inConversation())return
        if(localBusy())return
        if(drawer!=null){closeDrawer();return}
        val host=appHost ?:return
        val drawerScope=historyScope()
        val agentHistory=agentOnly&&page=="chat"&&isAgentChat()
        val preserved=restore?.takeIf{it.scope==drawerScope}
        hideIme()
        val overlay=FrameLayout(this);drawer=overlay;filesDrawer=false;overlay.accessiblePane(if(agentHistory)tr("Память и расписание Agent","Agent memory and schedule")else tr("История чатов","Chat history"));updateAgentMascot()
        appBody?.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        // Keep a visible slice of the conversation as in the v3 side panel.
        val available=host.width.takeIf{it>0}?:resources.displayMetrics.widthPixels
        val width=minOf((available*.86f).toInt(),dp(336)).coerceAtLeast(dp(160)).coerceAtMost(available)
        val fullWidth=width==available
        val backdrop=View(this).apply{
            setBackgroundColor(if(darkMode)0x66000000 else 0x59000000)
            if(!fullWidth){
                contentDescription=tr("Закрыть историю","Close history");isFocusable=true;setOnClickListener{closeDrawer()}
            }else importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        drawerScrim=backdrop
        overlay.addView(backdrop,FrameLayout.LayoutParams(-1,-1))
        val pane=vbox().apply{
            setPadding(dp(16),dp(6),dp(16),dp(8));isClickable=true;isFocusableInTouchMode=true
            setBackgroundColor(colors.bg)
        }
        drawerPane=pane
        if(animated&&motionOn()){backdrop.alpha=0f;pane.translationX=if(host.layoutDirection==View.LAYOUT_DIRECTION_RTL)width.toFloat() else -width.toFloat()}
        overlay.addView(pane,FrameLayout.LayoutParams(if(fullWidth)-1 else width,-1,Gravity.START))
        host.addView(overlay,FrameLayout.LayoutParams(-1,-1))
        if(animated&&motionOn()){
            pane.animate().translationX(0f).setDuration(230).setInterpolator(android.view.animation.PathInterpolator(0.2f,0.8f,0.2f,1f)).start()
            backdrop.animate().alpha(1f).setDuration(230).start()
        }
        val head=row().apply{minimumHeight=dp(48);setPadding(dp(4),0,0,0)}
        val historyTitle=label(if(agentHistory)tr("Агент","Agent") else tr("Чаты","Chats"),21f,face=SparkTypography.title(this)).apply{accessibilityHeadingCompat()}
        head.addView(historyTitle,lp(0,-2,1f))
        // A single compact visible search below Projects, not a second header mode.
        val search=edit(preserved?.query.orEmpty(),tr("Поиск по чатам","Search chats")).apply{
            background=null;minHeight=dp(48);setPadding(dp(2),dp(6),dp(4),dp(6));textSize=15f
            isSingleLine=true;imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            contentDescription=tr("Поиск по чатам","Search chats")
            setOnEditorActionListener{_,action,_->
                if(action==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH){hideIme();true}else false
            }
        }
        val clearSearch=icon("close",tr("Очистить поиск","Clear search"),tint=colors.muted){search.setText("");hideIme();pane.requestFocus()}.apply{
            visibility=if(search.text.isEmpty())View.GONE else View.VISIBLE
        }
        val searchRow=row().apply{
            minimumHeight=dp(48);setPadding(dp(6),0,dp(7),0);background=card(colors.soft,10)
            addView(decorative("search").apply{glyphColor=colors.muted},lp(dp(32),dp(48)))
            addView(search,lp(0,-2,1f))
            addView(clearSearch,lp(dp(48),dp(48)))
        }
        head.addView(icon("settings",tr("Настройки","Settings"),tint=colors.muted){closeDrawer(false);openSettings()},lp(dp(48),dp(48)))
        head.addView(icon("close",tr("Закрыть историю","Close history"),tint=colors.muted){closeDrawer()},lp(dp(48),dp(48)))
        pane.addView(head,ww());space(pane,4)
        if(agentHistory){
            val scroll=ScrollView(this).apply{isFillViewport=false;clipToPadding=false}
            val summary=vbox().apply{setPadding(0,0,0,dp(9))}
            scroll.addView(summary,FrameLayout.LayoutParams(-1,-2))
            pane.addView(scroll,lp(-1,0,1f))
            val states=vbox();summary.addView(states,ww())
            states.addView(label(tr("Проверяю сохранённые задачи…","Checking saved tasks…"),13f,colors.muted).apply{setPadding(dp(8),dp(6),dp(8),dp(6))},ww())
            fun heading(title:String){
                states.addView(label(title,12f,colors.muted,medium()).apply{
                    setPadding(dp(8),dp(10),dp(8),dp(5));accessibilityHeadingCompat()
                },ww())
            }
            fun entry(title:String,detail:String,kind:String,action:()->Unit){
                val item=row().apply{
                    minimumHeight=dp(48);background=tap(Color.TRANSPARENT,10);setPadding(dp(6),dp(5),dp(5),dp(5))
                    contentDescription="$title. $detail";isFocusable=true
                    addView(decorative(kind),lp(dp(28),dp(32)));hspace(this,6)
                    val names=vbox()
                    names.addView(label(title,14f,face=medium()),ww())
                    names.addView(label(detail,12f,colors.muted),ww())
                    addView(names,lp(0,-2,1f));addView(decorative("chevron"),lp(dp(22),dp(30)))
                    setOnClickListener{action()}
                }
                states.addView(item,ww())
            }
            var serial=0
            fun refreshSummary(){
                val version=++serial
                val endpoint=settings.baseUrl
                val memoryEnabled=settings.memoryEnabled
                disk.execute{
                    val notes=runCatching{store.agentMemoryFor(endpoint)}.getOrNull()
                    val weather=AgentWeatherStore.schedule(applicationContext)
                    val scheduled=AgentWeatherStore.pending(applicationContext)
                    val notifications=AgentLocalActions.notifications(applicationContext)
                    val alarms=runCatching{SparkAlarms.records(applicationContext)}.getOrNull()
                    val activeAlarms=alarms?.filter{it.enabled||it.lastRingAt!=null}?.sortedBy{it.triggerAt}
                    val runningTimers=runCatching{SparkTimers.runningCount(applicationContext)}.getOrNull()
                    main{
                        if(version!=serial||drawer!==overlay||page!="chat"||!agentHistory||settings.baseUrl!=endpoint)return@main
                        states.removeAllViews()
                        heading(tr("Память","Memory"))
                        val noteCount=notes?.let{it.entries.size+if(it.legacy.isNotBlank())1 else 0}
                        entry(tr("Мои заметки","My notes"),if(noteCount==null)tr("Не удалось проверить","Couldn't check")else "$noteCount "+tr("сохранено · ","saved · ")+if(memoryEnabled)tr("включена","on")else tr("выключена","off"),"memory"){
                            val scope=agentProfile?.projectId ?:return@entry
                            closeDrawer(false);editScopedMemory(scope)
                        }
                        heading(tr("Расписание","Schedule"))
                        if(weather!=null){
                            val scheduleLabel=weather.city.label+" · "+WeatherRecurrence.label(weather.weekdaysMask,SparkLocale.isEnglish(this@MainActivity))+
                                " · "+AgentActionLogic.time(weather.hour,weather.minute)
                            val detail=scheduleLabel+when{
                                !scheduled->tr(" · запуск не подтверждён"," · launch not confirmed")
                                !notifications->tr(" · без уведомлений"," · notifications off")
                                else->""
                            }
                            entry(tr("Прогноз погоды","Weather forecast"),detail,"notification"){
                                closeDrawer(false);startActivity(Intent(this@MainActivity,AgentWeatherActivity::class.java)
                                    .putExtra("scheduledWeather",true).putExtra("darkMode",darkMode))
                            }
                        }
                        if(activeAlarms!=null&&activeAlarms.isNotEmpty()){
                            val enabled=activeAlarms.count{it.enabled}
                            val first=activeAlarms.firstOrNull{it.enabled}?:activeAlarms.last()
                            val detail=(if(enabled>0)tr("Активных: $enabled","Active: $enabled")else tr("История","History"))+
                                " · "+SparkAlarms.status(this@MainActivity,first)
                            entry(tr("Будильники","Alarms"),detail,"notification"){closeDrawer(false);startActivity(SparkAlarms.managementIntent(this))}
                        }else if(alarms==null)states.addView(label(tr("Не удалось проверить будильники.","Couldn't check alarms."),13f,colors.muted),ww())
                        if(runningTimers!=null&&runningTimers>0)states.addView(label(tr("Таймеры · $runningTimers в работе","Timers · $runningTimers running"),13f,colors.muted).apply{setPadding(dp(8),dp(8),dp(8),dp(6))},ww())
                        val alarmFailure=alarms?.any{it.phase==AlarmPhase.FAILED}==true
                        if(alarmFailure&&activeAlarms?.isEmpty()==true)entry(tr("Будильники","Alarms"),tr("Есть неназначенные будильники","Some alarms could not be scheduled"),"notification"){
                            closeDrawer(false);startActivity(SparkAlarms.managementIntent(this))
                        }
                        if(weather==null&&!alarmFailure&&activeAlarms?.none{it.enabled}==true&&runningTimers==0)states.addView(label(
                            tr("Нет активных задач. Назначай их в диалоге с агентом.","No active tasks. Ask Agent to schedule one."),13f,colors.muted).apply{
                            setPadding(dp(8),dp(7),dp(8),dp(8))
                        },ww())
                    }
                }
            }
            drawerRefresh={refreshSummary()}
            refreshSummary()
            pane.requestFocus();return
        }
        val projectRow=row().apply{
            minimumHeight=dp(48);background=tap(Color.TRANSPARENT,10);setPadding(dp(4),0,dp(4),0)
            contentDescription=if(drawerScope==null)tr("Проекты","Projects")else tr("Проекты · ","Projects · ")+projectLabel(drawerScope)
            isFocusable=true
            addView(decorative("folder"),lp(dp(32),dp(44)))
            addView(label(tr("Проекты","Projects"),15f).apply{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO},lp(0,-2,1f))
            if(drawerScope!=null)addView(label(projectLabel(drawerScope),12f,colors.muted).apply{
                isSingleLine=true;ellipsize=TextUtils.TruncateAt.END;maxWidth=dp(108)
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },lp(-2,-2))
            addView(decorative("chevron"),lp(dp(20),dp(40)))
            setOnClickListener{openProjects()}
        }
        if(active?.temporary!=true)pane.addView(projectRow,ww())
        pane.addView(searchRow,ww())
        space(pane,8)
        pane.addView(label(tr("История","History"),12f,colors.muted,medium()).apply{
            setPadding(dp(4),dp(3),dp(4),dp(3));accessibilityHeadingCompat()
        },ww())
        val sc=ScrollView(this).apply{isFillViewport=true;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS}
        val items=vbox().apply{setPadding(0,dp(3),0,dp(7))}
        sc.addView(items,ViewGroup.LayoutParams(-1,-2));pane.addView(sc,lp(-1,0,1f))
        val footer=object:LinearLayout(this){
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
                val labels=if(active?.temporary==true)listOf(tr("Новый чат","New chat"))
                    else listOf(tr("Новый чат","New chat"),tr("Временный чат","Temporary chat"))
                val paint=android.text.TextPaint().apply{
                    textSize=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,15f,resources.displayMetrics)
                    typeface=medium()
                }
                val required=labels.sumOf{kotlin.math.ceil(paint.measureText(it).toDouble()).toInt()+dp(44)}
                val next=if(View.MeasureSpec.getMode(widthMeasureSpec)==View.MeasureSpec.UNSPECIFIED||
                    required<=View.MeasureSpec.getSize(widthMeasureSpec)-paddingStart-paddingEnd)HORIZONTAL else VERTICAL
                if(orientation!=next)orientation=next
                super.onMeasure(widthMeasureSpec,heightMeasureSpec)
            }
        }.apply{
            setPadding(0,dp(3),0,0);gravity=Gravity.START or Gravity.CENTER_VERTICAL
        }
        pane.addView(footer,ww())
        footer.addView(drawerButton("new",tr("Новый чат","New chat"),true){newChat(drawerScope)},lp(-2,-2))
        if(active?.temporary!=true)footer.addView(drawerButton("temporary",tr("Временный чат","Temporary chat"),false){newTemporaryChat()},lp(-2,-2))
        // Work tasks are independent local conversations, not project chat records.
        // Load bounded per-entry previews on the disk executor, never on the UI thread.
        data class HistoryRow(val chat:ChatThread?=null,val work:WorkHistoryRow?=null,val linked:List<WorkHistoryRow> = emptyList()){
            val pinned:Boolean get()=chat?.chatPinned==true||work?.pinned==true
            val updatedAt:Long get()=maxOf(chat?.updatedAt?:0L,work?.updatedAt?:0L,linked.maxOfOrNull{it.updatedAt}?:0L)
        }
        var workHistoryRows=emptyList<WorkHistoryRow>()
        var legacyDraftAvailable=false
        val showWorkHistory=active?.temporary!=true
        var workHistoryLoading=showWorkHistory
        var workHistoryProblem:String?=null
        var retryWorkHistory:(()->Unit)?=null
        var workHistorySerial=0L
        var visibleLimit=200
        var lastQuery=""
        var restoreScroll=preserved?.scroll
        fun render(rawQuery:String){
            val query=rawQuery.trim()
            val savedOffset=restoreScroll?.takeUnless{workHistoryLoading}
            if(savedOffset!=null)restoreScroll=null
            val oldOffset=savedOffset?:if(query==lastQuery)sc.scrollY else 0
            if(query!=lastQuery)visibleLimit=200
            lastQuery=query
            items.removeAllViews()
            val byOwner=workHistoryRows.groupBy(UnifiedConversation::owner)
            val found=chats.filter{chat->
                val related=byOwner[chat.id].orEmpty().filter{UnifiedConversation.matches(chat,it)}
                chat.projectId==drawerScope&&
                (chat.chatPinned||chat.messages.isNotEmpty()||chat.draft.isNotBlank()||chat.draftAttachments.isNotEmpty()||
                    chat.id==active?.id||related.isNotEmpty()||chat.legacyWorkRootId!=null)&&
                (query.isBlank()||chat.title.contains(query,true)||chat.messages.any{m->m.text.contains(query,true)}||
                    related.any{it.title.contains(query,true)||it.searchable.contains(query,true)})
            }.sortedWith(compareByDescending<ChatThread>{it.chatPinned}.thenByDescending{it.updatedAt})
            val allOwners=chats.associateBy{it.id}
            val workFound=if(showWorkHistory&&drawerScope==null)workHistoryRows.filter{row->
                row.unifiedChatId==null&&allOwners[UnifiedConversation.owner(row)]?.let{UnifiedConversation.matches(it,row)}!=true&&
                    (query.isBlank()||row.title.contains(query,true)||row.searchable.contains(query,true))
            }else emptyList()
            if(legacyDraftAvailable&&drawerScope==null&&query.isBlank())items.addView(
                buttonLink(tr("Сохранённый черновик задачи","Saved task draft")){openAdvancedWork(retainedDraft=true)},ww())

            if(found.isEmpty()&&workFound.isEmpty()&&workHistoryProblem==null)items.addView(label(when{workHistoryLoading->tr("Загружаю историю…","Loading history…");query.isBlank()->tr("Здесь будут твои чаты","Your chats will appear here");else->tr("Чаты не найдены","No chats found")},14f,colors.muted)
                .apply{setPadding(dp(9),dp(16),dp(8),dp(4))},ww())
            workHistoryProblem?.let{problem->
                items.addView(label(problem,13f,colors.muted).apply{setPadding(dp(9),dp(8),dp(8),0)},ww())
                items.addView(buttonLink(tr("Обновить историю","Refresh history")){retryWorkHistory?.invoke()},ww())
            }
            val sorted=(found.map{chat->HistoryRow(chat=chat,linked=byOwner[chat.id].orEmpty().filter{
                UnifiedConversation.matches(chat,it)
            })}+workFound.map{HistoryRow(work=it)})
                .sortedWith(compareByDescending<HistoryRow>{it.pinned}.thenByDescending{it.updatedAt})
            val visible=sorted.take(visibleLimit)
            fun group(title:String){
                items.addView(label(title,12f,colors.muted,medium()).apply{
                    setPadding(dp(8),dp(8),dp(8),dp(3));accessibilityHeadingCompat()
                },ww())
            }
            val hasPinned=visible.any{it.pinned}
            if(hasPinned)group(tr("Закреплённые чаты","Pinned chats"))
            var recentHeader=false
            visible.forEach{entry->
                if(hasPinned&&!entry.pinned&&!recentHeader){group(tr("Остальные чаты","Other chats"));recentHeader=true}
                val work=entry.work
                if(work!=null){
                    val isRunning=WorkCoordinator.activeTaskId()==work.latestTaskId
                    val status=when{
                        isRunning&&work.presentationState in setOf(WorkHistoryState.DRAFT,WorkHistoryState.PLANNING,WorkHistoryState.RUNNING)->tr("Задача выполняется","Task running")
                        else->when(work.presentationState){
                            WorkHistoryState.DRAFT->tr("Черновик задачи","Task draft")
                            WorkHistoryState.PLANNING->tr("Планирование","Planning")
                            WorkHistoryState.RUNNING->tr("Задача выполняется","Task running")
                            WorkHistoryState.READY->tr("Задача завершена","Task complete")
                            WorkHistoryState.QUESTION->tr("Ждёт ответа","Needs reply")
                            WorkHistoryState.PAUSED->tr("На паузе","Paused")
                            WorkHistoryState.COMMAND_REJECTED->tr("Команда отклонена","Command rejected")
                            WorkHistoryState.FAILED->tr("Не завершено","Incomplete")
                            WorkHistoryState.STOPPED->tr("Остановлено","Stopped")
                            WorkHistoryState.INTERRUPTED->tr("Прервано","Interrupted")
                        }
                    }
                    val currentWork=page=="work"&&workController?.selectedWorkId==work.id
                    val actions={workMenu(work){if(drawer===overlay)retryWorkHistory?.invoke()}}
                    val item=row().apply{minimumHeight=dp(48)}
                    val open=row().apply{
                        minimumHeight=dp(48);setPaddingRelative(dp(8),dp(5),dp(4),dp(5));background=tap(if(currentWork)colors.soft else Color.TRANSPARENT,12);isFocusable=true
                        contentDescription=(if(work.pinned)tr("Закреплённый ","Pinned ") else "")+status+": "+work.title
                        isSelected=currentWork
                        setOnClickListener{openWorkConversation(work.id)};setOnLongClickListener{actions();true}
                    }
                    if(work.pinned)open.addView(decorative("pin"),lp(dp(20),dp(40)))
                    val names=vbox().apply{
                        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                        addView(label(work.title,14f,face=if(work.pinned||currentWork)medium() else readingSans).apply{
                            maxLines=if(resources.configuration.fontScale>1.3f)2 else 1;ellipsize=TextUtils.TruncateAt.END
                        },ww())
                        addView(label(status,11.5f,colors.muted,readingSans),ww())
                    }
                    open.addView(names,lp(0,-2,1f))
                    item.addView(open,lp(0,-2,1f))
                    item.addView(icon("more",tr("Действия с чатом «","Actions for chat “")+work.title+tr("»","”"),tint=colors.muted){actions()},lp(dp(48),dp(48)))
                    items.addView(item,ww())
                    return@forEach
                }
                val chat=entry.chat?:return@forEach
                val item=row().apply{minimumHeight=dp(48)}
                val isRunning=chatBusy(chat.id)||entry.linked.any{it.latestTaskId==WorkCoordinator.activeTaskId()}
                val currentChat=page=="chat"&&chat.id==active?.id
                val open=row().apply{
                    minimumHeight=dp(48);setPaddingRelative(dp(8),0,dp(4),0);background=tap(if(currentChat)colors.soft else Color.TRANSPARENT,12);isFocusable=true
                    contentDescription=(if(chat.chatPinned)tr("Закреплённый чат: ","Pinned chat: ") else "")+chat.title+
                        if(isRunning)tr(", готовится",", running") else ""
                    isSelected=page=="chat"&&chat.id==active?.id
                    setOnClickListener{browseChat(chat)}
                    setOnLongClickListener{chatMenu(chat);true}
                }
                if(chat.chatPinned)open.addView(decorative("pin"),lp(dp(20),dp(40)))
                val title=label(chat.title,14f,face=if(currentChat||chat.chatPinned)medium() else readingSans).apply{
                    maxLines=if(resources.configuration.fontScale>1.3f)2 else 1;ellipsize=TextUtils.TruncateAt.END;gravity=Gravity.CENTER_VERTICAL;minHeight=dp(48)
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                open.addView(title,lp(0,-2,1f))
                if(isRunning){
                    open.addView(label(tr("Готовится","Running"),11f,colors.muted).apply{
                        gravity=Gravity.CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        setPadding(dp(3),0,dp(5),0);maxLines=1;ellipsize=TextUtils.TruncateAt.END
                    },lp(-2,dp(48)))
                }
                item.addView(open,lp(0,-2,1f))
                if(!isRunning&&chat.id !in invalidating)item.addView(icon("more",tr("Действия с чатом «","Actions for chat “")+chat.title+tr("»","”"),tint=colors.muted){chatMenu(chat)},lp(dp(48),dp(48)))
                items.addView(item,ww())
            }
            if(sorted.size>visible.size)items.addView(buttonLink("Показать ещё (${sorted.size-visible.size})"){
                visibleLimit=(visibleLimit+100).coerceAtMost(sorted.size);render(search.text.toString())
            },ww())
            sc.post{if(drawer===overlay&&lastQuery==query)sc.scrollTo(0,oldOffset)}
        }
        drawerRefresh={render(search.text.toString())}
        var pendingSearch:Runnable?=null
        watch(search){query->
            clearSearch.visibility=if(query.isEmpty())View.GONE else View.VISIBLE
            pendingSearch?.let(ui::removeCallbacks)
            if(query.isEmpty())render(query) else{
                val next=Runnable{if(drawer===overlay)render(search.text.toString())}
                pendingSearch=next;ui.postDelayed(next,110L)
            }
        }
        captureHistoryDrawer={HistoryDrawerState(drawerScope,search.text.toString(),sc.scrollY,search.visibility==View.VISIBLE)}
        render(search.text.toString());pane.requestFocus()
        fun loadWorkHistory(showLoading:Boolean=false){
            val serial=++workHistorySerial
            workHistoryLoading=true
            if(showLoading){workHistoryProblem=null;render(search.text.toString())}
            disk.execute{
                val result=runCatching{
                    WorkCoordinator.recover(applicationContext)
                    val repo=WorkspaceRepository(applicationContext)
                    repo.listWorkHistory() to runCatching{repo.hasLegacyComposeDraft()}.getOrDefault(false)
                }
                main{if(drawer===overlay&&inConversation()&&historyScope()==drawerScope&&serial==workHistorySerial){
                    workHistoryLoading=false
                    result.onSuccess{(history,hasDraft)->
                        workHistoryRows=history.rows
                        legacyDraftAvailable=hasDraft
                        workHistoryProblem=if(history.unreadable>0)tr("Не удалось открыть часть истории рабочих чатов.","Part of the Work history could not be opened.") else null
                    }.onFailure{workHistoryProblem=tr("Не удалось загрузить историю рабочих чатов.","Could not load Work history.")}
                    render(search.text.toString())
                }}
            }
        }
        if(showWorkHistory){
            val observedTask=WorkCoordinator.activeTaskId()
            retryWorkHistory={loadWorkHistory(showLoading=true)}
            loadWorkHistory()
            if(observedTask!=null)ui.postDelayed(object:Runnable{
                override fun run(){
                    if(drawer!==overlay||!inConversation()||historyScope()!=drawerScope||isFinishing||isDestroyed)return
                    if(WorkCoordinator.activeTaskId()!=observedTask){loadWorkHistory();return}
                    ui.postDelayed(this,850)
                }
            },850)
        }
    }
    private fun drawerButton(kind:String,title:String,primary:Boolean,action:()->Unit):LinearLayout =
        row().apply{
            minimumHeight=dp(48);minimumWidth=dp(48);setPadding(dp(4),0,dp(8),0);background=tap(Color.TRANSPARENT,10)
            contentDescription=title;isFocusable=true;setOnClickListener{action()}
            val fg=colors.ink
            addView(decorative(kind).apply{glyphColor=fg},lp(dp(32),dp(44)))
            addView(label(title,15f,fg,if(primary)medium()else sans).apply{
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },lp(-2,-2))
        }
    /** Same history affordances as ordinary chats; no lock on an unrelated run. */
    private fun workMenu(work:WorkHistoryRow,refresh:()->Unit){
        if(work.id in workHistoryMutating)return
        dialog().setTitle(work.title).setItems(arrayOf(
            if(work.pinned)tr("Открепить чат","Unpin chat") else tr("Закрепить чат","Pin chat"),tr("Переименовать","Rename"),tr("Удалить","Delete")
        )){_,position->
            when(position){
                0->mutateWorkHistory(work.id,refresh){
                    val saved=WorkspaceRepository(applicationContext).setWorkPinned(work.id,!work.pinned)
                    if(!saved)tr("Рабочий чат недоступен","Work chat unavailable") else if(work.pinned)tr("Чат откреплён","Chat unpinned") else tr("Чат закреплён","Chat pinned")
                }
                1->inputDialog(tr("Имя чата","Chat name"),work.title,tr("Название","Title"),false){raw->
                    val name=raw.trim().take(100)
                    if(name.isBlank())return@inputDialog
                    mutateWorkHistory(work.id,refresh){
                        if(WorkspaceRepository(applicationContext).renameWorkTask(work.id,name))tr("Чат переименован","Chat renamed")
                        else tr("Рабочий чат недоступен","Work chat unavailable")
                    }
                }
                2->{
                    if(WorkCoordinator.activeTaskId()==work.latestTaskId){toast(tr("Сначала останови эту задачу","Stop this task first"));return@setItems}
                    dialog().setTitle(tr("Удалить рабочий чат?","Delete Work chat?"))
                        .setMessage(tr("«${work.title}»: сообщения и локальные результаты будут удалены с устройства. Исходные и уже экспортированные файлы останутся.","“${work.title}”: messages and local results will be removed from this device. Original and exported files will remain."))
                        .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Удалить","Delete")){_,_->
                            mutateWorkHistory(work.id,refresh){
                                when(WorkCoordinator.deleteTask(applicationContext,work.id)){
                                    WorkDeleteResult.DELETED->tr("Чат удалён","Chat deleted")
                                    WorkDeleteResult.CLEANUP_PENDING->tr("Чат удалён, не все локальные файлы удалось очистить","Chat deleted; some local files could not be cleaned up")
                                    WorkDeleteResult.BLOCKED_ACTIVE->tr("Сначала останови эту задачу","Stop this task first")
                                    WorkDeleteResult.NOT_FOUND->tr("Рабочий чат недоступен","Work chat unavailable")
                                }
                            }
                        }.show()
                }
            }
        }.show()
    }

    private fun mutateWorkHistory(id:String,refresh:()->Unit,change:()->String){
        if(!workHistoryMutating.add(id))return
        disk.execute{
            val message=runCatching(change).getOrElse{tr("Не удалось сохранить изменение","Could not save the change")}
            main{workHistoryMutating.remove(id);toast(message);workController?.historyChanged();refresh()}
        }
    }

    private fun chatMenu(chat:ChatThread) {
        if(isAgentChat(chat.id)||inFlight(chat.id))return
        val selected=chats.firstOrNull{it.id==chat.id} ?:return
        dialog().setTitle(selected.title).setItems(arrayOf(
            if(selected.chatPinned)"Открепить чат" else "Закрепить чат",
            tr("Переименовать","Rename"),tr("Переместить в проект","Move to project"),tr("Память чата","Chat memory"),tr("Удалить","Delete"))){_,position->
            if(position==0){
                if(inFlight(selected.id))return@setItems
                val latest=chats.firstOrNull{it.id==selected.id} ?:return@setItems
                mutateProjectData(setOf(latest.id),{checkNotNull(store.setChatPinned(latest.id,!latest.chatPinned))}){saved->
                    toast(if(saved.chatPinned)"Чат закреплён" else "Чат откреплён")
                }
            }else if(position==1) inputDialog("Имя чата",selected.title,"Название",false){raw->
                if(inFlight(chat.id))return@inputDialog
                val value=raw.trim().take(100)
                if(value.isBlank()) return@inputDialog
                val latest=chats.firstOrNull{it.id==chat.id} ?: return@inputDialog
                val renamed=latest.copy(title=value)
                mutateProjectData(setOf(chat.id),{store.saveChat(renamed);renamed}){
                    if(active?.id==chat.id)chatHeaderTitle?.text=chatChromeTitle(renamed)
                }
            } else if(position==2)moveChat(selected)
            else if(position==3)editChatContextMemory(selected.id)
            else dialog().setTitle("Удалить чат?").setMessage("«"+chat.title+"» будет удалён с устройства.")
                .setNegativeButton("Отмена",null).setPositiveButton("Удалить"){_,_->
                    if(inFlight(chat.id))return@setPositiveButton
                    val isCurrent=active?.id==chat.id
                    mutateProjectData(setOf(chat.id),{
                        val live=checkNotNull(store.getChat(chat.id))
                        check(WorkCoordinator.deleteUnifiedChatWork(applicationContext,live)){"Work ещё выполняется"}
                        store.deleteChat(chat.id)
                        GenerationCoordinator.forgetChat(chat.id)
                        if(isCurrent)store.listChats(chat.projectId).firstOrNull() ?: store.newChat(chat.projectId)
                        else chat
                    }){replacement->
                        seenRevisions.remove(chat.id);observedTerminals.remove(chat.id);unsavedGenerations.remove(chat.id)
                        researchJobs.remove(chat.id)
                        pendingReviews.remove(chat.id)?.let{file->disk.execute{runCatching{importer.removeImage(file)}}}
                        SparkNavigationSession.dispatch(SparkNavigation.Event.Forget(SparkNavigation.Route(navigationModeChat,chat.id)))
                        getPreferences(MODE_PRIVATE).edit().remove("spark_read_"+chat.id).remove("spark_follow_"+chat.id).apply()
                        if(isCurrent){markActive(replacement);if(page=="chat"){closeDrawer(false);openChat();openHistory()}}
                    }
                }.show()
        }.show()
    }

    private fun openProjects(){
        if(localBusy()||active?.temporary==true)return
        val body=vbox()
        var sheet:Dialog?=null
        fun projectRow(id:String?,name:String,count:Int){
            val item=row().apply{minimumHeight=dp(52)}
            val choice=panelChoice(name,tr("Чаты: $count","Chats: $count"),historyScope()==id){
                sheet?.dismiss();selectProject(id)
            }
            item.addView(choice,lp(0,-2,1f))
            if(id!=null)item.addView(icon("more",tr("Настройки проекта «$name»","Settings for project “$name”"),tint=colors.muted){
                sheet?.dismiss();openProjectMenu(id)
            },lp(dp(48),dp(48)))
            body.addView(item,ww())
        }
        projectRow(null,tr("Обычные чаты","Chats"),chats.count{it.projectId==null})
        projects.sortedByDescending{it.updatedAt}.forEach{project->
            projectRow(project.id,project.name,chats.count{it.projectId==project.id})
        }
        // The sheet already scrolls as one list; the old inner ScrollView
        // captured gestures and introduced a fixed-height viewport in it.
        sheet=dialog().setTitle(tr("Проекты","Projects")).setView(body)
            .setPositiveButton(tr("Новый проект","New project")){_,_->createProject()}.show()
    }

    private fun selectProject(id:String?){
        if(id!=null&&projects.none{it.id==id})return
        if(page=="chat"&&active?.temporary!=true&&active?.projectId==id){drawerRefresh?.invoke();return}
        val chosen=chats.filter{it.projectId==id}.maxByOrNull{it.updatedAt}
        if(chosen!=null){
            val wasDrawer=drawer!=null
            browseChat(chosen,reuseChatHost=wasDrawer)
            if(wasDrawer&&active?.projectId==id&&drawer==null)openHistoryPanel(false)
        }else newChat(id,openHistoryAfter=drawer!=null)
    }

    private fun createProject(){
        if(localBusy())return
        inputDialog("Новый проект","","Название проекта",false){raw->
            val name=raw.trim()
            if(name.isBlank()||name.length>100){toast("Название от 1 до 100 символов");return@inputDialog}
            val wasDrawer=drawer!=null
            mutateProjectData(emptySet(),{
                val project=store.newProject(name)
                store.newChat(project.id)
            }){made->markActive(made);error="";stopNote="";contextNote="";usageNote="";openChat(reuseChatHost=wasDrawer);if(wasDrawer)openHistoryPanel(false)}
        }
    }

    private fun refreshProjectChrome(){
        if(page!="chat"){if(page=="work")drawerRefresh?.invoke();return}
        val wasDrawer=drawer!=null&&!filesDrawer
        val preserved=captureHistoryDrawer?.invoke()
        if(wasDrawer)closeDrawer(false)
        refreshGenerationChat(stick=false,preserveScroll=true)
        if(wasDrawer)openHistoryPanel(false,preserved)
    }

    private fun openProjectMenu(id:String){
        val project=projects.firstOrNull{it.id==id} ?:return
        val title=project.name
        val names=arrayOf(tr("Открыть проект","Open project"),tr("Переименовать","Rename"),tr("Описание","Description"),
            tr("Инструкции ИИ","AI instructions"),tr("Заметка проекта","Project note"),tr("Файлы · ","Files · ")+project.files.size,
            if(project.memoryEnabled)tr("Память проекта: включена · выключить","Project memory: on · turn off")else tr("Память проекта: выключена · включить","Project memory: off · turn on"),
            tr("Удалить проект","Delete project"))
        val detail=project.description.takeIf{it.isNotBlank()}?.let{it+"\n\n"}.orEmpty()+
            "Чаты: ${chats.count{it.projectId==id}}. Файлы и заметки хранятся на устройстве. В выбранный API отправляются только инструкции и включённая память этого проекта, контекст текущего чата и явно прикреплённые файлы."
        dialog().setTitle(title).setMessage(detail).setItems(names){_,i->
            when(i){
                0->selectProject(id)
                1->{
                    if(localBusy())return@setItems
                    inputDialog("Название проекта",project.name,"Название",false){raw->
                        val name=raw.trim()
                        if(name.isBlank()||name.length>100){toast("Название от 1 до 100 символов");return@inputDialog}
                        mutateProjectData(emptySet(),{store.saveProject(checkNotNull(store.getProject(id)).copy(name=name))}){
                            if(active?.projectId==id)refreshProjectChrome()
                        }
                    }
                }
                2->{
                    if(localBusy())return@setItems
                    inputDialog("Описание проекта",project.description,"Только локальная заметка",true){raw->
                        if(raw.length>1200){toast("До 1200 символов");return@inputDialog}
                        mutateProjectData(emptySet(),{store.saveProject(checkNotNull(store.getProject(id)).copy(description=raw.trim()))}){ }
                    }
                }
                3->{
                    if(localBusy())return@setItems
                    inputDialog("Инструкции ИИ для проекта",project.instructions,"Отправляются выбранному API для ответов этого проекта",true){raw->
                        if(raw.length>8000){toast("До 8000 символов");return@inputDialog}
                        mutateProjectData(chats.filter{it.projectId==id}.map{it.id}.toSet(),{
                            check(!projectRunning(id))
                            store.saveProject(checkNotNull(store.getProject(id)).copy(instructions=raw.trim()))
                        }){showContext()}
                    }
                }
                4->editScopedMemory(id)
                5->openProjectFiles(id)
                6->{
                    if(projectMutationBlocked(id))return@setItems
                    val guards=chats.filter{it.projectId==id}.map{it.id}.toSet()
                    mutateProjectData(guards,{
                        check(!projectRunning(id))
                        val latest=checkNotNull(store.getProject(id))
                        check(latest.memoryEnabled==project.memoryEnabled)
                        store.saveProject(latest.copy(memoryEnabled=!latest.memoryEnabled))
                    }){
                        if(active?.projectId==id)reloadScopedMemory(force=true)
                        toast(if(project.memoryEnabled)tr("Память проекта выключена","Project memory off")else tr("Память проекта включена","Project memory on"))
                    }
                }
                7->{
                    if(projectMutationBlocked(id))return@setItems
                    dialog().setTitle("Удалить проект?").setMessage("Чаты из «$title» останутся в разделе обычных чатов. Инструкции, память и список общих файлов проекта будут удалены; вложения, уже использованные в чатах, сохранятся.")
                        .setNegativeButton("Отмена",null).setPositiveButton("Удалить"){_,_->
                            mutateProjectData(chats.filter{it.projectId==id}.map{it.id}.toSet(),{
                                check(!projectRunning(id))
                                check(store.deleteProject(id));true
                            }){refreshProjectChrome()}
                        }.show()
                }
            }
        }.setNegativeButton("Закрыть",null).show()
    }

    private fun moveChat(chat:ChatThread){
        if(inFlight(chat.id))return
        val choices=listOf<String?>(null)+projects.map{it.id}
        dialog().setTitle("Переместить чат").setMessage("История останется. Новый проект определит память и инструкции следующих ответов.")
            .setSingleChoiceItems(choices.map(::projectLabel).toTypedArray(),choices.indexOf(chat.projectId)){d,i->
                d.dismiss()
                val target=choices[i]
                if(target==chat.projectId)return@setSingleChoiceItems
                mutateProjectData(setOf(chat.id),{checkNotNull(store.moveChatToProject(chat.id,target))}){moved->
                    if(active?.id==chat.id){markActive(moved);refreshProjectChrome()}
                }
            }.setNegativeButton("Отмена",null).show()
    }

    private fun editScopedMemory(projectId:String?){
        if(localBusy())return
        if(projectId!=null&&agentProfile?.projectId!=projectId&&projects.none{it.id==projectId})return
        val endpoint=settings.baseUrl
        if(projectId!=null&&agentProfile?.projectId==projectId){
            hideIme()
            startActivityForResult(AgentMemoryActivity.intent(this,endpoint,darkMode),AGENT_MEMORY_REQUEST)
            return
        }
        disk.execute{
            val result=runCatching{store.memoryFor(endpoint,projectId)}
            main{
                result.onFailure{toast("Не удалось прочитать память")}.onSuccess{value->
                    if(settings.baseUrl!=endpoint)return@onSuccess
                    inputDialog("Память · "+projectLabel(projectId),value,
                        "Заметка отправляется текущему API только при включённой памяти",true){raw->
                        if(raw.length>8000){toast("До 8000 символов");return@inputDialog}
                        if(settings.baseUrl!=endpoint){toast("API изменился. Открой заметку заново.");return@inputDialog}
                        mutateProjectData(chats.filter{it.projectId==projectId}.map{it.id}.toSet(),{
                            check(!projectRunning(projectId))
                            store.saveMemoryFor(endpoint,raw.trim(),projectId);true
                        }){
                            if(active?.projectId==projectId)reloadScopedMemory(force=true)
                            toast("Заметка сохранена")
                        }
                    }
                }
            }
        }
    }

    private fun editChatContextMemory(chatId:String){
        if(localBusy()||inFlight(chatId))return
        val chat=chats.firstOrNull{it.id==chatId&&!it.temporary}?:return
        val endpoint=settings.baseUrl
        disk.execute{
            val result=runCatching{store.chatContextMemoryFor(endpoint,chat.id)}
            main{
                if(settings.baseUrl!=endpoint||chats.none{it.id==chat.id})return@main
                result.onFailure{toast(tr("Не удалось прочитать заметку","Couldn't read the note"))}.onSuccess{expected->
                    inputDialog(tr("Память чата","Chat memory"),expected,
                        tr("Только этот чат. Пустое поле удаляет заметку.","Only this chat. Clear the field to remove the note."),
                        true,maxChars=8000){raw->
                        if(settings.baseUrl!=endpoint||inFlight(chat.id))return@inputDialog
                        mutateProjectData(setOf(chat.id),{
                            store.saveChatContextMemoryFor(endpoint,chat.id,expected,raw.trim())
                        }){saved->
                            if(active?.id==chat.id)reloadScopedMemory(force=true)
                            toast(if(saved)tr("Заметка сохранена","Note saved")else tr("Заметка изменилась. Открой её заново.","Note changed. Open it again."))
                        }
                    }
                }
            }
        }
    }

    private fun openProjectFiles(id:String){
        val project=projects.firstOrNull{it.id==id} ?:return
        val files=project.files
        val builder=dialog().setTitle(tr("Файлы","Files")+" · "+project.name).setMessage(
            if(files.isEmpty())tr("Общих файлов пока нет.","No shared files yet.")
            else tr("Файлы не отправляются автоматически.","Files aren't sent automatically."))
        if(files.isNotEmpty())builder.setItems(files.map{it.name}.toTypedArray()){_,i->projectFileMenu(id,files[i])}
        builder.setPositiveButton(tr("Добавить файл","Add file")){_,_->pickProjectFile(id)}.show()
    }

    private fun projectFileMenu(id:String,file:ChatAttachment){
        val inProject=active?.projectId==id
        val names=buildList{
            add(tr("Предпросмотр","Preview"))
            if(inProject)add(tr("Добавить в сообщение","Attach to message"))
            add(tr("Убрать из проекта","Remove from project"))
        }.toTypedArray()
        dialog().setTitle(file.name).setItems(names){_,i->
            when{
                i==0->previewAttachment(file,false,projectFileId=id)
                inProject&&i==1->if(!inFlight())previewAttachment(file,true,projectFileId=id)
                else->{
                    if(projectMutationBlocked(id))return@setItems
                    dialog().setTitle(tr("Убрать общий файл?","Remove shared file?"))
                        .setMessage(tr("Файл исчезнет из списка проекта. Уже добавленные в чат вложения останутся.","The file will be removed from the project. Existing chat attachments will remain."))
                        .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Убрать","Remove")){_,_->
                            mutateProjectData(chats.filter{it.projectId==id}.map{it.id}.toSet(),{
                                check(!projectRunning(id))
                                val project=checkNotNull(store.getProject(id))
                                store.saveProject(project.copy(files=project.files.filterNot{it.id==file.id}))
                            }){openProjectFiles(id)}
                        }.show()
                }
            }
        }.show()
    }

    private fun pickProjectFile(id:String){
        if(projectMutationBlocked(id))return
        val project=projects.firstOrNull{it.id==id} ?:return
        if(project.files.size>=20){toast("До 20 файлов в проекте");return}
        if(pendingChatImportId!=null||pendingProjectImportId!=null){toast("Выбор файла уже открыт");return}
        pendingProjectImportId=id
        val launchIntent=Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="*/*"}
        try{startActivityForResult(launchIntent,74)}
        catch(_:Exception){pendingProjectImportId=null;toast("Не нашла приложение для выбора файла")}
    }

    private fun importProjectFile(id:String,uri:android.net.Uri){
        if(active==null){pendingProjectResult=id to uri;return}
        if(projectMutationBlocked(id))return
        val project=projects.firstOrNull{it.id==id} ?:return
        if(project.files.size>=20){toast("До 20 файлов в проекте");return}
        val guards=chats.filter{it.projectId==id}.map{it.id}.associateWith(::revisionOf)
        importingProjects.add(id);updateSend()
        toast("Читаю файл…")
        disk.execute{
            var value:ChatAttachment?=null
            try{
                val imported=importer.importFile(uri,retainOriginal=true)
                value=imported
                check(GenerationCoordinator.mutateIfCurrent(guards){
                    check(!projectRunning(id))
                    val current=checkNotNull(store.getProject(id))
                    check(current.files.size<20)
                    val saved=store.saveProject(current.copy(files=current.files+imported))
                    check(saved.files.any{it.id==imported.id})
                })
                val loaded=store.listProjects()
                main{
                    importingProjects.remove(id);projects=loaded;updateSend()
                    if(active?.projectId==id&&page=="chat")openProjectFiles(id) else toast("Файл добавлен в проект")
                }
            }catch(e:Exception){
                value?.let{runCatching{store.removeImageIfUnreferenced(it)}}
                main{importingProjects.remove(id);updateSend();toast(if(e is AttachmentImportException)e.message ?: "Не удалось прочитать файл" else "Не удалось добавить файл в проект")}
            }
        }
    }

    private fun dialog()=SheetBuilder()
    private fun motionOn()=android.animation.ValueAnimator.areAnimatorsEnabled()
    private fun panelColors():Int=colors.surface
    private fun panelChoice(title:String,detail:String?=null,selected:Boolean=false,action:()->Unit):LinearLayout =
        row().apply{
            minimumHeight=dp(if(detail.isNullOrBlank())48 else 52);setPadding(dp(10),dp(7),dp(8),dp(7))
            val style=SparkAccent.current(this@MainActivity)
            val selectedInk=style.color(darkMode,colors.ink)
            background=SettingsChrome.selectionRipple(Color.TRANSPARENT,
                SettingsChrome.mix(colors.surface,colors.ink,.085f),dp(SettingsLayout.RADIUS_DP).toFloat(),darkMode)
            isFocusable=true;isSelected=selected;setOnClickListener{action()}
            if(Build.VERSION.SDK_INT>=30)stateDescription=if(selected)tr("Выбрано","Selected") else null
            contentDescription=listOfNotNull(title,detail).joinToString(". ")
            val names=vbox().apply{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS}
            names.addView(label(title,15f,colors.ink,face=if(selected)medium() else sans),ww())
            if(!detail.isNullOrBlank()){
                space(names,2);names.addView(label(detail,12.5f,colors.muted),ww())
            }
            addView(names,lp(0,-2,1f))
            addView(SettingsSelectionMark(this@MainActivity,selectedInk).apply{update(selected)},lp(dp(SettingsLayout.INDICATOR_DP),dp(SettingsLayout.INDICATOR_DP)))
        }
    private data class SheetAction(val text:String,val listener:((DialogInterface,Int)->Unit)?)
    private inner class SheetBuilder{
        private var title=""
        private var message=""
        private var contentView:View?=null
        private var labels:Array<String>?=null
        private var choice:Int?=null
        private var selectAction:((DialogInterface,Int)->Unit)?=null
        private var positive:SheetAction?=null
        private var negative:SheetAction?=null
        private var neutral:SheetAction?=null
        private var dismissAction:((DialogInterface)->Unit)?=null
        fun setTitle(value:String)=apply{title=value}
        fun setMessage(value:String)=apply{message=value}
        fun setView(value:View)=apply{contentView=value}
        fun setItems(values:Array<String>,action:(DialogInterface,Int)->Unit)=apply{labels=values;choice=null;selectAction=action}
        fun setSingleChoiceItems(values:Array<String>,selected:Int,action:(DialogInterface,Int)->Unit)=apply{
            labels=values;choice=selected;selectAction=action
        }
        fun setPositiveButton(text:String,action:((DialogInterface,Int)->Unit)?)=apply{positive=SheetAction(text,action)}
        fun setNegativeButton(text:String,action:((DialogInterface,Int)->Unit)?)=apply{negative=SheetAction(text,action)}
        fun setNeutralButton(text:String,action:((DialogInterface,Int)->Unit)?)=apply{neutral=SheetAction(text,action)}
        fun setOnDismissListener(action:(DialogInterface)->Unit)=apply{dismissAction=action}
        fun show():Dialog{
            val theme=if(darkMode)android.R.style.Theme_Material_Dialog_NoActionBar else android.R.style.Theme_Material_Light_Dialog_NoActionBar
            val dlg=Dialog(this@MainActivity,theme)
            val cap=SettingsLayout.heightCap(resources.displayMetrics.heightPixels)
            val sheet=object:LinearLayout(this@MainActivity){
                override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
                    val offered=View.MeasureSpec.getSize(heightMeasureSpec)
                    val height=if(View.MeasureSpec.getMode(heightMeasureSpec)==View.MeasureSpec.UNSPECIFIED)cap else minOf(cap,offered)
                    super.onMeasure(widthMeasureSpec,View.MeasureSpec.makeMeasureSpec(height.coerceAtLeast(1),View.MeasureSpec.AT_MOST))
                }
            }.apply{
                orientation=LinearLayout.VERTICAL
                background=GradientDrawable().apply{
                    setColor(panelColors());cornerRadius=dp(24).toFloat()
                }
                setPadding(dp(16),dp(8),dp(16),dp(10))
                isFocusableInTouchMode=true
                accessiblePane(title)
            }
            val top=row().apply{setPadding(dp(2),0,0,dp(2))}
            top.addView(label(title,20f,face=headingFace()).apply{
                accessibilityHeadingCompat();setPadding(0,dp(6),dp(6),dp(6))
            },lp(0,-2,1f))
            top.addView(icon("close",tr("Закрыть","Close"),tint=colors.muted){dlg.dismiss()},lp(dp(48),dp(48)))
            val body=vbox()
            body.addView(top,ww())
            if(message.isNotBlank()){
                body.addView(label(message,13.5f,colors.muted).apply{setPadding(dp(3),dp(3),dp(3),dp(9))},ww())
            }
            labels?.let{choices->
                choices.forEachIndexed{i,v->
                    body.addView(panelChoice(v,selected=i==choice){
                        val handler=selectAction
                        if(choice==null)dlg.dismiss()
                        handler?.invoke(dlg,i)
                    },ww())
                }
            }
            contentView?.let{view->
                // Existing custom scroll views keep identity (e.g. draft
                // previews), but use the current available window cap.
                body.addView(view,if(view is ScrollView)lp(-1,minOf(dp(360),(cap*.66f).toInt()).coerceAtLeast(1)) else ww())
            }
            val outer=ScrollView(this@MainActivity).apply{
                isFillViewport=false;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
                addView(body,ViewGroup.LayoutParams(-1,-2))
                descendantFocusability=ViewGroup.FOCUS_AFTER_DESCENDANTS
            }
            sheet.addView(outer,lp(-1,0,1f))
            if(positive!=null||negative!=null||neutral!=null){
                space(sheet,6)
                fun sheetButton(text:String,primary:Boolean=false,action:()->Unit)=button(text,primary,action).apply{
                    background=tap(if(primary)colors.ink else Color.TRANSPARENT,10)
                }
                neutral?.let{a->
                    sheet.addView(sheetButton(a.text){dlg.dismiss();a.listener?.invoke(dlg,DialogInterface.BUTTON_NEUTRAL)},ww())
                }
                val cancel=negative?.let{a->sheetButton(a.text){dlg.dismiss();a.listener?.invoke(dlg,DialogInterface.BUTTON_NEGATIVE)}}
                val accept=positive?.let{a->sheetButton(a.text,true){a.listener?.invoke(dlg,DialogInterface.BUTTON_POSITIVE);dlg.dismiss()}}
                if(cancel!=null&&accept!=null){
                    val gap=View(this@MainActivity).apply{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
                    val buttons=object:LinearLayout(this@MainActivity){
                        override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
                            fun textWidth(view:TextView)=kotlin.math.ceil(view.paint.measureText(view.text.toString()).toDouble()).toInt()+
                                view.compoundPaddingLeft+view.compoundPaddingRight
                            val stacked=View.MeasureSpec.getMode(widthMeasureSpec)!=View.MeasureSpec.UNSPECIFIED&&
                                SettingsLayout.stackFooter(View.MeasureSpec.getSize(widthMeasureSpec),textWidth(cancel),textWidth(accept),dp(8))
                            val next=if(stacked)VERTICAL else HORIZONTAL
                            if(orientation!=next){
                                orientation=next
                                cancel.layoutParams=if(stacked)ww()else lp(0,-2,1f)
                                accept.layoutParams=if(stacked)ww()else lp(0,-2,1f)
                                gap.layoutParams=if(stacked)lp(1,dp(4))else lp(dp(8),1)
                            }
                            super.onMeasure(widthMeasureSpec,heightMeasureSpec)
                        }
                    }.apply{
                        orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
                        addView(cancel,lp(0,-2,1f));addView(gap,lp(dp(8),1));addView(accept,lp(0,-2,1f))
                    }
                    sheet.addView(buttons,ww())
                }else (accept?:cancel)?.let{sheet.addView(it,ww())}
            }
            dlg.setContentView(sheet)
            dlg.setCancelable(true);dlg.setCanceledOnTouchOutside(true)
            dismissAction?.let{d->dlg.setOnDismissListener{d(it)}}
            dlg.window?.apply{
                setBackgroundDrawableResource(android.R.color.transparent)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.44f);setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
                setWindowAnimations(0)
            }
            dlg.show()
            dlg.window?.setLayout(SettingsLayout.width(resources.displayMetrics.widthPixels,resources.displayMetrics.density),-2)
            sheet.requestFocus()
            if(motionOn()){
                sheet.translationY=dp(14).toFloat();sheet.alpha=.85f
                sheet.animate().translationY(0f).alpha(1f).setDuration(160).start()
            }
            return dlg
        }
    }
    private fun View.accessiblePane(title:String){if(Build.VERSION.SDK_INT>=28)accessibilityPaneTitle=title}

    private fun inputDialog(title:String,value:String,hint:String,multi:Boolean,maxChars:Int?=null,onSave:(String)->Unit) {
        val holder=vbox().apply{setPadding(dp(2),dp(4),dp(2),0)}
        val field=edit(value,hint,multi)
        holder.addView(field,ww())
        if(maxChars!=null){
            // Existing imported text isn't silently truncated. Only constrain
            // new edits and make the limit visible before Save.
            field.filters=field.filters+android.text.InputFilter.LengthFilter(maxChars)
            val count=label("${field.text.length} / $maxChars",12f,colors.muted).apply{gravity=Gravity.END;setPadding(0,dp(5),dp(2),0)}
            holder.addView(count,ww());watch(field){count.text="${it.length} / $maxChars"}
        }
        val editor=dialog().setTitle(title).setView(holder)
            .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Сохранить","Save")){_,_->onSave(field.text.toString())}.show()
        field.requestFocus();field.setSelection(field.text.length)
        field.post{
            if(editor.isShowing&&field.hasFocus())
                (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(field,InputMethodManager.SHOW_IMPLICIT)
        }
    }
    private fun settingsOption(kind:String,title:String,detail:String,enabled:Boolean):LinearLayout{
        val option=row().apply{
            minimumHeight=dp(SettingsLayout.ROW_DP)
            setPaddingRelative(dp(SettingsLayout.ROW_INSET_DP),dp(6),dp(SettingsLayout.ROW_INSET_DP),dp(6))
            background=SettingsChrome.selectionRipple(Color.TRANSPARENT,colors.soft,
                dp(SparkDesignTokens.Shape.CONTROL_RADIUS_DP).toFloat(),darkMode)
            isFocusable=true;isEnabled=enabled
            contentDescription=listOf(title,detail).filter(String::isNotBlank).joinToString(". ")
        }
        option.addView(decorative(kind).apply{visualScale=.98f},lp(dp(SettingsLayout.ICON_SLOT_DP),dp(SettingsLayout.ICON_SLOT_DP)))
        hspace(option,SettingsLayout.ROW_ICON_GAP_DP)
        val name=vbox().apply{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS}
        name.addView(label(title,15f,if(enabled)colors.ink else colors.muted,medium()).apply{
            setLineSpacing(0f,SparkDesignTokens.Type.UI_LINE_MULTIPLIER)
        },ww())
        if(detail.isNotBlank()){
            space(name,2)
            name.addView(label(detail,12.5f,colors.muted).apply{setLineSpacing(0f,SparkDesignTokens.Type.UI_LINE_MULTIPLIER)},ww())
        }
        option.addView(name,lp(0,-2,1f))
        return option
    }
    /** Use one subtle inset rule between settings, not across the whole page
     * or trailing at the bottom of every group. */
    private fun appendSetting(parent:LinearLayout,option:LinearLayout){
        if(parent.childCount>0&&parent.getChildAt(parent.childCount-1).tag===settingsOptionTag){
            parent.addView(View(this).apply{
                setBackgroundColor(SettingsChrome.mix(colors.bg,colors.ink,.095f))
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },lp(-1,dp(1)).apply{marginStart=dp(SettingsLayout.ROW_TEXT_INSET_DP);marginEnd=dp(SettingsLayout.ROW_INSET_DP)})
        }
        option.tag=settingsOptionTag
        parent.addView(option,ww())
    }
    private val settingsOptionTag=Any()
    private fun setting(parent:LinearLayout,kind:String,title:String,detail:String,enabled:Boolean=true,action:()->Unit){
        val option=settingsOption(kind,title,detail,enabled)
        if(enabled)option.setOnClickListener{
            if(localBusy())return@setOnClickListener
            action()
        }
        val arrow=if(enabled)decorative("chevron").apply{visualScale=.82f}
            else View(this).apply{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
        option.addView(arrow,lp(dp(24),dp(24)).apply{marginStart=dp(4)})
        appendSetting(parent,option)
    }
    private fun settingSwitch(parent:LinearLayout,kind:String,title:String,detail:String,checked:Boolean,
                              enabled:Boolean=true,onChanged:(Boolean)->Unit){
        val option=settingsOption(kind,title,detail,enabled)
        val control=android.widget.Switch(this).apply{
            minimumHeight=dp(SettingsLayout.TAP_DP);minHeight=dp(SettingsLayout.TAP_DP);minWidth=dp(52)
            isChecked=checked;isEnabled=enabled
        }
        SettingsChrome.switchTints(control,colors.bg,colors.ink,colors.accent)
        SettingsChrome.switchRow(option,control,option.contentDescription.toString())
        control.setOnCheckedChangeListener{_,value->
            SettingsChrome.announceSwitchChange(option)
            onChanged(value)
        }
        option.addView(control,lp(-2,dp(SettingsLayout.TAP_DP)).apply{marginStart=dp(6)})
        appendSetting(parent,option)
    }
    private fun section(parent:LinearLayout,title:String):LinearLayout{
        space(parent,if(parent.childCount==0)SettingsLayout.SECTION_GAP_DP else SettingsLayout.SECTION_SPACING_DP)
        parent.addView(label(title,13f,colors.muted,medium()).apply{
            setPaddingRelative(dp(SettingsLayout.ROW_INSET_DP),0,dp(SettingsLayout.ROW_INSET_DP),dp(5))
            accessibilityHeadingCompat()
        },ww())
        // Settings is a single page surface, with whitespace and section
        // headings rather than a rounded container around each group.
        return vbox().also{parent.addView(it,ww())}
    }
    private var settingsScroll:ScrollView?=null
    private var settingsTabIndex=0
    private var settingsTabsLoaded=false
    private val settingsTabOffsets=IntArray(3)
    private var settingsGenerationNotice:LinearLayout?=null
    private fun refreshSettingsGenerationNotice(){
        settingsGenerationNotice?.visibility=if(generationActive())View.VISIBLE else View.GONE
    }
    private fun screenBody(root:LinearLayout):Pair<ScrollView,LinearLayout>{
        val scroll=ScrollView(this).apply{overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS}
        val gutter=if(resources.configuration.screenWidthDp<320)12 else SettingsLayout.PAGE_DP
        val form=vbox().apply{setPadding(dp(gutter),dp(2),dp(gutter),dp(18))}
        scroll.addView(form,ViewGroup.LayoutParams(-1,-2));root.addView(scroll,lp(-1,0,1f))
        return Pair(scroll,form)
    }
    private fun mascotVariantTitle(value:SparkMascotVariant)=when(value){
        SparkMascotVariant.CLASSIC->tr("Классический Spark","Classic Spark")
        SparkMascotVariant.ANIME_C->tr("Аниме · C","Anime · C")
    }
    private fun mascotSettingDetail():String{
        val selected=SparkMascotPreferences.current(this)
        return if(selected==SparkMascotVariant.ANIME_C&&SparkAlternateMascotArtwork.load(this)==null)
            tr("Классический · изображение недоступно","Classic · artwork unavailable")
        else mascotVariantTitle(selected)
    }
    private fun chooseMascot(){
        val owner=settingsScroll
        val current=SparkMascotPreferences.current(this)
        val body=vbox()
        val previews=SparkMascotVariant.entries.associateWith{variant->
            SparkMascotView(this,variant=variant,fullBody=true).apply{
                setDarkMode(darkMode);setReducedMotion(true);setDecorative(true)
            }
        }
        val alternateAvailable=previews.getValue(SparkMascotVariant.ANIME_C).isAlternateArtwork
        val effective=if(alternateAvailable)current else SparkMascotVariant.CLASSIC
        var chooser:Dialog?=null
        for(variant in SparkMascotVariant.entries){
            val alternate=variant==SparkMascotVariant.ANIME_C
            val available=!alternate||alternateAvailable
            val detail=when{
                !available->tr("Изображение недоступно","Artwork unavailable")
                alternate->tr("В профиле — в полный рост, в панели — портрет","Full figure on Agent home, portrait in the bar")
                else->tr("Прежний маскот","Original mascot")
            }
            val row=panelChoice(mascotVariantTitle(variant),detail,selected=variant==effective){
                if(available&&page=="settings"&&settingsScroll===owner&&!destroyed&&!isFinishing){
                    if(SparkMascotPreferences.save(this,variant)){
                        chooser?.dismiss();openSettings()
                    }else toast(tr("Не удалось сохранить маскот","Could not save mascot"))
                }
            }
            row.isEnabled=available;row.isClickable=available;row.isFocusable=true
            if(available){
                val preview=previews.getValue(variant)
                row.addView(preview,0,lp(dp(76),dp(if(alternate)174 else 76)).apply{marginEnd=dp(10)})
            }
            body.addView(row,ww())
        }
        chooser=dialog().setTitle(tr("Маскот агента","Agent mascot"))
            .setMessage(tr("Только внешний вид. Выбор сохраняется на устройстве.","Appearance only. Your choice is saved on this device."))
            .setView(body).show()
    }
    private fun openSettings(){
        if(localBusy())return
        if(!settingsTabsLoaded){settingsTabIndex=getPreferences(MODE_PRIVATE).getInt("spark_settings_tab",0).coerceIn(0,2);settingsTabsLoaded=true}
        if(page=="settings")settingsTabOffsets[settingsTabIndex]=settingsScroll?.scrollY?:0
        if(page=="work"){settingsReturnWork=true;leaveWorkHost()}else if(page=="chat")rememberChatViewport()
        hideIme();page="settings"
        val root=base()
        header(root,tr("Настройки","Settings"),back=true,left={returnFromSettings()})
        val tabs=row().apply{setPaddingRelative(dp(16),dp(1),dp(16),dp(6))}
        val tabsHost=HorizontalScrollView(this).apply{
            isFillViewport=true;isHorizontalScrollBarEnabled=false;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(tabs,FrameLayout.LayoutParams(-2,-2))
        }
        root.addView(tabsHost,ww())
        val (scroll,form)=screenBody(root)
        settingsScroll=scroll
        val generationNotice=vbox().apply{
            addView(buttonLink(tr("Ответы в фоне · Вернуться к ответу","Background replies · Return to chat")){returnToGeneration()},ww())
        }
        settingsGenerationNotice=generationNotice
        form.addView(generationNotice,ww())
        refreshSettingsGenerationNotice()
        val modelGroup=vbox();val visualGroup=vbox();val behaviorGroup=vbox()
        val groups=listOf(modelGroup,visualGroup,behaviorGroup)
        groups.forEach{form.addView(it,ww())}
        val tabLabels=listOf(tr("Модель","Model"),tr("Оформление","Appearance"),tr("Поведение","Behavior"))
        val tabViews=ArrayList<TextView>()
        // Measure the bold localized labels so changing selection never shifts
        // the adjacent tabs. The existing scroller keeps large text reachable.
        val tabPaint=label("",14f,face=medium()).paint
        val tabMin=SettingsLayout.tabMinWidth(tabLabels.maxOf{tabPaint.measureText(it)},dp(SettingsLayout.TAP_DP),
            dp(SettingsLayout.TAB_HORIZONTAL_PAD_DP))
        fun renderTabs(){
            groups.forEachIndexed{i,group->group.visibility=if(i==settingsTabIndex)View.VISIBLE else View.GONE}
            tabViews.forEachIndexed{i,view->
                val selected=i==settingsTabIndex
                view.isSelected=selected;view.typeface=if(selected)medium()else sans
                view.setTextColor(if(selected)colors.ink else colors.muted)
                if(Build.VERSION.SDK_INT>=30)view.stateDescription=if(selected)tr("Выбрано","Selected")else null
            }
            val selectedIndex=settingsTabIndex
            tabsHost.post{
                if(page=="settings"&&settingsScroll===scroll&&settingsTabIndex==selectedIndex){
                    val view=tabViews[selectedIndex]
                    view.requestRectangleOnScreen(android.graphics.Rect(0,0,view.width,view.height),true)
                }
            }
        }
        tabLabels.forEachIndexed{i,name->
            val tab=label(name,14f,colors.muted).apply{
                minHeight=dp(SettingsLayout.TAP_DP);minWidth=tabMin;gravity=Gravity.CENTER;isSingleLine=true
                setPaddingRelative(dp(SettingsLayout.TAB_HORIZONTAL_PAD_DP),dp(6),dp(SettingsLayout.TAB_HORIZONTAL_PAD_DP),dp(6))
                isFocusable=true
                background=SettingsChrome.selectionRipple(Color.TRANSPARENT,colors.soft,dp(SettingsLayout.RADIUS_DP).toFloat(),darkMode)
                setOnClickListener{
                    if(settingsTabIndex!=i){
                        settingsTabOffsets[settingsTabIndex]=scroll.scrollY;settingsTabIndex=i
                        getPreferences(MODE_PRIVATE).edit().putInt("spark_settings_tab",i).apply()
                        renderTabs();scroll.post{if(page=="settings"&&settingsScroll===scroll&&settingsTabIndex==i)scroll.scrollTo(0,settingsTabOffsets[i])}
                    }
                }
            }
            tabViews.add(tab)
            tabs.addView(tab,lp(-2,-2,1f).apply{if(i>0)marginStart=dp(SettingsLayout.TAB_GAP_DP)})
        }
        val connect=section(modelGroup,tr("Подключение","Connection"))
        val host=try{URI(settings.baseUrl).host.orEmpty()}catch(_:Exception){""}
        setting(connect,"globe",tr("Провайдер ИИ","AI provider"),ModelProvider.display(settings.baseUrl)){chooseModelProvider()}
        setting(connect,"key",tr("API и ключ","API and key"),
            if(key.isBlank())tr("Нет подключения","Not connected") else host.ifBlank{tr("Подключено","Connected")}){openConnection()}
        setting(connect,"image",tr("Генерация изображений","Image generation"),when{
            imageSettingsUnreadable->tr("Настройки недоступны","Settings unavailable")
            imageSettings.enabled&&imageSettings.hasKey->imageSettings.model.label+" · Tooken Club"
            else->tr("Выключена","Off")
        }){openImageSettings()}
        setting(connect,"globe",tr("Сервис интернет-поиска","Web search provider"),settings.webSearchProvider.label+tr(" · без ключа"," · no key required")){
            chooseSearchProvider()
        }
        connect.addView(label(tr("Поиск и Deep Research: обычно план + ответ модели. Платного резервного поиска нет.","Search and Deep Research: typically a plan + model answer. No paid fallback search."),12f,colors.muted).apply{
            setPaddingRelative(dp(SettingsLayout.ROW_TEXT_INSET_DP),0,dp(SettingsLayout.ROW_INSET_DP),dp(8))
        },ww())
        val model=section(modelGroup,tr("Генерация","Generation"))
        setting(model,"model",tr("Модель","Model"),settings.model.ifBlank{tr("Не выбрана","Not selected")}){chooseModel()}
        setting(model,"reasoning",tr("Уровень рассуждений","Reasoning level"),effortLabel(settings.reasoning)){chooseEffort()}
        val supportsTemperature=ReasoningProfiles.supportsTemperature(settings.baseUrl,settings.model,settings.reasoning)
        setting(model,"temperature",tr("Температура","Temperature"),if(supportsTemperature)settings.temperature?.toString()?:tr("По умолчанию","Default") else tr("Не поддерживается выбранной моделью","Not supported by the selected model"),enabled=supportsTemperature){
            val before=settings
            SparkSettingsControls.showTemperature(activity=this,current=before.temperature,uiTypeface=sans,darkMode=darkMode,onSave={temp->
                if(settings.baseUrl!=before.baseUrl||settings.model!=before.model||
                    !ReasoningProfiles.supportsTemperature(settings.baseUrl,settings.model,settings.reasoning)){
                    toast(tr("Модель или режим изменились. Открой температуру заново.","Model or mode changed. Reopen temperature."))
                }else if(temp==null||temp.isFinite()&&temp in 0.0..2.0){
                    changeSettings(settings.copy(temperature=temp))
                }
            })
        }
        setting(model,"system_prompt",tr("Системная инструкция","System instructions"),if(settings.systemPrompt.isBlank())tr("Не задана","Not set") else tr("Добавляется к запросам","Included in requests")){
            inputDialog(tr("Системная инструкция","System instructions"),settings.systemPrompt,tr("Пусто: инструкция не отправляется","Empty: no instruction is sent"),true,maxChars=8000){
                if(it.length>8000)toast(tr("До 8000 символов","Up to 8,000 characters"))else changeSettings(settings.copy(systemPrompt=it.trim()))
            }
        }
        model.addView(label(tr("Калькулятор локальный; при вызове моделью до двух дополнительных запросов API.","Local calculator; up to two additional model requests when used by the model."),12f,colors.muted).apply{
            setPaddingRelative(dp(SettingsLayout.ROW_TEXT_INSET_DP),0,dp(SettingsLayout.ROW_INSET_DP),dp(8))
        },ww())
        setting(model,"arena",tr("Арена моделей","Model arena"),tr("Сравнить ответы 2–3 моделей","Compare answers from 2–3 models")){
            if(providerSwitchBusy())return@setting
            hideIme();startActivity(Intent(this,ArenaActivity::class.java))
        }
        addApiDiagnostics(modelGroup)
        val behavior=section(behaviorGroup,tr("Поведение ИИ","AI behavior"))
        val profile=BehaviorPreferences.load(this)
        setting(behavior,"behavior",tr("Стиль ответов","Response style"),behaviorSummary(profile)){openBehaviorPreferences()}
        val aesthetics=section(visualGroup,tr("Интерфейс","Interface"))
        val appearance=SparkVisualStyle.current(this)
        setting(aesthetics,"spark",tr("Стиль интерфейса","Interface style"),appearance.title(this)){
            val values=SparkAppearance.entries
            dialog().setTitle(tr("Стиль интерфейса","Interface style"))
                .setSingleChoiceItems(values.map{it.title(this)}.toTypedArray(),values.indexOf(appearance)){d,i->
                    d.dismiss()
                    if(SparkVisualStyle.save(this,values[i])){
                        paintSystem()
                        openSettings()
                    }else toast(tr("Не удалось сохранить стиль","Could not save interface style"))
                }.show()
        }
        setting(aesthetics,"spark",tr("Маскот агента","Agent mascot"),mascotSettingDetail()){chooseMascot()}
        settingSwitch(aesthetics,"history",tr("Навигация без кнопок","Gesture navigation"),
            tr("Чат и Агент: свайп по верхней или нижней полосе. Вниз сверху — история, вверх снизу — файлы. Касание открывает меню. Временный чат сохраняет обычные кнопки.",
                "Chat and Agent: swipe on the top or bottom lane. Down from the top opens history; up from the bottom opens files. Tap for the menu. Temporary chats keep ordinary buttons."),
            gestureNavigationPreferred()){enabled->
            if(!saveGestureNavigation(enabled))toast(tr("Не удалось сохранить режим","Could not save navigation mode"))
            openSettings()
        }
        val language=SparkLocale.current(this)
        setting(aesthetics,"globe",tr("Язык интерфейса","Interface language"),SparkLocale.title(this,language)){
            val values=SparkLanguage.entries
            dialog().setTitle(tr("Язык интерфейса","Interface language"))
                .setSingleChoiceItems(values.map{SparkLocale.title(this,it)}.toTypedArray(),values.indexOf(language)){d,i->
                    d.dismiss()
                    if(SparkLocale.save(this,values[i]))openSettings()
                    else toast(tr("Не удалось сохранить язык","Could not save interface language"))
                }.show()
        }
        setting(aesthetics,"theme",tr("Тема","Theme"),when(settings.theme){"dark"->tr("Тёмная","Dark");"light"->tr("Светлая","Light");else->tr("Как в системе","System")}){
            dialog().setTitle(tr("Тема","Theme")).setSingleChoiceItems(arrayOf(tr("Как в системе","System"),tr("Светлая","Light"),tr("Тёмная","Dark")),
                listOf("system","light","dark").indexOf(settings.theme)){d,i->
                d.dismiss();changeSettings(settings.copy(theme=listOf("system","light","dark")[i]))
            }.show()
        }
        val accent=SparkAccent.current(this)
        setting(aesthetics,"accent",tr("Цвет акцента","Accent color"),accent.localizedLabel(this)){
            SparkSettingsControls.showAccent(activity=this,current=accent,uiTypeface=sans,darkMode=darkMode,onSave={value->
                if(SparkAccent.save(this,value)){
                    paintSystem()
                    if(page=="settings")openSettings()
                }else toast(tr("Не удалось сохранить цвет акцента","Could not save accent color"))
            })
        }
        val plainReading=tr("Обычный · Golos Text","Standard · Golos Text")
        val bookReading=tr("Книжный · Source Serif 4","Book · Source Serif 4")
        setting(aesthetics,"text",tr("Шрифт ответов","Response font"),if(fontStyle()=="book")bookReading else plainReading){
            dialog().setTitle(tr("Шрифт ответов","Response font")).setSingleChoiceItems(
                arrayOf(plainReading,bookReading),if(fontStyle()=="book")1 else 0){d,i->
                d.dismiss();getPreferences(MODE_PRIVATE).edit().putString("answer_font",if(i==1)"book" else "sans").apply();openSettings()
            }.show()
        }
        setting(aesthetics,"size",tr("Размер ответов","Response text size"),"${fontSize()} sp"){
            AnswerSizePreview.show(activity=this,currentSize=fontSize(),answerTypeface=answerFont(),uiTypeface=sans,darkMode=darkMode,onSave={size->
                getPreferences(MODE_PRIVATE).edit().putInt("answer_size",size).apply()
                if(page=="settings")openSettings()
            })
        }
        val experiments=section(visualGroup,tr("Эксперименты · Beta","Experiments · Beta"))
        val smoothEnabled=ReplyRevealPreferences.enabled(this)
        settingSwitch(experiments,"text",tr("Плавный вывод ответов","Smooth reply reveal"),
            tr("Чат и Агент · плавно показывает крупные порции текста","Chat and Agent · gently reveals large text chunks"),smoothEnabled){enabled->
            ReplyRevealPreferences.setEnabled(this,enabled)
            openSettings()
        }
        if(smoothEnabled){
            val speed=ReplyRevealPreferences.speed(this)
            fun speedLabel(value:ReplyRevealSpeed)=when(value){
                ReplyRevealSpeed.SLOW->tr("Медленно","Slow")
                ReplyRevealSpeed.NORMAL->tr("Умеренно","Balanced")
                ReplyRevealSpeed.FAST->tr("Быстро","Fast")
            }
            setting(experiments,"speed",tr("Скорость показа текста","Reveal speed"),speedLabel(speed)){
                val speeds=ReplyRevealSpeed.entries
                dialog().setTitle(tr("Скорость показа, не работы модели","Display speed, not model speed"))
                    .setSingleChoiceItems(speeds.map(::speedLabel).toTypedArray(),speeds.indexOf(speed)){d,i->
                        d.dismiss();ReplyRevealPreferences.setSpeed(this,speeds[i]);openSettings()
                    }.show()
            }
        }
        val context=section(behaviorGroup,tr("Контекст и память","Context and memory"))
        settingSwitch(context,"compression",tr("Память чатов","Chat memory"),
            tr("Сохранённые заметки и резюме сообщений","Saved notes and message summaries"),
            checked=settings.memoryEnabled,enabled=!projectBusy&&!connectionBusy){
            changeSettings(settings.copy(memoryEnabled=it))
        }
        val knownContext=modelBudget(settings)
        val contextDetail=if(knownContext==null) tr("${SettingsControlScale.grouped(settings.contextTokens)} ток. · лимит модели неизвестен","${SettingsControlScale.grouped(settings.contextTokens)} tokens · model limit unknown")
            else tr("${SettingsControlScale.grouped(settings.contextTokens)} ток. · доступно ${SettingsControlScale.grouped(budget(settings))}","${SettingsControlScale.grouped(settings.contextTokens)} tokens · ${SettingsControlScale.grouped(budget(settings))} available")
        setting(context,"context_budget",tr("Бюджет контекста","Context budget"),contextDetail){
            val before=settings
            SparkSettingsControls.showContextBudget(activity=this,current=before.contextTokens,
                modelLimit=modelBudget(before),uiTypeface=sans,darkMode=darkMode,onSave={n->
                if(settings.baseUrl!=before.baseUrl||settings.model!=before.model){
                    toast(tr("Модель изменилась. Открой бюджет заново.","Model changed. Reopen the context budget."))
                }else if(n !in ContextBuilder.MIN_BUDGET..ContextBuilder.MAX_BUDGET){
                    toast(tr("Укажи число от 1024 до 1 000 000","Enter a number from 1,024 to 1,000,000"))
                }else{
                    fun saveBudget(){
                        contextNote=""
                        val currentLimit=modelBudget(settings)
                        if(currentLimit!=null&&n>currentLimit)toast(tr("Для этой модели действует доступный лимит $currentLimit ток.","This model has an available limit of $currentLimit tokens."))
                        changeSettings(settings.copy(contextTokens=n))
                    }
                    if(n>settings.contextTokens&&modelBudget(settings)==null){
                        dialog().setTitle(tr("Лимит модели неизвестен","Model limit is unknown"))
                            .setMessage(tr("Это потолок приложения, а не гарантия API. Если модель не принимает такой объём, запрос может быть отклонён. Установить $n токенов?","This is the app limit, not an API guarantee. The model may reject this request. Set $n tokens?"))
                            .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Установить","Set")){_,_->saveBudget()}.show()
                    }else saveBudget()
                }
            })
        }
        setting(context,"memory",tr("Память профиля","Profile memory"),tr("Факты, включение и управление","Facts, opt-in and management")){
            startActivityForResult(ProfileMemoryActivity.intent(this,settings.baseUrl,darkMode),ProfileMemoryActivity.REQUEST_CODE)
        }
        val currentMemoryChat=active
        if(currentMemoryChat!=null&&!currentMemoryChat.temporary){
            if(!isAgentChat())setting(context,"note",tr("Заметка чата","Chat memory note"),tr("Только этот чат","This conversation only")){
                editChatContextMemory(currentMemoryChat.id)
            }
            setting(context,"memory",when{
                isAgentChat()->tr("Память Agent","Agent memory")
                currentMemoryChat.projectId!=null->tr("Память проекта","Project memory")
                else->tr("Общие заметки","Shared notes")
            },when{
                isAgentChat()->tr("Личные заметки Agent","Agent's local notes")
                currentMemoryChat.projectId!=null->projectLabel(currentMemoryChat.projectId)
                else->tr("Ранее сохранённые заметки обычных чатов","Legacy notes for ordinary chats")
            }){editScopedMemory(currentMemoryChat.projectId)}
        }
        val notifications=section(behaviorGroup,tr("Работа в фоне","Background activity"))
        setting(notifications,"notification",tr("Уведомления о генерации","Generation notifications"),
            if(generationNotificationsEnabled()) tr("Ход работы","Progress") else tr("Отключены в системе","Disabled in Android")) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply{
                    putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,packageName)
                })
            } catch(_:Exception){toast(tr("Открой настройки уведомлений Spark в Android","Open Spark notifications in Android settings"))}
        }
        space(form,12)
        form.addView(label(tr("История хранится на этом устройстве. Текст запроса передаётся выбранному API.","History stays on this device. Your request is sent to the selected API."),12f,colors.muted)
            .apply{setPadding(dp(7),0,dp(7),0)},ww())
        renderTabs()
        val currentTab=settingsTabIndex
        scroll.post{if(page=="settings"&&settingsScroll===scroll&&settingsTabIndex==currentTab)scroll.scrollTo(0,settingsTabOffsets[currentTab])}
    }
    private fun addApiDiagnostics(parent:LinearLayout){
        val box=section(parent,tr("Диагностика API","API diagnostics"))
        val recording=SparkApiDiagnostics.isRecording
        val pending=DiagnosticExport.pending!=null
        val title=when{recording->tr("Идёт запись","Recording");pending->tr("Журнал готов к сохранению","Log ready to save");else->tr("Запись выключена","Recording off")}
        box.addView(label(title,15f,face=medium()).apply{setPadding(dp(10),dp(10),dp(10),dp(3))},ww())
        val detail=if(recording)tr("Записей: ${SparkApiDiagnostics.count}","Records: ${SparkApiDiagnostics.count}") else
            tr("Время до первого текста, формат и части ответа, токены (если их сообщает API), время инструментов и категории ошибок. Без ключей, текстов и файлов.",
                "Time to first text, delivery format and chunks, token usage when provided, tool timing and error categories. No keys, message text or files.")
        box.addView(label(detail,13f,colors.muted).apply{setPadding(dp(10),0,dp(10),dp(6))},ww())
        if(!recording&&!pending){
            box.addView(buttonLink(tr("Начать запись","Start recording")){
                if(SparkApiDiagnostics.start())openSettings() else toast(tr("Запись уже идёт","Recording is already running"))
            },ww())
            box.addView(label(tr("До 512 записей в памяти до выхода. Экспорт вручную, ничего не отправляется автоматически.",
                "Up to 512 records in memory until exit. Export is manual; nothing is sent automatically."),12f,colors.muted).apply{setPadding(dp(10),0,dp(10),dp(8))},ww())
        }else{
            box.addView(buttonLink(if(recording)tr("Остановить и сохранить JSON","Stop and save JSON")else tr("Сохранить JSON","Save JSON")){
                if(recording){
                    DiagnosticExport.pending=SparkApiDiagnostics.stopSnapshot()
                    if(DiagnosticExport.pending==null){toast(tr("Не удалось подготовить журнал","Could not prepare log"));openSettings();return@buttonLink}
                }
                openSettings();beginDiagnosticExport()
            },ww())
            box.addView(buttonLink(tr("Удалить запись без сохранения","Discard log")){
                dialog().setTitle(tr("Удалить временный журнал?","Discard temporary log?"))
                    .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Удалить","Discard")){_,_->
                        SparkApiDiagnostics.discard();DiagnosticExport.pending=null;openSettings()
                    }.show()
            },ww())
        }
        val crashArmed=SparkCrashReceipt.isArmed
        box.addView(label(tr("Отчёт о вылете","Crash receipt"),15f,face=medium()).apply{setPadding(dp(10),dp(10),dp(10),dp(3))},ww())
        box.addView(label(tr("Отчёт о необработанном исключении Java. Только версия и названия методов, без текста сообщений или ключей. Включение на один запуск; экспорт вручную. При завершении процесса Android отчёт может отсутствовать.",
            "A receipt for an uncaught Java exception, if captured. Only version and method names, no message text or keys. Opt in for this run; manual export. Android process termination may leave no receipt."),12f,colors.muted).apply{setPadding(dp(10),0,dp(10),dp(6))},ww())
        box.addView(buttonLink(if(crashArmed)tr("Выключить запись вылета","Disable crash receipt")else tr("Включить запись вылета","Enable crash receipt")){
            if(crashArmed){SparkCrashReceipt.disarm();openSettings()}
            else if(SparkCrashReceipt.arm(this))openSettings()
            else toast(tr("Не удалось включить запись","Could not enable crash receipt"))
        },ww())
        val crash=SparkCrashReceipt.read(this)
        val version=crash?.let(CrashReceiptPolicy::version)
        if(version!=null){
            val current=SparkCrashReceipt.currentVersion(this)
            val older=current!=null&&current!=version
            val saved=tr("Последний отчёт: Monolith ${version.name} (${version.code})","Last receipt: Monolith ${version.name} (${version.code})")
            box.addView(label(saved+if(older)tr(" · другая версия приложения"," · different app version")else "",13f,colors.muted)
                .apply{setPadding(dp(10),0,dp(10),dp(6))},ww())
            box.addView(buttonLink(tr("Сохранить отчёт о вылете","Save crash receipt")){
                if(DiagnosticExport.inFlight){toast(tr("Дождись завершения сохранения","Wait for the current export"));return@buttonLink}
                DiagnosticExport.crashPending=SparkCrashReceipt.read(this)
                if(DiagnosticExport.crashPending==null)toast(tr("Отчёт недоступен","Receipt unavailable"))
                else beginDiagnosticExport(crash=true)
            },ww())
            box.addView(buttonLink(tr("Копировать отчёт о вылете","Copy crash receipt")){
                val receipt=SparkCrashReceipt.read(this)
                if(receipt==null)toast(tr("Отчёт недоступен","Receipt unavailable"))
                else try{copyText(receipt)}catch(_:Exception){toast(tr("Не удалось скопировать отчёт","Could not copy receipt"))}
            },ww())
            box.addView(buttonLink(tr("Удалить отчёт о вылете","Delete crash receipt")){
                if(!SparkCrashReceipt.remove(this))toast(tr("Не удалось удалить отчёт","Could not delete receipt"))
                openSettings()
            },ww())
        }else box.addView(label(tr("Сохранённого отчёта пока нет.","No saved receipt yet."),13f,colors.muted)
            .apply{setPadding(dp(10),0,dp(10),dp(6))},ww())
    }
    private fun beginDiagnosticExport(crash:Boolean=false){
        val snapshot=if(crash)DiagnosticExport.crashPending else DiagnosticExport.pending
        if(snapshot==null||DiagnosticExport.inFlight)return
        DiagnosticExport.inFlight=true
        val stamp=java.text.SimpleDateFormat("yyyyMMdd-HHmmss",java.util.Locale.ROOT).format(java.util.Date())
        try{startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
            addCategory(Intent.CATEGORY_OPENABLE);type="application/json"
            putExtra(Intent.EXTRA_TITLE,if(crash)"Spark-crash-$stamp.json" else "Spark-diagnostics-$stamp.json")
        },if(crash)CRASH_EXPORT_REQUEST else DIAGNOSTIC_EXPORT_REQUEST)}catch(_:Exception){
            DiagnosticExport.inFlight=false
            if(crash)DiagnosticExport.crashPending=null
            toast(tr("Не удалось открыть сохранение","Could not open Save"))
        }
    }
    private fun finishDiagnosticExport(resultCode:Int,data:Intent?,crash:Boolean=false){
        val snapshot=if(crash)DiagnosticExport.crashPending else DiagnosticExport.pending
        val uri=data?.data
        if(resultCode!=RESULT_OK||snapshot==null||uri?.scheme!="content"){
            if(crash)DiagnosticExport.crashPending=null
            DiagnosticExport.inFlight=false;if(page=="settings")openSettings();return
        }
        disk.execute{
            val saved=runCatching{ExportStaging.writeVerifiedBytes(snapshot.toByteArray(Charsets.UTF_8),
                openDestination={contentResolver.openOutputStream(uri,"wt")},readDestination={contentResolver.openInputStream(uri)})}.isSuccess
            if(crash)DiagnosticExport.crashPending=null
            else if(saved&&DiagnosticExport.pending===snapshot)DiagnosticExport.pending=null
            DiagnosticExport.inFlight=false
            main{toast(if(saved)tr("Диагностический JSON сохранён","Diagnostic JSON saved")else if(crash)
                tr("Запись не подтверждена; отчёт остался в приложении","Save could not be verified; receipt remains in the app")else
                tr("Запись не подтверждена; журнал остался в памяти","Save could not be verified; log remains in memory"));if(page=="settings")openSettings()}
        }
    }

    private fun behaviorToneLabel(tone:BehaviorTone)=when(tone){
        BehaviorTone.DEFAULT -> tr("По умолчанию","Default")
        BehaviorTone.PROFESSIONAL -> tr("Профессиональный","Professional")
        BehaviorTone.FRIENDLY -> tr("Дружелюбный","Friendly")
        BehaviorTone.EFFICIENT -> tr("Эффективный","Efficient")
    }
    private fun behaviorLevelLabel(level:BehaviorLevel)=when(level){
        BehaviorLevel.LESS -> tr("Меньше","Less")
        BehaviorLevel.DEFAULT -> tr("По умолчанию","Default")
        BehaviorLevel.MORE -> tr("Больше","More")
    }
    private fun behaviorSummary(profile:BehaviorProfile):String {
        val changed=listOf(profile.friendliness,profile.enthusiasm,profile.structure,profile.emoji)
            .count{it!=BehaviorLevel.DEFAULT}
        return behaviorToneLabel(profile.tone)+if(changed>0)tr(" · настроены параметры: $changed"," · adjusted settings: $changed") else ""
    }

    private fun openBehaviorPreferences(){
        if(localBusy())return
        var edited=BehaviorPreferences.load(this)
        val body=vbox().apply{setPadding(0,dp(2),0,dp(6))}
        val refreshers=ArrayList<()->Unit>()
        fun refresh(){refreshers.forEach{it()}}
        val stacked=resources.configuration.screenWidthDp<320||resources.configuration.fontScale>1.25f
        fun segment(text:String,selected:()->Boolean,description:String,action:()->Unit):TextView {
            val view=label(text,13f).apply{
                gravity=Gravity.CENTER;minHeight=dp(48);setPadding(dp(6),dp(5),dp(6),dp(5))
                isFocusable=true
            }
            refreshers.add{
                val checked=selected()
                view.setTextColor(if(checked)SparkAccent.color(this@MainActivity,darkMode,colors.ink) else colors.muted)
                view.typeface=if(checked)medium() else sans
                view.background=tap(if(checked)SparkAccent.surface(this@MainActivity,darkMode,colors.surface) else Color.TRANSPARENT,12)
                view.isSelected=checked
                view.contentDescription=description+if(checked)tr(". Выбрано",". Selected") else ""
            }
            view.setOnClickListener{action();refresh()}
            return view
        }
        fun heading(text:String){
            body.addView(label(text,13f,face=medium()).apply{
                setPadding(dp(3),dp(7),dp(3),dp(4));accessibilityHeadingCompat()
            },ww())
        }
        heading(tr("Тон","Tone"))
        val tones=vbox()
        val toneOptions=listOf(BehaviorTone.DEFAULT,BehaviorTone.PROFESSIONAL,BehaviorTone.FRIENDLY,BehaviorTone.EFFICIENT)
        toneOptions.chunked(if(stacked)1 else 2).forEachIndexed{i,pair->
            if(i>0)space(tones,3)
            val options=row()
            pair.forEachIndexed{j,tone->
                if(j>0)hspace(options,3)
                val name=behaviorToneLabel(tone)
                options.addView(segment(name,{edited.tone==tone},tr("Тон: $name","Tone: $name")){edited=edited.copy(tone=tone)},lp(0,-2,1f))
            }
            tones.addView(options,ww())
        }
        body.addView(tones,ww())
        fun levels(title:String,current:()->BehaviorLevel,update:(BehaviorLevel)->Unit){
            heading(title)
            val group=vbox()
            listOf(BehaviorLevel.LESS,BehaviorLevel.DEFAULT,BehaviorLevel.MORE).chunked(if(stacked)1 else 3).forEachIndexed{idx,values->
                if(idx>0)space(group,3)
                val options=row()
                values.forEachIndexed{i,level->
                    if(i>0)hspace(options,3)
                    val name=behaviorLevelLabel(level)
                    options.addView(segment(name,{current()==level},"$title: $name"){update(level)},lp(0,-2,1f))
                }
                group.addView(options,ww())
            }
            body.addView(group,ww())
        }
        levels(tr("Дружелюбие","Friendliness"),{edited.friendliness}){edited=edited.copy(friendliness=it)}
        levels(tr("Энтузиазм","Enthusiasm"),{edited.enthusiasm}){edited=edited.copy(enthusiasm=it)}
        levels(tr("Заголовки и списки","Headings and lists"),{edited.structure}){edited=edited.copy(structure=it)}
        levels(tr("Эмодзи","Emoji"),{edited.emoji}){edited=edited.copy(emoji=it)}
        val reset=buttonLink(tr("Сбросить настройки стиля","Reset response style")){edited=BehaviorProfile();refresh()}
        refreshers.add{reset.visibility=if(edited==BehaviorProfile())View.GONE else View.VISIBLE}
        body.addView(reset,ww());refresh()
        dialog().setTitle(tr("Поведение ИИ","AI behavior"))
            .setMessage(tr("Стиль будущих ответов. Значения по умолчанию не добавляют инструкций.","Style of future replies. Default values add no instructions."))
            .setView(body).setNegativeButton(tr("Отмена","Cancel"),null)
            .setPositiveButton(tr("Сохранить","Save")){_,_->
                try{
                    BehaviorPreferences.save(this,edited)
                    contextNote="";usageNote=""
                    if(page=="settings")openSettings()
                }catch(_:Exception){toast(tr("Не удалось сохранить стиль ответов","Could not save response style"))}
            }.show()
    }

    /** A provider picker is not a request and cannot upload history. The
     * existing per-chat endpoint consent is required on the next paid send. */
    private fun providerSwitchBusy():Boolean {
        if(!connectionBusy)return false
        toast(tr("Дождись сохранения подключения","Wait for the connection to be saved"));return true
    }
    /** Disk writes can partially succeed (e.g. encrypted key saved, settings
     * readback failed). Never leave an old UI key active against new disk state. */
    private fun recoverConnectionAfterSaveFailure(){
        val recovered=runCatching{val current=store.settings();current to store.apiKeyFor(current.baseUrl)}.getOrNull()
        main {
            recovered?.let{settings=it.first}
            key=recovered?.second.orEmpty();models=TookenCatalog.models(settings.baseUrl);catalogFromPreset=models.isNotEmpty()
            modelBusy=false;connectionBusy=false;contextNote="";usageNote="";reloadScopedMemory(force=true)
            if(page=="connection")openConnection() else if(page=="settings")openSettings()
            toast(tr("Не удалось подтвердить сохранение. Проверь подключение.","Could not confirm the save. Check the connection."))
        }
    }
    private fun chooseModelProvider(){
        if(connectionBusy||modelBusy){toast(tr("Дождись проверки подключения","Wait for the connection check"));return}
        val providers=ModelProvider.entries
        val labels=providers.map{it.label}+tr("Другой API…","Other API…")
        val current=providers.indexOf(ModelProvider.forEndpoint(settings.baseUrl)).let{if(it<0)providers.size else it}
        dialog().setTitle(tr("Провайдер ИИ","AI provider"))
            .setSingleChoiceItems(labels.toTypedArray(),current){d,i->
                d.dismiss()
                if(i==providers.size)openConnection() else selectModelProvider(providers[i])
            }.setNegativeButton(tr("Отмена","Cancel"),null).show()
    }
    private fun selectModelProvider(provider:ModelProvider){
        if(connectionBusy||modelBusy||credentialMutationBlocked())return
        val old=settings
        if(old.baseUrl.trimEnd('/')==provider.baseUrl){if(key.isBlank())openConnection();return}
        connectionBusy=true
        disk.execute {
            try {
                // The old connection remains untouched if persistence fails.
                val saved=store.settings()
                require(saved.baseUrl.trimEnd('/')==old.baseUrl.trimEnd('/')){"Connection changed"}
                val next=store.connectionSettingsFor(provider.baseUrl)
                val selected=next.copy(reasoning=storedEffort(next.baseUrl,next.model,next.reasoning))
                val secret=store.apiKeyFor(provider.baseUrl)
                store.saveSettings(selected)
                main {
                    settings=selected;key=secret;models=TookenCatalog.models(selected.baseUrl);catalogFromPreset=models.isNotEmpty()
                    connectionBusy=false;contextNote="";usageNote="";reloadScopedMemory(force=true)
                    if(page=="settings"||page=="connection"){
                        if(secret.isBlank())openConnection() else openSettings()
                    }
                    if(secret.isNotBlank())refreshModels(null)
                    toast(tr("Провайдер: ","Provider: ")+provider.label)
                }
            }catch(_:Exception){recoverConnectionAfterSaveFailure()}
        }
    }

    private fun openImageSettings(){
        if(imageSettingsSaving)return
        if(imageSettingsUnreadable){
            toast(tr("Не удалось прочитать настройки изображений. Чат не затронут.","Couldn't read image settings. Chat is unaffected."))
            return
        }
        val original=imageSettings
        var model=original.model
        val form=vbox().apply{setPaddingRelative(dp(20),dp(8),dp(20),dp(10))}
        form.addView(label(tr("Tooken получает только описание новой картинки. Чат, его ключ и вложения не передаются. Генерация может расходовать баланс Tooken.",
            "Tooken receives only the new image brief, not chat history, chat keys or attachments. Generation may use your Tooken balance."),
            14f,colors.muted),ww())
        space(form,10)
        val enabled=android.widget.Switch(this).apply{
            text=tr("Разрешить генерацию","Enable generation");typeface=sans;isChecked=original.enabled
            minHeight=dp(48);setTextColor(colors.ink)
        }
        SettingsChrome.switchTints(enabled,colors.bg,colors.ink,colors.accent)
        form.addView(enabled,ww())
        val modelRow=label(model.label,15f,colors.ink,medium()).apply{
            minHeight=dp(48);gravity=Gravity.CENTER_VERTICAL;background=tap()
            contentDescription=tr("Модель изображений: ","Image model: ")+model.label
            setOnClickListener {
                val choices=SparkImageModel.entries
                dialog().setTitle(tr("Модель изображений","Image model"))
                    .setSingleChoiceItems(choices.map{it.label}.toTypedArray(),choices.indexOf(model)){d,i->
                        model=choices[i];text=model.label
                        contentDescription=tr("Модель изображений: ","Image model: ")+model.label
                        d.dismiss()
                    }.setNegativeButton(tr("Отмена","Cancel"),null).show()
            }
        }
        form.addView(modelRow,ww())
        val keyInput=edit("",if(original.hasKey)tr("Ключ сохранён","Key stored") else tr("Отдельный ключ Tooken","Separate Tooken key"),
            type=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).apply{
            isSaveEnabled=false;importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
            imeOptions=imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        form.addView(keyInput,ww());space(form,7)
        val status=label(tr("Подключение не проверяется платным запросом при сохранении.",
            "Saving does not send a paid test request."),12f,colors.muted)
        form.addView(status,ww())
        var shown:Dialog?=null
        space(form,10)
        form.addView(button(tr("Сохранить","Save"),true){
            val replacement=keyInput.text.toString().trim().ifBlank{null}
            if(replacement!=null&&!TookenImageClient.validKey(replacement)){
                status.text=tr("Введи ключ Tooken без пробелов.","Enter a Tooken key without spaces.")
                return@button
            }
            if(enabled.isChecked&&!original.hasKey&&replacement==null){
                status.text=tr("Для генерации нужен отдельный ключ Tooken.","Image generation needs a separate Tooken key.")
                return@button
            }
            val on=enabled.isChecked
            keyInput.text.clear();shown?.dismiss();saveImageSettings(on,model,replacement)
        },ww())
        if(original.hasKey)form.addView(buttonLink(tr("Удалить ключ","Remove key")){
            dialog().setTitle(tr("Удалить ключ генератора?","Remove the image key?"))
                .setMessage(tr("Изображения в чатах и настройки провайдера чата останутся.",
                    "Images in history and the chat provider settings are kept."))
                .setNegativeButton(tr("Отмена","Cancel"),null)
                .setPositiveButton(tr("Удалить","Remove")){_,_->
                    keyInput.text.clear();shown?.dismiss();saveImageSettings(false,model,"")
                }.show()
        },ww())
        val scroll=ScrollView(this).apply{addView(form,ViewGroup.LayoutParams(-1,-2))}
        shown=dialog().setTitle(tr("Генерация изображений","Image generation")).setView(scroll)
            .setNegativeButton(tr("Отмена","Cancel"),null).show()
    }

    private fun saveImageSettings(enabled:Boolean,model:SparkImageModel,replacement:String?){
        if(imageSettingsSaving)return
        imageSettingsSaving=true
        disk.execute{
            val result=runCatching{store.saveImageSettings(enabled,model,replacement);store.imageSettings()}
            val actual=result.getOrNull()?:runCatching{store.imageSettings()}.getOrNull()
            main{
                imageSettingsSaving=false
                imageSettings=actual?:SparkImageSettings()
                imageSettingsUnreadable=actual==null
                if(page=="settings"&&!isFinishing&&!isDestroyed)openSettings()
                toast(if(result.isSuccess)tr("Генератор настроен","Image settings saved")
                    else tr("Не удалось сохранить настройки изображений","Could not save image settings"))
            }
        }
    }

    private fun openConnection(){
        if(localBusy())return
        hideIme();page="connection"
        val root=base()
        header(root,tr("API и ключ","API and key"),back=true,left={openSettings()})
        val (_,form)=screenBody(root)
        form.addView(label(ModelProvider.display(settings.baseUrl),16f,colors.ink,medium()),ww())
        form.addView(label(tr("Укажи провайдера и проверь доступные модели.","Enter your provider and check available models."),13f,colors.muted),ww())
        space(form,14)
        val url=edit(settings.baseUrl,tr("Адрес API","API URL"),type=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        form.addView(label(tr("Адрес API","API URL"),13f,colors.muted,medium()),ww());space(form,4)
        form.addView(url,ww());space(form,12)
        form.addView(label(tr("Ключ доступа","Access key"),13f,colors.muted,medium()),ww());space(form,4)
        val keyInput=edit("",if(key.isBlank()) tr("API-ключ","API key") else tr("API-ключ сохранён","API key saved"),
            type=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).apply {
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled=false
            imeOptions=imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            transformationMethod=android.text.method.PasswordTransformationMethod.getInstance()
        }
        val keyRow=row(); keyRow.addView(keyInput,lp(0,-2,1f));hspace(keyRow,4)
        var shown=false
        val reveal=buttonLink(tr("Показать","Show")){
            shown=!shown
            keyInput.transformationMethod=if(shown) null else android.text.method.PasswordTransformationMethod.getInstance()
            keyInput.setSelection(keyInput.text.length)
            (keyRow.getChildAt(2) as? TextView)?.text=if(shown)tr("Скрыть","Hide") else tr("Показать","Show")
        }
        keyRow.addView(reveal,lp(-2,-2))
        form.addView(keyRow,ww());space(form,7)
        val status=label(if(key.isBlank()) tr("Ключ будет храниться на устройстве.","The key will be stored on this device.") else tr("Оставь поле пустым, чтобы использовать сохранённый ключ.","Leave this field empty to use the saved key."),13f,colors.muted)
        val check=button(tr("Проверить и получить модели","Check and fetch models"),true) {
            if(modelBusy||connectionBusy){toast(tr("Проверка уже идёт","Check already running"));return@button}
            val base=validateBase(url.text.toString())
            if(base==null){status.text=tr("Укажи корректный HTTPS-адрес API без параметров.","Enter a valid HTTPS API URL without parameters.");return@button}
            val entered=keyInput.text.toString().trim()
            val secret=entered.ifBlank{if(base==settings.baseUrl.trimEnd('/')) key else ""}
            if(secret.isBlank() || secret.any(Char::isWhitespace)){
                status.text=tr("Введи API-ключ для этого адреса, без пробелов.","Enter an API key for this URL without spaces.");return@button
            }
            hideIme()
            if(base!=settings.baseUrl.trimEnd('/')&&entered.isNotBlank()) {
                dialog().setTitle(tr("Проверить другой API?","Check another API?"))
                    .setMessage(tr("Ключ будет передан только по адресу ","The key will only be sent to ")+URI(base).host+".")
                    .setNegativeButton(tr("Отмена","Cancel"),null)
                    .setPositiveButton(tr("Проверить","Check")){_,_->checkConnection(base,secret,status)}.show()
            } else checkConnection(base,secret,status)
        }
        form.addView(check,ww());space(form,7);form.addView(status,ww())
        if(key.isNotBlank()) form.addView(buttonLink(tr("Удалить сохранённый ключ","Delete saved key")){
            dialog().setTitle(tr("Удалить ключ с устройства?","Delete the key from this device?")).setMessage(tr("История чатов останется.","Chat history will remain."))
                .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Удалить","Delete")){_,_->
                    if(modelBusy||connectionBusy){toast(tr("Дождись проверки","Wait for the connection check"));return@setPositiveButton}
                    if(credentialMutationBlocked())return@setPositiveButton
                    val oldBase=settings.baseUrl;connectionBusy=true
                    disk.execute {
                        try { store.saveApiKeyFor(oldBase,""); main{connectionBusy=false;if(settings.baseUrl==oldBase){key="";models=TookenCatalog.models(oldBase);catalogFromPreset=models.isNotEmpty();if(page=="connection")openConnection()}} }
                        catch (_:Exception) {recoverConnectionAfterSaveFailure()}
                    }
                }.show()
        },lp(-2,-2))
    }

    private fun validateBase(value:String):String? = try {
        val trimmed=value.trim().trimEnd('/')
        val uri=URI(trimmed)
        if(uri.scheme!="https"||uri.host.isNullOrBlank()||uri.userInfo!=null||uri.query!=null||uri.fragment!=null) null else trimmed
    } catch(_:Exception){null}
    private fun checkConnection(base:String,secret:String,status:TextView) {
        if(modelBusy||connectionBusy)return
        val providerChanged=base!=settings.baseUrl.trimEnd('/')||secret!=key
        if(!providerChanged){
            status.text=tr("Проверяю подключение…","Checking connection…")
            refreshModels{status.text=it}
            return
        }
        if(credentialMutationBlocked())return
        modelBusy=true; connectionBusy=true; status.text=tr("Проверяю подключение…","Checking connection…")
        val old=settings
        net.execute {
            try {
                val list=ApiClient.listModels(ApiConfig(base,secret))
                main{
                    // A chat/Work/Arena could have started while model discovery was in
                    // flight. Never change its stored credentials on a stale preflight.
                    if(credentialMutationBlocked()){
                        modelBusy=false;connectionBusy=false;status.text=tr("Подключение используется. Ключ не изменён.","Connection is in use. Key not changed.")
                        return@main
                    }
                    disk.execute {
                        try {
                            require(store.settings().baseUrl.trimEnd('/')==old.baseUrl.trimEnd('/')){"Connection changed"}
                            val target=store.connectionSettingsFor(base)
                            val preferred=target.model.takeIf{candidate->list.any{it.id==candidate}}
                                ?:ModelProvider.forEndpoint(base)?.defaultModel?.takeIf{candidate->list.any{it.id==candidate}}
                                ?:list.firstOrNull()?.id.orEmpty().ifBlank{target.model}
                            val updated=target.copy(model=preferred,reasoning=storedEffort(base,preferred,if(preferred==target.model)target.reasoning else ""))
                            store.saveApiKeyFor(base,secret)
                            store.saveSettings(updated)
                            main{
                                key=secret;models=list;catalogFromPreset=false;settings=updated;modelBusy=false;connectionBusy=false;contextNote="";usageNote=""
                                reloadScopedMemory(force=true)
                                if(page=="connection")openConnection()
                                toast(if(list.isEmpty()) tr("Ключ сохранён, список моделей пуст","Key saved, model list is empty") else tr("Доступно моделей: ","Available models: ")+list.size)
                            }
                        } catch(_:Exception){recoverConnectionAfterSaveFailure()}
                    }
                }
            } catch(e:Exception) {main{modelBusy=false;connectionBusy=false;status.text=apiError(e)}}
        }
    }
    private fun changeSettings(value:ChatSettings,rerender:Boolean=true) {
        if(value.baseUrl!=settings.baseUrl&&generationActive()){toast(tr("Сначала дождись всех ответов в чатах","Wait for active chat replies first"));return}
        if(projectBusy){toast(tr("Сохраняю изменения","Saving changes"));return}
        if(connectionBusy){toast(tr("Дождись проверки подключения","Wait for the connection check"));return}
        if(value.model!=settings.model||value.baseUrl!=settings.baseUrl||value.contextTokens!=settings.contextTokens){
            contextNote="";usageNote=""
        }
        settings=value
        disk.execute {
            try {store.saveSettings(value)} catch (_:Exception){main{toast(tr("Не удалось сохранить настройки","Could not save settings"))}}
        }
        paintSystem()
        if(rerender && page=="settings")openSettings()
        else {refreshEffortChip();if(page=="chat")showContext()}
    }
    private fun refreshModels(report:((String)->Unit)?) {
        if(key.isBlank()) { report?.invoke(tr("Сначала подключи ключ.","Connect your API key first."));return }
        if(modelBusy){report?.invoke(tr("Список уже загружается…","List is already loading…"));return}
        modelBusy=true
        val config=ApiConfig(settings.baseUrl,key)
        net.execute {
            try {
                val list=ApiClient.listModels(config)
                main {
                    modelBusy=false
                    if(settings.baseUrl==config.baseUrl&&key==config.apiKey){
                        models=list;catalogFromPreset=false
                        if(page=="chat")showContext()
                    }
                    report?.invoke(if(list.isEmpty())tr("Модели не найдены","No models found") else tr("Найдено: ","Found: ")+list.size)
                }
            } catch(e:Exception){main{modelBusy=false;report?.invoke(apiError(e))}}
        }
    }
    private fun chooseModel() {
        val origin=page
        val owner=active?.id
        val scope=settings.baseUrl
        val body=vbox().apply { setPadding(0,dp(3),0,0) }
        val search=edit("",tr("Поиск по названию или ID","Search by name or ID"))
        val searchRow=row().apply{background=card(colors.soft,14);setPadding(dp(6),0,dp(3),0)}
        search.background=null
        searchRow.addView(decorative("search"),lp(dp(30),dp(40)))
        searchRow.addView(search,lp(0,-2,1f))
        val clear=icon("close",tr("Очистить поиск модели","Clear model search"),tint=colors.muted){search.setText("");search.requestFocus()}.apply{visibility=View.GONE}
        searchRow.addView(clear,lp(dp(48),dp(48)))
        body.addView(searchRow,ww());space(body,4)
        val statusRow=row()
        val status=label("",12f,colors.muted).apply{setPadding(dp(4),0,dp(5),0)}
        statusRow.addView(status,lp(0,-2,1f))
        body.addView(statusRow,ww())
        var displayedDialog:Dialog?=null
        var loadMessage:String?=null
        val sc=ScrollView(this)
        val list=vbox();sc.addView(list,ViewGroup.LayoutParams(-1,-2))
        body.addView(sc,lp(-1,dp(52)))
        fun validScope()=page==origin&&settings.baseUrl==scope&&!connectionBusy&&
            (origin=="settings"||(origin=="chat"&&owner!=null&&active?.id==owner&&!inFlight(owner)))
        fun select(id:String){
            displayedDialog?.dismiss()
            if(!validScope()){toast(tr("Подключение изменилось. Открой список моделей заново.","Connection changed. Reopen the model list."));return}
            if(id!=settings.model)setModel(id)
        }
        fun fill() {
            val rememberedY=sc.scrollY
            list.removeAllViews()
            val query=search.text.toString().trim()
            clear.visibility=if(search.text.isNotEmpty())View.VISIBLE else View.GONE
            val filtered=models.filter{it.id.contains(query,true)||it.name.contains(query,true)}
                .let{found->if(query.isBlank())found.sortedByDescending{it.id==settings.model} else found}
            status.text=loadMessage?:when{modelBusy->tr("Загружаю модели…","Loading models…");catalogFromPreset->tr("Каталог Tooken · не проверен через API","Tooken catalog · not API-verified");query.isBlank()->tr("${models.size} моделей","${models.size} models");else->tr("Найдено: ${filtered.size}","Found: ${filtered.size}")}
            val missingCurrent=settings.model.takeIf{it.isNotBlank()&&models.none{m->m.id==it}&&(query.isBlank()||it.contains(query,true))}
            missingCurrent?.let{id->list.addView(panelChoice(id,tr("Текущая · нет в полученном списке","Current · not in the received list"),true){select(id)},ww())}
            if(filtered.isEmpty()) list.addView(label(if(modelBusy)tr("Загружаю…","Loading…") else tr("Нет подходящих моделей","No matching models"),15f,colors.muted).apply{setPadding(0,dp(12),0,0)},ww())
            filtered.take(100).forEach{
                list.addView(panelChoice(it.name.ifBlank{it.id},it.id.takeIf{_ -> it.name.isNotBlank()&&it.name!=it.id},it.id==settings.model){
                    select(it.id)
                },ww())
            }
            if(filtered.size>100)list.addView(label(tr("Уточни поиск, чтобы увидеть остальные модели.","Narrow your search to see other models."),12f,colors.muted),ww())
            val desired=dp(54*(filtered.size.coerceAtMost(7)+if(missingCurrent!=null)1 else 0).coerceAtLeast(1))
            val cap=(SettingsLayout.heightCap(resources.displayMetrics.heightPixels)*.60f).toInt().coerceAtLeast(dp(48))
            sc.layoutParams=sc.layoutParams.apply{height=minOf(desired,cap)}
            sc.post{if(displayedDialog?.isShowing==true)sc.scrollTo(0,rememberedY)}
        }
        statusRow.addView(buttonLink(tr("Обновить","Refresh")){
            loadMessage=tr("Проверяю…","Checking…");fill();refreshModels{loadMessage=it;fill()}
        },lp(-2,-2))
        displayedDialog=dialog().setTitle(tr("Выбрать модель","Select model")).setView(body)
            .setNeutralButton(tr("Ввести ID","Enter ID")){_,_->
                if(!validScope()){toast("Подключение изменилось. Открой список заново.");return@setNeutralButton}
                inputDialog(tr("ID модели","Model ID"),settings.model,tr("Например: model-id","For example: model-id"),false,maxChars=200){
                    val id=it.trim()
                    if(id.isBlank()||id.length>200||id.any{c->c.isISOControl()})toast(tr("Нужен корректный идентификатор","Enter a valid identifier"))
                    else if(validScope()&&id!=settings.model)setModel(id)
                }
            }.show()
        watch(search){sc.scrollTo(0,0);fill()};fill()
    }
    private fun modelInfo(model:String=settings.model):ModelInfo?=models.firstOrNull { it.id==model }
    private fun effortLabel(value:String)=SparkLocale.reasoningLabel(this,value,ReasoningProfiles.label(value))
    private fun prefScope(prefix:String,base:String,model:String)=
        prefix+base.trimEnd('/')+"|"+model
    private fun storedEffort(base:String,model:String,fallback:String=""):String=
        getPreferences(MODE_PRIVATE).getString(prefScope("chosen-effort:",base,model),fallback).orEmpty()
    private fun isExperimental(base:String,model:String):Boolean=
        getPreferences(MODE_PRIVATE).getBoolean(prefScope("experimental-effort:",base,model),false)
    private fun setModel(model:String){
        if(connectionBusy){toast("Обновляется подключение");return}
        if(localBusy())return
        val s=settings
        if(s.model.isNotBlank())getPreferences(MODE_PRIVATE).edit()
            .putString(prefScope("chosen-effort:",s.baseUrl,s.model),s.reasoning).apply()
        changeSettings(s.copy(model=model,reasoning=storedEffort(s.baseUrl,model,
            if(model==s.model)s.reasoning else "")))
    }
    private fun setEffort(value:String){
        if(connectionBusy){toast("Дождись проверки подключения");return}
        val s=settings
        getPreferences(MODE_PRIVATE).edit()
            .putString(prefScope("chosen-effort:",s.baseUrl,s.model),value).apply()
        changeSettings(s.copy(reasoning=value))
    }
    private fun effortChoices(s:ChatSettings,experiment:Boolean=isExperimental(s.baseUrl,s.model)):List<ReasoningChoice> =
        ReasoningProfiles.choices(s.baseUrl,modelInfo(s.model)?:ModelInfo(s.model),experiment)
    private fun chooseEffort(quick:Boolean=false){
        val s=settings
        if(s.model.isBlank()){toast(tr("Сначала выбери модель","Select a model first"));return}
        val activeExperiment=isExperimental(s.baseUrl,s.model)
        val experimentalAvailable=effortChoices(s,true).any{it.source==ReasoningSource.EXPERIMENTAL}
        fun presentQuick(experiment:Boolean){
            if(settings.baseUrl!=s.baseUrl||settings.model!=s.model){toast(tr("Модель изменилась. Открой уровень заново.","Model changed. Reopen reasoning settings."));return}
            val choices=effortChoices(s,experiment)
            val more: (()->Unit)?=if(!experiment&&experimentalAvailable)({presentQuick(true)}) else null
            SparkSettingsControls.showQuickReasoning(activity=this,current=if(s.reasoning=="default")"" else s.reasoning,
                choices=choices,uiTypeface=sans,darkMode=darkMode,
                moreLabel=if(more!=null)tr("Другие уровни","Other levels") else null,onMore=more,onSelect={value->
                    if(settings.baseUrl!=s.baseUrl||settings.model!=s.model||connectionBusy||projectBusy){
                        toast(tr("Настройка изменилась. Открой уровень заново.","Setting changed. Reopen reasoning settings."));return@showQuickReasoning
                    }
                    val chosen=effortChoices(settings,experiment).firstOrNull{it.id==value}
                    if(chosen==null){toast(tr("Уровень больше не доступен для выбранной модели","Level is no longer available for the selected model"));return@showQuickReasoning}
                    // The shared picker has already asked for explicit consent
                    // before an experimental selection. Merely viewing extra
                    // options does not opt a normal level into experiments.
                    getPreferences(MODE_PRIVATE).edit().putBoolean(prefScope("experimental-effort:",s.baseUrl,s.model),
                        activeExperiment||chosen.source==ReasoningSource.EXPERIMENTAL).apply()
                    setEffort(value)
                })
        }
        if(quick){presentQuick(activeExperiment);return}
        fun present(experiment:Boolean,selection:String){
            if(settings.baseUrl!=s.baseUrl||settings.model!=s.model){toast(tr("Модель изменилась. Открой уровень заново.","Model changed. Reopen reasoning settings."));return}
            val choices=effortChoices(s,experiment)
            // Preserve a stale imported ID until the user actually chooses an
            // offered level. Opening the sheet must never reset it to Auto.
            val chosen=if(selection=="default")"" else selection
            val rows=choices.map{option->
                val info=when(option.source){
                    ReasoningSource.DEFAULT -> tr("Не отправлять параметр","Omit parameter")
                    ReasoningSource.DECLARED -> tr("Заявлено API","Declared by API")
                    ReasoningSource.PROFILE -> tr("По документации модели, зависит от API","From model documentation; depends on API")
                    ReasoningSource.EXPERIMENTAL -> tr("Экспериментально: API может отклонить","Experimental: API may reject")
                }
                val display=if(option.id.isBlank())effortLabel(option.id) else effortLabel(option.id)+" · "+option.id
                SparkSettingsControls.ReasoningRow(option.id,display,info)
            }
            val experimentAction:((String)->Unit)?=if(!experimentalAvailable)null else ({previewSelection->
                if(experiment)present(false,previewSelection)
                else dialog().setTitle(tr("Экспериментальные уровни","Experimental levels"))
                    .setMessage(tr("Этот API не подтвердил дополнительные варианты. Выбранный экспериментальный уровень будет отправлен как есть. Если сервис его отклонит, приложение не повторит запрос с другим значением.","This API has not confirmed the extra values. The chosen value will be sent as-is. If rejected, the app will not retry with another value."))
                    .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Показать","Show")){_,_->present(true,previewSelection)}.show()
                Unit
            })
            SparkSettingsControls.showReasoning(activity=this,current=chosen,choices=rows,uiTypeface=sans,darkMode=darkMode,
                experimentControlLabel=if(!experimentalAvailable)null else if(experiment)tr("Скрыть экспериментальные уровни","Hide experimental levels") else tr("Экспериментальные уровни","Experimental levels"),
                onExperimentToggle=experimentAction,onSave={value->
                    if(settings.baseUrl!=s.baseUrl||settings.model!=s.model||connectionBusy||projectBusy){
                        toast(tr("Настройка изменилась. Открой уровень заново.","Setting changed. Reopen reasoning settings."))
                    }else if(!effortChoices(settings,experiment).any{it.id==value}){
                        toast(tr("Уровень больше не доступен для выбранной модели","Level is no longer available for the selected model"))
                    }else{
                        // Temporary preview/toggle state never writes preferences.
                        // Both the chosen level and experimental opt-in become durable on Save.
                        getPreferences(MODE_PRIVATE).edit().putBoolean(prefScope("experimental-effort:",s.baseUrl,s.model),experiment).apply()
                        setEffort(value)
                    }
                })
        }
        present(activeExperiment,s.reasoning)
    }

    private fun renderFiles() {
        val strip=fileStrip ?: return
        val thread=active?.let(::displayedChat)
        val files=thread?.draftAttachments.orEmpty()
        if(files.isNotEmpty()&&pendingAgentAlarm!=null){pendingAgentAlarm=null;alarmNotice?.visibility=View.GONE;alarmNotice=null}
        strip.removeAllViews()
        strip.visibility=if(files.isEmpty())View.GONE else View.VISIBLE
        if(files.isEmpty()||thread==null)return
        // Four documents should not consume the whole chat when the keyboard
        // is open. Preview/remove are still separate full-size touch targets.
        val sc=android.widget.HorizontalScrollView(this).apply{
            isHorizontalScrollBarEnabled=false;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
            contentDescription=tr("Вложений ","Attachments ")+files.size
        }
        val chips=row()
        files.forEachIndexed { index,attachment ->
            if(index>0)hspace(chips,6)
            val photo=attachment.imagePath.isNotEmpty()
            val meta=when{
                photo&&modelInfo()?.supportsImages!=true->tr("Поддержка фото не подтверждена","Image support unconfirmed")
                photo->tr("Фото","Photo")
                attachment.truncated&&attachment.originalPath.isNotEmpty()->tr("Оригинал с превью","Original with preview")
                attachment.truncated->tr("Только часть текста","Partial text only")
                else->fileSizeText(attachment.sizeBytes).ifBlank{tr("Текст","Text")}
            }
            val pill=row().apply{
                background=card(colors.soft,16);setPaddingRelative(dp(5),dp(3),0,dp(3))
            }
            val info=row().apply{
                minimumHeight=dp(48);background=tap()
                contentDescription=tr("Просмотреть ","Preview ")+attachment.name+", "+meta
                isFocusable=true;setOnClickListener{previewAttachment(attachment,false)}
            }
            if(!photo){
                info.addView(fileBadge(attachment.name.substringAfterLast('.', "")),lp(dp(43),dp(38)))
                hspace(info,8)
            }
            val copy=vbox().apply{
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                setPaddingRelative(if(photo)dp(7) else 0,dp(4),0,dp(4))
            }
            copy.addView(label(attachment.name,14f,colors.ink,medium()).apply{
                setSingleLine();ellipsize=TextUtils.TruncateAt.MIDDLE
            },ww())
            space(copy,2)
            copy.addView(label(meta,12f,colors.muted).apply{setLineSpacing(0f,1f)},ww())
            info.addView(copy,lp(dp((resources.configuration.screenWidthDp-168).coerceIn(118,194)),-2))
            pill.addView(info,lp(-2,-2))
            pill.addView(icon("close",tr("Убрать ","Remove ")+attachment.name){
                val c=active ?: return@icon
                if(page!="chat"||c.id!=thread.id||inFlight(c.id))return@icon
                if(c.draftAttachments.none{it.id==attachment.id})return@icon
                val updated=c.copy(draftAttachments=c.draftAttachments.filterNot{it.id==attachment.id})
                mutateProjectData(setOf(c.id),{
                    store.saveChat(updated)
                    if(attachment.hasLocalBlob())store.removeImageIfUnreferenced(attachment)
                    updated
                }){renderFiles();updateSend();showContext()}
            },lp(dp(48),dp(48)))
            chips.addView(pill,lp(-2,-2))
        }
        sc.addView(chips,ViewGroup.LayoutParams(-2,-2))
        strip.addView(sc,ww())
    }

    private fun researchLabel(mode:ResearchMode)=when(mode){
        ResearchMode.OFF -> tr("Выкл","Off")
        ResearchMode.WEB -> tr("Поиск","Search")
        ResearchMode.DEEP -> "Deep Research"
    }

    private fun refreshResearchIcon(){
        researchControl?.apply{
            val enabled=researchModeNext==ResearchMode.WEB
            glyphColor=if(enabled)colors.paper else colors.muted
            // A small active disk inside the full-size target is the normal
            // web-mode indicator. Do not duplicate it with a second full row.
            diskColor=if(enabled)SparkAccent.color(this@MainActivity,darkMode,colors.ink) else null
            background=tap(Color.TRANSPARENT,24)
            contentDescription=tr("Поиск в интернете: ","Web search: ")+if(enabled)tr("Включён на один запрос","Enabled for one request") else tr("Выключен","Off")
            tooltipText=contentDescription
            isSelected=enabled
            invalidate()
        }
    }
    private fun renderResearchMode(){
        if(researchModeNext!=ResearchMode.OFF&&pendingAgentAlarm!=null){pendingAgentAlarm=null;alarmNotice?.visibility=View.GONE;alarmNotice=null}
        refreshResearchIcon()
        val strip=researchStrip ?: return
        strip.removeAllViews()
        strip.visibility=if(researchModeNext==ResearchMode.DEEP)View.VISIBLE else View.GONE
        if(researchModeNext!=ResearchMode.DEEP)return
        val mode=researchModeNext
        val chip=FrameLayout(this).apply{
            minimumHeight=dp(48);isFocusable=true;background=tap(Color.TRANSPARENT,13)
            contentDescription=researchLabel(mode)+tr(", включён на один запрос. ",", enabled for one request. ")+settings.webSearchProvider.label+tr(". Нажми, чтобы выключить.",". Tap to disable.")
            tooltipText=contentDescription
            setOnClickListener{if(researchModeNext==mode)toggleResearchMode(mode)}
        }
        val pill=row().apply{
            gravity=Gravity.CENTER_VERTICAL;background=card(colors.surface,13);setPadding(dp(5),0,dp(7),0)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val pillHeight=(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,12f,resources.displayMetrics)
            .toInt()+dp(12)).coerceIn(dp(28),dp(44))
        pill.addView(decorative("search"),lp(dp(23),pillHeight))
        pill.addView(label(researchLabel(mode),12f,colors.ink,medium()).apply{
            maxLines=1;ellipsize=TextUtils.TruncateAt.END;includeFontPadding=false
            maxWidth=(resources.displayMetrics.widthPixels-dp(96)).coerceAtLeast(dp(48))
        },lp(-2,-2))
        pill.addView(decorative("close"),lp(dp(22),pillHeight))
        chip.addView(pill,FrameLayout.LayoutParams(-2,pillHeight,Gravity.CENTER))
        strip.addView(chip,lp(-2,dp(48)))
    }

    private fun chooseSearchProvider(){
        if(localBusy())return
        val providers=listOf(WebSearchProvider.PARALLEL,WebSearchProvider.TAVILY)
        dialog().setTitle(tr("Поисковый сервис","Search provider"))
            .setMessage(tr("Модель формулирует поисковые запросы. Поисковик получает только проверенные фразы, без истории, памяти и файлов. Поиск и Deep Research обычно используют два вызова модели: план и ответ. Платного резервного поиска нет.","The model formulates search queries. The search provider receives only validated phrases, without history, memory or files. Search and Deep Research typically use two model calls: plan and answer. There is no paid search fallback."))
            .setSingleChoiceItems(providers.map{it.label+tr(" · бесплатно, без ключа"," · free, no key")}.toTypedArray(),
                providers.indexOf(settings.webSearchProvider)){d,i->
                d.dismiss()
                val choice=providers[i]
                changeSettings(settings.copy(webSearchProvider=choice))
            }.show()
    }

    /** One-shot, mutually exclusive modes. Tapping the globe toggles ordinary
     * search only; Deep Research has its own separate tool-menu action. */
    private fun toggleResearchMode(mode:ResearchMode){
        val chat=active?:return
        if(page!="chat"||chat.temporary||mode==ResearchMode.OFF||inFlight(chat.id))return
        researchModeNext=if(researchModeNext==mode)ResearchMode.OFF else mode
        if(researchModeNext!=ResearchMode.OFF){imageComposerMode.clear();refreshEffortChip();refreshImageMode()}
        renderResearchMode()
    }

    private fun openComposerTools(anchor:View){
        if(composerToolsPopup?.isShowing==true){composerToolsPopup?.dismiss();return}
        if(localBusy())return
        val chat=active?:return
        val toolsTitle=if(chat.temporary)tr("Параметры сообщения","Message controls") else tr("Вложения и инструменты","Attachments and tools")
        val project=currentProject()
        val body=vbox().apply{setPadding(dp(7),dp(4),dp(7),dp(6))}
        var sheet:Dialog?=null
        fun group(title:String){
            body.addView(label(title,12f,colors.muted,medium()).apply{
                setPadding(dp(6),dp(8),dp(6),dp(4));accessibilityHeadingCompat()
            },ww())
        }
        fun option(kind:String,title:String,detail:String,selected:Boolean=false,action:()->Unit){
            val item=row().apply{
                minimumHeight=dp(48);gravity=Gravity.CENTER_VERTICAL;setPadding(dp(6),dp(3),dp(6),dp(3))
                background=tap(if(selected)SparkAccent.surface(this@MainActivity,darkMode,colors.soft)else Color.TRANSPARENT,13)
                isFocusable=true;isSelected=selected;contentDescription=title+". "+detail
                setOnClickListener{composerToolsPopup?.dismiss();sheet?.dismiss();if(active?.id==chat.id&&page=="chat")action()}
                addView(decorative(kind).apply{glyphColor=if(selected)colors.accent else colors.ink},lp(dp(32),dp(40)))
                hspace(this,7)
                val names=vbox().apply{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS}
                names.addView(label(title,14f,face=if(selected)medium()else sans),ww())
                addView(names,lp(0,-2,1f))
                addView(SettingsSelectionMark(this@MainActivity,colors.accent).apply{update(selected)},lp(dp(SettingsLayout.INDICATOR_DP),dp(SettingsLayout.INDICATOR_DP)))
            }
            body.addView(item,ww())
        }
        if(!chat.temporary){
            option("work",tr("Студия","Studio"),tr("Проекты, редактор, память и навыки","Projects, editor, memory and skills")){openStudio(chat)}
            group(tr("Вложения","Attachments"))
            option("attachment",tr("Прикрепить файл","Attach a file"),tr("Документы, текст и фотографии","Documents, text and photos")){pickAttachment()}
            option("folder",tr("Файлы чата","Chat files"),tr("Загруженные и созданные в этом чате","Uploaded and created in this chat")){openChatFiles()}
            if(project!=null&&!isAgentChat())option("folder",tr("Файлы проекта","Project files"),tr("Общие файлы этого проекта","Files shared within this project")){openProjectFiles(project.id)}
        }
        group(tr("Инструменты","Tools"))
        val automatic=settings.reasoning.isBlank()||settings.reasoning=="default"
        val level=if(automatic)tr("Авто","Auto")else effortLabel(settings.reasoning)
        option("tune",tr("Рассуждения","Reasoning")+" · "+level,tr("Выбрать уровень для ответов","Choose the reasoning level for replies"),!automatic){openEffortMenu()}
        option("passport",tr("Контекст чата","Chat context"),tr("Оценка размера контекста и расхода","Estimated context size and usage")){openContextSummary()}
        if(!chat.temporary){
            val work=linkedWork(chat).lastOrNull()
            if(work!=null)option("note",tr("Действия и рабочая папка","Actions and workspace"),tr("Результаты инструментов чата","Tool results from this chat")){
                openAdvancedWork(work.latest.id)
            }
        }
        if(!chat.temporary){
            option("note",tr("Рабочее пространство","Workspace"),tr("Редактировать текст или код","Edit text or code")){hideIme();WorkspaceActivity.launch(this)}
            option("spark",tr("Создать интерактив","Create an interactive"),tr("Попросить модель сделать наглядный результат","Ask the model for an interactive visual")){prepareInteractiveDraft()}
            option("text",tr("Учебный режим","Study"),tr("Объяснения, примеры и проверка знаний","Explanations, examples and practice"),chat.modeSelection?.kind=="study"){chooseStudyMode()}
            option("memory",tr("Навыки","Skills"),tr("Выбрать сохранённую инструкцию","Choose a saved instruction"),chat.modeSelection?.kind=="skill"){openSkills()}
            option("search","Deep Research",tr("План и исследование с источниками","Plan and research with sources"),researchModeNext==ResearchMode.DEEP){toggleResearchMode(ResearchMode.DEEP)}
        }
        // The globe remains the direct normal-search toggle. No geometry
        // launcher or nested learning picker; all actions here are explicit.
        val sc=ScrollView(this).apply{
            isFillViewport=false;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(body,ViewGroup.LayoutParams(-1,-2))
            accessiblePane(toolsTitle)
        }
        val frame=android.graphics.Rect().also(anchor::getWindowVisibleDisplayFrame)
        val origin=IntArray(2).also(anchor::getLocationOnScreen)
        val available=origin[1]-frame.top-dp(6)
        val menuWidth=SparkChromeMotion.menuWidth(frame.width(),dp(308),dp(9))
        if(!anchor.isAttachedToWindow||available<dp(112)||menuWidth<dp(180)){
            // Landcape/large keyboard: retain the accessible scrollable sheet,
            // rather than squeezing the anchored list into an unusable sliver.
            hideIme()
            sheet=dialog().setTitle(toolsTitle).setView(sc).show()
            return
        }
        body.measure(View.MeasureSpec.makeMeasureSpec(menuWidth,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
        val menuHeight=SparkChromeMotion.menuHeight(body.measuredHeight,available).coerceAtLeast(dp(48))
        val popup=android.widget.PopupWindow(sc,menuWidth,menuHeight,true).apply{
            setBackgroundDrawable(SparkGlassMaterial.surface(this@MainActivity,darkMode,18,true))
            elevation=dp(4).toFloat();isOutsideTouchable=true;isClippingEnabled=true
            inputMethodMode=android.widget.PopupWindow.INPUT_METHOD_NEEDED
            softInputMode=WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            animationStyle=0
        }
        val anchorLifecycle=object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View)=Unit
            override fun onViewDetachedFromWindow(v:View){popup.dismiss()}
        }
        popup.setOnDismissListener{
            if(composerToolsPopup===popup)composerToolsPopup=null
            anchor.removeOnAttachStateChangeListener(anchorLifecycle)
            anchor.animate().cancel();anchor.rotation=0f
            sc.animate().cancel();sc.alpha=1f;sc.scaleY=1f
        }
        composerToolsPopup=popup
        anchor.addOnAttachStateChangeListener(anchorLifecycle)
        try{
            // Physical left coordinate constrained to the actual visible window;
            // negative offset places the quick actions immediately above '+' .
            val desiredX=SparkChromeMotion.menuLeft(origin[0],frame.left,frame.right,menuWidth,dp(5))
            popup.showAsDropDown(anchor,desiredX-origin[0],-menuHeight-anchor.height-dp(5),Gravity.LEFT)
            if(motionOn()){
                anchor.animate().rotation(45f).setDuration(150).start()
                sc.pivotY=menuHeight.toFloat();sc.scaleY=.93f;sc.alpha=.72f
                sc.animate().scaleY(1f).alpha(1f).setDuration(160)
                    .setInterpolator(android.view.animation.PathInterpolator(.22f,.72f,.24f,1f)).start()
            }else anchor.rotation=45f
        }catch(_:android.view.WindowManager.BadTokenException){
            composerToolsPopup=null;anchor.removeOnAttachStateChangeListener(anchorLifecycle)
            popup.dismiss();anchor.rotation=0f
        }
    }

    /** Put the prompt directly in the existing composer. No extra dialog or
     * submission; preserve existing text/files and leave the Send action to the user. */
    private fun prepareInteractiveDraft(){
        val chat=active ?:return
        if(inFlight(chat.id))return
        val prefix=tr("Сделай интерактив: ","Create an interactive example: ")
        val prepared=if(chat.draft.startsWith(prefix,true))chat.draft else prefix+chat.draft
        applyEditableDraft(chat.id,prepared)
    }

    private fun chooseStudyMode(){
        val chat=active ?:return
        val chatId=chat.id
        if(inFlight(chatId))return
        // A single real toggle. Legacy study submodes can be switched off;
        // explanatory study adapts to a requested quiz/review in the same chat.
        val choice=ChatModeSelection("study",StudyMode.EXPLAIN.name)
        changeChatMode(chatId,if(chat.modeSelection?.kind=="study")null else choice)
    }

    private fun openSkills(){
        val chat=active?:return
        if(inFlight(chat.id))return
        hideIme()
        startActivityForResult(SkillActivity.intent(this,chat.id,darkMode),SkillActivity.REQUEST_CODE)
    }

    private fun applySkillSelection(selection:SkillSelection){
        if(page!="chat"||active?.id!=selection.chatId||!SkillStore.valid(selection.skill)||inFlight(selection.chatId))return
        skillBadgeId=selection.skill.id;skillBadgeName=selection.skill.name
        changeChatMode(selection.chatId,ChatModeSelection("skill",selection.skill.id))
    }

    /** A mode is conversation metadata, not visible message text. No draft or
     * attachment is changed; only the next explicit model Send can use it. */
    private fun changeChatMode(chatId:String,selection:ChatModeSelection?){
        val chat=active?:return
        if(page!="chat"||chat.temporary||chat.id!=chatId||inFlight(chatId)||chat.modeSelection==selection)return
        val changed=chat.copy(modeSelection=selection)
        mutateProjectData(setOf(chat.id),{store.saveChat(changed);changed}){saved->
            if(selection!=null){imageComposerMode.clear();refreshEffortChip()}
            markActive(saved);renderChatModeBadge(forceSkillReload=true);updateSend();showContext()
        }
    }

    private fun renderChatModeBadge(forceSkillReload:Boolean=false){
        val chip=modeBadge?:return
        val text=modeBadgeText?:return
        val selection=active?.modeSelection
        chip.visibility=if(selection==null)View.GONE else View.VISIBLE
        updateComposerSelections()
        if(selection==null)return
        if(selection.kind=="study"){
            val study=StudyMode.entries.firstOrNull{it.name==selection.value}
            text.text="Учёба"
            chip.contentDescription="Учёба: "+(study?.label?:"Выбранный режим")+". Нажми, чтобы выключить."
            return
        }
        if(selection.kind!="skill")return
        val id=selection.value
        fun applyName(name:String?){
            text.text=name?.takeIf{it.isNotBlank()}?:"Навык"
            chip.contentDescription="Навык: "+(name?:"сохранённый выбор")+". Нажми, чтобы выключить."
        }
        applyName(skillBadgeName.takeIf{skillBadgeId==id})
        if(skillBadgeId!=id||forceSkillReload){
            val serial=++skillBadgeSerial
            if(skillBadgeId!=id)skillBadgeName=null
            skillBadgeId=id
            disk.execute{
                val name=runCatching{SkillStore(applicationContext).snapshot().entries.firstOrNull{it.id==id}?.name}.getOrNull()
                main{if(serial==skillBadgeSerial&&modeBadge===chip&&active?.modeSelection==selection){
                    skillBadgeName=name;applyName(name)
                }}
            }
        }
    }

    /** Freeze current explicitly selected instruction at the actual model send,
     * reading a bounded local skill store. Deleted/unreadable skills fail closed. */
    private fun freezeChatMode(c:ChatThread):FrozenChatMode?{
        val selection=c.modeSelection?:return null
        val instruction=when(selection.kind){
            "study"->StudyMode.entries.firstOrNull{it.name==selection.value}?.let(StudyPrompt::instruction)
            "skill"->runCatching{SkillStore(applicationContext).snapshot().entries.firstOrNull{it.id==selection.value}
                ?.takeIf{SkillStore.valid(it)}?.body}.getOrNull()
            else->null
        }?:return null
        return FrozenChatMode(selection,instruction)
    }

    private fun applyEditableDraft(chatId:String,prepared:String){
        val chat=active ?:return
        if(page!="chat"||chat.id!=chatId||inFlight(chatId))return
        val changed=chat.copy(draft=prepared)
        remember(changed);persist(changed)
        val field=input ?:return
        if(field.text.toString()!=prepared){
            syncingComposer=true
            try{field.setText(prepared);field.setSelection(field.text.length)}finally{syncingComposer=false}
        }else field.setSelection(field.text.length)
        field.requestFocus()
        field.post{
            if(page=="chat"&&active?.id==chat.id&&input===field&&field.hasFocus())
                (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(field,InputMethodManager.SHOW_IMPLICIT)
        }
        updateSend();showContext()
    }

    private fun pickAttachment() {
        val chat=active ?:return
        if(chat.temporary)return
        if(inFlight(chat.id))return
        if(chat.draftAttachments.size>=4){toast("До четырёх вложений в сообщении");return}
        if(pendingChatImportId!=null||pendingProjectImportId!=null){toast("Выбор файла уже открыт");return}
        pendingChatImportId=chat.id
        val launchIntent=Intent(Intent.ACTION_OPEN_DOCUMENT).apply{
            addCategory(Intent.CATEGORY_OPENABLE);type="*/*"
        }
        try {startActivityForResult(launchIntent,73)}
        catch (_:Exception){pendingChatImportId=null;toast("Не нашла приложение для выбора файла")}
    }
    @Deprecated("Compatibility with Framework document picker")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==DIAGNOSTIC_EXPORT_REQUEST||requestCode==CRASH_EXPORT_REQUEST){finishDiagnosticExport(resultCode,data,requestCode==CRASH_EXPORT_REQUEST);return}
        if(workController?.activityResult(requestCode,resultCode,data)==true)return
        if(requestCode in 91..94){pendingWorkActivityResult=Triple(requestCode,resultCode,data);return}
        if(requestCode==ProfileMemoryActivity.REQUEST_CODE){
            if(active==null)reloadProfileMemoryOnLoad=true else reloadScopedMemory(force=true)
            return
        }
        if(requestCode==ALARM_SETTINGS_REQUEST){
            currentAlarmRequest()?.takeIf{it.waiting}?.let{it.returned=true}
                ?:run{pendingAgentAlarm=null}
            finishAlarmPermissionReturn()
            return
        }
        if(requestCode==AGENT_MEMORY_REQUEST){
            // Reload even if the system recreated the editor after a save but
            // discarded its result code. Don't clear another chat's memory.
            if(active==null)reloadAgentMemoryOnLoad=true
            else if(isAgentChat())reloadScopedMemory(force=true)
            return
        }
        if(requestCode==SkillActivity.REQUEST_CODE){
            if(resultCode==RESULT_OK)SkillActivity.selection(data)?.let{selection->
                if(active==null)pendingSkillSelection=selection else applySkillSelection(selection)
            }
            if(page=="chat")renderChatModeBadge(forceSkillReload=true)
            return
        }
        if(requestCode==IMAGE_EXPORT_REQUEST){
            val target=pendingImageExport;pendingImageExport=null
            if(resultCode==RESULT_OK&&target!=null)data?.data?.let{exportGeneratedImage(target,it)}
            return
        }
        if(requestCode==UNIFIED_ARTIFACT_REQUEST){
            val target=pendingUnifiedArtifact;pendingUnifiedArtifact=null
            if(resultCode==RESULT_OK&&target!=null)data?.data?.let{exportUnifiedArtifact(target,it)}
            return
        }
        if(requestCode==75){
            val target=pendingArtifactExport
            pendingArtifactExport=null
            if(resultCode==RESULT_OK&&target!=null)data?.data?.let{exportChatArtifact(target,it)}
            return
        }
        if(requestCode==WIDGET_EXPORT_REQUEST){
            val pending=pendingWidgetExport;pendingWidgetExport=null
            if(resultCode==RESULT_OK&&pending!=null)data?.data?.let{exportWidget(pending,it)}
            return
        }
        if(requestCode==ORIGINAL_EXPORT_REQUEST){
            val pending=pendingOriginalExport;pendingOriginalExport=null
            if(resultCode==RESULT_OK&&pending!=null)data?.data?.let{exportOriginal(pending,it)}
            return
        }
        if(requestCode==74){
            val target=pendingProjectImportId
            pendingProjectImportId=null
            if(resultCode==RESULT_OK&&target!=null)data?.data?.let{importProjectFile(target,it)}
            updateSend()
            return
        }
        if(requestCode!=73)return
        val target=pendingChatImportId
        pendingChatImportId=null
        if(resultCode==RESULT_OK&&target!=null)data?.data?.let{importChatFile(target,it)}
        updateSend()
    }

    private fun importChatFile(threadId:String,uri:android.net.Uri){
        if(active==null){pendingChatResult=threadId to uri;return}
        if(inFlight(threadId)||chats.none{it.id==threadId})return
        importingChats.add(threadId);updateSend();toast("Читаю файл…")
        disk.execute {
            try {
                val value=importer.importFile(uri,retainOriginal=true)
                if(destroyed){if(value.hasLocalBlob())runCatching{importer.removeImage(value)};return@execute}
                main {
                    importingChats.remove(threadId);updateSend()
                    if(chats.none{it.id==threadId}){
                        if(value.hasLocalBlob())disk.execute{runCatching{importer.removeImage(value)}}
                    }else{
                        pendingReviews.put(threadId,value)?.let{old->if(old.hasLocalBlob())disk.execute{runCatching{importer.removeImage(old)}}}
                        if(active?.id==threadId&&page=="chat"&&resumed)showPendingReview(threadId)
                        else toast("Файл готов в другом чате")
                    }
                }
            } catch (e:Exception) {
                main {importingChats.remove(threadId);updateSend();toast(if(e is AttachmentImportException)e.message ?: "Не удалось прочитать файл" else "Не удалось прочитать файл")}
            }
        }
    }

    /** The system file chooser is the explicit attachment choice. Add only to
     * the selected chat's local draft, with optional preview/removal at the chip.
     * No upload or API request until the user actually presses Send. */
    private fun showPendingReview(threadId:String){
        val chat=active ?:return
        if(chat.id!=threadId||page!="chat"||!resumed||chatBusy(threadId)||projectBusy||
            threadId in invalidating||projectImporting(chat.projectId))return
        val file=pendingReviews.remove(threadId) ?:return
        if(chat.draftAttachments.any{it.id==file.id}||chat.draftAttachments.size>=4){
            if(file.hasLocalBlob())disk.execute{runCatching{store.removeImageIfUnreferenced(file)}}
            toast(if(chat.draftAttachments.size>=4)"До четырёх вложений" else "Файл уже добавлен")
            return
        }
        val changed=chat.copy(draftAttachments=chat.draftAttachments+file)
        remember(changed);persist(changed);renderFiles();updateSend();showContext()
        if(file.truncated&&file.originalPath.isNotEmpty())toast(tr("Исходный файл сохранён. Предпросмотр сокращён.","Original saved. Preview is abbreviated."))
        else if(file.truncated)toast(tr("Сохранена только часть текста.","Only part of the text was retained."))
        else if(file.imagePath.isNotEmpty()&&modelInfo()?.supportsImages!=true)
            toast("Фото добавлено. Поддержка изображений у модели не подтверждена.")
    }
    private fun previewAttachment(value:ChatAttachment, adding:Boolean, projectFileId:String?=null,targetChatId:String?=active?.id) {
        val body=vbox().apply{setPadding(dp(18),dp(5),dp(18),dp(10))}
        val target=try{URI(settings.baseUrl).host}catch(_:Exception){"выбранный API"}
        val isImage=value.imagePath.isNotEmpty()
        val markup=StringBuilder()
        if(isImage)markup.append(tr("Изображение · ","Image · ")).append(value.width).append(" × ").append(value.height)
        else markup.append(if(value.truncated&&value.originalPath.isNotEmpty())tr("Сокращённый предпросмотр","Abbreviated preview")else if(value.truncated)tr("Сохранена только часть текста","Only part of the text was retained")else tr("Извлечено символов: ","Characters extracted: ")+value.text.length)
        if(value.originalPath.isNotEmpty())markup.append("\n").append(tr("Оригинал сохранён локально; при обращении к документу проверяются исходные данные.","Original retained locally; the source is verified when accessed."))
        else if(!isImage)markup.append("\n").append(tr("Сохранён только извлечённый текст.","Only the extracted text was retained."))
        markup.append(".\nAPI: ").append(target).append(tr(". Данные уйдут только после отправки сообщения.",". Data is sent only after you send the message."))
        if(isImage && modelInfo()?.supportsImages!=true)markup.append("\n").append(tr("Поддержка изображений у модели не подтверждена.","Image support is not confirmed for this model."))
        body.addView(label(markup.toString(),14f,colors.muted),ww())
        var dialogBox:Dialog?=null
        if(!isImage) {
            space(body,12)
            val textual=ScrollView(this).apply {
                addView(label(value.text.ifBlank{"В файле нет извлечённого текста."},14f,face=serif).apply {setTextIsSelectable(true)})
            }
            body.addView(textual,lp(-1,dp(230)))
        } else {
            val image=android.widget.ImageView(this).apply {scaleType=android.widget.ImageView.ScaleType.FIT_CENTER;contentDescription=value.name}
            body.addView(image,lp(-1,dp(185)))
            disk.execute {
                val bitmap=runCatching{
                    val bytes=importer.loadImage(value)
                    android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size)
                }.getOrNull()
                main {if(dialogBox?.isShowing==true)image.setImageBitmap(bitmap)}
            }
        }
        val builder=dialog().setTitle(value.name).setView(body)
        if(!adding){
            if(value.originalPath.isNotEmpty())
                builder.setNeutralButton(tr("Сохранить оригинал","Save original")){_,_->beginOriginalExport(value,targetChatId,projectFileId)}
            builder.setPositiveButton(tr("Закрыть","Close"),null)
        }
        else {
            var accepted=false
            builder.setNegativeButton("Отмена",null)
                .setPositiveButton("Добавить в запрос"){_,_->
                    val c=active ?: return@setPositiveButton
                    if(c.id!=targetChatId||inFlight(c.id))return@setPositiveButton
                    if(projectFileId!=null&&(c.projectId!=projectFileId||
                        projects.firstOrNull{it.id==projectFileId}?.files?.none{it.id==value.id}!=false)){
                        toast("Файл не относится к открытому проекту");return@setPositiveButton
                    }
                    if(c.draftAttachments.any{it.id==value.id}){toast("Файл уже добавлен");return@setPositiveButton}
                    if(c.draftAttachments.size>=4){toast("До четырёх вложений");return@setPositiveButton}
                    val file=c.copy(draftAttachments=c.draftAttachments+value)
                    accepted=true;remember(file);persist(file);renderFiles();updateSend();showContext()
                }.setOnDismissListener{
                    if(!accepted && projectFileId==null && value.hasLocalBlob())disk.execute{runCatching{importer.removeImage(value)}}
                }
        }
        dialogBox=builder.show()
    }

    private fun apiError(e:Exception):String = when {
        e is ApiException && e.statusCode in listOf(401,403) -> "API не принял ключ. Проверь ключ и доступ."
        e is ApiException && e.statusCode==429 -> "Достигнут лимит запросов API. Попробуй позже."
        e is ApiException -> e.message ?: "Ошибка API."
        e is java.net.UnknownHostException -> "Не удалось найти сервер. Проверь адрес и соединение."
        e is java.net.SocketTimeoutException -> "Сервер не ответил вовремя. Попробуй ещё раз."
        else -> "Не удалось завершить запрос. Проверь подключение."
    }
    /** A permission return is only allowed to continue the exact unsent user
     * command in this Agent, in the same live Activity. */
    private fun currentAlarmRequest():PendingAlarm? {
        val pending=pendingAgentAlarm?:return null
        val chat=active?:return null
        return pending.takeIf{page=="chat"&&isAgentChat(chat.id)&&it.chatId==chat.id&&it.draft==chat.draft&&
            chat.draftAttachments.isEmpty()&&researchModeNext==ResearchMode.OFF&&
            AgentAlarmIntent.resolve(chat,chat.messages+it.message)==it.command}
    }

    private fun startAgentAlarm(c:ChatThread,latest:ChatMessage,command:AgentAlarmIntent.Command){
        if(!resumed||isFinishing||isDestroyed||inFlight(c.id)||active?.id!=c.id)return
        val pending=currentAlarmRequest()?:PendingAlarm(c.id,c.draft,latest,command).also{pendingAgentAlarm=it}
        if(pending.waiting)return
        if(command is AgentAlarmIntent.Command.Create){
            pending.access=runCatching{SparkAlarms.access(this)}.getOrElse{toast("Не удалось проверить разрешение будильника");return}
            if(pending.access!=SparkAlarms.Access.READY){
                // Log only a fixed permission gate; no alarm was scheduled.
                SparkApiDiagnostics.finishLocalAction(SparkApiDiagnostics.beginLocalAction("alarm"),"rejected","permission_denied")
                // No permission screen opens automatically from Send.
                renderThread();scrollEnd();return
            }
        }
        executeAgentAlarm(pending)
    }
    private fun requestAlarmPermission(pending:PendingAlarm){
        if(currentAlarmRequest()!==pending||pending.waiting||inFlight(pending.chatId)||!resumed)return
        val access=runCatching{SparkAlarms.access(this)}.getOrElse{toast("Не удалось проверить разрешение будильника");return}
        pending.access=access
        if(access==SparkAlarms.Access.READY){executeAgentAlarm(pending);return}
        pending.waiting=true;pending.returned=false
        try{
            when(access){
                SparkAlarms.Access.EXACT_PERMISSION->startActivityForResult(SparkAlarms.permissionIntent(this),ALARM_SETTINGS_REQUEST)
                SparkAlarms.Access.NOTIFICATION_PERMISSION->{
                    if(pending.notificationAsked&&!shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS)){
                        startActivityForResult(SparkAlarms.notificationsIntent(this),ALARM_SETTINGS_REQUEST)
                    }else{
                        pending.notificationAsked=true
                        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),ALARM_NOTIFICATION_REQUEST)
                    }
                }
                SparkAlarms.Access.NOTIFICATIONS_BLOCKED->startActivityForResult(SparkAlarms.notificationsIntent(this),ALARM_SETTINGS_REQUEST)
                SparkAlarms.Access.READY->Unit
            }
        }catch(_:Exception){
            pending.waiting=false
            toast("Не удалось открыть разрешение Android")
        }
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==ALARM_NOTIFICATION_REQUEST){
            currentAlarmRequest()?.takeIf{it.waiting}?.let{it.returned=true}
                ?:run{pendingAgentAlarm=null}
            finishAlarmPermissionReturn()
        }
    }
    private fun finishAlarmPermissionReturn(){
        if(!resumed||isFinishing||isDestroyed)return
        val pending=currentAlarmRequest()?.takeIf{it.waiting&&it.returned}?:return
        pending.waiting=false;pending.returned=false
        pending.access=runCatching{SparkAlarms.access(this)}.getOrElse{toast("Не удалось проверить разрешение будильника");return}
        if(pending.access==SparkAlarms.Access.READY&&!inFlight(pending.chatId))executeAgentAlarm(pending)
        else{renderThread();scrollEnd()}
    }
    private fun executeAgentAlarm(pending:PendingAlarm){
        val current=active?:return
        if(currentAlarmRequest()!==pending||!resumed||inFlight(current.id))return
        pendingAgentAlarm=null;alarmNotice?.visibility=View.GONE;alarmNotice=null;hideIme()
        // Route the exact permission-checked user message through the same
        // durable GenerationService path whether a paid model is connected or not.
        // No API echo, no duplicate Activity-owned scheduling, no arbitrary replay.
        startCheck(current,current.messages+pending.message,current.title,true)
    }
    private fun activeUnifiedWork(chat:ChatThread):WorkTask?=
        WorkCoordinator.activeTaskId()?.let{id->linkedWork(chat).asSequence().flatMap{it.turns.asSequence()}.singleOrNull{it.id==id}}

    private fun sendDraft() {
        val c=active ?: return
        if(c.draft.isBlank() && c.draftAttachments.isEmpty())return
        val explicit=imageComposerMode.current(c)
        if(explicit==null&&c.draftAttachments.isEmpty()&&c.draft.trim().equals("Сделай интерактив:",true)){toast(tr("Опиши интерактив","Describe the interactive"));return}
        val latest=ChatMessage("user",c.draft.trim(),attachments=c.draftAttachments,explicitImageRequest=explicit!=null)
        val turns=c.messages+latest
        if(explicit!=null){
            // No Agent, model or search dispatch even if the Image text looks
            // like another tool's command. Worker rechecks before image POST.
            val title=if(c.messages.isEmpty()&&c.title=="Новый чат")latest.text.trim().take(54).ifBlank{c.title}else c.title
            startCheck(c,turns,title,true,explicit);return
        }
        val alarm=if(isAgentChat(c.id)&&latest.attachments.isEmpty())AgentAlarmIntent.resolve(c,turns) else null
        // Explicit local Agent commands take precedence over a previously
        // armed globe. Never send a memory note or local schedule to search.
        if(!c.temporary&&latest.attachments.isEmpty()&&
            (AgentActionIntent.resolve(c,turns,true)!=null||isAgentChat(c.id)&&
                (alarm!=null||AgentTimerIntent.resolve(c,turns)!=null))&&researchModeNext!=ResearchMode.OFF){
            researchModeNext=ResearchMode.OFF;renderResearchMode()
        }
        if(isAgentChat(c.id)&&latest.attachments.isEmpty()&&researchModeNext==ResearchMode.OFF){
            alarm?.let{command->startAgentAlarm(c,latest,command);return}
        }
        pendingAgentAlarm=null;alarmNotice?.visibility=View.GONE;alarmNotice=null
        if(researchModeNext!=ResearchMode.OFF){
            if(latest.text.isBlank()){toast(tr("Для интернет-поиска нужен текст сообщения","Web search needs a message"));return}
            if(latest.text.codePointCount(0,latest.text.length)>1000){toast(tr("Для поиска сократи текст до 1000 символов","Limit the search message to 1000 characters"));return}
        }
        val title=if(!c.temporary&&c.messages.isEmpty()&&c.title=="Новый чат") {
            c.draft.trim().replace(Regex("\\s+")," ").ifBlank{c.draftAttachments.firstOrNull()?.name.orEmpty()}.take(54).ifBlank{"Новый чат"}
        } else c.title
        startCheck(c,turns,title,true)
    }
    private fun retryLast() {
        if(inFlight())return
        val c=active ?: return
        val userIndex=c.messages.indexOfLast{it.role=="user"}
        if(userIndex<0)return
        if(c.messages[userIndex].explicitImageRequest||imageComposerMode.current(c)!=null){
            toast(tr("Для Image отправь новый текст. Запрос не повторён.","Send a new Image description. Request not repeated."));return
        }
        startCheck(c,c.messages.take(userIndex+1),c.title,false)
    }
    /** A continuation is a new, explicit conversational turn with the actual
     * retained partial reply as context. Never retry a previous tool command. */
    private fun continuePartial(messageId:String){
        val c=active?:return
        if(imageComposerMode.current(c)!=null){toast(tr("Выключи Image, чтобы продолжить текстовый ответ.","Turn Image off to continue a text reply."));return}
        val last=c.messages.lastOrNull()?.takeIf{it.id==messageId&&it.role=="assistant"}?:return
        if(inFlight(c.id)||last.text.isBlank()||last.answerPassport?.status?.lowercase() !in
            setOf("partial","interrupted","error","failed","stopped","cancelled","canceled"))return
        val prior=c.messages.lastOrNull{it.role=="user"}?.text.orEmpty()
        val follow=if(prior.any{it in 'А'..'я'||it=='ё'||it=='Ё'})
            "Продолжи предыдущий ответ с места остановки. Не повторяй уже выполненные действия."
            else "Continue the previous answer from where it stopped. Do not repeat actions already performed."
        if(c.draft.isNotBlank()||c.draftAttachments.isNotEmpty()){
            // Never replace a draft in progress or automatically send its files.
            applyEditableDraft(c.id,listOf(c.draft,follow).filter{it.isNotBlank()}.joinToString("\n\n"));return
        }
        remember(c.copy(draft=follow));refreshGenerationChat(stick=true,preserveScroll=false)
        sendDraft()
    }
    private fun providerScope(id:String)="last_endpoint:"+id
    private fun connectedModel()=key.isNotBlank()&&settings.model.isNotBlank()

    /** An exact user-authorized Agent command is local, independent of provider
     * model selection. Never authorize disclosure of unrelated history for it. */
    private fun isolatedAgentAction(c:ChatThread,messages:List<ChatMessage>,consumeDraft:Boolean):Boolean{
        val latest=messages.lastOrNull()?:return false
        return !c.temporary&&consumeDraft&&latest.role=="user"&&latest.attachments.isEmpty()&&
            (AgentActionIntent.resolve(c,messages,consumeDraft)!=null||isAgentChat(c.id)&&
                (AgentAlarmIntent.resolve(c,messages)!=null||AgentTimerIntent.resolve(c,messages)!=null))
    }
    /** Match the exact backend allowlisted text parser. Only the latest user text
     * or immediately preceding typed local clarification can select a direct tool;
     * attachments and explicitly enabled research mode prevent direct dispatch. */
    private fun directToolRequest(messages:List<ChatMessage>,consumeDraft:Boolean):Boolean{
        val chat=active?.takeUnless{it.temporary}?:return false
        val latest=messages.lastOrNull()?.takeIf{it.role=="user"&&it.attachments.isEmpty()}?:return false
        val mode=if(consumeDraft)researchModeNext else ResearchMode.OFF
        // Recognized contextual edits and their local clarifications need no
        // chat-provider connection or consent. The worker refuses conflicts
        // with armed research/skills before sending any image bytes.
        if(SparkImageIntent.forTurn(chat,messages)!=null)return true
        if(mode==ResearchMode.DEEP)return false
        if(mode==ResearchMode.OFF&&isolatedAgentAction(chat,messages,consumeDraft))return true
        if(OptionalNativeChart.onRequest(messages){LocalAffineChart.forTurn(chat,messages,mode)}!=null)return true
        val parsed=DirectToolIntent.parse(messages)
        // A public location stated in the actual user turn is sufficient; the
        // same exact parser/guard is used by GenerationRunner before network.
        if(parsed is DirectToolIntent.Weather||parsed is DirectToolIntent.Route)return true
        if(mode!=ResearchMode.OFF)return false
        return ChatArtifactIntent.resolve(messages)?.needsTopic==true||(!connectedModel()&&parsed!=null)
    }
    private fun effectiveResearchMode(messages:List<ChatMessage>,consumeDraft:Boolean):ResearchMode{
        if(!consumeDraft||active?.temporary==true)return ResearchMode.OFF
        if(researchModeNext!=ResearchMode.OFF)return researchModeNext
        if(connectedModel())return ResearchMode.OFF // actual model-directed automatic web tool
        val latest=messages.lastOrNull() ?:return ResearchMode.OFF
        return if(latest.role=="user"&&latest.attachments.isEmpty()&&
            active?.let{AgentActionIntent.resolve(it,messages,consumeDraft)}==null&&DirectToolIntent.parse(messages)==null&&
            ExplicitWebIntent.parse(latest.text)!=null)ResearchMode.WEB else ResearchMode.OFF
    }
    private fun startCheck(c:ChatThread,messages:List<ChatMessage>,title:String,consumeDraft:Boolean,explicit:ExplicitImageTurn?=null) {
        if(inFlight(c.id)||active?.id!=c.id)return
        if(explicit!=null){
            if(!consumeDraft||imageComposerMode.current(c)!=explicit)return
            prepareAndSend(c,messages,title,true,explicit);return
        }
        if(!consumeDraft&&!c.temporary&&messages.lastOrNull()?.let{it.role=="user"&&it.attachments.isEmpty()&&
            (AgentActionIntent.parse(it.text) is AgentActionIntent.Remember||isAgentChat(c.id)&&
                (AgentAlarmIntent.resolve(c,messages)!=null||AgentTimerIntent.resolve(c,messages)!=null||AgentActionIntent.parse(it.text)!=null))}==true){
            toast(tr("Чтобы снова выполнить команду, отправь отдельное сообщение.","Send a separate message to repeat the command."));return
        }
        if(ArenaActivity.hasActiveComparison()){toast("Сначала дождись сравнения моделей в Арене");return}
        if(WorkExecutionLease.isEditorBusy()){persist(c);toast("Сначала дождись ответа в редакторе");return}
        if(!GenerationCoordinator.canStart(c.id)){ui.removeCallbacks(persistDraft);persist(c);toast(tr("Одновременно отвечают два чата. Черновик остаётся в чате.","Two chats are already responding. Your draft is kept."));return}
        // The user selected this factual tool by what they asked in the message.
        // Do not request provider access, send chat history or spend API tokens for it.
        if(directToolRequest(messages,consumeDraft)){prepareAndSend(c,messages,title,consumeDraft);return}
        if(providerSwitchBusy())return
        val isolated=isolatedAgentAction(c,messages,consumeDraft)
        if(!isolated&&(!memoryReady||memoryChatId!=c.id||memoryScope!=c.projectId||memoryEndpoint!=settings.baseUrl)){reloadScopedMemory();toast(tr("Загружаю память чата","Loading chat memory"));return}
        if(key.isBlank()||settings.model.isBlank()){openSettings();return}
        val target=settings.baseUrl.trimEnd('/')
        val previous=if(c.temporary)temporaryEndpointConsent[c.id]else getPreferences(MODE_PRIVATE).getString(providerScope(c.id),null)
        if(!isolated&&c.messages.isNotEmpty()&&previous!=target) {
            val host=try{URI(target).host}catch(_:Exception){"выбранному API"}
            val approvedKey=key
            dialog().setTitle(tr("Отправить историю этому API?","Send history to this API?"))
                .setMessage(if(c.temporary)tr("Сообщения этого временного чата уйдут на $host. Память не передаётся.","Messages in this temporary chat will go to $host. Memory will not be sent.")else
                    tr("Контекст этого чата, включая подходящие фрагменты вложений, инструкции и включённая память его проекта, будет отправлен на $host. Для запроса без старых сообщений создай новый чат.","Chat context, relevant attachment text, instructions and enabled project memory will be sent to $host. Create a new chat to send without previous messages."))
                .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Отправить","Send")){_,_->
                    if(settings.baseUrl.trimEnd('/')!=target||key!=approvedKey||connectionBusy){
                        toast(tr("Подключение изменилось. Отправь запрос заново.","Connection changed. Send again."));return@setPositiveButton
                    }
                    prepareAndSend(c,messages,title,consumeDraft)
                }.show()
        } else prepareAndSend(c,messages,title,consumeDraft)
    }
    private fun prepareAndSend(c:ChatThread,messages:List<ChatMessage>,title:String,consumeDraft:Boolean,explicit:ExplicitImageTurn?=null) {
        if(explicit!=null&&(!consumeDraft||imageComposerMode.current(c)!=explicit))return
        // A stale ordinary consent dialog cannot become a new Image Send.
        if(explicit==null&&consumeDraft&&imageComposerMode.current(c)!=null)return
        val directTool=explicit!=null||directToolRequest(messages,consumeDraft)
        val isolated=explicit==null&&isolatedAgentAction(c,messages,consumeDraft)
        val noMemory=directTool||isolated||c.temporary
        if(inFlight(c.id)||(!directTool&&connectionBusy)||active?.id!=c.id||active?.projectId!=c.projectId)return
        if(active?.modeSelection!=c.modeSelection||active?.draft!=c.draft||active?.draftAttachments!=c.draftAttachments){
            toast(tr("Черновик или режим изменился. Отправь сообщение заново.","The draft or mode changed. Send again."));return
        }
        if(!GenerationCoordinator.canStart(c.id)){ui.removeCallbacks(persistDraft);persist(c);toast(tr("Одновременно отвечают два чата. Черновик остаётся в чате.","Two chats are already responding. Your draft is kept."));return}
        if(!noMemory&&(!memoryReady||memoryChatId!=c.id||memoryScope!=c.projectId||memoryEndpoint!=settings.baseUrl)){reloadScopedMemory();toast(tr("Загружаю память чата","Loading chat memory"));return}
        if(c.projectId!=null&&currentProject()?.id!=c.projectId){toast(tr("Проект не найден","Project not found"));return}
        if(!directTool&&(key.isBlank()||settings.model.isBlank())){openSettings();return}
        val frozenMode=if(noMemory)null else freezeChatMode(c)
        if(!noMemory&&c.modeSelection!=null&&frozenMode==null){
            error=tr("Выбранный навык или режим недоступен. Выбери другой или выключи его значком в поле ввода.","The selected skill or mode is unavailable. Choose another or remove it from the composer.")
            renderThread();scrollEnd();return
        }
        if(!directTool&&messages.lastOrNull()?.attachments?.any{it.imagePath.isNotEmpty()}==true&&modelInfo()?.supportsImages==false){
            error=tr("Эта модель не принимает изображения. Выбери модель с поддержкой изображений или убери файл.","This model doesn't accept images. Choose a compatible model or remove the file.")
            renderThread();scrollEnd();return
        }
        val effectiveBudget=if(directTool)settings.contextTokens.coerceIn(ContextBuilder.MIN_BUDGET,ContextBuilder.MAX_BUDGET) else budget(settings)
        if(!directTool&&effectiveBudget<ContextBuilder.MIN_BUDGET){
            error="У выбранной модели слишком маленькое окно контекста: доступно $effectiveBudget токенов после резерва. Выбери модель с большим окном."
            renderThread();scrollEnd();return
        }
        val opt=settings.copy(contextTokens=effectiveBudget).let{base->
            if(directTool||isolated)base.copy(memoryEnabled=false,systemPrompt="") else base.copy(memoryEnabled=base.memoryEnabled&&!c.temporary,
                systemPrompt=BehaviorPreferences.merge(base.systemPrompt,BehaviorPreferences.load(this)))
        }
        val config=ApiConfig(opt.baseUrl,key)
        val selectedMode=if(explicit!=null)researchModeNext else effectiveResearchMode(messages,consumeDraft)
        val researchEfforts=if(selectedMode==ResearchMode.DEEP)
            effortChoices(opt,false).filter{it.source==ReasoningSource.DECLARED||it.source==ReasoningSource.PROFILE}
                .map{it.id}.filter{it.isNotBlank()}
            else emptyList()
        val effort=if(directTool||selectedMode==ResearchMode.DEEP)null else opt.reasoning.takeIf{it.isNotBlank()&&it!="default"}
        if(effort!=null&&!effortChoices(opt).any{it.id==effort}){
            error=if(modelBusy)"Список моделей обновляется. Повтори отправку чуть позже."
                else "Выбранный уровень рассуждений сейчас не подтверждён. Выбери доступный уровень или «По умолчанию»."
            renderThread();scrollEnd();return
        }
        val supportsImages=if(directTool)null else modelInfo(opt.model)?.supportsImages
        ui.removeCallbacks(persistDraft)
        // Launch a foreground service directly from the user's visible Send gesture.
        // Preparation, attachment I/O, context compression, streaming and saves are
        // performed by the service, not by this Activity.
        if(ArenaActivity.hasActiveComparison()){persist(c);toast("Сначала дождись сравнения моделей в Арене");return}
        if(WorkExecutionLease.isEditorBusy()){persist(c);toast("Сначала дождись ответа в редакторе");return}
        // A purely local request does not authorize disclosure of this history to
        // the next API. Capture only scope metadata needed for its checked save.
        val started=GenerationCoordinator.start(this,GenerationRequest(c,messages,title,consumeDraft,opt,config,
            effort,supportsImages,if(noMemory)"" else memory,if(noMemory)"" else localClassName,
            researchMode=selectedMode,researchEfforts=researchEfforts,
            projectScope=c.projectId,projectInstructions=if(c.temporary)""else currentProject()?.instructions.orEmpty(),
            memoryEndpoint=if(noMemory)settings.baseUrl else memoryEndpoint,modeInstruction=if(noMemory)null else frozenMode,
            modelDirectedTools=explicit==null&&connectedModel()&&!c.temporary,supportsNativeTools=explicit==null&&modelInfo(opt.model)?.supportsTools==true,
            profile=if(noMemory)ProfileMemorySnapshot()else profileMemory,
            imageSettings=imageSettings.takeIf{!imageSettingsSaving&&it.enabled&&it.hasKey&&!c.temporary},explicitImageTurn=explicit))
        if(!started){
            syncGeneration()
            if(run==null){
                error=tr("Не удалось запустить генерацию в фоне. Повтори отправку.","Couldn't start background generation. Send again.")
                input?.isEnabled=true;renderThread();updateSend();showContext()
                scrollEnd()
            }else pollGeneration()
            return
        }
        if(explicit!=null)GenerationCoordinator.snapshot(c.id)?.id?.let{imageComposerMode.launched(explicit,it)}
        if(consumeDraft&&page=="chat"&&resumed&&drawer==null&&atBottom()){
            pendingSentBubble=messages.lastOrNull()?.takeIf{it.role=="user"}?.let{c.id to it.id}
        }
        if(consumeDraft&&page=="chat"&&resumed&&drawer==null&&atBottom())
            GenerationCoordinator.snapshot(c.id)?.id?.let{jobId->
                replyMotion.begin(jobId,c.id)
                replyRevealRun=if(!directTool&&ReplyRevealPreferences.enabled(this)&&ReplyRevealPreferences.motionAllowed(this))
                    ReplyRevealRun(c.id,jobId,ReplyRevealPreferences.speed(this),newAndroidReplyReveal()) else null
            }
        if(consumeDraft&&isAgentChat(c.id)&&page=="chat"&&resumed&&drawer==null)
            pendingAgentSendAck=GenerationCoordinator.snapshot(c.id)?.id
        if(c.temporary)temporaryEndpointConsent[c.id]=settings.baseUrl.trimEnd('/')
        if(selectedMode!=ResearchMode.OFF){
            GenerationCoordinator.snapshot(c.id)?.id?.let{researchJobs[c.id]=it}
            researchModeNext=ResearchMode.OFF
            renderResearchMode()
        }
        error="";stopNote="";usageNote="";contextNote=""
        ui.removeCallbacks(persistDraft)
        hideIme()
        syncGeneration()
        pollGeneration()
        if(!c.temporary)maybeRequestGenerationNotification()
    }

    private fun pollGeneration() {
        ui.removeCallbacks(generationPoll)
        if(resumed&&!destroyed&&(active==null||running.isNotEmpty()||GenerationCoordinator.activeCount()>0||WorkCoordinator.isActive()||
                observedWorkRevision!=WorkCoordinator.revision()))
            ui.post(generationPoll)
    }

    private fun generationPrefix(snapshot:GenerationSnapshot):String {
        val status=visibleResearchStatus(snapshot.researchStatus).takeIf{it.isNotBlank()&&it!=liveProgressEvents.lastOrNull()?.label}.orEmpty()
        val plan=snapshot.researchPlan.trim().takeIf{it.isNotBlank()}?.let{tr("План исследования","Research plan")+"\n"+it}.orEmpty()
        return listOf(status,plan).filter{it.isNotBlank()}.joinToString("\n\n")
    }
    private fun showGenerationNotes(snapshot:GenerationSnapshot?){
        contextNote=snapshot?.contextNote.orEmpty()
        error=if(snapshot?.busy==false)snapshot.failure.orEmpty() else ""
        if(snapshot!=null&&!snapshot.busy&&!snapshot.committed&&snapshot.researchStatus.isNotBlank()&&error.isNotBlank())
            error+="\nДля повторного поиска включи режим заново. Сервис можно сменить в настройках."
        stopNote=if(snapshot?.busy==false&&snapshot.stopped)tr("Генерация остановлена","Generation stopped") else ""
        usageNote=if(snapshot?.busy==false)snapshot.usage?.cachedTokens?.takeIf{it>0}?.let{tr("кеш API: ","API cache: ")+SettingsControlScale.grouped(it)}.orEmpty() else ""
    }

    /** Keep an open history drawer intact even if preparation commits or the reply completes. */
    private fun refreshGenerationChat(stick:Boolean,preserveScroll:Boolean){
        if(page!="chat")return
        val chat=active?.let(::displayedChat) ?:return
        val scrolling=threadScroll
        if(chatViewId!=chat.id||scrolling?.isAttachedToWindow!=true||content?.isAttachedToWindow!=true||
            input?.isAttachedToWindow!=true){openChat(preserveScroll=preserveScroll);return}
        val readPosition=readAnchor(scrolling)
        chatHeaderTitle?.text=if(isAgentChat(chat.id))tr("Агент","Agent") else chatChromeTitle(chat)
        syncingComposer=true
        try{
            input?.let{field->
                if(field.text.toString()!=chat.draft){field.setText(chat.draft);field.setSelection(field.text.length)}
            }
        }finally{syncingComposer=false}
        renderFiles();renderResearchMode();renderChatModeBadge();renderThread()
        updateSend();showContext()
        if(stick)scrollEnd(automatic=true)
        else restoreReadAnchor(scrolling,chat.id,readPosition)
        drawerRefresh?.invoke()
    }

    /**
     * Reconcile a service snapshot with this UI. The service is the single writer for a
     * request. Stream deltas update only the transient TextView, never chat history.
     */
    private fun syncGeneration(repaint:Boolean=true) {
        if(active==null)return
        val snapshots=GenerationCoordinator.snapshots()
        var visibleChanged=false
        var jobsChanged=false
        var visibleDelta:GenerationSnapshot?=null
        val stick=atBottom()
        for(snapshot in snapshots){
            val id=snapshot.chatId
            if(snapshot.thread.temporary&&active?.id!=id){running.remove(id);continue}
            val previous=running[id]
            val viewing=active?.id==id
            val seen=seenRevisions[id] ?:0L
            val finishedResearch=researchJobs[id]==snapshot.id&&!snapshot.busy
            if(finishedResearch)researchJobs.remove(id)
            if(snapshot.busy){
                val changed=previous?.id!=snapshot.id||previous?.committed!=snapshot.committed||seen!=snapshot.revision
                running[id]=snapshot
                if(changed){
                    unsavedGenerations.remove(id)
                    if(viewing){remember(snapshot.thread);showGenerationNotes(snapshot);ui.removeCallbacks(persistDraft);visibleChanged=true}
                    else rememberHistory(snapshot.thread)
                    seenRevisions[id]=snapshot.revision
                    jobsChanged=true
                }else if(viewing)visibleDelta=snapshot
                continue
            }
            // Instant local responses may reach terminal before a commit-frame.
            // Terminal reaction takes priority; never replay an ACK afterwards.
            val initiatedAgentSend=pendingAgentSendAck==snapshot.id
            if(initiatedAgentSend)pendingAgentSendAck=null
            if(!snapshot.committed&&pendingSentBubble?.first==id)pendingSentBubble=null
            if(observedTerminals[id]==snapshot.id&&seen==snapshot.revision&&previous==null)continue
            // A deleted/locally superseded terminal snapshot cannot resurrect a chat.
            if(snapshot.revision!=GenerationCoordinator.revision(id)){
                imageComposerMode.completed(snapshot.id,snapshot.thread,false)
                if(previous?.id==snapshot.id)running.remove(id)
                if(replyRevealRun?.jobId==snapshot.id)replyRevealRun=null
                observedTerminals[id]=snapshot.id
                continue
            }
            if(snapshot.scopeInvalidated){
                imageComposerMode.completed(snapshot.id,snapshot.thread,false)
                if(replyRevealRun?.jobId==snapshot.id)replyRevealRun=null
                reloadAfterScopeInvalidation(snapshot)
                jobsChanged=true
                continue
            }
            val changed=previous?.id==snapshot.id||seen!=snapshot.revision
            val finalMessage=snapshot.thread.messages.lastOrNull()
            imageComposerMode.completed(snapshot.id,snapshot.thread,changed&&snapshot.committed&&!snapshot.stopped&&
                snapshot.failure.isNullOrBlank()&&finalMessage?.role=="assistant"&&validatedGeneratedImage(finalMessage.generatedImage)!=null)
            // Carry an explicit expansion across this exact run's durable
            // handoff, never to an unrelated reply/draft in the same chat.
            if(expandedProgressJobId==snapshot.id){
                if(snapshot.committed&&snapshot.text.isNotBlank()&&finalMessage?.role=="assistant"&&
                    finalMessage.text==snapshot.text&&finalMessage.generationProgress.isNotEmpty())
                    rememberActivityDisclosure("$id:${finalMessage.id}",true)
                expandedProgressJobId=null
            }
            if(snapshot.committed&&snapshot.text.isNotBlank()&&
                !(finalMessage?.role=="assistant"&&finalMessage.text==snapshot.text)){
                if(chats.any{it.id==id}||active?.id==id&&active?.temporary==true)unsavedGenerations[id]=snapshot
            }else unsavedGenerations.remove(id)
            running.remove(id)
            if(changed){
                if(viewing)remember(snapshot.thread) else rememberHistory(snapshot.thread)
            }
            seenRevisions[id]=snapshot.revision
            observedTerminals[id]=snapshot.id
            if(changed&&viewing&&snapshot.committed&&!snapshot.thread.temporary&&
                (ProfileFactPolicy.eligible(snapshot.thread)||
                    snapshot.thread.messages.lastOrNull{it.role=="user"}?.let{AgentActionIntent.parse(it.text) is AgentActionIntent.Remember}==true))
                reloadScopedMemory(force=true)
            if(changed&&!snapshot.committed)persist(snapshot.thread)
            if(viewing){
                if(changed&&snapshot.thread.hasUnifiedWork&&snapshot.text.isBlank())refreshUnifiedWork()
                val durableSuccess=changed&&snapshot.committed&&!snapshot.stopped&&snapshot.failure.isNullOrBlank()&&
                    finalMessage?.role=="assistant"&&finalMessage.text==snapshot.text
                replyRevealRun?.takeIf{it.jobId==snapshot.id&&it.chatId==id}?.let{pacing->
                    // A terminal payload may arrive all at once. History and
                    // composer still reconcile immediately; only the saved
                    // paragraph may take a short, one-shot visual reveal.
                    replyRevealRun=null
                    val last=finalMessage
                    if(durableSuccess&&repaint&&stick&&replyMotionAllowed()&&ReplyRevealPreferences.motionAllowed(this)&&
                        last!=null&&last.answerPassport?.status=="completed"&&last.weatherCard==null&&last.routeCard==null&&
                        last.alarmReceipt==null&&last.timerReceipt==null&&last.calculatorValue==null&&
                        last.chatArtifact==null&&last.chatArtifactBatch.isEmpty()){
                        savedReplyReveal=SavedReplyReveal(id,last.id,pacing.speed,pacing.reveal)
                    }
                }
                val phase=replyMotion.finish(snapshot.id,id,durableSuccess,repaint&&stick&&replyMotionAllowed())
                if(phase!=ReplyMotionGate.Terminal.NONE&&finalMessage!=null)
                    pendingReplyMotion=Triple(id,finalMessage.id,phase)
                if(changed&&(previous?.id==snapshot.id||initiatedAgentSend)&&isAgentChat(id)&&repaint&&resumed&&page=="chat"&&drawer==null&&!snapshot.stopped){
                    val durableReply=snapshot.committed&&snapshot.text.isNotBlank()&&finalMessage?.role=="assistant"&&finalMessage.text==snapshot.text
                    val state=when{
                        durableReply&&snapshot.failure.isNullOrBlank()->SparkMascotView.State.COMPLETED
                        !snapshot.failure.isNullOrBlank()&&(!durableReply||finalMessage?.answerPassport?.status in setOf("partial","error","failed"))->SparkMascotView.State.ERROR
                        else->null
                    }
                    if(state!=null)pendingAgentTerminal=snapshot.id to state
                    if(durableReply&&snapshot.failure.isNullOrBlank()&&finalMessage?.alarmReceipt!=null)
                        pendingAlarmReceiptAnimation=finalMessage.id
                }
                showGenerationNotes(snapshot)
                if(finishedResearch&&!snapshot.committed&&error.isNotBlank()&&!error.contains("включи режим заново"))
                    error+="\nДля повторного поиска включи режим заново."
                visibleChanged=visibleChanged||changed
            }
            jobsChanged=jobsChanged||changed
        }
        if(!repaint)return
        if(page=="chat"){
            if(visibleChanged)refreshGenerationChat(stick,!stick)
            else visibleDelta?.let{delta->if(renderTransient(delta)&&stick)scrollEnd(automatic=true)}
            if(jobsChanged){updateSend();drawerRefresh?.invoke()}
        }else if(page=="settings"&&jobsChanged)refreshSettingsGenerationNotice()
        else if(page=="work"&&jobsChanged)drawerRefresh?.invoke()
    }

    /** Reject a stale scope only for its own chat; don't overwrite another draft or
     * replace the current selection when an unrelated job fails. */
    private fun reloadAfterScopeInvalidation(snapshot:GenerationSnapshot){
        val id=snapshot.chatId
        running.remove(id);seenRevisions[id]=snapshot.revision;observedTerminals[id]=snapshot.id
        unsavedGenerations.remove(id)
        val attempted=chats.firstOrNull{it.id==id}
        invalidating.add(id)
        if(active?.id==id){ui.removeCallbacks(persistDraft);memoryReady=false;memory="";memoryLoadSerial++}
        updateSend()
        disk.execute{
            val loaded=runCatching{store.listProjects() to store.getChat(id)}
            main{
                loaded.onSuccess{(loadedProjects,durable)->
                    projects=loadedProjects
                    invalidating.remove(id)
                    if(durable!=null){
                        val recover=attempted?.takeIf{
                            durable.id==it.id&&durable.projectId==it.projectId&&durable.messages==it.messages&&
                            durable.draft.isBlank()&&durable.draftAttachments.isEmpty()&&it.draftAttachments.isEmpty()
                        }
                        val restored=if(recover!=null)durable.copy(draft=recover.draft) else durable
                        if(active?.id==id){markActive(restored);reloadScopedMemory(force=true);showGenerationNotes(snapshot)
                            if(page=="chat")refreshProjectChrome() else if(page=="settings")openSettings()
                        }else rememberHistory(restored)
                    }else{
                        chats=chats.filterNot{it.id==id}
                        if(active?.id==id){
                            active=null
                            val replacement=chats.firstOrNull{!isAgentChat(it.id)}
                            if(replacement!=null){markActive(replacement);if(page=="chat")openChat()}else if(page=="chat")newChat(null)
                        }
                    }
                    toast(snapshot.failure ?: "Контекст изменился. Открой чат и повтори отправку.")
                    drawerRefresh?.invoke();updateSend();showContext()
                }.onFailure{
                    toast("Не удалось обновить чат. Перезапусти приложение.")
                    // Keep this chat invalidating, while the unrelated chat is usable.
                    updateSend()
                }
            }
        }
    }

    private fun stopGeneration() {
        val id=active?.id ?:return
        val job=GenerationCoordinator.snapshot(id)?.takeIf{it.busy} ?:return
        // Stop is bound to the visible chat and exact generation ID.
        GenerationCoordinator.cancel(id,job.id)
        pollGeneration()
    }

    private fun generationNotificationsEnabled():Boolean =
        (getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).areNotificationsEnabled()

    private fun maybeRequestGenerationNotification() {
        if(Build.VERSION.SDK_INT<33||!resumed||isFinishing||
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==android.content.pm.PackageManager.PERMISSION_GRANTED)return
        val pref=getPreferences(MODE_PRIVATE)
        if(pref.getBoolean("generation_notification_requested",false))return
        pref.edit().putBoolean("generation_notification_requested",true).apply()
        // The request is already in its service; notification permission is optional.
        toast("Разреши уведомления, чтобы видеть генерацию в фоне")
        runCatching { requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),905) }
    }


    companion object{
        const val EXTRA_MODE="dev.lumen.chat.open_mode"
        // Process-only session identity/consent. Never written to disk or an
        // Android notification, Intent extra, preferences or saved instance state.
        @Volatile private var temporaryRecreationId:String?=null
        private val temporaryProviderConsent=HashMap<String,String>()
        private const val AGENT_MEMORY_REQUEST=76
        private const val WIDGET_EXPORT_REQUEST=82
        private const val ORIGINAL_EXPORT_REQUEST=83
        private const val UNIFIED_ARTIFACT_REQUEST=86
        private const val IMAGE_EXPORT_REQUEST=87
        private const val ALARM_SETTINGS_REQUEST=77
        private const val ALARM_NOTIFICATION_REQUEST=906
        private const val DIAGNOSTIC_EXPORT_REQUEST=85
        private const val CRASH_EXPORT_REQUEST=88
        private object DiagnosticExport{
            @Volatile var pending:String?=null
            @Volatile var crashPending:String?=null
            @Volatile var inFlight=false
        }
    }

}
