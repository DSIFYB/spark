#!/usr/bin/env python3
"""Read-only UI integration and data boundary checks (not Android runtime tests)."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
src=(root/'app/src/main/java/dev/lumen/chat/MainActivity.kt').read_text()
def compact(s): return re.sub(r'\s+','',s)
c=compact(src)
def piece(start,end): return src.split(start,1)[1].split(end,1)[0]
history=piece('private fun openHistory()','private fun drawerButton(')
assert 'contentDescription=if(active?.projectId==null)"Проекты"' in compact(history) and 'setOnClickListener{openProjects()}' in compact(history)
assert 'it.projectId==active?.projectId&&' in compact(history)
assert 'privatefunnewChat(projectId:String?=active?.projectId,openHistoryAfter:Boolean=false)' in c
assert 'store.newChat(projectId)' in src and 'store.newProject(name)' in src
assert 'store.moveChatToProject(chat.id,target)' in src and 'store.deleteProject(id)' in src
assert 'store.listChats(chat.projectId).firstOrNull()?:store.newChat(chat.projectId)' in c
assert 'Чаты из «$title» останутся' in src and 'отправляются автоматически' in src
projects=piece('private fun openProjects()','private fun dialog()')
assert 'projectRow(null,' in projects and 'projects.sortedByDescending' in projects
assert 'chats.filter{it.projectId==id}' in compact(projects)
assert 'copy(name=name)' in projects and 'copy(description=raw.trim())' in projects
assert 'copy(instructions=raw.trim())' in projects
assert 'compareByDescending<ChatThread>{it.chatPinned}.thenByDescending{it.updatedAt}' in compact(history)
assert 'it.chatPinned||it.messages.isNotEmpty()' in compact(history)
assert 'Закреплённые чаты' in history and 'Остальные чаты' in history
assert 'if(chat.chatPinned)open.addView(decorative("pin")' in compact(history)
menu=piece('private fun chatMenu(','private fun openProjects()')
assert 'Открепить чат' in menu and 'Закрепить чат' in menu
assert 'store.setChatPinned(latest.id,!latest.chatPinned)' in compact(menu)
assert 'mutateProjectData(setOf(latest.id),' in compact(menu)
print('PASS: existing native drawer project list, isolated history, scoped creation, rename/move/delete and whole-chat pin/unpin; pinned chats first')
mutation=piece('private fun <T:Any> mutateProjectData(','private fun openChat(')
assert 'if(localBusy()||affected.any{inFlight(it)})return' in compact(mutation)
assert 'GenerationCoordinator.mutateIfCurrent(guards)' in mutation
assert mutation.index('outgoing?.let(store::saveChat)')<mutation.index('value=operation()')
assert 'projectBusy=flushed&&loaded==null' in compact(mutation)
assert 'projectBusy||chatBusy(thread.id)||thread.idininvalidating' in c and 'if(!projectBusy)active?.let(::persist)' in c
assert 'projectMutationBlocked(id)' in c and 'projectBusy&&!connectionBusy' in c
assert 'if(snapshot.scopeInvalidated){reloadAfterScopeInvalidation(snapshot)jobsChanged=truecontinue}' in c
invalid=piece('private fun reloadAfterScopeInvalidation(','private fun stopGeneration()')
assert 'store.listProjects() to store.getChat(id)' in invalid and 'persist(' not in invalid
assert 'invalidating.add(id)' in invalid and 'if(active?.id==id)' in invalid
assert 'durable.projectId==it.projectId&&durable.messages==it.messages' in compact(invalid)
print('PASS: project/chat mutations serialize behind durable draft save, reject competing generation and reload invalidated scope without stale saves')
assert 'pendingProjectImportId=savedInstanceState?.getString("pending_project_import")' in c
assert 'startActivityForResult(launchIntent,74)' in src and 'if(requestCode==74)' in c
assert 'importProjectFile(target,it)' in src and 'store.saveProject(current.copy(files=current.files+imported))' in c
assert 'GenerationCoordinator.mutateIfCurrent(guards)' in piece('private fun importProjectFile(','private fun dialog()')
assert 'previewAttachment(file,true,projectFileId=id)' in c
preview=piece('private fun previewAttachment(','private fun apiError(')
assert 'c.projectId!=projectFileId' in preview and 'projectFileId==null' in preview and 'c.id!=targetChatId' in preview
assert 'c.draftAttachments=c.' not in preview # additions are explicit copy, not project-wide injection
assert 'draftAttachments=c.draftAttachments+value' in compact(preview)
assert 'store.removeImageIfUnreferenced(attachment)' in src and 'store.removeImageIfUnreferenced(it)' in projects
assert 'Файлы не отправляются автоматически' in src
print('PASS: shared file picker bound to project ID; import and attachment explicit, reference-safe cleanup')
assert 'store.memoryFor(s.baseUrl,preferred.projectId)' in c
assert 'store.memoryFor(endpoint,scope)' in c and 'store.saveMemoryFor(endpoint,raw.trim(),projectId)' in c
assert 'if(!memoryReady||memoryScope!=c.projectId||memoryEndpoint!=settings.baseUrl)' in c
assert 'projectScope=c.projectId,projectInstructions=currentProject()?.instructions.orEmpty(),memoryEndpoint=if(directTool)settings.baseUrlelsememoryEndpoint' in c
assert 'serial!=memoryLoadSerial||active?.projectId!=scope||settings.baseUrl!=endpoint' in c
assert 'active?.id!=thread.id||active?.projectId!=thread.projectId' in c
print('PASS: endpoint+project memory scoped and frozen, stale asynchronous load rejected, one-shot search resets on scope change')
# User explicitly removed individual message-pin controls; stored legacy IDs
# remain compatible, and whole-chat pin checks above still hold.
assert 'pinAction(' not in src and 'openPinnedMessages(' not in src and 'renderPinnedStrip(' not in src
assert 'Закрепить сообщение' not in src and 'Открепить сообщение' not in src
assert 'pinnedMessageIds=latest.pinnedMessageIds.filter{itinkeptIds}' in c
assert 'mutateProjectData(setOf(c.id),{store.saveChat(changed);changed})' in c
print('PASS: whole-chat pins retained; no individual message-pin UI; legacy metadata remains compatible')
passport=piece('private fun showAnswerPassport(','private val thumbnails=')
for field in ('requestedModel','reportedModel','inputTokens','outputTokens','cachedTokens','durationMillis','firstOutputMillis','reportedModelConflict','estimatedContextTokens','contextBudget','reportedReasoning','providerHost'):
    assert 'passport.'+field in passport
assert 'Не сообщено' in passport and 'не подтверждает её подлинность' in passport
assert 'msg.answerPassport?.let' in src and 'Intent(this,ArenaActivity::class.java)' in src
assert 'hideIme();startActivity(Intent(this,ArenaActivity::class.java))' in c
assert "sharedCallBlocked()" not in src
arena=(root/"app/src/main/java/dev/lumen/chat/ArenaActivity.kt").read_text()
assert "GenerationCoordinator.activeCount() > 0" in arena and "ArenaComparisonLease.tryAcquire()" in arena
assert 'ArenaActivity.hasActiveComparison()' in piece('private fun prepareAndSend(','private fun pollGeneration()')
print('PASS: passport displays actual local/API fields without inferred identity; Arena reached from Settings and blocked during chat generation')
