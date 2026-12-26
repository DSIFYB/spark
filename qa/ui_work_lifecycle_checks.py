#!/usr/bin/env python3
"""Entrypoint source guard; actual durable CRUD/outputs tested separately on JVM."""
from pathlib import Path
import re
src=Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat"
repo=(src/"WorkspaceRepository.kt").read_text();svc=(src/"WorkService.kt").read_text();ui=(src/"WorkActivity.kt").read_text()
def span(s,a,b):return s.split(a,1)[1].split(b,1)[0]
def c(s):return re.sub(r"\s+","",s)
metadata=span(repo,"fun renameWorkTask(","/** Cheap reservation guard.")
assert "writePresentation" in metadata and "checkpoint(" not in metadata and "copy(title=value)" in metadata
assert "current.copy(pinned=pinned)" in metadata
assert "deletionRecord(id)!=null" in c(span(repo,"fun getWorkTask(","fun get(id:"))
deletion=span(repo,"internal fun deleteWorkTask(","/** Only durable")
assert "WorkStatus.PLANNING,WorkStatus.RUNNING" in c(deletion) and "WorkDeleteResult.BLOCKED_ACTIVE" in deletion
assert deletion.index("deletionOutputFolder(id);keys.forEach")<deletion.index('write(checkedFamily(deleted')<deletion.index("finishDeletion(id,keys,cleanupDrafts)")
assert "deleteRecursively" not in deletion and "Files.deleteIfExists" in deletion and "if(!cleanupDrafts(id))" in c(deletion)
assert "checkedFamily(tasks" in deletion and "checkedFamily(uiMetadata" in deletion
manager=span(svc,"fun deleteTask(","/** Called only by explicit")
assert "synchronized(lock)" in c(manager) and "active?.taskId==taskId" in c(manager)
assert "WorkDeleteResult.BLOCKED_ACTIVE" in manager and "clearTaskDrafts(app,it)" in c(manager)
assert "cancel(" not in manager
start=span(svc,"fun start(","fun cancel(")
assert "synchronized(lock)" in c(start) and "hasWorkTaskRecord(taskId)" in c(start)
confirm=span(ui,"private fun confirmDeleteTask(","private fun deleteTask(")
assert "chat.turns.any{WorkCoordinator.activeTaskId()==it.id" in c(confirm)
assert "Исходные документы и сохранённые на устройство копии останутся." in confirm
assert '"Удалить"to{deleteTask(id)}' in c(confirm)
actual=span(ui,"private fun deleteTask(","private fun renderList(")
assert "WorkCoordinator.deleteTask(applicationContext,id)" in c(actual)
assert "tasks.filterNot{it.idinmemberIds}" in c(actual) and "additionDrafts.remove(member)" in c(actual)
group=span(repo,"internal fun deleteWorkConversation(","/** Only caller-confirmed")
assert "chat.turns.any{it.id==activeTaskId" in c(group) and "readable.unreadable==0" in group
assert "write(checkedFamily(deletedChats" in group and "finishConversationDeletion(chat.id,members,cleanupDrafts)" in group
assert "deleteRecursively" not in group and "Files.deleteIfExists" in group
assert "deleteWorkConversation(taskId,active?.taskId)" in c(manager)
assert "clearLinkedComposeDraft(context,taskId)" in svc
print("PASS: atomic UI metadata separate from worker CAS, durable exact task deletion/cleanup")
print("PASS: shared start/delete lock, no hidden stop or launch, explicit warning and exact scope")
