#!/usr/bin/env python3
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
s=(root/'app/src/main/java/dev/lumen/chat/MainActivity.kt').read_text()
compact=lambda v: re.sub(r'\s+','',v)
d=s.split('private fun openHistory()',1)[1].split('private fun drawerButton(',1)[0]
c=compact(d)
assert 'valshowWorkHistory=active?.projectId==null' in c
assert 'funloadWorkHistory(showLoading:Boolean=false)' in c and 'disk.execute{' in c and 'if(showWorkHistory){' in c
assert 'WorkspaceRepository(applicationContext).listWorkHistory()' in c
assert 'sorted.take(visibleLimit)' in c and 'Показать ещё' in d
assert 'WorkCoordinator.activeTaskId()!=observedTask' in c and 'loadWorkHistory();return' in c
assert 'status+":"+work.title' in c and 'if(work.pinned)"Закреплённый"' in c
assert 'chat?.chatPinned==true||work?.pinned==true' in c
assert 'workMenu(work)' in c and 'setOnLongClickListener{actions();true}' in c
assert 'Действия с Work' in d
assert 'sc.scrollTo(0,oldOffset)' in c and 'rawQuery.trim()' in c
assert 'if(drawer===overlay&&page=="chat"&&active?.projectId==null&&serial==workHistorySerial)' in c
assert 'Обновить список Work' in d and 'retryWorkHistory={loadWorkHistory(showLoading=true)}' in c
assert 'workHistoryRows=history.rows' in c and 'history.unreadable>0' in c
assert 'found.map{HistoryRow(chat=it)}+workFound.map{HistoryRow(work=it)}' in c
assert 'compareByDescending<HistoryRow>{it.pinned}.thenByDescending{it.updatedAt}' in c
assert 'workHistoryRows.filter{query.isBlank()||it.title.contains(query,true)||it.searchable.contains(query,true)}' in c
assert 'setOnClickListener{openWorkMode(work.id)}' in c
assert 'WorkCoordinator.activeTaskId()==work.latestTaskId' in c
m=s.split('private fun openWorkMode(',1)[1].split('private fun renderBottomNavigation',1)[0]
assert 'if(taskId!=null&&!validLocalId(taskId))return' in compact(m)
assert 'taskId?.let{putExtra(WorkCoordinator.EXTRA_TASK_ID,it)}' in compact(m)
assert 'WorkCoordinator.start' not in d and 'WorkCoordinator.start' not in m
print('PASS: merged Chat/Work history, pinned chats first, scope/refresh guards, inline retry with readable rows, no model request')
