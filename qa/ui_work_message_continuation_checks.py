#!/usr/bin/env python3
"""Spark108 visible Work message dispatch gate; static source contract, not device execution."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
w=(root/'app/src/main/java/dev/lumen/chat/WorkActivity.kt').read_text()
def c(s):return re.sub(r'\s+','',s)
def span(a,b):return w.split(a,1)[1].split(b,1)[0]
composer=span('private fun updateDetailComposer(', 'private fun pendingPrefs(')
assert 'button("↑",true)' in c(composer) and 'stageAddendum(task,text)' in c(composer)
assert 'sheet(' not in composer and 'Dialog(' not in composer
assert 'if(additionText(task.id).isBlank()||!canAmend)resumeTask(task)' in c(composer)
assert 'detailRetry?.visibility=if(text.isBlank()||detailEditor?.visibility!=View.VISIBLE)View.VISIBLEelseView.GONE' in c(w)
assert 'detailSendAllowed=task.modelCalls<6&&!writing' in c(composer)
assert 'task.error?.startsWith("Нужно уточнить:")!=true' in composer
assert 'continuationSend=null' in composer and 'WorkCoordinator.cancel(task.id)' in c(composer)
assert 'prepareFollowup(task,additionText(task.id))' in composer
print('PASS: new text is explicit single Send, no routine confirmation/Continue; stop, retry and completed-task handling truthful')
s=span('private fun stageAddendum(', 'private fun size(')
assert 'privatevarcontinuationSend:AddendumSend?=null' in c(w)
assert 'if(!resumed||page!="detail"||selected!=task.id||writing||continuationSend!=null' in c(s)
assert 'continuationSend=AddendumSend(task.id,staged.id)' in c(s)
assert s.index('continuationSend=AddendumSend')<s.index('disk.execute')
assert s.index('commit()')<s.index('WorkCoordinator.cancel(task.id)')<s.index('readHistory()')
assert 'applyPendingAddenda(history.tasks)' in span('private fun readHistory(', 'private fun refresh(')
assert 'WorkCoordinator.start' not in s
assert 'maybeContinueAfterSend();render()' in c(s) and 'continuationSend=null' in s
assert 'continuationSend' not in span('override fun onSaveInstanceState(', 'override fun onResume()')
persist=span('private fun applyPendingAddenda(', 'private fun maybeContinueAfterSend(')
assert 'appendAddendum(task.id,task.revision,staged.text,staged.id)' in c(persist)
assert 'WorkCoordinator.start' not in persist and 'continuationSend' not in persist
print('PASS: exact task/staged addendum durably committed before cancellation, restart/repository apply cannot authorize paid launch')
maybe=span('private fun maybeContinueAfterSend(', 'private fun restoreStagedDraft(')
for piece in ('valsend=continuationSend?:return',
              'if(!resumed||destroyed||isFinishing||page!="detail"||selected!=send.taskId)',
              'if(writing)return','tasks.firstOrNull{it.id==send.taskId}',
              'task.status==WorkStatus.COMPLETE',
              'WorkCoordinator.activeTaskId()==task.id',
              'if(pendingAddendum(task.id)!=null)return',
              'if(task.addenda.none{it.id==send.addendumId})return',
              'if(!canResume(task))','if(!canLaunch())return'):
    assert piece in c(maybe),piece
assert maybe.rindex('continuationSend=null')<maybe.index('WorkCoordinator.start(this,task.id)')
assert maybe.count('WorkCoordinator.start(this,task.id)')==1
assert 'maybeContinueAfterSend()' in span('private fun refresh(', 'private fun fingerprint(')
for a,b in [('override fun onPause()', 'override fun onDestroy()'),
            ('override fun onDestroy()', 'override fun onBackPressed()'),
            ('private fun leaveWork(', 'private fun requestNewTask('),
            ('override fun onNewIntent(', 'override fun onPause()')]:
    assert 'continuationSend=null' in span(a,b),(a,b)
assert 'showList(){continuationSend=null' in c(w) and 'showTask(id:String){continuationSend=null' in c(w)
print('PASS: exact one-use in-memory authorization, consumed before launch, no retries after failure or exit')
progress=span('private fun renderWorkProgress(', 'private fun renderWorkAnswer(')
assert 'task.steps.firstOrNull{it.status==WorkStepStatus.RUNNING}' in c(progress)
assert 'when(running.tool)' in c(progress) and 'helperBusy' in progress
assert 'visibleWorkEvents(task.events)' in progress and 'task.steps.count(::done)' in progress
assert 'leaveWork(history=true)' in c(w) and 'if(history)"history"elseif(agent)"agent"else"chat"' in c(w)
assert 'История чатов' in span('private fun base(', 'private fun bottomNav(')
print('PASS: progress uses actual current step and helper signals; common history navigation without starting/canceling Work')
