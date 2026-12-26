#!/usr/bin/env python3
"""Read-only Work native composer/actual helper transport and presence wiring."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/dev/lumen/chat'
u=(src/'WorkActivity.kt').read_text();r=(src/'WorkRunner.kt').read_text();s=(src/'WorkService.kt').read_text();p=(src/'WorkHelperIntent.kt').read_text();d=(src/'WorkspaceRepository.kt').read_text()
def c(s):return re.sub(r'\s+','',s)
def span(s,a,b):return s.split(a,1)[1].split(b,1)[0]
submit=span(u,'private fun submit()','private fun canFinishLocally(')
assert 'draftParallelHelper' not in u and 'parallelHelper=false' in c(submit)
assert 'helperAvailableEfforts=frozenHelperEfforts' in c(submit) and '.filter{it.source!=ReasoningSource.EXPERIMENTAL}' in c(submit)
assert 'repository.createWorkTask' in submit and 'WorkCoordinator.start(this,task.id)' in c(submit)
assert 'if(resumed&&canLaunch())' in c(submit)
assert 'WorkHelperIntent.resolve(task)' in c(r) and 'task.prompt' in p and 'task.addenda' in p
assert 'task.files' not in p and 'task.steps' not in p and 'task.events' not in p
print('PASS: new Work task no legacy checkbox; explicit user prompt/addenda only, captured available nonexperimental efforts, frozen direct Send')
assert 'valfrozen=task.copy(reasoning=helper.effort)' in c(r)
assert 'reserve("Дополнительныйагент")' in c(r) and 'completeHelperIfNeeded()' in c(r)
assert 'helper_assignment' in r and 'auxiliary_agent_evidence' in r and 'untrusted analytical notes' in r
assert 'runCalls+2>MAX_MODEL_CALLS_PER_RUN' in c(r) and 'MAX_MODEL_CALLS_PER_TASK=6' in c(r)
assert 'requestEffort(request)' in s and 'WorkHelperIntent.resolve(persisted)' in c(s)
assert 'ApiClient.streamWithInfo(config,request.model,messages,requestEffort(request),request.temperature,call,onInfo,onDelta)' in c(s)
assert 'request.id!=task.id||request.baseUrl!=task.baseUrl||request.model!=task.model||request.temperature!=task.temperature' in c(s)
assert 'collect(frozen,messages,call,20_000)' in c(r)
assert 'helperMemo' in d and 'helperFingerprint' in r and 'Использую сохранённый результат агента' in r
print('PASS: real extra request exact frozen helper effort and provider; bounded notes, untrusted evidence final synthesis, cumulative attempt guard, scoped durable memo reuse')
view=span(u,'private fun renderHelperPresence(','private fun renderWorkProgress(')
assert 'valprojected=WorkHelperCardProjection.from(task)?:return' in c(view)
assert 'WorkHelperStatus.RUNNING' in view and 'WorkHelperStatus.THINKING' in view and 'WorkHelperStatus.WRITING' in view and 'WorkHelperStatus.COMPLETE' in view and 'WorkHelperStatus.FAILED' in view and 'WorkHelperStatus.STOPPED' in view
assert 'projected.timeline.forEach' in view and 'projected.result' in view
assert 'expandedHelperDetails' in view and 'setTextIsSelectable(true)' in view and 'WebView' not in view
assert 'renderHelperPresence(block,task)' in c(u)
assert 'helperState(helper,WorkHelperStatus.RUNNING' in c(r) and 'WorkStreamSignal.Reasoning->helperState(helper,WorkHelperStatus.THINKING' in c(r)
assert 'WorkStreamSignal.Output->helperState(helper,WorkHelperStatus.WRITING' in c(r)
assert r.index('reserve("Дополнительный агент")')<r.index('helperState(helper,WorkHelperStatus.RUNNING')<r.index('helperState(helper,WorkHelperStatus.COMPLETE')
print('PASS: actual durable helper states only, original user assignment native plain preview, no model envelope or fake UI status')
