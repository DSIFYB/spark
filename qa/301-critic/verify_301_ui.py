#!/usr/bin/env python3
"""Static wiring guard, separate from the real local behavioral probe."""
from pathlib import Path
src = Path(__file__).resolve().parents[2] / "app/src/main/java/dev/lumen/chat"
ui = (src / "MainActivity.kt").read_text()
gen = (src / "GenerationState.kt").read_text()
service = (src / "GenerationService.kt").read_text()
def section(raw, first, last):
    return raw.split(first, 1)[1].split(last, 1)[0]
header = section(ui, "private fun header(", "private fun TextView.accessibilityHeadingCompat")
assert "modeSwitch(" not in header and "openChatFiles()" in header
assert "switchUnifiedMode(" not in ui and "sendUnifiedWork(" not in ui
bottom = section(ui, "private fun renderBottomNavigation(", "private fun openWorkConversation(")
assert "onChats=" in bottom and "onAgent=" in bottom and "onWork=" not in bottom
send = section(ui, "private fun sendDraft(", "private fun showPendingAlarm")
assert "GenerationRequest(" in send and ".workMode" not in send and "createWorkTask(" not in send
render = section(ui, "private fun renderThread(", "private fun addMessage(")
assert "UnifiedWorkspaceDispatch.links" in render and "attachedWork[message.id]?.let{addWork(it,true)}" in render
work_turn = section(ui, "private fun addUnifiedWorkTurn(", "private fun unifiedFileOwner(")
assert "if(!attachedToMessage)tools.addView(label(task.prompt" in work_turn and "openUnifiedArtifact" in work_turn
assert "openAdvancedWork(task.id)" in work_turn  # secondary activity of a specific task, not a mode
assert "GenerationWorkerExecution.run" in service and "scopeCheck=storage::scopeCheck" in service and "save=storage::save" in service
assert "prepareWorkspaceTask=" in service and "startWorkspaceTask=" in service
assert "ModelToolProtocol.Tool.WorkspaceTask" in gen and "backend.startWorkspaceTask(task)" in gen
startup = section(ui, "val workSubmission=UnifiedWorkSubmission", "private fun renderBottomNavigation(")
assert "workSubmission.recover(thread)" in startup and "WorkCoordinator.start" not in startup
print("PASS source wiring: no Chat/Work control or workMode send branch; two destinations; actual unified generation/storage and same-turn tool/render link; no undoing recovery or paid replay.")
