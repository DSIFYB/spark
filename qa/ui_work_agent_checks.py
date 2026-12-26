#!/usr/bin/env python3
"""Read-only Work/Agent entrypoint audit; not a device or paid API test."""
from pathlib import Path
import re,xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/dev/lumen/chat'
m=(src/'MainActivity.kt').read_text(); w=(src/'WorkActivity.kt').read_text()
def compact(s):return re.sub(r'\s+','',s)
c=compact(m);v=compact(w)
nav=m.split('private fun renderBottomNavigation(',1)[1].split('private fun agentMascot(',1)[0]
shared=(src/'SparkCompactNavigation.kt').read_text()
assert shared.count('bar.addView(destination(')==2
assert 'SparkCompactNavigation.bottomBar' in nav and 'onChats={openOrdinaryChats()}' in compact(nav) and 'onAgent={openAgent()}' in compact(nav)
assert 'renderBottomNavigation(root)' in m and 'SparkCompactNavigation.modeSwitch' in m
assert 'modePicker={openWorkMode()}' in c and 'openConversationModePicker' not in m
assert 'startActivity(WorkActivity.intent(this,settings,effortChoices(settings)).apply{' in c
assert 'if(taskId!=null&&!validLocalId(taskId))return' in c and 'taskId?.let{putExtra(WorkCoordinator.EXTRA_TASK_ID,it)}' in c
assert m.index('head.addView(searchAction,lp(dp(48),dp(48)))') < m.index('pane.addView(projectRow,ww())') < m.index('pane.addView(sc,lp(-1,0,1f))')
assert 'store.getOrCreateAgentProfile()' in m and 'store.getAgentProfile()' in m
assert 'store.listChats()+listOfNotNull(store.getAgentProfile()?.chatId?.let(store::getChat))' in c
assert 'if(isAgentChat())agentProjectelseprojects.firstOrNull' in c
assert 'if(c.projectId!=null&&currentProject()?.id!=c.projectId)' in c
assert 'if(isAgentChat(chat.id))header(root,"Agent",sub="Личныйпомощник",agentHeader=true)' in c
assert 'if(isAgentChat(chat.id)||inFlight(chat.id))return' in c
assert 'У Agent один постоянный диалог' in m
assert 'agentMascot(SparkMascotView.State.IDLE)' in m and 'SparkMascotView.State.WORKING' in m
assert 'openAgentCalculator(' not in m and 'Intent(this,RouteActivity::class.java)' not in c
assert 'Погода и расписание' not in m and 'drawerButton("tune","Калькулятор"' not in m
assert 'AgentWeatherStore.schedule(applicationContext)' in c and '.putExtra("scheduledWeather",true)' in m
assert 'msg.text.startsWith("Длярегулярногопрогнозанужноподтвердитьгородивремя.")' in c
assert 'msg.generationProgress.any{it.label=="Выполняюзапроскинструменту"}' in c
assert 'WeatherIntent.schedulePrefill(precedingUser.text)' in m
assert '.putExtra("prefillHour",prefill.hour?:-1)' in c

assert 'MainActivity.EXTRA_MODE' in w
print('PASS: exactly two bottom destinations, direct compact Chat/Work switch, stable Agent chat with B mascot, no manual tool launchers; existing schedule management only')
assert 'visibleGenerationProgress(snapshot.progress)' in m and 'msg.generationProgress' in m
assert 'expandedProgressJobId' in m and 'renderLiveProgress(snapshot)' in m
assert 'validatedWeatherCard(msg.weatherCard)' in m and 'WeatherForecastCard.make(this,weather,darkMode,sans)' in c
assert 'validatedRouteCard(msg.routeCard)' in m and 'RouteChatCardView.make(this,route,darkMode,sans)' in c
direct=compact(m.split('private fun directToolRequest(',1)[1].split('private fun startCheck(',1)[0])
assert 'latest.attachments.isEmpty()&&mode==ResearchMode.OFF&&(active?.let{AgentActionIntent.resolve(it,messages,consumeDraft)}!=null||DirectToolIntent.parse(messages)!=null||ChatArtifactIntent.resolve(messages)?.needsTopic==true)' in direct
assert 'DirectToolIntent.parse(messages)==null&&ExplicitWebIntent.parse(latest.text)!=null' in direct
assert 'if(directToolRequest(messages,consumeDraft)){prepareAndSend(c,messages,title,consumeDraft);return}' in c
assert 'if(!directTool&&(key.isBlank()||settings.model.isBlank()))' in c
assert 'valeffort=if(directTool||selectedMode==ResearchMode.DEEP)null' in c
print('PASS: truthful animated current event and expandable saved timeline, factual inline weather/route, direct text-tool gating and explicit web command')
assert 'repository.listReadableWorkTasks()' in w and 'repository.createWorkTask(' in w
assert 'WorkCoordinator.start(this,task.id)' in w and 'WorkCoordinator.cancel(task.id)' in w
assert 'WorkCoordinator.recover(applicationContext)' in w and 'if(resumed&&canLaunch())' in v
assert 'progress' not in w.lower() or 'task.steps.count(::done)' in w
assert 'task.steps.count(::done)' in w and 'task.steps.forEachIndexed' in w
assert 'visibleWorkEvents(task.events)' in w and 'showWorkJournal(events)' in w and 'events.forEach{event->' in compact(w) and 'task.artifacts.forEach' in w
assert 'privatefuncanResume(task:WorkTask)=WorkRunner.canResume(task)' in v and 'task.modelCalls>=6' in v and 'if(!resumed||!canLaunch()||!canResume(task))return' in v
launch=w.split("private fun canLaunch(",1)[1].split("private fun submit(",1)[0]
assert 'ArenaActivity.hasActiveComparison()' in launch and 'WorkExecutionLease.isEditorBusy()' in launch
assert 'GenerationCoordinator.activeCount()' not in launch
credentials=m.split("private fun credentialMutationBlocked(",1)[1].split("private fun projectMutationBlocked(",1)[0]
sendpath=m.split("private fun startCheck(",1)[1].split("private fun pollGeneration(",1)[0]
assert "WorkCoordinator.isActive()" in credentials
assert "WorkExecutionLease.isEditorBusy()" in sendpath and "WorkCoordinator.isActive()" not in sendpath
assert 'До 3 запросов за запуск · команда до 6' in w and 'Сообщение и вложения → ' in w
assert 'valfiles=draftFiles.toList()' in v and 'repository.createWorkTask(title=title,prompt=prompt,files=files,' in v
print('PASS: Work uses persisted real tasks/steps/events/artifacts, bounded explicit start/resume, cancel and paid-mode exclusion')
assert "Остановить и добавить" not in w and "stageAddendum(task,text)" in v
stage=w.split("private fun stageAddendum(",1)[1].split("private fun size(",1)[0]
assert stage.index("pendingPrefs().edit().putString(task.id,value).commit()")<stage.index("WorkCoordinator.cancel(task.id)")
append=w.split("private fun applyPendingAddenda(",1)[1].split("private fun maybeContinueAfterSend(",1)[0]
assert "WorkCoordinator.activeTaskId()==task.id" in append and "repository.appendAddendum(task.id,task.revision,staged.text,staged.id)" in append
assert "saved.addenda.any{it.id==staged.id}" in append and "WorkCoordinator.start" not in append+stage
assert "task.appliedAddenda" in w and "перед остановкой" not in append
cont=w.split("private fun maybeContinueAfterSend(",1)[1].split("private fun restoreStagedDraft(",1)[0]
assert "valsend=continuationSend?:return" in compact(cont) and "if(pendingAddendum(task.id)!=null)return" in compact(cont)
assert "task.addenda.none{it.id==send.addendumId}" in compact(cont) and "if(!canResume(task))" in compact(cont)
assert "selected!=send.taskId" in compact(cont) and "!resumed" in compact(cont) and "destroyed" in compact(cont)
assert cont.count("WorkCoordinator.start(this,task.id)")==1 and cont.rindex("continuationSend=null")<cont.index("WorkCoordinator.start(this,task.id)")
assert "continuationSend=AddendumSend(task.id,staged.id)" in compact(stage)
assert "continuationSend=null" in w.split("override fun onPause()",1)[1].split("override fun onDestroy()",1)[0]
print('PASS: durable staged amendment before exact stop, idempotent recovery CAS cannot launch; visible explicit Send token triggers one continuation after commit, applied-count visible')
assert 'Intent.ACTION_OPEN_DOCUMENT' in w and 'importer.importFile(uri)' in w
assert 'file.imagePath.isNotEmpty()' in w and 'importer.removeImage(file)' in w
assert '120_000' in w and '60_000' in w and 'WorkInput(file.id,file.name,file.mime,clipped' in v
assert 'repository.openArtifact(task.id,artifact.id)' in w
assert 'Intent.ACTION_CREATE_DOCUMENT' in w and 'contentResolver.openOutputStream(uri,"wt")' in w
assert 'ExportStaging.stageOwnedStream(app,artifact.name,artifact.format,artifact.sizeBytes)' in v and 'ExportStaging.commit(app,staged' in v and 'readDestination={app.contentResolver.openInputStream(uri)}' in v
assert 'HTML: только исходный текст, без выполнения' in w and 'WebView' not in w
assert 'Intent.ACTION_VIEW' in w
print('PASS: actual selected document text snapshots, input bounds, actual artifact preview/export; HTML not executed')
assert 'pinAction(' not in m and 'openPinnedMessages(' not in m and 'store.setChatPinned(' in m
assert 'valwidgetExpected=ChatCapabilities.shouldPresentWidget(snapshot.thread.messages)' in c
assert 'valsourceOnly=ChatCapabilities.sourceOnly(snapshot.thread.messages)' in c
assert 'StreamPresentation.parse(previewInput,widgetExpected,sourceOnly)' in c
assert 'if(sourceOnly||containsBare)rawelseMarkdownTables.preview(raw)' in c
assert 'WidgetProtocol.responseBlocks(text,widgetExpected,sourceOnly)' in c
assert 'WidgetProtocol.isWidgetOpening(block.header,block.code,0,widgetExpected,!block.closed,sourceOnly)' in c
assert 'if(!block.closed||block.code.isBlank())addWidgetStatus(parent,WidgetProtocol.INCOMPLETE)' in c
assert 'if(WidgetProtocol.looksLikeBareHtml(text,true))addCodeBlock(parent,"HTML",text)' in c
assert 'WidgetProtocol.renderableHtml(block.code)&&InlineWidgetMarkup.supported(block.code)' in c
assert 'elseaddCodeBlock(parent,block.header,block.code)' in c
print('PASS: no individual message-pin UI; ordinary code preserved; incomplete widgets never execute')
manifest=ET.parse(root/'app/src/main/AndroidManifest.xml').getroot()
ns='{http://schemas.android.com/apk/res/android}'
for name in ('dev.lumen.chat.WorkActivity','dev.lumen.chat.AgentWeatherActivity','dev.lumen.chat.RouteActivity'):
    entry=next(x for x in manifest.findall('./application/activity') if x.get(ns+'name')==name)
    assert entry.get(ns+'exported')=='false'
print('PASS: private native Work and Agent weather Activity entries')
