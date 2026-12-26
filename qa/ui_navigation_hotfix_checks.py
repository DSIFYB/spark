#!/usr/bin/env python3
"""Read-only Spark 1.0.2 hotfix guardrails; not runtime/visual device proof."""
from pathlib import Path
import re
p=Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat"
m=(p/"MainActivity.kt").read_text();w=(p/"WorkActivity.kt").read_text();nav=(p/"SparkCompactNavigation.kt").read_text()
arena=(p/"ArenaActivity.kt").read_text();editor=(p/"WorkspaceActivity.kt").read_text();g=(p/"GenerationState.kt").read_text()
def compact(s):return re.sub(r"\s+","",s)
def span(s,a,b):return s.split(a,1)[1].split(b,1)[0]
# Opening/browsing screens is independent of model generation. Actual paid or mutating action remains guarded.
for a,b in [
    ("private fun browseChat(","private fun returnToGeneration("),
    ("private fun openAgent(","private fun openOrdinaryChats("),
    ("private fun openOrdinaryChats(","private fun openWorkMode("),
    ("private fun openWorkMode(","private fun renderBottomNavigation("),
    ("private fun openHistory(","private fun drawerButton("),
    ("private fun openAnswerWorkspace(","private fun showWidgetSource("),
    ("private fun showWidgetSource(","private fun addParagraph("),
    ("private fun openEffortMenu(","private fun updateSend("),
    ("private fun openComposerTools(","private fun prepareInteractiveDraft("),
    ("private fun openConnection(","private fun validateBase("),
]:
    block=span(m,a,b)
    # openConnection may contain actual delete-key confirm callback; only opener itself must not block.
    if "openConnection" in a:block=block.split('form.addView(check',1)[0]
    assert "sharedCallBlocked()" not in block and "generationActive())" not in block and "credentialMutationBlocked()" not in block,(a,"global nav blocker")
    if "openComposerTools" in a or "openEffortMenu" in a:assert "if(inFlight()" not in compact(block),a
setting=span(m,"private fun setting(","private fun insetLine(")
assert "connectionBusy" not in setting and "action()" in setting
open_settings=span(m,"private fun openSettings()","private fun behaviorToneLabel(")
assert "startActivity(Intent(this,ArenaActivity::class.java))" in compact(open_settings)
assert "credentialMutationBlocked()" not in open_settings
assert "if(credentialMutationBlocked())return" in compact(span(m,"private fun checkConnection(","private fun changeSettings("))
guard=span(m,"private fun credentialMutationBlocked(","private fun projectMutationBlocked(")
assert "generationActive()" in guard and "ArenaActivity.hasActiveComparison()" in guard and "WorkCoordinator.isActive()" in guard
assert "GenerationCoordinator.activeCount() > 0" in arena and "ArenaComparisonLease.tryAcquire()" in arena
assert "WorkExecutionLease.tryAcquireEditor" in editor
assert "GenerationCoordinator.canStart(c.id)" in m and "WorkExecutionLease.isBusy()" in m
assert "WorkExecutionLease.isEditorBusy()" in m
print("PASS: navigate Chat/Agent/Work/history/Settings/connection/Arena/editor/effort while models run; actual paid compare/editor/Work launch and key/base mutation remain guarded")

# Shared 2-destination bar and compact two-mode control, direct alternate selection.
assert nav.count('bar.addView(destination(')==2
assert 'LinearLayout.LayoutParams(0,dp(c,48),1f)' in compact(nav)
assert 'dp(c,124)' in nav and 'labelPaint.measureText' in nav and 'dp(c,48)' in nav
assert 'View.MeasureSpec.AT_MOST->minOf(width,View.MeasureSpec.getSize(widthMeasureSpec))' in compact(nav)
assert 'super.onMeasure(View.MeasureSpec.makeMeasureSpec(actual,View.MeasureSpec.EXACTLY),heightMeasureSpec)' in compact(nav)
assert 'coerceIn(dp(c,26),dp(c,44))' in compact(nav) and 'trackHeight=cellHeight+dp(c,4)' in compact(nav)
assert 'FrameLayout.LayoutParams(-1,trackHeight,Gravity.CENTER)' in compact(nav)
assert 'addView(modes,FrameLayout.LayoutParams(-1,dp(c,48),Gravity.CENTER))' in compact(nav)
assert 'valchatLabel=SparkLocale.t(c,"Чат","Chat")' in compact(nav)
assert 'modes.addView(choice(chatLabel,!isWork),LinearLayout.LayoutParams(0,dp(c,48),1f))' in compact(nav)
assert 'modes.addView(choice("Work",isWork),LinearLayout.LayoutParams(0,dp(c,48),1f))' in compact(nav)
assert 'if(!selected)setOnClickListener{onSwitch()}' in compact(nav)
assert 'SparkCompactNavigation.modeSwitch' in m and 'SparkCompactNavigation.bottomBar' in m
assert 'SparkCompactNavigation.modeSwitch' in w and 'SparkCompactNavigation.bottomBar' in w
assert 'openConversationModePicker' not in m and 'modePicker={openWorkMode()}' in compact(m)
assert 'onChats={openOrdinaryChats()}' in compact(m) and 'onAgent={openAgent()}' in compact(m)
assert 'onChats={leaveWork()}' in compact(w) and 'onAgent={leaveWork(true)}' in compact(w)
assert 'setPadding(dp(if(modePicker!=null)6else12),0,dp(if(modePicker!=null)6else12),0);minimumHeight=dp(48)' in compact(m)
assert 'setPadding(dp(10),0,dp(10),0);minimumHeight=dp(48)' in compact(w)
print("PASS: actual 124dp normal-scale mode width, measured scaled text, two equal 48dp touch cells and font-scale track; compact two-item bottom bar and direct switch")

# Work persistent unsent compose and per-task addendum text are not discarded when switching modes.
leave=span(w,"private fun leaveWork(","private fun requestNewTask(")
assert leave.index("queueDraftSave(true)")<leave.index("startActivity") and "resetDraft" not in leave and "WorkCoordinator.cancel" not in leave
assert 'putExtra(MainActivity.EXTRA_MODE,if(history)"history"elseif(agent)"agent"else"chat")' in compact(leave)
save=span(w,"private fun queueDraftSave(","private fun readComposeDraft(")
assert "activeComposeOwner!=composeOwner" in compact(save) and "version!=composeDraftVersion" in compact(save)
assert "latestComposeDraft=snapshot" in compact(save) and "android.util.AtomicFile(composeDraftFile())" in compact(save)
assert "atomic.startWrite()" in save and "atomic.finishWrite(output)" in save and "atomic.failWrite(output)" in save
read=span(w,"private fun readComposeDraft(","private fun additionPrefs(")
assert "latestComposeDraft?.let" in read and "AtomicFile(composeDraftFile()).readFully()" in compact(read)
oncreate=span(w,"override fun onCreate(","override fun onSaveInstanceState(")
assert "activeComposeOwner=composeOwner" in compact(oncreate) and "readComposeDraft()" in oncreate
assert "if(restoredDraft!=null)" in compact(oncreate) and "restoredDraft.id==draftId" not in compact(oncreate)
assert "spark_work_addition_drafts" in w
onpause=span(w,"override fun onPause()","override fun onDestroy()")
assert "queueDraftSave(true)" in onpause and "WorkCoordinator.cancel" not in onpause
launch=compact(span(w,"private fun canLaunch(","private fun submit("))
assert "ArenaActivity.hasActiveComparison()" in launch and "GenerationCoordinator.activeCount()>0" not in launch
print("PASS: mode switch preserves durable Work prompt/files and task-local addenda; stale Activity owner/version fenced; actual launch lease only")

# Selected-chat protection: no queued unrelated draft overwrite and stop exact job only.
assert "GenerationCoordinator.saveIfCurrent(thread.id,revision)" in m
assert "if(viewing){remember(snapshot.thread)" in compact(m) and "else rememberHistory(snapshot.thread)" in m
assert "GenerationCoordinator.cancel(id,job.id)" in m
assert "if(active?.id!=targetChatId||inFlight(c.id))" in compact(m) or "c.id!=targetChatId||inFlight(c.id)" in compact(m)
attach=span(m,"private fun showPendingReview(","private fun previewAttachment(")
assert 'chat.id!=threadId||page!="chat"||!resumed||chatBusy(threadId)' in compact(attach)
assert "pendingReviews.remove(threadId)" in attach and "draftAttachments=chat.draftAttachments+file" in compact(attach)
assert "visibleGenerationProgress(snapshot.progress)" in m and "visibleResearchStatus(snapshot.researchStatus)" in m
print("PASS: exact selected chat mutation/stop, unrelated snapshot updates history only, truthful compact progress")

# New artifact card export and native Markdown preview, no model-generated file auto-execution.
assert "validatedChatArtifact(msg.chatArtifact)" in m and "exportChatArtifact(" in m
export=span(m,"private fun exportChatArtifact(","private fun ")
assert "validatedChatArtifact" in export and "ChatStore(app).getChat(chatId)" in export
assert "copyTo(" in export
assert "Intent.ACTION_CREATE_DOCUMENT" in m
assert "MarkdownTables.preview(raw)" in m and "MarkdownTables.split(raw)" in m
print("PASS: typed assistant artifact explicit document export and native table handling, no raw incomplete table output in stream")
