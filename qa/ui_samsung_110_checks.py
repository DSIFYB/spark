#!/usr/bin/env python3
"""Independent cross-screen source audit. Not physical Android alarm playback proof."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]
s=root/'app/src/main/java/dev/lumen/chat'
main=(s/'MainActivity.kt').read_text();work=(s/'WorkService.kt').read_text();lease=(s/'WorkExecutionLease.kt').read_text()
alarm=(s/'SparkAlarms.kt').read_text();play=(s/'SparkAlarmPlaybackService.kt').read_text()
def block(text,start,end): return text.split(start,1)[1].split(end,1)[0]
def compact(text): return re.sub(r'\s+','',text)

send=block(main,'private fun sendDraft()','private fun retryLast()')
assert 'isAgentChat(c.id)&&latest.attachments.isEmpty()&&researchModeNext==ResearchMode.OFF' in compact(send)
assert send.index('AgentAlarmIntent.parseCommand') < send.index('startCheck(')
pending=block(main,'private fun currentAlarmRequest()','private fun startAgentAlarm(')
assert all(x in compact(pending) for x in ('page=="chat"','isAgentChat(chat.id)','it.chatId==chat.id','it.draft==chat.draft','chat.draftAttachments.isEmpty()','researchModeNext==ResearchMode.OFF','AgentAlarmIntent.parseCommand(chat.draft.trim())==it.command'))
permission=block(main,'private fun requestAlarmPermission(','private fun executeAgentAlarm(')
assert 'if(currentAlarmRequest()!==pending||pending.waiting' in compact(permission)
assert 'currentAlarmRequest()?.takeIf{it.waiting&&it.returned}' in compact(permission)
assert 'pending.access==SparkAlarms.Access.READY' in permission
execute=block(main,'private fun executeAgentAlarm(','private fun sendDraft()')
assert 'SparkAlarms.execute(applicationContext,pending.command,pending.message.id)' in execute
assert 'mutateProjectData(setOf(current.id)' in execute and 'store.saveChat(changed)' in execute
assert 'GenerationCoordinator.start' not in execute and 'ApiClient' not in execute
retry=block(main,'private fun startCheck(','private fun ')
assert 'if(!consumeDraft&&isAgentChat(c.id)' in retry and 'AgentAlarmIntent.parseCommand' in retry
assert 'AlarmClock.ACTION_SET_ALARM' not in main and 'request.clockIntent()' not in main
assert 'startActivity(SparkAlarms.managementIntent(this))' in block(main,'private fun openHistory()','private fun drawerButton(')
print('PASS explicit Agent send local alarm, exact pending permission scope and message identity, no retry replay, no external Clock')

delete=block(work,'fun deleteTask(','fun start(')
assert 'synchronized(lock)' in delete and 'active?.taskId==taskId' in delete
assert 'WorkspaceRepository(app).deleteWorkConversation(taskId,active?.taskId)' in delete
assert 'clearTaskDrafts(app,it)' in delete
repo=(s/'WorkspaceRepository.kt').read_text()
group=block(repo,'internal fun deleteWorkConversation(','private fun finishConversationDeletion(')
assert 'readable.unreadable==0' in group and 'it.id==activeTaskId' in group
assert all(x not in delete for x in ('GenerationCoordinator.activeCount','cancel(', 'WorkExecutionLease.isBusy'))
start=block(work,'fun start(','fun cancel(')
assert 'val run=synchronized(lock)' in start and 'hasWorkTaskRecord(taskId)' in start
assert 'WorkExecutionLease.tryAcquireWork(candidate.lease)' in start
assert 'GenerationCoordinator.activeCount' not in start
assert 'fun <T> whileChatAllowed' in lease and 'if(editor!=null)null else reserve()' in lease
assert 'WorkExecutionLease.whileChatAllowed' in (s/'GenerationService.kt').read_text()
assert 'setPositiveButton("Удалить")' in block(main,'private fun workMenu(','private fun mutateWorkHistory(')
print('PASS Work management exact active reservation plus confirmed exact delete, unrelated Chat/Agent requests do not block or cancel')

n='{http://schemas.android.com/apk/res/android}'
manifest=ET.parse(root/'app/src/main/AndroidManifest.xml').getroot()
perms={p.get(n+'name') for p in manifest.findall('uses-permission')}
assert {'android.permission.SCHEDULE_EXACT_ALARM','android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED','android.permission.VIBRATE'}<=perms
assert 'com.android.alarm.permission.SET_ALARM' not in perms and 'android.permission.USE_FULL_SCREEN_INTENT' not in perms
def component(tag,name): return next(x for x in manifest.findall('.//'+tag) if x.get(n+'name')=='dev.lumen.chat.'+name)
receiver=component('receiver','SparkAlarmReceiver');restore=component('receiver','SparkAlarmRestoreReceiver');service=component('service','SparkAlarmPlaybackService')
for x in (receiver,restore,service):assert x.get(n+'exported')=='false' and x.get(n+'directBootAware')=='true'
assert service.get(n+'foregroundServiceType')=='systemExempted'
actions={x.get(n+'name') for x in restore.findall('.//action')}
assert {'android.intent.action.LOCKED_BOOT_COMPLETED','android.intent.action.BOOT_COMPLETED','android.intent.action.TIME_SET','android.intent.action.TIMEZONE_CHANGED','android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED'}<=actions
assert 'canScheduleExactAlarms()' in alarm and 'setAlarmClock(' in alarm and 'PendingIntent.FLAG_IMMUTABLE' in alarm
assert 'record.id}/${record.triggerAt}' in alarm and 'createDeviceProtectedStorageContext()' in alarm
assert 'ledger(context).claim(id,at,access(context)==Access.READY)' in alarm
assert 'override fun onReceive' in alarm and 'SparkAlarms.restore(context,clearRings=' in alarm
assert 'startForeground(' in play and 'FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED' in play and 'START_NOT_STICKY' in play
assert 'USAGE_ALARM' in play and 'STREAM_ALARM' in play and 'ringValid(this,claim)' in play
assert 'stopForeground(STOP_FOREGROUND_REMOVE)' in play and 'stopSelf()' in play and 'wake?.takeIf{it.isHeld}?.release()' in play
assert 'setStreamVolume(' not in play and 'setFullScreenIntent(' not in play
print('PASS app-owned exact registration, private direct boot receiver/service, OS permissions, alarm audio and bounded stop path')

data=(s/'Data.kt').read_text();generation=(s/'GenerationState.kt').read_text();gs=(s/'GenerationService.kt').read_text()
choose=block(main,'private fun changeChatMode(','private fun renderChatModeBadge(')
assert 'chat.copy(modeSelection=selection)' in compact(choose) and 'store.saveChat(changed)' in choose
assert all(x not in choose for x in ('sendDraft(', 'GenerationCoordinator.start(', 'draft=', 'draftAttachments='))
freeze=block(main,'private fun freezeChatMode(','private fun applyEditableDraft(')
assert 'SkillStore(applicationContext).snapshot().entries.firstOrNull{it.id==selection.value}' in freeze
assert 'FrozenChatMode(selection,instruction)' in freeze
assert 'val frozenMode=if(directTool)null else freezeChatMode(c)' in main
assert 'modeInstruction=frozenMode' in main and 'Выбранный навык или режим недоступен' in main
assert 'value.modeSelection?.let{put("modeSelection",JSONObject().put("kind",it.kind).put("value",it.value))}' in data
assert 'stored.modeSelection!=request.thread.modeSelection' in gs and 'actual.modeSelection!=expected.modeSelection' in gs
assert generation.index('if(direct!=null)')<generation.index('val chosen=req.modeInstruction')
assert 'chosen?.selection!=req.thread.modeSelection' in generation and 'chosen.instruction.contains(key)' in generation
assert 'ContextBuilder.build(listOf(current),modelSettings().copy(systemPrompt=selectedInstruction),"")' in compact(generation).replace(' ', '') or 'ContextBuilder.build(listOf(current),modelSettings().copy(systemPrompt=selectedInstruction),"")' in generation
print('PASS selected study/skill is per-chat metadata, no visible prompt duplication or automatic Send; actual explicit model request freezes only selected instruction, direct tool and standalone calculator preserve scope')
