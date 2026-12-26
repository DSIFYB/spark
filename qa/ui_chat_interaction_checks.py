#!/usr/bin/env python3
"""Static Activity integration checks; UI interactions still require an Android device."""
from pathlib import Path
import re

root=Path(__file__).resolve().parents[1]
src=(root/"app/src/main/java/dev/lumen/chat/MainActivity.kt").read_text()

def fn(name):
    a=re.search(r"(?:override |private )?fun "+name+r"\(",src)
    assert a, name
    b=re.search(r"^    (?:private |override )?fun ",src[a.end():],re.M)
    return src[a.start():a.end()+b.start()] if b else src[a.start():]

def compact(body):
    return re.sub(r"\s+","",body)

quote=fn("enableQuoteSelection")
assert "customSelectionActionModeCallback" in quote
assert 'menu.add(android.view.Menu.NONE,actionId,android.view.Menu.NONE,"Ответить")' in compact(quote)
assert "view.selectionStart" in quote and "view.selectionEnd" in quote
assert "view.text.subSequence(lo,hi).toString()" in quote
assert "applyEditableDraft(chat.id,prepared)" in quote
assert "enableQuoteSelection(this)" in fn("addMessage") and "enableQuoteSelection(this)" in fn("addParagraph")
for name in ("addInlineWidget","showWidgetSource","renderTransient","addCodeBlock"):
    assert "enableQuoteSelection(" not in fn(name),name
study=fn("chooseStudyMode")
assert 'ChatModeSelection("study",modes[index].name)' in compact(study)
assert "changeChatMode(chatId,if(active?.modeSelection==choice)null else choice)" in study
assert "if(inFlight(chatId))return" in compact(study)
mode=fn("changeChatMode")
assert "chat.copy(modeSelection=selection)" in compact(mode) and "chat.id!=chatId||inFlight(chatId)" in compact(mode)
assert "mutateProjectData(setOf(chat.id)" in compact(mode)
assert "draft=" not in mode and "draftAttachments=" not in mode
skill=fn("applySkillSelection")
assert "active?.id!=selection.chatId" in skill and 'ChatModeSelection("skill",selection.skill.id)' in compact(skill)
assert "SkillStore.valid(selection.skill)" in skill
freeze=fn("freezeChatMode")
assert "SkillStore(applicationContext).snapshot()" in freeze and "StudyPrompt::instruction" in freeze
assert "FrozenChatMode(selection,instruction)" in freeze
launch=fn("prepareAndSend")
assert "valfrozenMode=if(directTool)nullelsefreezeChatMode(c)" in compact(launch)
assert "modeInstruction=frozenMode" in compact(launch)
assert "c.modeSelection!=null&&frozenMode==null" in compact(launch)
assert "modeBadge" in fn("renderComposer") and "changeChatMode(it.id,null)" in fn("renderComposer")
apply=fn("applyEditableDraft")
assert "chat.copy(draft=prepared)" in compact(apply) and "draftAttachments" not in apply
assert "field.setSelection(field.text.length)" in compact(apply)
assert "remember(changed);persist(changed)" in compact(apply)
for body in (quote,study,mode,skill,apply):
    assert not any(x in body for x in ("sendDraft(","startCheck(","GenerationCoordinator.start","saveSettings("))
assert "StudyPrompt.prepare" not in study and "StudyPrompt.needsTopic" not in fn("sendDraft")
print("PASS: compact Study and Skill selections, preserved original draft/attachments, explicit Send-only frozen mode, native visible prose reply selection")

chooser=fn("pickAttachment")
attach=fn("showPendingReview")
assert 'Intent.ACTION_OPEN_DOCUMENT' in chooser and 'pendingChatImportId=chat.id' in compact(chooser)
assert "chat.id!=threadId" in attach and "pendingReviews.remove(threadId)" in attach
assert "draftAttachments=chat.draftAttachments+file" in compact(attach)
assert "persist(changed)" in attach and "previewAttachment(" not in attach and "sendDraft(" not in attach
chips=compact(fn("renderFiles"))
assert "HorizontalScrollView" in chips and "previewAttachment(attachment,false)" in chips
assert "c.id!=thread.id||inFlight(c.id)" in chips and "draftAttachments=c.draftAttachments.filterNot{it.id==attachment.id}" in chips
assert "HorizontalScrollView" in fn("addCodeBlock")
print("PASS: system attachment picker prepares local draft directly, optional chip preview/removal, horizontally scrollable code and files")

refresh=fn("refreshGenerationChat")
assert "chatViewId!=chat.id" in refresh and "renderComposer(" not in refresh
assert "if(field.text.toString()!=chat.draft)" in compact(refresh)
assert "restoreReadOffset(scrolling,chat.id,readY)" in compact(refresh)
assert "threadScroll===view&&active?.id==chatId" in compact(fn("restoreReadOffset"))
assert "threadScroll!==view||active?.id!=target" in compact(fn("scrollEnd"))
assert "tracked?.canFollow(epoch,priorY)==false" in compact(fn("scrollEnd"))
motion=fn("renderLiveProgress")
assert "visibleGenerationProgress(snapshot.progress)" in motion
assert "if(status.text.toString()!=current)" in compact(motion) and "motionOn()" in motion
assert "status.animate().alpha(1f).setDuration(150L)" in compact(motion)
assert "real" in motion or "actual" in motion
print("PASS: stream preserves same composer and read offset; guarded follow and real-status reduced-motion animation")

preview=fn("previewChatArtifact")
assert "validatedChatArtifact(artifact)" in preview
assert "WorkspaceActivity.launch(this,record.content)" in compact(preview)
assert "saveChatArtifact(chatId,messageId,record,format)" in compact(preview)
assert "WebView" not in preview and "loadData" not in preview
assert "Intent.ACTION_CREATE_DOCUMENT" in fn("saveChatArtifact")
print("PASS: generated-file plain preview/working copy and explicit Android save, no executable preview")

memory=fn("editScopedMemory")
assert "projectId!=null&&agentProfile?.projectId==projectId" in compact(memory)
assert "AgentMemoryActivity.intent(this,endpoint,darkMode),AGENT_MEMORY_REQUEST" in compact(memory)
assert 'entry("Мои заметки"' in fn("openHistory") and 'editScopedMemory(scope)' in fn("openHistory")
result=fn("onActivityResult")
assert "requestCode==AGENT_MEMORY_REQUEST" in compact(result)
assert "if(active==null)reloadAgentMemoryOnLoad=true" in compact(result)
assert "else if(isAgentChat())reloadScopedMemory(force=true)" in result
print("PASS: Agent memory editor only for Agent scope; editor return refreshes only Agent notes")
