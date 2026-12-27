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

/** Task ID only in Intent; selected material, prompt and provider key remain private.
 * One active Work task, no replay after process death. Explicit resume is the user's action. */
internal object WorkCoordinator {
    const val EXTRA_TASK_ID="work_task_id"
    private const val EXTRA_RUN_ID="dev.lumen.chat.work.run"
    private const val START="dev.lumen.chat.work.START"
    private const val STOP="dev.lumen.chat.work.STOP"
    internal class Run(val taskId:String){
        val id=newLocalId()
        val lease=Any()
        val call=ApiCall()
        val progress=WorkLiveTracker(SystemClock::elapsedRealtime)
        @Volatile var timedOut=false
        @Volatile var serviceInterrupted=false
        var claimed=false
    }
    private val lock=Any()
    private var active:Run?=null
    private var stateRevision=0L
    internal fun revision():Long=synchronized(lock){stateRevision}
    private val recoveryLock=Any()
    private var recovered=false

    fun activeTaskId():String?=synchronized(lock){active?.taskId}
    fun isActive():Boolean=synchronized(lock){active!=null}
    fun liveProgress(taskId:String):WorkLiveProgress?=synchronized(lock){active?.takeIf{it.taskId==taskId}?.progress?.snapshot()}
    fun isStopping(taskId:String):Boolean=synchronized(lock){active?.takeIf{it.taskId==taskId}?.call?.isCanceled==true}
    fun recover(context:Context):Int=synchronized(recoveryLock){
        if(recovered)return@synchronized 0
        val app=context.applicationContext
        val repo=WorkspaceRepository(app)
        // A previous explicit deletion can be durably committed before a crash.
        // Cleanup is idempotent and only for that exact validated tombstone.
        runCatching{repo.finishDeletedWork{clearTaskDrafts(app,it)}}
        repo.recoverInterrupted().also{recovered=true}
    }

    private fun clearTaskDrafts(context:Context,taskId:String):Boolean{
        val pending=context.getSharedPreferences("spark_work_pending_addenda",Context.MODE_PRIVATE).edit().remove(taskId).commit()
        val draft=context.getSharedPreferences("spark_work_addition_drafts",Context.MODE_PRIVATE).edit().remove(taskId).remove(taskId+":context").commit()
        val compose=WorkActivity.clearLinkedComposeDraft(context,taskId)
        return pending&&draft&&compose
    }

    /** Same exact reservation lock as start(). A queued DRAFT and a running task
     * cannot be deleted; other Work, Chat or Agent requests do not block deletion. */
    fun deleteTask(context:Context,taskId:String):WorkDeleteResult=synchronized(lock){
        if(!validLocalId(taskId))return@synchronized WorkDeleteResult.NOT_FOUND
        if(active?.taskId==taskId)return@synchronized WorkDeleteResult.BLOCKED_ACTIVE
        val app=context.applicationContext
        WorkspaceRepository(app).deleteWorkConversation(taskId,active?.taskId){clearTaskDrafts(app,it)}
    }

    /** Same reservation lock as starts and ordinary Work deletes. Never
     * sweep another conversation's task during a unified history deletion. */
    internal fun deleteUnifiedChatWork(context:Context,chat:ChatThread):Boolean=synchronized(lock){
        val app=context.applicationContext
        val repo=WorkspaceRepository(app)
        val history=repo.listReadableWorkTasks()
        if(history.unreadable>0&&(chat.hasUnifiedWork||chat.legacyWorkRootId!=null))return@synchronized false
        val groups=workConversations(history.tasks).filter{UnifiedConversation.matches(chat,it)}
        if(groups.any{g->g.turns.any{it.id==active?.taskId}})return@synchronized false
        groups.all{g->
            when(repo.deleteWorkConversation(g.id,active?.taskId){clearTaskDrafts(app,it)}){
                WorkDeleteResult.DELETED,WorkDeleteResult.CLEANUP_PENDING->true
                else->false
            }
        }
    }

    /** Called only by explicit user Start/Resume from a visible Activity. */
    fun start(context:Context, taskId:String):Boolean {
        if(!validLocalId(taskId))return false
        val app=context.applicationContext
        val run=synchronized(lock){
            if(active!=null)return false
            if(!runCatching{WorkspaceRepository(app).hasWorkTaskRecord(taskId)}.getOrDefault(false))return false
            Run(taskId).takeIf{candidate->
                WorkExecutionLease.tryAcquireWork(candidate.lease){
                    !ArenaComparisonLease.hasActiveComparison()
                }
            }?.also{active=it;stateRevision++}?:return false
        }
        return try{
            app.startForegroundService(Intent(app,WorkService::class.java).apply{action=START;putExtra(EXTRA_RUN_ID,run.id)})
            val id=run.id
            Handler(Looper.getMainLooper()).postDelayed({
                val expired=synchronized(lock){
                    active?.takeIf{it.id==id&&!it.claimed}?.also{active=null;stateRevision++;WorkExecutionLease.releaseWork(it.lease)}
                }
                if(expired!=null)recordLaunchFailure(app,expired.taskId,"Android не запустил фоновую задачу. Продолжение только вручную.")
            },15_000L)
            true
        }catch(_:Exception){
            finish(run)
            recordLaunchFailure(app,taskId,"Не удалось запустить фоновую работу. Открой приложение и повтори запуск.")
            false
        }
    }

    fun cancel(taskId:String):Boolean{
        val run=synchronized(lock){active?.takeIf{it.taskId==taskId}}?:return false
        run.call.cancel();return true
    }
    internal fun cancelRun(id:String?){synchronized(lock){active?.takeIf{it.id==id}}?.call?.cancel()}
    internal fun claim(id:String?):Run?=synchronized(lock){
        active?.takeIf{it.id==id&&!it.claimed}?.also{it.claimed=true}
    }
    internal fun running(id:String)=synchronized(lock){active?.id==id}
    internal fun finish(run:Run)=synchronized(lock){
        if(active===run){active=null;stateRevision++;WorkExecutionLease.releaseWork(run.lease)}
    }
    internal fun runId(intent:Intent?)=intent?.getStringExtra(EXTRA_RUN_ID)
    internal fun isStart(intent:Intent?)=intent?.action==START
    internal fun isStop(intent:Intent?)=intent?.action==STOP
    internal fun stopIntent(context:Context,run:Run)=Intent(context,WorkService::class.java).apply{
        action=STOP;putExtra(EXTRA_RUN_ID,run.id)
    }

    private fun persistFailure(context:Context,taskId:String,message:String,owned:Boolean){
        val repo=WorkspaceRepository(context.applicationContext)
        val task=repo.get(taskId)?:return
        if(owned&&task.status in setOf(WorkStatus.PLANNING,WorkStatus.RUNNING)){
            repo.compareAndSet(task.id,task.revision){it.copy(status=WorkStatus.INTERRUPTED,error=message,
                steps=it.steps.map{s->if(s.status==WorkStepStatus.RUNNING)s.copy(status=WorkStepStatus.INTERRUPTED)else s},
                events=it.events+WorkEvent(message=message))}
        }else if(task.status in setOf(WorkStatus.DRAFT,WorkStatus.FAILED,WorkStatus.STOPPED,WorkStatus.INTERRUPTED)){
            repo.compareAndSet(task.id,task.revision){it.copy(error=message,events=it.events+WorkEvent(message=message))}
        }
    }

    // Recording a failed launch is local only. An asynchronous notice from an older
    // reservation must never interrupt a newer explicit run.
    internal fun recordLaunchFailure(context:Context,taskId:String,message:String) {
        Thread({
            synchronized(lock){
                if(active==null)runCatching{persistFailure(context,taskId,message,false)}
            }
        },"spark-work-launch-status").apply{isDaemon=true}.start()
    }
    internal fun recordOwnedFailure(context:Context,run:Run,message:String){
        synchronized(lock){
            if(active===run)runCatching{persistFailure(context,run.taskId,message,true)}
        }
    }
}

/** Real foreground Work executor. Navigation never owns or cancels the worker. */
class WorkService:Service(){
    private val main=Handler(Looper.getMainLooper())
    private val worker=ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,ArrayBlockingQueue<Runnable>(1))
    private data class Slot(val run:WorkCoordinator.Run,var wake:PowerManager.WakeLock?=null,var timeout:Runnable?=null)
    private var slot:Slot?=null
    private var latestStartId=0
    private var destroyed=false
    private val idleCheck=Runnable{stopIfIdle()}

    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        latestStartId=startId
        val id=WorkCoordinator.runId(intent)
        if(WorkCoordinator.isStop(intent)){WorkCoordinator.cancelRun(id);stopIfIdle();return START_NOT_STICKY}
        if(!WorkCoordinator.isStart(intent)){stopIfIdle();return START_NOT_STICKY}
        val run=WorkCoordinator.claim(id)
        if(run==null){stopIfIdle();return START_NOT_STICKY}
        try{
            val note=notification(run)
            if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION_ID,note,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(NOTIFICATION_ID,note)
        }catch(_:Exception){
            WorkCoordinator.finish(run)
            WorkCoordinator.recordLaunchFailure(applicationContext,run.taskId,"Android не разрешил фоновую работу. Повтори запуск.")
            stopIfIdle();return START_NOT_STICKY
        }
        slot?.let(::release)
        val current=Slot(run);slot=current
        main.removeCallbacks(idleCheck)
        current.timeout=Runnable{run.timedOut=true;run.call.cancel()}.also{main.postDelayed(it,30L*60L*1000L)}
        current.wake=runCatching{
            getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Spark:Work").apply{
                setReferenceCounted(false);acquire(30L*60L*1000L)
            }
        }.getOrNull()
        try{
            worker.execute{
                try{
                    val app=applicationContext
                    WorkCoordinator.recover(app)
                    val repo=WorkspaceRepository(app)
                    val task=repo.get(run.taskId)?:throw WorkFailure("Задание не найдено.")
                    val localOnly=WorkRunner.canFinishLocally(task)
                    val key=if(localOnly)"" else ChatStore(app).apiKeyFor(task.baseUrl)
                    if(!localOnly&&(key.isBlank()||task.baseUrl.isBlank()||task.model.isBlank()))
                        throw WorkFailure("Подключи API для выбранной модели. Задание сохранено.")
                    fun normalizeEffort(raw:String):String? {
                        val effort=ReasoningProfiles.normalize(raw)
                        if(raw.isNotBlank()&&raw!="default"&&effort==null)
                            throw WorkFailure("Уровень рассуждений недоступен. Укажи подтверждённый уровень.")
                        return effort
                    }
                    if(!localOnly)normalizeEffort(task.reasoning)
                    val config=ApiConfig(task.baseUrl,key)
                    fun requestEffort(request:WorkTask):String? {
                        if(request.id!=task.id||request.baseUrl!=task.baseUrl||request.model!=task.model||request.temperature!=task.temperature)
                            throw WorkFailure("Модель или API задания изменились.")
                        val persisted=repo.get(task.id)?:throw WorkFailure("Задание не найдено.")
                        val requested=normalizeEffort(request.reasoning)
                        val primary=normalizeEffort(persisted.reasoning)
                        if(requested!=primary){
                            val helperEffort=try{
                                if(persisted.teamMode)WorkHelperIntent.resolveTeam(persisted)?.effort
                                else WorkHelperIntent.resolve(persisted)?.effort
                            }
                            catch(e:IllegalArgumentException){throw WorkFailure(e.message?:"Уровень помощника не подтверждён.")}
                            if(helperEffort==null||requested!=normalizeEffort(helperEffort))
                                throw WorkFailure("Уровень дополнительного агента не был разрешён пользователем.")
                        }
                        return requested
                    }
                    /** Check the actual dispatch envelope, even when the helper
                     * uses the primary effort. No raw regex assignment can reach
                     * the provider after upgrading an old unfinished task. */
                    fun validateHelperDispatch(request:WorkTask,messages:List<RequestMessage>){
                        val payload=runCatching{org.json.JSONObject(messages.last().text)}.getOrNull()?:return
                        val assignment=payload.opt("helper_assignment") as? String?:return
                        val persisted=repo.get(request.id)?:throw WorkFailure("Задание не найдено.")
                        if(persisted.teamMode){
                            val permission=WorkHelperIntent.resolveTeam(persisted)?:throw WorkFailure("Команда не разрешена.")
                            val plan=persisted.teamPlan?:throw WorkFailure("Нет проверенного поручения основной модели.")
                            val worker=payload.optInt("team_worker",0);val round=payload.optInt("team_round",0)
                            val expected=when(round){
                                1->plan.assignments.getOrNull(worker-1)
                                2->plan.followup?.takeIf{it.worker==worker}?.assignment
                                else->null
                            }
                            if(plan.authorization!=permission.authorization||expected!=assignment||plan.effort!=permission.effort||
                                request.reasoning!=permission.effort||plan.results.any{it.worker==worker&&it.round==round})
                                throw WorkFailure("Поручение агента не соответствует проверенному плану.")
                        }else{
                            val permission=WorkHelperIntent.resolve(persisted)?:throw WorkFailure("Агент не разрешён.")
                            val plan=persisted.helperDelegation
                            if(plan==null||plan.authorization!=WorkHelperIntent.authorizationFingerprint(persisted,permission)||
                                plan.assignment!=assignment)throw WorkFailure("Старое поручение агента не было составлено основной моделью. Готовые данные сохранены. Продолжи без агента или начни новое поручение.")
                        }
                    }
                    var codingWorkspace:CodingWorkspace?=null
                    // This slot belongs to one Work run, not the service or
                    // an unrelated conversation. A different source or call
                    // discards the old parsed text. Each action still checks
                    // the latest committed task and reloads the exact bytes.
                    data class DocumentReaderSlot(val attachment:ChatAttachment,val call:ApiCall,val reader:DocumentAccess)
                    var documentReader:DocumentReaderSlot?=null
                    fun workSpace(request:WorkTask):CodingWorkspace {
                        val current=repo.get(request.id)
                        if(current!=request||!request.codingMode||request.id!=task.id||request.conversationId!=task.conversationId)
                            throw WorkFailure("Рабочая папка не соответствует текущему сообщению Work.")
                        return codingWorkspace?:repo.openCodingWorkspace(request.id)?.also{codingWorkspace=it}
                            ?:throw WorkFailure("Рабочая папка этого чата недоступна.")
                    }
                    fun allowedCodingData(data:String):Boolean {
                        // This credential is only for the selected provider transport;
                        // never expose it in the local journal, files, prompt or tools.
                        return key.isEmpty()||!data.contains(key)
                    }
                    val backend=WorkBackend(
                        get=repo::get,checkpoint=repo::compareAndSet,writeArtifact={taskId,stepId,name,format,text->
                            SparkApiDiagnostics.measureLocal("document"){repo.writeArtifact(taskId,stepId,name,format,text)}
                        },
                        model={ request,messages,call,onDelta ->
                            // Same frozen provider, model and options for each authorized step.
                            // Only selected same-scope conversation evidence, no profile or key.
                            if(localOnly)throw WorkFailure("Локальное завершение не отправляет запросов модели.")
                            validateHelperDispatch(request,messages)
                            ApiClient.stream(config,request.model,messages,requestEffort(request),request.temperature,call,onDelta)
                        },
                        stopReason={when{
                            run.timedOut->"Достигнут предел фоновой работы (30 минут). Готовые этапы сохранены. Продолжение только вручную."
                            run.serviceInterrupted->"Фоновая работа прервана Android. Готовые этапы сохранены. Продолжение только вручную."
                            else->"Работа остановлена. Продолжение только вручную."
                        }},
                        stopWasInterrupted={run.timedOut||run.serviceInterrupted},
                        beginProgress=run.progress::begin,
                        observeProgress=run.progress::observe,
                        modelInfo={ request,messages,call,onInfo,onDelta ->
                            // Same frozen request and exactly one stream; reasoning
                            // metadata is only an observed boolean and sent effort.
                            if(localOnly)throw WorkFailure("Локальное завершение не отправляет запросов модели.")
                            validateHelperDispatch(request,messages)
                            ApiClient.streamWorkWithInfo(config,request.model,messages,requestEffort(request),request.temperature,call,run.progress::signal,onInfo,onDelta)
                        },
                        documentTool={request,file,action,api->
                            api.check()
                            val current=repo.get(request.id)
                            val chosen=WorkDocumentTools.selected(request)[action.source]
                            if(current!=request||request.id!=task.id||request.conversationId!=task.conversationId||
                                chosen!=file||file.original==null)
                                throw WorkFailure("Документ не был выбран для этого сообщения Work.")
                            val attachment=file.documentAttachment()?:throw WorkFailure("Оригинал документа недоступен.")
                            val slot=documentReader
                            val access=if(slot!=null&&slot.attachment==attachment&&slot.call===api)slot.reader else {
                                documentReader=null
                                DocumentAccess(app,originalLoader={candidate->
                                    api.check()
                                    if(candidate!=attachment)throw WorkFailure("Недопустимый источник документа.")
                                    repo.openWorkOriginal(request.id,file.id)?:throw WorkFailure("Оригинал документа недоступен.")
                                },cancellationCheck=api::check).also{documentReader=DocumentReaderSlot(attachment,api,it)}
                            }
                            SparkApiDiagnostics.measureLocal(WorkDocumentTools.name(action)){
                                val value=when(action){
                                    is WorkDocumentTools.Action.Inspect->DocumentToolProtocol.info(action.source,access.describe(attachment))
                                    is WorkDocumentTools.Action.Read->DocumentToolProtocol.read(action.source,access.read(attachment,action.start,action.end))
                                    is WorkDocumentTools.Action.Search->DocumentToolProtocol.search(action.source,access.search(attachment,action.query,action.start))
                                }
                                api.check()
                                WorkDocumentTools.result(action,value)
                            }
                        },
                        codingFileRevision={request,path,api->
                            try{CodingWorkspace.sha256(workSpace(request).readBytes(path,api::check))}
                            catch(_:CodingWorkspaceException){null}
                        },
                        codingPrepare={request,action,api->
                            CodingToolProtocol.prepareMutation(workSpace(request),action,api::check)
                        },
                        codingObservation={request,path,api->
                            CodingToolProtocol.observeMutation(workSpace(request),path,api::check)
                        },
                        codingTool={request,action,api->
                            val space=workSpace(request)
                            api.check()
                            if(action is CodingToolProtocol.Call.AskUser)
                                throw WorkFailure("Уточнение не является действием терминала.")
                            val diagnosticName=when(action){
                                is CodingToolProtocol.Call.ListFiles->"file_list"
                                is CodingToolProtocol.Call.Read->"file_read"
                                is CodingToolProtocol.Call.Write->"file_write"
                                is CodingToolProtocol.Call.WriteBatch->"file_write"
                                is CodingToolProtocol.Call.Patch->"file_patch"
                                is CodingToolProtocol.Call.Terminal->"terminal"
                                is CodingToolProtocol.Call.WebSearch->"search"
                                is CodingToolProtocol.Call.WebRead->"read_page"
                                is CodingToolProtocol.Call.AskUser->"work_tool"
                            }
                            SparkApiDiagnostics.measureLocal(diagnosticName,{r:CodingToolProtocol.Result->r.ok}){
                                if(action is CodingToolProtocol.Call.Terminal){
                                    CodingToolProtocol.executeTerminal(space,action.command,{source->
                                        SparkApiDiagnostics.measureLocal("quickjs",{r:CodingTerminal.Result->r.exitCode==0}){
                                            QuickJsSandbox.run(this,source,api::check)
                                        }
                                    },api::check)
                                }else CodingToolProtocol.execute(space,action,api::check)
                            }
                        },
                        codingResultAllowed=::allowedCodingData,
                        webIntent=WorkInternet::intent,
                        pageIntent={request->WorkInternet.pageIntent(request,key)},
                        readPage={url,api->
                            if(WorkDocumentTools.retained(task))throw WorkFailure("В задаче с частным документом внешний доступ отключён.")
                            SparkApiDiagnostics.measureLocal("read_page"){PublicPageReader.read(url,key,api)}
                        },
                        search={query,limit,api->
                            if(WorkDocumentTools.retained(task))throw WorkFailure("В задаче с частным документом внешний поиск отключён.")
                            // Even an unconventional configured credential must never reach search.
                            if(safePublicSearchText(query,240,key)!=query)throw WorkFailure("Модель предложила небезопасный поисковый запрос. Уточни публичную тему.")
                            try{SparkApiDiagnostics.measureLocal("search"){WebSearchClient.search(query,limit,api,task.webSearchProvider)}}
                            catch(e:WebSearchException){throw WorkFailure(e.message?:"Интернет-поиск недоступен.")}
                        },
                        validateSearchQuery={query->safePublicSearchText(query,240,key)==query},
                        localClock={ModelToolProtocol.localClock(System.currentTimeMillis(),java.time.ZoneId.systemDefault())},
                        calculatorAvailable=NativeCalculator::isAvailable,
                        calculate={expression->
                            when(val result=NativeCalculator.evaluate(expression)){
                                is CalculatorOutcome.Value->WorkCalculation(result.numerator,result.denominator,result.decimal,result.decimalExact)
                                is CalculatorOutcome.Error->throw WorkFailure(when(result.code){
                                    "division_by_zero"->"Локальный расчёт: деление на ноль."
                                    "overflow","limit"->"Локальный расчёт превысил допустимый предел."
                                    "domain","syntax","empty_input"->"Локальный калькулятор отклонил выражение."
                                    else->"Локальный Rust-калькулятор не выполнил расчёт."
                                })
                            }
                        }
                    )
                    val result=WorkRunner.run(run.taskId,run.call,backend)
                    if(result?.status in setOf(WorkStatus.PLANNING,WorkStatus.RUNNING))
                        WorkCoordinator.recordOwnedFailure(app,run,"Шаг прерван; продолжение только вручную.")
                }catch(e:Exception){
                    val reason=if(e is WorkFailure)e.message?:"Не удалось открыть задание." else "Не удалось открыть сохранённое задание."
                    WorkCoordinator.recordOwnedFailure(applicationContext,run,reason)
                }finally{
                    WorkCoordinator.finish(run)
                    main.post{finishSlot(run.id)}
                }
            }
        }catch(_:Exception){
            WorkCoordinator.finish(run)
            WorkCoordinator.recordLaunchFailure(applicationContext,run.taskId,"Не удалось создать поток Work. Повтори запуск.")
            finishSlot(run.id)
        }
        return START_NOT_STICKY
    }

    private fun notification(run:WorkCoordinator.Run):Notification{
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID,"Работа Monolith",NotificationManager.IMPORTANCE_LOW).apply{
            description="Показывает выполнение выбранного задания Work."
            lockscreenVisibility=Notification.VISIBILITY_SECRET;setShowBadge(false)
        })
        val open=PendingIntent.getActivity(this,run.id.hashCode(),Intent(this,MainActivity::class.java).apply{
            flags=Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_MODE,"work")
            putExtra(WorkCoordinator.EXTRA_TASK_ID,run.taskId)
        },PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,run.id.hashCode(),WorkCoordinator.stopIntent(this,run),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Monolith Work").setContentText("Выполняется задание")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_SECRET).setCategory(Notification.CATEGORY_SERVICE)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause,"Остановить",stop).build())
            .build()
    }
    private fun release(value:Slot){
        value.timeout?.let(main::removeCallbacks);value.timeout=null
        val held=value.wake;value.wake=null
        if(held!=null)runCatching{if(held.isHeld)held.release()}
    }
    private fun finishSlot(id:String){
        val current=slot?.takeIf{it.run.id==id}?:return
        slot=null;release(current);stopIfIdle()
    }
    private fun stopIfIdle(){
        main.removeCallbacks(idleCheck)
        if(destroyed||slot!=null)return
        if(WorkCoordinator.isActive()){main.postDelayed(idleCheck,16_000L);return}
        if(latestStartId!=0&&stopSelfResult(latestStartId))stopForeground(STOP_FOREGROUND_REMOVE)
    }
    override fun onDestroy(){
        destroyed=true;main.removeCallbacks(idleCheck)
        slot?.let{if(!it.run.call.isCanceled)it.run.serviceInterrupted=true;it.run.call.cancel();release(it)};slot=null
        worker.shutdown()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    private companion object{
        const val CHANNEL_ID="spark_work"
        const val NOTIFICATION_ID=3243
    }
}
