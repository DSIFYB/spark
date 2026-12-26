#!/usr/bin/env python3
"""Spark104 source entrypoint/consent/status/lease checks, not Android visual tests."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/dev/lumen/chat'
w=(src/'WorkActivity.kt').read_text();r=(src/'WorkRunner.kt').read_text();svc=(src/'WorkService.kt').read_text();m=(src/'MainActivity.kt').read_text();mascot=(src/'SparkMascotView.kt').read_text();api=(src/'Api.kt').read_text()
def c(s):return re.sub(r'\s+','',s)
def span(s,a,b):return s.split(a,1)[1].split(b,1)[0]
assert 'draftParallelHelper' not in w and 'work_parallel_helper' not in w
assert 'snapshot.parallelHelper' not in w and '.put("version",6)' in w
assert 'item.opt("parallelHelper")' not in w and 'ComposeDraft(id,title,prompt,files,effort=effort,parentId=parent)' in c(w)
assert 'draftFiles=restoredDraft.files;draftEffort=restoredDraft.effort' in c(w)
assert 'draftPrompt=restoredDraft.prompt' in c(w) and 'draftEffort=null;draftParentId=null;queueDraftSave(true)' in c(w)
compose=span(w,'private fun renderCompose(', 'private fun pickFile(')
assert 'CheckBox' not in compose and 'Доп. агент' not in compose
assert 'Если нужен агент, поручи ему часть работы в сообщении.' in compose
assert 'pickFile()' in compose and 'chooseWorkEffort()' in compose and 'submit()' in compose
print('PASS: natural text helper replaces manual checkbox; old draft text/files/effort restored, obsolete flag ignored')
submit=span(w,'private fun submit(', 'private fun canFinishLocally(')
assert 'До 3 запросов за запуск · команда до 6' in compose and 'Сообщение и вложения → ' in compose
assert 'valfrozenHelperEfforts=workEffortChoices().filter{it.source!=ReasoningSource.EXPERIMENTAL}.map{it.id}' in c(submit)
assert 'consent(' not in submit and 'sheet(' not in submit
assert 'autoOutputs=true,parallelHelper=false' in c(submit) and 'model=frozen.model' in c(submit)
assert 'helperAvailableEfforts=frozenHelperEfforts' in c(submit)
assert 'if(resumed&&canLaunch())' in c(submit) and 'WorkCoordinator.start(this,task.id)' in c(submit)
assert 'if(!resumed||!canLaunch()||!canResume(task))return' in c(w)
print('PASS: frozen actual non-experimental levels and selected provider, explicit Send, no legacy opt-in nor additional call from UI')
helper=span(w,'private fun renderHelperPresence(', '/** One compact truthful progress')
assert 'valprojected=WorkHelperCardProjection.from(task)?:return' in c(helper)
for state in ('RUNNING','THINKING','WRITING','COMPLETE','FAILED','STOPPED'):
    assert 'WorkHelperStatus.'+state in helper
assert 'helper.effort' in helper and 'valassignment=helper.task' in c(helper)
assert 'projected.result' in helper and 'projected.timeline.forEach' in helper and 'maxLines=1' in helper
assert 'renderHelperPresence(block,task)' in c(w) and 'WorkCoordinator.start' not in helper
print('PASS: helper row only on durable actual presence event, exact requested level and bounded assignment, real terminal states, no UI dispatch')
status=span(w,'private fun renderWorkProgress(', 'private fun renderWorkAnswer(')
assert 'workHelperPresence(task)' in status and 'Дополнительный агент разрешён, не обязательно активен' not in status
assert 'visibleWorkEvents(task.events)' in status and 'showWorkJournal(events)' in status and 'events.forEach{event->' in c(status)
assert 'Агент ${notice.worker} начал подготовку' in r and 'Агент ${notice.worker} завершил проверяемое содержимое' in r
assert 'Агент ${notice.worker} остановлен' in r and 'Агент ${notice.worker} не завершил подготовку' in r
assert 'parallel_worker' in r and 'parallel_helper_enabled' in r and 'output_targets' in r
assert 'groups.mapIndexed' in r and 'WorkPlan.mergeParallel' in r
parallel=span(r,'fun parallelCompose(', 'fun terminal(')
assert parallel.index('reserve("Агент 1",true)')<parallel.index('reserve("Агент 2",true)')<parallel.index('executor.execute')
assert 'ThreadPoolExecutor(2,2,' in c(parallel) and 'children.add(call.child())' in c(parallel)
assert 'children.forEach{it.cancel()}' in c(parallel) and 'while(!executor.isTerminated)' in c(parallel)
assert 'executor.awaitTermination' in parallel and 'call.releaseChild(it)' in parallel
assert 'children=LinkedHashSet<ApiCall>()' in c(api) and 'pending.second.forEach{it.cancel()}' in c(api)
assert svc.index('val result=WorkRunner.run(')<svc.rindex('WorkCoordinator.finish(run)')
assert 'MAX_MODEL_CALLS_PER_RUN=3' in r and 'MAX_MODEL_CALLS_PER_TASK=6' in r
print('PASS: actual worker event journal only, two independently scoped requests, durable budget reservation before dispatch, parent/sibling cancel and join before service lease release')
focus=span(m,'fun reactToInput(', 'val tools=row()')
assert 'reactedToInput||!isAgentChat(chat.id)||active?.id!=chat.id||chatBusy(chat.id)' in c(focus)
assert 'page!="chat"||!resumed||drawer!=null||!field.isEnabled' in c(focus)
assert 'reactedToInput=motionOn()&&mascot.react(action)' in c(focus)
assert 'event.actionMasked==android.view.MotionEvent.ACTION_DOWN' in c(focus)
assert 'if(hasFocus)reactToInput(SparkMascotView.UserAction.INPUT_FOCUS)elsereactedToInput=false' in c(focus)
assert 'if(field.hasFocus())reactToInput(SparkMascotView.UserAction.COMPOSING_STARTED)' in c(m)
assert 'consumeDraft&&isAgentChat(c.id)&&page=="chat"&&resumed&&drawer==null' in c(m)
assert 'pendingAgentSendAck=GenerationCoordinator.snapshot(c.id)?.id' in c(m)
assert 'run?.takeIf{it.busy&&it.committed&&it.id==pendingAgentSendAck}' in c(m)
assert 'react(SparkMascotView.UserAction.MESSAGE_ACCEPTED,acknowledged.id)' in c(m)
assert 'if(initiatedAgentSend)pendingAgentSendAck=null' in c(m)
assert 'clearPendingTerminal();clearPendingAck();cancelIdle();unwatchViewport();stopAnimation()' in c(mascot)
print('PASS: Agent input attention once per focus session, no input content to mascot/no model event; ACK only exact durably committed user job, terminal wins, pause/navigation/detach clear')
