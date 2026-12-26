#!/usr/bin/env python3
"""Entrypoint source guards for 1.0.3. Not an Android runtime or visual test."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/dev/lumen/chat'
w=(src/'WorkActivity.kt').read_text();m=(src/'MainActivity.kt').read_text();mascot=(src/'SparkMascotView.kt').read_text()
svc=(src/'WorkService.kt').read_text();runner=(src/'WorkRunner.kt').read_text()
def span(s,a,b):return s.split(a,1)[1].split(b,1)[0]
def cmp(s):return re.sub(r'\s+','',s)
compose=span(w,'private fun renderCompose(', 'private fun pickFile(')
submit=span(w,'private fun submit(', 'private fun canFinishLocally(')
assert 'Сообщение для Work' in compose and 'pickFile()' in compose and 'submit()' in compose
assert 'chooseFormat(' not in w and 'chooseArtifactName(' not in w
assert 'artifactName' not in compose and 'ArtifactFormat' not in compose
assert 'draftTitle.startsWith("Продолжение: ")' in compose and 'edit(draftTitle' not in compose
assert 'repository.createWorkTask' in submit and 'autoOutputs=true' in cmp(submit)
assert 'outputFormat=' not in cmp(submit) and 'artifactName=' not in cmp(submit)
assert 'hasKey' in submit and 'consent(' not in submit and 'sheet(' not in submit and 'if(resumed&&canLaunch())' in cmp(submit)
assert 'WorkCoordinator.start(this,task.id)' in cmp(submit)
print('PASS: Work entry accepts user request and selected attachments, no mandatory manual file format/name; actual frozen model and explicit Send (no modal)')
result=span(w,'private fun renderDetail(', 'private fun renderWorkAnswer(')
visible=(src/'WorkFollowupContext.kt').read_text()
assert 'WorkFollowupContext.visibleAnswer(task)' in result and 'if(!task.autoOutputs)return ""' in visible
assert 'it.status==WorkStepStatus.COMPLETED&&it.toolinsetOf(WorkTool.COMPOSE,WorkTool.REVIEW)' in cmp(visible)
assert '?.output.orEmpty()' in visible and 'renderWorkAnswer(body,answer)' in cmp(result)
assert 'Подготовленный текст · задание не завершено' in result and 'Последние дополнения ещё не переданы' in result
assert 'Уже сохранённые файлы' in result and 'task.artifacts.forEach{artifact->' in cmp(result)
assert 'openArtifact(task,artifact)' in cmp(result) and 'repository.openArtifact(task.id,artifact.id)' in cmp(w)
assert result.index('renderWorkAnswer(body,answer)')<result.index('task.artifacts.forEach')
assert 'renderWorkProgress(body,task,latest)' in cmp(result) and 'step.outputTarget?.let{"·"+it.name}' in cmp(w)
print('PASS: actual text-only result uses completed output, separate persisted artifact cards, unfinished results labeled, real file opening after result')
assert 'private fun canFinishLocally(task:WorkTask)=WorkRunner.canFinishLocally(task)' in w
assert 'private fun canResume(task:WorkTask)=WorkRunner.canResume(task)' in w
finish=span(runner,'fun canFinishLocally(', 'fun canResume(')
assert 'task.steps.isNotEmpty()&&task.appliedAddenda==task.addenda.size' in cmp(finish)
assert 'it.status==WorkStepStatus.COMPLETED&&it.toolinsetOf(WorkTool.COMPOSE,WorkTool.REVIEW)&&it.output.isNotBlank()' in cmp(finish)
assert 'task.steps.filter{it.status!=WorkStepStatus.COMPLETED}.all{it.tool==WorkTool.SAVE_ARTIFACT}' in cmp(finish)
assert 'task.modelCalls<MAX_MODEL_CALLS_PER_TASK||canFinishLocally(task)' in cmp(runner)
assert 'WorkPlan.validateAuto(task.steps,task)' in cmp(runner)
resume=span(w,'private fun resumeTask(', 'private fun stepStatus(')
assert 'if(!resumed||!canLaunch()||!canResume(task))return' in cmp(resume)
assert 'sheet(' not in resume and 'consent(' not in resume
assert 'WorkCoordinator.start(this,task.id)' in cmp(resume)
assert 'MAX_MODEL_CALLS_PER_RUN=3' in runner and 'MAX_MODEL_CALLS_PER_TASK=6' in runner
assert 'valkey=if(localOnly)""elseChatStore(app).apiKeyFor(task.baseUrl)' in cmp(svc)
assert 'if(localOnly)throwWorkFailure("Локальноезавершениенеотправляетзапросовмодели.")' in cmp(svc)
assert 'val localOnly=WorkRunner.canFinishLocally(task)' in svc
print('PASS: explicit local-only resume at cap supported, no hidden provider retries or allowance for new model calls')
policy=span(m,'private fun agentOperationalState(', 'private fun updateAgentMascot(')
assert '!isAgentChat()' in cmp(policy) and 'snapshot?.busy!=true' in cmp(policy) and 'SparkMascotView.State.READY' in policy
assert 'snapshot.text.isNotBlank()||snapshot.searching||visibleGenerationProgress(snapshot.progress).isNotEmpty()' in cmp(policy)
assert 'SparkMascotView.State.WORKINGelseSparkMascotView.State.PREPARING' in cmp(policy)
assert 'agentMascot(agentOperationalState(job))' in cmp(m)
terminal=span(m,'if(changed&&(previous?.id==snapshot.id||initiatedAgentSend)&&isAgentChat(id)', 'showGenerationNotes(snapshot)')
assert 'repaint&&resumed&&page=="chat"&&drawer==null&&!snapshot.stopped' in cmp(terminal)
assert 'snapshot.committed&&snapshot.text.isNotBlank()&&finalMessage?.role=="assistant"&&finalMessage.text==snapshot.text' in cmp(terminal)
assert 'durableReply&&snapshot.failure.isNullOrBlank()->SparkMascotView.State.COMPLETED' in cmp(terminal)
assert 'snapshot.failure.isNullOrBlank()' in terminal and 'SparkMascotView.State.ERROR' in terminal
assert 'pendingAgentTerminal=snapshot.idtostate' in cmp(terminal)
update=span(m,'private fun updateAgentMascot(', 'private fun reloadScopedMemory(')
assert 'pendingAgentTerminal=null;terminalMascotView=this' in cmp(update)
assert 'playVerifiedTerminal(terminal.second)' in cmp(update) and 'terminalMascotView!==this' in cmp(update)
assert 'setReducedMotion(reduced||homeAgentMascot!=null)' in cmp(update) and 'valreduced=!motionOn()||!resumed' in cmp(update)
pause=span(m,'override fun onPause()', 'override fun onDestroy()')
assert 'headerMascot?.setReducedMotion(true)' in pause and 'liveAgentMascot?.setReducedMotion(true)' in pause and 'homeAgentMascot?.setReducedMotion(true)' in pause and 'pendingAgentTerminal=null' in pause
assert 'ValueAnimator.areAnimatorsEnabled()' in mascot and 'attached&&visible&&!reduced&&systemEnabled' in cmp(mascot)
assert 'getLocalVisibleRect(visibleRect)' in mascot and 'removeCallbacks(idleTask)' in mascot
assert 'clearPendingTerminal();clearPendingAck();cancelIdle();unwatchViewport();stopAnimation();super.onDetachedFromWindow()' in cmp(mascot)
assert 'repeatCount=if(value.repeats)ValueAnimator.INFINITEelse0' in cmp(mascot)
print('PASS: Agent mascot state derives from selected live job; completion/error one-shot only observed real terminal, stop/background disarm; idle motion bounded, hidden/detach/reduced/system-off cancellation')
