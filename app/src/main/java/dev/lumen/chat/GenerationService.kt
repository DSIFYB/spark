package dev.lumen.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Same-process handoff. Activity holds a revision of the last applied snapshot; the Service
 * owns all preparation, message commits, API streaming and eventual assistant persistence. */
internal object GenerationCoordinator {
    const val EXTRA_CHAT_ID = "dev.lumen.chat.generation.chat_id"
    internal const val EXTRA_JOB_ID = "dev.lumen.chat.generation.job_id"
    internal const val ACTION_START = "dev.lumen.chat.generation.START"
    internal const val ACTION_STOP = "dev.lumen.chat.generation.STOP"
    internal val ledger = GenerationLedger()
    private val recoveryLock=Any()
    private var recoveryDone=false

    fun recoverPartials(store:ChatStore):PartialRecoveryReport=synchronized(recoveryLock){
        if(recoveryDone)return@synchronized PartialRecoveryReport()
        // Boot-only, before history hydration; never recover the journal of
        // a live foreground task during Activity re-creation.
        var restored=0;var unreadable=0
        val ids=try{store.partialChatIds()}catch(_:Exception){unreadable++;emptyList()}
        for(id in ids)ledger.mutateIfIdle(listOf(id)){
            try{if(store.recoverPartialGeneration(id))restored++}catch(_:Exception){unreadable++}
        }
        if(ledger.activeCount()==0)runCatching{store.pruneGeneratedImages()}
        recoveryDone=true
        PartialRecoveryReport(restored,unreadable)
    }

    fun start(context: Context, request: GenerationRequest): Boolean {
        val job=WorkExecutionLease.whileChatAllowed {
            if(ArenaComparisonLease.hasActiveComparison())null else ledger.begin(request)
        } ?: return false
        return try {
            // Call directly from the visible Activity, not after lengthy disk/network work.
            // The intent carries only a process-local job id, never a secret or prompt.
            val app=context.applicationContext
            app.startForegroundService(Intent(app,GenerationService::class.java).apply {
                action=ACTION_START
                putExtra(EXTRA_JOB_ID,job.id)
            })
            // A process-local reservation must not survive forever if Android never delivers
            // the start. Only an unclaimed job expires, never a worker or newer request.
            Handler(Looper.getMainLooper()).postDelayed({ledger.expireUnclaimed(job.id)},15_000L)
            true
        } catch (_:Exception) {
            ledger.launchFailed(job,"Не удалось запустить фоновую генерацию. Открой приложение и повтори отправку.")
            false
        }
    }

    fun snapshot(chatId:String):GenerationSnapshot?=ledger.snapshot(chatId)
    fun snapshots():List<GenerationSnapshot> = ledger.snapshots()
    fun activeSnapshots():List<GenerationSnapshot> = ledger.activeSnapshots()
    fun activeCount():Int=ledger.activeCount()
    fun isBusy(chatId:String):Boolean=ledger.isBusy(chatId)
    fun canStart(chatId:String):Boolean=ledger.canStart(chatId)
    fun revision(chatId:String):Long=ledger.revision(chatId)
    fun cancel(chatId:String,jobId:Long?=null)=ledger.cancel(chatId,jobId)
    fun saveIfCurrent(chatId:String,observedRevision:Long,save:()->Unit):Boolean=ledger.saveIfCurrent(chatId,observedRevision,save)
    fun mutateIfCurrent(expected:Map<String,Long>,action:()->Unit):Boolean=ledger.mutateIfCurrent(expected,action)
    fun mutateIfIdle(chatIds:Collection<String>,action:()->Unit):Boolean=ledger.mutateIfIdle(chatIds,action)
    fun forgetChat(chatId:String):Boolean=ledger.forgetChat(chatId)

    // Legacy single-job fixture compatibility. UI always scopes operations explicitly.
    fun snapshot():GenerationSnapshot?=ledger.snapshot()
    fun revision():Long=ledger.revision()
    fun cancel()=ledger.cancel()
    fun saveIfCurrent(observedRevision:Long,save:()->Unit):Boolean=ledger.saveIfCurrent(observedRevision,save)
}

/** Android-visible foreground task. No automatic replay after a process death or force-stop. */
class GenerationService : Service() {
    // At most two distinct chat requests; no per-chat thread proliferation.
    private val worker=ThreadPoolExecutor(GenerationLedger.MAX_ACTIVE,GenerationLedger.MAX_ACTIVE,
        0L,TimeUnit.MILLISECONDS,ArrayBlockingQueue<Runnable>(GenerationLedger.MAX_ACTIVE))
    private val main=Handler(Looper.getMainLooper())
    private data class Slot(val jobId:Long,val notificationId:Int,val note:Notification,
        var wakeLock:PowerManager.WakeLock?=null,var timeout:Runnable?=null)
    // Only touched on the service main thread.
    private val running=LinkedHashMap<Long,Slot>()
    private var foregroundId:Int?=null
    private var nextNotificationId=1243
    private var latestStartId=0
    private var destroyed=false
    private val pendingIdleCheck=Runnable{stopIfIdle()}

    override fun onBind(intent:Intent?):IBinder? = null

    override fun onStartCommand(intent:Intent?, flags:Int, startId:Int):Int {
        latestStartId=startId
        val id=intent?.getLongExtra(GenerationCoordinator.EXTRA_JOB_ID,-1L) ?: -1L
        if(intent?.action==GenerationCoordinator.ACTION_STOP){
            GenerationCoordinator.ledger.cancel(id)
            stopIfIdle()
            return START_NOT_STICKY
        }
        if(intent?.action!=GenerationCoordinator.ACTION_START){
            stopIfIdle()
            return START_NOT_STICKY
        }
        val job=GenerationCoordinator.ledger.claim(id)
        if(job==null){stopIfIdle();return START_NOT_STICKY}
        // Retire finished workers before assigning a new notification. A terminal ledger
        // snapshot can be visible just before its worker posts the cleanup callback.
        running.keys.toList().filterNot(GenerationCoordinator.ledger::running).forEach(::finishService)
        val note=try{createNotification(job)}catch(_:Exception){
            GenerationCoordinator.ledger.launchFailed(job,"Не удалось показать фоновую задачу. Повтори отправку.")
            stopIfIdle();return START_NOT_STICKY
        }
        val slot=Slot(id,nextNotificationId++,note)
        try{
            val primary=running.values.firstOrNull{it.notificationId==foregroundId}
            if(primary==null)promote(slot)
            else{
                // Service is already foreground. Keep the primary notification alive,
                // post independent secondary notification (permission denial is nonfatal).
                promote(primary)
                runCatching{notificationManager().notify(slot.notificationId,slot.note)}
            }
        }catch(_:Exception){
            GenerationCoordinator.ledger.launchFailed(job,"Android не разрешил фоновую генерацию. Повтори отправку.")
            stopIfIdle();return START_NOT_STICKY
        }
        running[id]=slot
        main.removeCallbacks(pendingIdleCheck)
        slot.timeout=Runnable{GenerationCoordinator.ledger.timeout(id)}.also{main.postDelayed(it,30L*60L*1000L)}
        slot.wakeLock=acquireWakeLock()
        try{
            worker.execute{
                try{
                val app=applicationContext
                val store by lazy(LazyThreadSafetyMode.NONE){ChatStore(app)}
                GenerationWorkerExecution.run(GenerationCoordinator.ledger,job,{GenerationWorkerStorage(store)}){storage->
                // Do not initialize optional file/SAF dependencies for a
                // plain text message. If a tool needs them, the runner will
                // handle that exact reader failure, not call it a chat crash.
                val importer by lazy(LazyThreadSafetyMode.NONE){AttachmentImporter(app)}
                val imageStore by lazy(LazyThreadSafetyMode.NONE){GeneratedImageStore(app)}
                val documentReader by lazy(LazyThreadSafetyMode.NONE){DocumentAccess(app,cancellationCheck=job.call::check)}
                fun createGeneratedImage(choice:SparkImageSettings,brief:String,call:ApiCall,target:SparkImageTarget?=null):GeneratedChatImage {
                        val ticket=SparkApiDiagnostics.beginLocalAction("generate_image")
                        return try{
                            call.check()
                            val source=if(target==null)null else (loadImageReference(job.request,store,imageStore,target,brief,call)
                                ?:throw SparkImageFailure("Предыдущий PNG больше не подтверждён. Правка не отправлена.","rejected"))
                            // Same frozen image model/key revision, rechecked after the bounded PNG read.
                            val connection=store.imageConnection(choice)
                                ?:throw SparkImageFailure("Настройки изображения изменились или ключ недоступен. Запрос не отправлен.","key_rejected")
                            val secret=job.request.config.apiKey.trim()
                            if(brief.contains(connection.apiKey)||secret.isNotBlank()&&brief.contains(secret))
                                throw SparkImageFailure("Описание для генерации содержит ключ. Запрос не отправлен.","rejected")
                            call.check()
                            if(target==null&&job.request.explicitImageTurn!=null&&!confirmExplicitImageGeneration(job.request,store,brief,call))
                                throw SparkImageFailure("Чат или запрос Image изменился. Новое изображение не отправлено.","rejected")
                            val bytes=if(source==null)TookenImageClient.generate(connection,brief,call,{SparkApiDiagnostics.status(ticket,it)})
                                else TookenImageClient.edit(connection,brief,source,call,{SparkApiDiagnostics.status(ticket,it)})
                            imageStore.save(bytes,call).also{SparkApiDiagnostics.finishLocalAction(ticket,"ok","completed")}
                        }catch(e:Exception){
                            val stop=e is java.util.concurrent.CancellationException
                            SparkApiDiagnostics.finishLocalAction(ticket,if(stop)"cancelled" else "error",
                                if(stop)"cancelled" else (e as? SparkImageFailure)?.diagnosticCode?:"execution_failed")
                            throw e
                        }
                }
                val backend=GenerationBackend(
                    partialSink=ChatGenerationCheckpoint(store,job.request,job.assistantId),
                    save=storage::save,
                    readImage={importer.loadImage(it)},
                    committed={ request ->
                        // Same activity-private preferences name (passed as localClassName).
                        // Set scope only after the actual user turn is durably committed.
                        if(!request.thread.temporary&&request.providerPreferencesName.isNotBlank()) {
                            app.getSharedPreferences(request.providerPreferencesName,Context.MODE_PRIVATE).edit()
                                .putString("last_endpoint:"+request.thread.id,request.config.baseUrl.trimEnd('/')).apply()
                        }
                    },
                    stream={ request, messages, call, onDelta ->
                        ApiClient.stream(request.config,request.settings.model,messages,request.effort,request.settings.temperature,call,onDelta)
                    },
                    elapsedMillis=SystemClock::elapsedRealtime,
                    readPage={url,key,api->SparkApiDiagnostics.measureLocal("read_page"){PublicPageReader.read(url,key,api)}},
                    readUnifiedWorkContext={request->
                        job.call.check()
                        val history=WorkspaceRepository(app).listUnifiedWork(request.thread)
                        job.call.check()
                        UnifiedConversation.fromWork(request.thread,history,request.config.baseUrl,request.settings.model,
                            request.config.apiKey.trim())
                    },
                    prepareWorkspaceTask={request,submitted,call->
                        UnifiedWorkspaceDispatch.prepare(store,WorkspaceRepository(app),importer,request,submitted,call)
                    },
                    startWorkspaceTask={task->WorkCoordinator.start(app,task.id)},
                    documentAccess=DocumentToolProtocol.Backend(
                        describe={attachment->SparkApiDiagnostics.measureLocal("document_inspect"){job.call.check();documentReader.describe(attachment).also{job.call.check()}}},
                        read={attachment,start,end->SparkApiDiagnostics.measureLocal("document_read"){job.call.check();documentReader.read(attachment,start,end).also{job.call.check()}}},
                        search={attachment,query,start->SparkApiDiagnostics.measureLocal("document_search"){job.call.check();documentReader.search(attachment,query,start).also{job.call.check()}}}
                    ),
                    // Freeze the selected anonymous provider with this request, not
                    // whatever setting is changed while a foreground task is running.
                    search={query,limit,api->SparkApiDiagnostics.measureLocal("search"){WebSearchClient.search(query,limit,api,job.request.settings.webSearchProvider)}},
                    streamEffort={ request,messages,effort,call,onDelta ->
                        ApiClient.stream(request.config,request.settings.model,messages,effort,request.settings.temperature,call,onDelta)
                    },
                    scopeCheck=storage::scopeCheck,
                    streamInfo={ request,messages,effort,call,onInfo,onDelta ->
                        ApiClient.streamWithInfo(request.config,request.settings.model,messages,effort,request.settings.temperature,call,onInfo,onDelta)
                    },
                    planInfo={request,messages,effort,call,onInfo,onDelta ->
                        ApiClient.streamWithInfo(request.config,request.settings.model,messages,effort,request.settings.temperature,call,onInfo,onDelta)
                    },
                    nativeStream={request,messages,effort,call,mode,info,calls,delta->
                        ApiClient.streamNative(request.config,request.settings.model,messages,effort,request.settings.temperature,call,mode,info,calls,delta)
                    },
                    localActionAuthorization={request->
                        val m=request.messages.lastOrNull()
                        if(request.consumeDraft&&isPermanentAgent(request.thread)&&m?.role=="user"&&m.attachments.isEmpty()&&
                            m.text==request.thread.draft.trim()){
                            when {
                                AgentTimerIntent.resolve(request.thread,request.messages)!=null -> "timer"
                                AgentAlarmIntent.resolve(request.thread,request.messages)!=null -> "alarm"
                                else -> null
                            }
                        }else null
                    },
                    localAuthorizedAction={name,request,call,progress->
                        val m=request.messages.lastOrNull()
                        // Revalidate the exact committed message and permanent Agent
                        // scope. Historical model prose is never an authorization.
                        if(!request.consumeDraft||!isPermanentAgent(request.thread)||request.researchMode!=ResearchMode.OFF||
                            m?.role!="user"||m.attachments.isNotEmpty()||m.text!=request.thread.draft.trim()||
                            request.messages.dropLast(1)!=request.thread.messages)
                            GenerationToolResult("Локальная команда не разрешена.",failed=true)
                        else when(name){
                            "alarm"->{
                                // Same durable scope as contextual timer: only the exact committed
                                // Agent turn and adjacent validated typed receipt may name a target.
                                val stored=store.getChat(request.thread.id)?.takeIf{
                                    !it.temporary&&isPermanentAgent(it)&&sameChatLineage(request.messages,it.messages)
                                }
                                val command=stored?.let{AgentAlarmIntent.resolve(it,it.messages)}
                                if(command==null)GenerationToolResult("Команда будильника не разрешена.",failed=true)
                                else{
                                    call.check();progress("Проверяю расписание")
                                    val result=SparkAlarms.execute(app,command,m.id)
                                    GenerationToolResult(result.text,failed=!result.success,alarmReceipt=result.alarmReceipt)
                                }
                            }
                            "timer"->{
                                // The only contextual authority is a local receipt in
                                // committed history, matching the same turn snapshot.
                                val stored=store.getChat(request.thread.id)?.takeIf{
                                    !it.temporary&&isPermanentAgent(it)&&sameChatLineage(request.messages,it.messages)
                                }
                                val command=stored?.let{AgentTimerIntent.resolve(it,it.messages)}
                                if(command==null)GenerationToolResult("Команда таймера не разрешена.",failed=true)
                                else{
                                    call.check()
                                    progress(if(command is AgentTimerIntent.Command.Create)"Назначаю таймер" else "Проверяю таймеры")
                                    // Stable, durable user-message ID: registration is
                                    // idempotent and does not occupy generation capacity.
                                    val result=SparkTimers.execute(app,command,m.id)
                                    if(result.success&&result.timerReceipt!=null)progress("Таймер запущен")
                                    GenerationToolResult(result.text,failed=!result.success,timerReceipt=result.timerReceipt)
                                }
                            }
                            else->GenerationToolResult("Локальная команда не разрешена.",failed=true)
                        }
                    },
                    rememberProfileFact={request,fact->
                        val m=request.messages.lastOrNull()
                        request.consumeDraft&&!request.thread.temporary&&request.profile.enabled&&m?.role=="user"&&m.attachments.isEmpty()&&
                            store.rememberProfileFactIfCurrent(request.config.baseUrl,request.thread.id,m.id,fact)
                    },
                    agentAction={command,request,call,progress->
                        val result=AgentLocalActions.execute(app,store,request,command,call,progress)
                        GenerationToolResult(text=result.text,weatherCard=result.weatherCard,failed=!result.successful,weatherScheduleChoices=result.weatherScheduleChoices)
                    },
                    tool={ intent,call,progress ->
                        call.check()
                        when(intent){
                            is DirectToolIntent.Weather -> {
                                val request=job.request
                                val agent=isPermanentAgent(request.thread)
                                val notes=if(store.settings().memoryEnabled&&!request.thread.temporary){
                                    if(agent)store.agentMemoryFor(request.config.baseUrl).contextText()
                                    else store.chatContextMemoryFor(request.config.baseUrl,request.thread.id)
                                }else ""
                                val resolved=if(store.settings().memoryEnabled&&!request.thread.temporary)
                                    ChatRememberPolicy.weatherFromHistory(intent.intent,notes,request.thread.messages,request.config.apiKey)
                                    else intent.intent
                                // Global Agent schedule must not leak into an ordinary/project chat.
                                val selected=if(agent&&resolved.cityQuery==null&&resolved.unsupportedReason==null&&store.settings().memoryEnabled)
                                    AgentWeatherStore.city(app) else null
                                val result=WeatherChatTool.lookup(resolved,selected,call,progress)
                                call.check()
                                GenerationToolResult(result.text,result.card,
                                    failed=result is WeatherChatResult.Unavailable&&intent.intent.unsupportedReason==null,
                                    awaitingWeatherCity=result is WeatherChatResult.Clarify)
                            }
                            is DirectToolIntent.Calculate -> {
                                progress("Вычисляю выражение на устройстве")
                                val outcome=NativeCalculator.evaluate(intent.expression)
                                call.check()
                                val failed=outcome is CalculatorOutcome.Error &&
                                    outcome.code in setOf("native_unavailable","bridge_protocol","invalid_pointer","internal","bridge_output_limit")
                                if(outcome is CalculatorOutcome.Value)progress("Вычисление завершено")
                                GenerationToolResult(CalculatorIntent.format(intent.expression,outcome),failed=failed,
                                    calculatorValue=(outcome as? CalculatorOutcome.Value)?.let{CalculatorChatValue(it.numerator,it.denominator)})
                            }
                            is DirectToolIntent.CalculateSequence -> {
                                val result=CalculatorSequence.execute(intent.request,NativeCalculator::evaluate,call::check,progress)
                                call.check()
                                GenerationToolResult(result.text,failed=result.failed,calculatorValue=result.value)
                            }
                            is DirectToolIntent.Route -> {
                                val result=RouteChatTool.lookup(intent.intent,call,progress)
                                call.check()
                                GenerationToolResult(result.text,failed=result.unavailable&&intent.intent.unsupportedReason==null,routeCard=result.card)
                            }
                        }
                    },
                    createArtifact={ draft -> ChatArtifact.create(app,draft) },
                    discardArtifact={ record -> ChatArtifact.discard(app,record) },
                    generateImage={choice,brief,call->createGeneratedImage(choice,brief,call)},
                    discardImage={record->store.pruneGeneratedImages(setOf(record.id))},
                    editImage={choice,brief,target,call->createGeneratedImage(choice,brief,call,target)},
                    calculatorAvailable=NativeCalculator::isAvailable,
                    modelCalculate={ expression,call ->
                        call.check()
                        NativeCalculator.evaluate(expression).also{call.check()}
                    }
                )
                GenerationRunner.run(GenerationCoordinator.ledger,job,backend)
                }
                }finally{
                    main.post{finishService(id)}
                }
            }
        }catch(_:Exception){
            GenerationCoordinator.ledger.launchFailed(job,"Не удалось запустить поток генерации. Повтори отправку.")
            finishService(id)
        }
        return START_NOT_STICKY
    }

    private fun notificationManager():NotificationManager=getSystemService(NotificationManager::class.java)

    private fun promote(slot:Slot){
        val old=foregroundId
        if(Build.VERSION.SDK_INT>=29)startForeground(slot.notificationId,slot.note,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(slot.notificationId,slot.note)
        foregroundId=slot.notificationId
        // Never cancel the old primary until the replacement is established.
        if(old!=null&&old!=slot.notificationId&&running.values.none{it.notificationId==old})
            runCatching{notificationManager().cancel(old)}
    }

    private fun createNotification(job:GenerationLedger.Job):Notification {
        val manager=getSystemService(NotificationManager::class.java)
        val channel=NotificationChannel(CHANNEL_ID,SparkLocale.t(this,"Генерация ответов","Response generation"),NotificationManager.IMPORTANCE_LOW).apply {
            description=SparkLocale.t(this@GenerationService,"Показывает, когда Spark получает ответ в фоне.","Shown while Spark receives a response in the background.")
            lockscreenVisibility=Notification.VISIBILITY_SECRET
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
        val open=PendingIntent.getActivity(this,job.id.toInt(),Intent(this,MainActivity::class.java).apply {
            flags=Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(GenerationCoordinator.EXTRA_CHAT_ID,job.request.thread.id)
        },PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // Distinct immutable notification action for each job; stale taps cannot stop a later job.
        val stop=PendingIntent.getService(this,job.id.toInt(),Intent(this,GenerationService::class.java).apply {
            action=GenerationCoordinator.ACTION_STOP
            putExtra(GenerationCoordinator.EXTRA_JOB_ID,job.id)
        },PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Monolith")
            .setContentText(SparkLocale.t(this,"Генерация ответа продолжается","Generating response"))
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause,SparkLocale.t(this,"Остановить","Stop"),stop).build())
            .build()
    }

    private fun acquireWakeLock():PowerManager.WakeLock?=runCatching {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Lumen:Generation").apply {
            setReferenceCounted(false)
            acquire(15L*60L*1000L)
        }
    }.getOrNull()

    private fun release(slot:Slot){
        slot.timeout?.let(main::removeCallbacks);slot.timeout=null
        val held=slot.wakeLock;slot.wakeLock=null
        if(held!=null)runCatching{if(held.isHeld)held.release()}
    }

    private fun finishService(id:Long){
        val slot=running.remove(id)?:return
        release(slot)
        if(foregroundId==slot.notificationId){
            val replacement=running.values.firstOrNull{GenerationCoordinator.ledger.running(it.jobId)}
                ?:running.values.firstOrNull()
            if(replacement!=null){
                // If promotion unexpectedly fails keep old primary; remaining worker
                // still has its own note and can finish without losing foreground.
                runCatching{promote(replacement)}
            }
        }
        if(foregroundId!=slot.notificationId)runCatching{notificationManager().cancel(slot.notificationId)}
        // A reserved job may not have received ACTION_START yet. Keep foreground
        // until that reservation starts, expires, or all owned workers finish.
        stopIfIdle()
    }

    private fun stopIfIdle(){
        main.removeCallbacks(pendingIdleCheck)
        if(destroyed||running.isNotEmpty())return
        if(GenerationCoordinator.ledger.activeCount()!=0){
            // The coordinator expires an undelivered reservation after 15 seconds.
            // If that was the last pending job, retire an otherwise idle foreground.
            main.postDelayed(pendingIdleCheck,16_000L)
            return
        }
        // Android startId also prevents stopping a newer queued start.
        if(latestStartId!=0&&stopSelfResult(latestStartId)){
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundId?.let{id->runCatching{notificationManager().cancel(id)}}
            foregroundId=null
        }
    }

    override fun onDestroy(){
        destroyed=true
        main.removeCallbacks(pendingIdleCheck)
        // Only this service's claimed workers are cancelled. A newer process-local
        // reservation racing service teardown has its own start and timeout.
        running.values.toList().forEach{slot->
            GenerationCoordinator.ledger.cancel(slot.jobId)
            release(slot)
            runCatching{notificationManager().cancel(slot.notificationId)}
        }
        running.clear()
        worker.shutdown()
        stopForeground(STOP_FOREGROUND_REMOVE)
        foregroundId?.let{id->runCatching{notificationManager().cancel(id)}}
        foregroundId=null
        super.onDestroy()
    }

    private companion object{
        const val CHANNEL_ID="lumen_generation"
    }
}
