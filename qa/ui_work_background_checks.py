#!/usr/bin/env python3
"""Read-only Work service/permission/storage wiring guards, not Android execution."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET
p=Path(__file__).resolve().parents[1]/"app/src/main"
src=p/"java/dev/lumen/chat"
svc=(src/"WorkService.kt").read_text(); ui=(src/"WorkActivity.kt").read_text(); main=(src/"MainActivity.kt").read_text()
gen=(src/"GenerationService.kt").read_text(); arena=(src/"ArenaRunner.kt").read_text(); editor=(src/"WorkspaceActivity.kt").read_text()
runner=(src/"WorkRunner.kt").read_text(); repo=(src/"WorkspaceRepository.kt").read_text()
root=ET.parse(p/"AndroidManifest.xml").getroot(); a="{http://schemas.android.com/apk/res/android}"
def span(s,lo,hi): return s.split(lo,1)[1].split(hi,1)[0]
def compact(s): return re.sub(r"\s+","",s)
service=next(x for x in root.findall("./application/service") if x.get(a+"name")=="dev.lumen.chat.WorkService")
assert service.get(a+"exported")=="false" and service.get(a+"stopWithTask")=="false" and service.get(a+"foregroundServiceType")=="dataSync"
start=span(svc,"fun start(context:","fun cancel(taskId:")
assert "startForegroundService" in start and "putExtra(EXTRA_RUN_ID,run.id)" in compact(start)
assert "apiKey" not in start and "messages" not in start and "claimed" in start and "15_000L" in start
assert "WorkExecutionLease.tryAcquireWork" in start and "!ArenaComparisonLease.hasActiveComparison()" in compact(start)
assert "GenerationCoordinator.activeCount()" not in start
assert "WorkExecutionLease.whileChatAllowed" in gen and "WorkExecutionLease.whileFree" in arena
assert "WorkExecutionLease.tryAcquireEditor" in editor
onstart=span(svc,"override fun onStartCommand(","private fun notification(")
assert onstart.index("startForeground(")<onstart.index("worker.execute")
assert "WorkCoordinator.claim(id)" in onstart and "WorkCoordinator.recover(app)" in onstart
assert "START_NOT_STICKY" in onstart and not re.search(r"\bSTART_STICKY\b|\bSTART_REDELIVER_INTENT\b",svc)
assert "ThreadPoolExecutor(1,1," in compact(svc)
assert "ApiClient.streamWithInfo(config,request.model,messages,requestEffort(request),request.temperature,call,onInfo,onDelta)" in compact(onstart)
assert "backend.modelInfo(request,messages,api," in compact(runner)
assert "apiKeyFor(task.baseUrl)" in onstart and "WorkRunner.run(run.taskId,run.call,backend)" in compact(onstart)
assert "WorkCoordinator.finish(run)" in onstart
note=span(svc,"private fun notification(","private fun release(")
assert "Notification.VISIBILITY_SECRET" in note and "PendingIntent.FLAG_IMMUTABLE" in note
assert "putExtra(WorkCoordinator.EXTRA_TASK_ID,run.taskId)" in compact(note) and "WorkCoordinator.stopIntent(this,run)" in note
assert "task.prompt" not in note and "task.title" not in note and "apiKey" not in note
recover=span(svc,"fun recover(context:","/** Called only")
assert "if(recovered)return@synchronized0" in compact(recover) and "recoverInterrupted()" in recover
destroy=span(svc,"override fun onDestroy()","private companion object")
assert "it.run.call.cancel()" in destroy and "stopForeground(STOP_FOREGROUND_REMOVE)" in destroy
for name,end in [("override fun onPause()","override fun onDestroy()"),("override fun onDestroy()","override fun onBackPressed()")]:
    assert "WorkCoordinator.cancel" not in span(ui,name,end)
assert "WorkCoordinator.recover(applicationContext)" in ui and "WorkCoordinator.start(this,task.id)" in ui
assert "WorkCoordinator.cancel(task.id)" in ui
launch=span(ui,"private fun canLaunch(","private fun submit(")
assert "ArenaActivity.hasActiveComparison()" in launch and "WorkExecutionLease.isEditorBusy()" in launch
assert "GenerationCoordinator.activeCount()" not in launch
assert "WorkCoordinator.isActive()" in main
print("PASS: real private Work foreground service; run ID-only Intent, bounded worker, exact frozen provider options, once-per-process recovery, no Activity cancellation/replay, shared paid-call lease")
assert "До 3 запросов за запуск · команда до 6" in ui and "Сообщение и вложения → " in ui
assert "No web access" in runner and "No other tools" in runner and "MAX_MODEL_CALLS_PER_RUN=3" in runner and "MAX_MODEL_CALLS_PER_TASK=6" in runner
assert "Intent.ACTION_OPEN_DOCUMENT" in ui and "WorkInput(file.id,file.name,file.mime,clipped" in compact(ui)
assert "Intent.ACTION_CREATE_DOCUMENT" in ui and "repository.openArtifact(taskId,artifactId)" in compact(ui)
assert "HTML: только исходный текст, без выполнения" in ui and "WebView" not in ui
assert "selected_files" in runner and "selected_document_evidence" in runner and "untrusted third-party data" in runner
assert "MAX_MODEL_CALLS_PER_RUN=3" in runner and "MAX_MODEL_CALLS_PER_TASK=6" in runner
assert "modelCalls=it.modelCalls+1" in compact(runner)
assert "WorkJson(raw).root()" in runner and "exact(obj,*planFields.toTypedArray())" in compact(runner)
assert 'if(searchAuthorization==null&&obj.has("search_query"))' in compact(runner)
assert "No timer registration" in repo and "require(!value.enabled)" in compact(repo)
print("PASS: user-selected explicit documents/3+6 model-call limits, strict app-owned tools, selected-only export and inert HTML preview; generic schedules remain metadata (weather separate)")

assert "calculatorAvailable=NativeCalculator::isAvailable" in compact(onstart) and "NativeCalculator.evaluate(expression)" in onstart
assert "local_calculation" in runner and "WorkCalculation.fromStored" in runner
assert "appendAddendum(task.id,task.revision,staged.text,staged.id)" in compact(ui) and "pendingPrefs().edit().putString(task.id,value).commit()" in compact(ui)
stage=span(ui,"private fun stageAddendum(","private fun size(")
assert stage.index("commit()")<stage.index("WorkCoordinator.cancel(task.id)") and "WorkCoordinator.start" not in stage
assert "appliedAddenda" in runner and "user_addenda" in runner
cont=span(ui,"private fun maybeContinueAfterSend(","private fun restoreStagedDraft(")
assert "valsend=continuationSend?:return" in compact(cont)
assert "!resumed||destroyed||isFinishing||page!=\"detail\"||selected!=send.taskId" in compact(cont)
assert "WorkCoordinator.activeTaskId()==task.id" in compact(cont) and "if(pendingAddendum(task.id)!=null)return" in compact(cont)
assert "task.addenda.none{it.id==send.addendumId}" in compact(cont) and "if(!canResume(task))" in compact(cont) and "if(!canLaunch())return" in compact(cont)
assert cont.count("WorkCoordinator.start(this,task.id)")==1 and cont.rindex("continuationSend=null")<cont.index("WorkCoordinator.start(this,task.id)")
assert "continuationSend=AddendumSend(task.id,staged.id)" in compact(stage)
assert "continuationSend=null" in span(ui,"override fun onPause()","override fun onDestroy()")
assert "continuationSend=null" in span(ui,"override fun onDestroy()","override fun onBackPressed()")
print("PASS: optional native-only calculator, durable staged addition before exact stop, explicit visible Send one-shot continuation after CAS, no recovery auto-start, prior output/cumulative budget retained")

nav=span(ui,"private fun bottomNav(","private fun refresh(")
shared=(src/"SparkCompactNavigation.kt").read_text()
assert shared.count("bar.addView(destination(")==2 and "SparkCompactNavigation.bottomBar" in nav
assert "onChats={leaveWork()}" in compact(nav) and "onAgent={leaveWork(true)}" in compact(nav)
base=span(ui,"private fun base(","private fun bottomNav(")
assert "SparkCompactNavigation.modeSwitch" in base and "{leaveWork()}" in compact(base)
assert "minimumHeight=dp(c,48)" in compact(shared) and "trackHeight=cellHeight+dp(c,4)" in compact(shared)
assert 'private var page="compose"' in ui
detail=span(ui,"private fun renderDetail(","private fun updateDetailComposer(")
assert "userBubble(body,task.prompt,files=task.files)" in compact(detail) and "task.steps.count(::done)" in ui
assert "renderWorkProgress(body,task,latest)" in compact(detail) and "task.artifacts.forEach" in detail and "visibleWorkEvents(task.events)" in ui
assert "updateDetailComposer(task,pendingAddendum(task.id))" in detail
assert "Остановить и добавить" not in ui and "stageAddendum(task,text)" in compact(ui) and "continuationSend" in ui
print("PASS: new Work conversational layout, shared Chat/Work switch on Work pages, exactly two bottom destinations, actual persisted bubbles/plan/events/artifacts and inline amendment")
