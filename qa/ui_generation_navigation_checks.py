#!/usr/bin/env python3
"""Read-only source guards: 0.9 parallel chat navigation, third slot, projects and stream rendering."""
from pathlib import Path
import re
p=Path(__file__).resolve().parents[1]
src=(p/"app/src/main/java/dev/lumen/chat/MainActivity.kt").read_text()
def compact(s): return re.sub(r"\s+","",s)
s=compact(src)
def chunk(a,b): return src.split(a,1)[1].split(b,1)[0]
history=chunk("private fun openHistory()","private fun drawerButton(")
settings=chunk("private fun openSettings()","private fun behaviorToneLabel(")
sync=chunk("private fun syncGeneration(","private fun reloadAfterScopeInvalidation(")
dots=chunk("private inner class WaitingDots:","private fun renderTransient(")
assert "if(inFlight()" not in compact(history)
assert "setOnClickListener{browseChat(chat)}" in compact(history)
assert history.index("head.addView(searchAction")<history.index("pane.addView(projectRow")<history.index("pane.addView(sc,lp(-1,0,1f))")
assert 'label("Проекты"' in history and "setOnClickListener{openProjects()}" in history
assert "chatBusy(chat.id)" in history and "if(!isRunning" in compact(history)
assert "GenerationCoordinator.snapshots()" in sync and "val viewing=active?.id==id" in sync
assert "running[id]=snapshot" in compact(sync)
assert "rememberHistory(snapshot.thread)" in sync
assert "markActive(snapshot.thread)" not in sync
assert "if(viewing){remember(snapshot.thread);showGenerationNotes(snapshot);ui.removeCallbacks(persistDraft)" in compact(sync)
assert "if(viewing)remember(snapshot.thread)elserememberHistory(snapshot.thread)" in compact(sync)
assert "if(visibleChanged)refreshGenerationChat" in sync
assert "if(jobsChanged){updateSend();drawerRefresh?.invoke()}" in compact(sync)
refresh=chunk("private fun refreshGenerationChat(","private fun syncGeneration(")
assert "chatViewId!=chat.id" in refresh and "openChat(preserveScroll=preserveScroll);return" in refresh
assert "renderThread()" in refresh and "renderComposer(" not in refresh
assert "drawerRefresh?.invoke()" in refresh and "restoreReadOffset(scrolling,chat.id,readY)" in refresh
assert "otherJobStrip" not in src and "renderOtherJob(" not in src and "returnToGeneration()" in src
assert 'label("Готовится",11f,colors.muted)' in history
assert "if(runningHere())stopGeneration()elseif(!inFlight())sendDraft()" in s
update=chunk("private fun updateSend()", "private fun showContext()")
assert "GenerationCoordinator.canStart(chat.id)" in update
assert "input?.isEnabled=!own&&!projectBusy&&chat!=null" in compact(update)
assert "isEnabled=own||(!blocked" in compact(update)
assert "if(!GenerationCoordinator.canStart(c.id))" in s and "Одновременно отвечают два чата." in src
menu=chunk("private fun chatMenu(", "private fun openProjects(")
assert "if(inFlight(chat.id))return" in compact(menu)
assert "mutateProjectData(setOf(chat.id)" in compact(menu)
assert "store.deleteChat(chat.id)" in compact(menu) and "GenerationCoordinator.forgetChat(chat.id)" in compact(menu)
mutation=chunk("private fun <T:Any> mutateProjectData(", "private fun openChat(")
assert "GenerationCoordinator.mutateIfCurrent(guards)" in compact(mutation)
assert "Вернуться к ответу" in settings
assert "sharedCallBlocked()" not in settings and "credentialMutationBlocked()" not in settings and "ArenaActivity::class.java" in settings
arena=(p/"app/src/main/java/dev/lumen/chat/ArenaActivity.kt").read_text()
assert "GenerationCoordinator.activeCount() > 0" in arena and "ArenaComparisonLease.tryAcquire()" in arena
assert "label(\"Готовлю ответ…\"," in src and "waiting.addView(dots,lp(dp(31),dp(24)))" in src
assert "resumed&&drawer==null&&isAttachedToWindow&&isShown&&windowVisibility==View.VISIBLE" in dots
assert "motionOn()&&getLocalVisibleRect(visibleRect)" in dots
assert "if(animate)postInvalidateOnAnimation()" in dots and "canvas.drawCircle" in dots
assert "requestLayout()" not in dots and "layoutParams" not in dots
assert "GenerationCoordinator.cancel(id,job.id)" in chunk("private fun stopGeneration()","private fun generationNotificationsEnabled()")
transient=chunk("private fun renderTransient(","private fun addMessage(")
assert "valwidgetExpected=ChatCapabilities.shouldPresentWidget(snapshot.thread.messages)" in compact(transient)
assert "valsourceOnly=ChatCapabilities.sourceOnly(snapshot.thread.messages)" in compact(transient)
assert "if(sourceOnly||containsBare)rawelseMarkdownTables.preview(raw)" in compact(transient)
assert "StreamPresentation.parse(previewInput,widgetExpected,sourceOnly)" in compact(transient) and "renderedStreamRaw" in transient
assert "SpannableStringBuilder" in transient and "WebView" not in transient
assert "textView.text=body" in transient and "raw=snapshot.text" in transient
assert 'android:label="Spark"' in (p/"app/src/main/AndroidManifest.xml").read_text()
assert 'label("Spark",32f,face=serif)' in src
print("PASS: history opens with one-tap header search and Projects above the list, idle chat delete and new chat allowed while other jobs run")
print("PASS: per-chat busy state and stop; third chat draft editable with explicit slot limit; unrelated completion only updates drawer/status")
print("PASS: fixed-size waiting indicator and transient streaming, reduced motion respected")
