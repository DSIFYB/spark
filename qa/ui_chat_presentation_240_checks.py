"""Focused native wiring checks, not an Android device/layout simulation."""
from pathlib import Path
import re
r = Path(__file__).resolve().parents[1] / "app" / "src" / "main" / "java" / "dev" / "lumen" / "chat"
main = (r / "MainActivity.kt").read_text()
m = main[main.index('    private fun addMessage('):main.index('    private fun addChatArtifact(')]
user, assistant = m.split('val replyPhase=', 1)
assert 'enableQuoteSelection(this,copyAction,editAction)' in user
assert 'setTextIsSelectable(true)' in user
assert 'icon("edit"' not in user and 'icon("copy"' not in user
assert 'page=="chat"' in user and 'it.id==chatId' in user and 'indexOfFirst{it.id==msg.id' in user
assert 'setOnLongClickListener' in user and 'imageThumbnail(attachment)' in user and 'documentChip(attachment)' in user
assert 'icon("retry"' not in assistant and 'retryLast()' in assistant and 'continuePartial(msg.id)' in assistant
assert 'val localTimer=active?.let{AgentTimerIntent.resolve(it,preceding)}!=null' in assistant
assert 'addGenerationProgress(parent,msg.generationProgress)' not in assistant and 'showHistoryStages(historyStages)' in assistant
assert 'addResearchPlan(parent,msg.researchPlan)' in assistant and 'showWebSources(sources,cited,bindings)' in assistant
selection = main[main.index('    private fun enableQuoteSelection('):main.index('    private fun copyText(')]
assert 'view.customSelectionActionModeCallback' in selection and 'applyEditableDraft(chat.id,prepared)' in selection
assert 'AccessibilityNodeInfo.AccessibilityAction' in selection and 'showUserMessageActions(copy,edit)' in selection
assert 'editActionId' in selection and 'copyActionId' in selection
assert 'ChatMessagePresentation.showLiveStatus(hasBody,snapshot.searching,expandedProgressJobId==snapshot.id)' in main
assert 'applyAnswerBodyRhythm()' in main and 'paint.isFakeBoldText=false' in main
assert 'getString("answer_font",AnswerSizePreview.DEFAULT_STYLE)' in main
timer = (r / "SparkTimerReceiptCard.kt").read_text()
assert 'SparkTimers.status(context,receipt)' in timer and 'register(' not in timer and 'execute(' not in timer
assert 'time.visibility=if(isRunning)VISIBLE else GONE' in timer
assert 'face.visibility=if(isRunning)VISIBLE else GONE' in timer
assert 'SparkTimers.State.FINISHED,SparkTimers.State.CANCELLED->""' in timer
assert 'SparkTimerCardPresentation.dial(true,receipt.startedElapsed,receipt.deadlineElapsed,now,animate)' in timer
print("PASS: no user bubble icon pile, native selection/quote/edit, one saved activity menu, real tools and compact verified timer")
