#!/usr/bin/env python3
"""Static Activity integration for in-chat tools, Work history and concurrency.
Android UI/alarm ringing needs a phone; these guards do not claim device execution.
"""
from pathlib import Path
import re
base=Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat"
m=(base/"MainActivity.kt").read_text()
g=(base/"GenerationService.kt").read_text()
w=(base/"WorkService.kt").read_text()
a=(base/"WorkActivity.kt").read_text()
l=(base/"WorkExecutionLease.kt").read_text()
def c(s):return re.sub(r"\s+","",s)
def span(txt,start,end):return txt.split(start,1)[1].split(end,1)[0]

send=span(m,"private fun sendDraft(","private fun retryLast(")
assert "isAgentChat(c.id)&&latest.attachments.isEmpty()&&researchModeNext==ResearchMode.OFF" in c(send)
assert "AgentAlarmIntent.parseCommand(latest.text)?.let{command->startAgentAlarm(c,latest,command);return}" in c(send)
alarm=span(m,"private fun startAgentAlarm(","private fun sendDraft(")
start=span(alarm,"c:ChatThread","private fun requestAlarmPermission(")
assert "SparkAlarms.access(this)" in start and "executeAgentAlarm(pending)" in start
assert "dialog()" not in start and "startActivity" not in start and "requestPermissions" not in start
assert "if(pending.access!=SparkAlarms.Access.READY)" in c(start)
action=span(alarm,"private fun requestAlarmPermission(","override fun onRequestPermissionsResult(")
assert "currentAlarmRequest()!==pending" in action and "!resumed" in action
assert "SparkAlarms.permissionIntent(this)" in action and "requestPermissions" in action
resume=span(alarm,"private fun finishAlarmPermissionReturn(","private fun executeAgentAlarm(")
assert "currentAlarmRequest()?.takeIf{it.waiting&&it.returned}" in c(resume)
assert "pending.access==SparkAlarms.Access.READY&&!inFlight(pending.chatId)" in c(resume)
execute=alarm.split("private fun executeAgentAlarm(",1)[1]
assert "currentAlarmRequest()!==pending" in execute and "mutateProjectData(setOf(current.id)" in c(execute)
assert "SparkAlarms.execute(applicationContext,pending.command,pending.message.id)" in c(execute)
assert 'ChatMessage("assistant",result.text)' in c(execute)
assert "store.saveChat(changed)" in execute and "GenerationCoordinator.start" not in alarm
assert "clockIntent()" not in m and "confirmAgentAlarm(" not in m
guard=span(m,"private fun currentAlarmRequest(","private fun startAgentAlarm(")
assert 'isAgentChat(chat.id)&&it.chatId==chat.id&&it.draft==chat.draft' in c(guard)
assert 'chat.draftAttachments.isEmpty()&&researchModeNext==ResearchMode.OFF' in c(guard)
assert "AgentAlarmIntent.parseCommand(chat.draft.trim())==it.command" in c(guard)
state=span(m,"override fun onSaveInstanceState(","override fun onResume(")
assert "pendingAgentAlarm" not in state and "PendingAlarm" not in state
retry=span(m,"private fun startCheck(","private fun prepareAndSend(")
assert "!consumeDraft&&isAgentChat(c.id)" in c(retry) and "AgentAlarmIntent.parseCommand(it.text)!=null" in c(retry)
print("PASS: explicit alarm command executes same chat, stable operation ID, permission-only optional action, exact unsent-draft return, no history retry/Clock redirect")

assert retry.index("if(directToolRequest")<retry.index("if(!memoryReady")<retry.index("if(key.isBlank")
prepare=span(m,"private fun prepareAndSend(","private fun pollGeneration(")
assert "!directTool&&(!memoryReady" in c(prepare)
assert "if(directTool)base.copy(memoryEnabled=false)" in c(prepare)
assert 'if(directTool)""elsememory,if(directTool)""elselocalClassName' in c(prepare)
assert "GenerationCoordinator.start" in prepare and "projectScope=c.projectId" in prepare
print("PASS: direct calculations use actual local generation without provider account, memory or history consent")

workmenu=span(m,"private fun workMenu(","private fun chatMenu(")
assert "setWorkPinned(work.id,!work.pinned)" in c(workmenu) and "renameWorkTask(work.id,name)" in c(workmenu)
assert "WorkCoordinator.deleteTask(applicationContext,work.id)" in c(workmenu)
assert "WorkCoordinator.activeTaskId()==work.latestTaskId" in c(workmenu)
assert "setPositiveButton(\"Удалить\")" in c(workmenu)
assert "disk.execute" in workmenu and "workHistoryMutating.add(id)" in c(workmenu)
assert "GenerationCoordinator.start" not in workmenu and "WorkCoordinator.cancel" not in workmenu
print("PASS: Work drawer actions operate on exact metadata/task only; destructive delete confirmation and running-task guard")

for scope in (retry,prepare):
    assert "WorkCoordinator.isActive()" not in scope and "WorkExecutionLease.isEditorBusy()" in scope
    assert "ArenaActivity.hasActiveComparison()" in scope and "GenerationCoordinator.canStart(c.id)" in scope
reserve=span(g,"fun start(context:","fun snapshot(")
assert "WorkExecutionLease.whileChatAllowed" in reserve and "ArenaComparisonLease.hasActiveComparison()" in reserve
workstart=span(w,"fun start(context:","fun cancel(")
assert "WorkExecutionLease.tryAcquireWork(candidate.lease)" in workstart
assert "GenerationCoordinator.activeCount()" not in workstart and "!ArenaComparisonLease.hasActiveComparison()" in workstart
launch=span(a,"private fun canLaunch(","private fun submit(")
assert "WorkCoordinator.isActive()" in launch and "ArenaActivity.hasActiveComparison()" in launch
assert "GenerationCoordinator.activeCount()" not in launch
assert "if(editor!=null)null else reserve()" in l and "if(work!=null||editor!=null)null else reserve()" in l
credentials=span(m,"private fun credentialMutationBlocked(","private fun projectMutationBlocked(")
assert "WorkCoordinator.isActive()" in credentials and "generationActive()" in credentials
assert "otherJobStrip" not in m and "renderOtherJob(" not in m
history=span(m,"private fun openHistory()","private fun drawerButton(")
assert "openWorkMode(work.id)" in history and "WorkCoordinator.activeTaskId()==work.latestTaskId" in history
print("PASS: independent Chat + Work launch, bounded same-chat cap, exclusive editor/Arena and protected credentials; active runs shown in history, no composer banner")
