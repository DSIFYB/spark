#!/usr/bin/env python3
"""Spark105 source entrypoint, no routine confirmation, reasoning evidence and compact truthful Work progress."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/dev/lumen/chat'
w=(src/'WorkActivity.kt').read_text();m=(src/'MainActivity.kt').read_text();r=(src/'WorkRunner.kt').read_text();svc=(src/'WorkService.kt').read_text()
def c(s):return re.sub(r'\s+','',s)
def span(s,a,b):return s.split(a,1)[1].split(b,1)[0]
submit=span(w,'private fun submit(', 'private fun canFinishLocally(')
resume=span(w,'private fun resumeTask(', 'private fun stepStatus(')
compose=span(w,'private fun renderCompose(', 'private fun pickFile(')
launch=span(w,'private fun canLaunch(', 'private fun submit(')
assert 'private fun consent(' not in w and 'Запустить Work?' not in w and 'Завершить Work?' not in w
assert 'sheet(' not in submit+resume and 'consent(' not in submit+resume
assert 'if(!resumed||!canLaunch())return' in c(submit) and 'if(!resumed||!canLaunch()||!canResume(task))return' in c(resume)
assert 'if(!hasKey||settings.model.isBlank())' in c(submit) and 'valfiles=draftFiles.toList()' in c(submit)
assert 'valfrozen=settings.copy(reasoning=effort)' in c(submit) and 'helperAvailableEfforts=frozenHelperEfforts' in c(submit) and 'parallelHelper=false' in c(submit)
assert 'repository.createWorkTask' in submit and 'baseUrl=frozen.baseUrl,model=frozen.model,reasoning=frozen.reasoning,temperature=frozen.temperature' in c(submit)
assert submit.index('repository.createWorkTask')<submit.index('WorkCoordinator.start(this,task.id)')
assert 'if(resumed&&canLaunch())' in c(submit) and submit.count('WorkCoordinator.start(this,task.id)')==1 and resume.count('WorkCoordinator.start(this,task.id)')==1
assert 'if(pendingAddendum(task.id)!=null)' in c(resume)
assert 'WorkCoordinator.isActive()' in launch and 'WorkExecutionLease.isEditorBusy()' in launch and 'ArenaActivity.hasActiveComparison()' in launch
assert 'GenerationCoordinator.activeCount()' not in launch
assert 'До 3 запросов за запуск · команда до 6' in compose and 'Вызовы могут расходовать токены API.' in compose and 'История и память других чатов не передаются.' in compose
assert 'Сообщение и вложения → ' in compose and 'только выбранные документы' in compose
assert 'sheet("Остановить и добавить?' not in w
assert 'stageAddendum(task,text)' in c(w) and 'sheet("Начать новый запрос?"' in w
assert 'continuationSend=AddendumSend(task.id,staged.id)' in c(w)
print('PASS: explicit Send/Continue directly start only saved frozen selected task, never routine confirmation/autoreplay; key/model/effort validation, no hidden extra calls, inline scope/cost and real exclusion retained')
assert 'startActivity(WorkActivity.intent(this,settings,effortChoices(settings)).apply{' in c(m)
intent=span(w,'internal fun intent(context:','private const val IMPORT')
assert 'putExtra(EXTRA_SCOPE_BASE,options.baseUrl.trimEnd' in intent and 'putExtra(EXTRA_SCOPE_MODEL,options.model)' in c(intent)
assert 'EXTRA_CONFIGURED_EFFORT,options.reasoning' in c(intent)
for token in ('apiKey','messages','draftPrompt','history','memory','Authorization'):
    assert token not in intent
scope=span(w,'private fun applyReasoningSnapshot(', 'private fun workEffortChoices(')
assert 'intent.getStringExtra(EXTRA_SCOPE_BASE)!=options.baseUrl.trimEnd' in scope and 'intent.getStringExtra(EXTRA_SCOPE_MODEL)!=options.model' in scope
assert 'ReasoningSource.valueOf(sources[i])' in scope and 'ReasoningProfiles.normalize(id)!=id' in scope and 'ReasoningProfiles.label(id)' in scope
assert 'choices.none{it.id.isEmpty()}' in c(scope)
assert 'ReasoningProfiles.choices(settings.baseUrl,ModelInfo(settings.model),experimental=false)' in c(w)
selector=span(w,'private fun chooseWorkEffort(', 'private fun captureComposeDraft(')
assert 'SparkSettingsControls.showQuickReasoning(activity=this,current=selectedWorkEffort(),choices=workEffortChoices()' in c(selector)
assert 'draftId==target&&settings.baseUrl.trimEnd' in c(selector) and 'settings.model==model&&workEffortChoices().any{it.id==value}' in c(selector)
assert 'draftEffort=DraftEffort(base,model,value);queueDraftSave(true)' in c(selector)
assert 'saveSettings' not in selector and 'ApiClient' not in selector and 'WorkCoordinator.start' not in selector
assert 'if(workEffortChoices().none{it.id==effort})' in c(submit)
assert 'chooseWorkEffort();return' in c(submit) and 'draftEffort=null;draftParentId=null;queueDraftSave(true)' in c(w)
assert '.put("version",6)' in w and 'snapshot.effort' in w and 'readDraftEffort' in w
print('PASS: same actual Chat reasoning control and scoped evidence; no API key/history handoff, no invented effort levels, unavailable choice blocks only actual send, per-draft choice frozen and persisted, no global mutation')
progress=span(w,'private fun renderWorkProgress(', 'private fun renderWorkAnswer(')
assert 'visibleWorkEvents(task.events)' in progress and 'showWorkJournal(events)' in progress
assert 'WorkCoordinator.activeTaskId()==task.id' in c(progress) and '"Выполняю задание…"' in progress and '"Ход работы"' in progress
assert 'visibility=View.GONE' in progress and 'expandedWorkDetails' in progress and 'if(expanded)fillDetails()' in c(progress)
assert 'events.takeLast(4)' not in progress and 'task.events.joinToString(' not in progress and 'event.text,13f,colors.ink,sans' in progress
assert 'workActualRequestEffort(task.events)' not in progress and 'task.modelCalls' not in progress and 'task.baseUrl' not in progress
assert 'Уровень рассуждений Work: ' in w and 'helper.effort' in w
assert 'task.steps.count(::done)' in progress and 'Дополнительный агент разрешён, не обязательно активен' not in progress
assert 'renderWorkProgress(body,task,latest)' in c(w)
assert 'ApiClient.streamWithInfo(config,request.model,messages,requestEffort(request),request.temperature,call,onInfo,onDelta)' in c(svc)
assert 'requested!=primary' in c(svc) and 'WorkHelperIntent.resolve(persisted)' in c(svc)
assert 'helperEffort==null||requested!=normalizeEffort(helperEffort)' in c(svc)
assert 'WorkHelperIntent.resolveTeam(persisted)?.effort' in c(svc) and 'validateHelperDispatch(request,messages)' in c(svc)
assert 'backend.modelInfo(request,messages,api,' in c(r) and 'reasoningObserved' in r
assert 'Уровень отправленного запроса:' in r and 'workActualRequestEffort(raw:' in r and 'visibleWorkEvents(raw:' in r
assert 'Попытка обращения к модели:' in r and 'зарезервирована попытка' in r
assert 'runCalls>=runLimit()||task.modelCalls>=MAX_MODEL_CALLS_PER_TASK' in c(r) and 'MAX_TEAM_MODEL_CALLS_PER_RUN=6' in r
print('PASS: compact collapsed progress from actual filtered events; configured effort separate from actually transmitted parameter, no raw model thoughts/technical attempt display; real parallel journal available on demand')
