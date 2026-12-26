#!/usr/bin/env python3
"""Check integration paths; never a substitute for Android gesture/IME QA."""
from pathlib import Path
src = Path(__file__).resolve().parents[2] / "app/src/main/java/dev/lumen/chat"
ui = (src / "MainActivity.kt").read_text()
core = (src / "UnifiedConversation.kt").read_text()
nav = (src / "SparkCompactNavigation.kt").read_text()
work = (src / "WorkService.kt").read_text()

def section(s, a, b):
    return s.split(a, 1)[1].split(b, 1)[0]

header = section(ui, "private fun header(", "private fun TextView.accessibilityHeadingCompat")
assert "SparkCompactNavigation.modeSwitch" in header and "UnifiedConversation.eligible" in header
assert "!agentHeader" in header and "!temporaryHeader" in header
bottom = section(ui, "private fun renderBottomNavigation(", "private fun openWorkConversation(")
assert "onChats=" in bottom and "onAgent=" in bottom and "onWork=" not in bottom
assert "if(onWork!=null)destination(" in nav
switch = section(ui, "private fun switchUnifiedMode(", "private fun linkedWork(")
assert "setWorkMode(chat.id" in switch and "openAdvancedWork(" not in switch and "WorkCoordinator.start" not in switch

history = section(ui, "private fun openHistoryPanel(", "private fun drawerButton(")
assert "groupBy(UnifiedConversation::owner)" in history and "UnifiedConversation.matches" in history
assert "related.isNotEmpty()" in history and "chat.projectId==drawerScope" in history
assert "Сохранённый черновик Work" in history and "hasLegacyComposeDraft()" in history
assert "retainedDraft=true" in history
assert "openWorkConversation(work.id)" in history
assert "fun listUnifiedWork(" in (src/"WorkspaceRepository.kt").read_text()

send = section(ui, "private fun sendUnifiedWork(", "private fun showPendingAlarm")
assert "submit.save(" in send and "WorkCoordinator.start(" in send and "sendUnifiedWork(c)" in send
recover = section(core, "fun recover(thread:ChatThread)", "fun save(thread:ChatThread")
assert "finishWorkSubmission" in recover and "WorkCoordinator.start" not in recover
startup = section(ui, "val workSubmission=UnifiedWorkSubmission", "private fun renderBottomNavigation(")
assert "workSubmission.recover(thread)" in startup
assert "WorkCoordinator.start" not in startup

presentation = section(ui, "private fun addUnifiedWorkTurn(", "private fun agentMascot(")
assert "task.artifacts.forEach" in presentation and "openUnifiedArtifact" in presentation
assert "repo.unifiedWorkTask(thread,taskId)" in presentation and "DocumentEditorActivity.launchWork" in presentation
assert "repo.openArtifact(" in presentation and "ExportStaging.commit" in presentation

assert "deleteUnifiedChatWork" in work and "WorkCoordinator.deleteUnifiedChatWork(applicationContext,live)" in ui
print("PASS source wiring: two top-level buttons, in-chat Work send and real file open, legacy drafts/ownership, recovery never launches.")
