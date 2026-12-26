#!/usr/bin/env python3
"""Source integration gates for native Work; not an emulator visual test."""
from pathlib import Path
src=(Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat/WorkActivity.kt").read_text()
def region(start, end):
    return src[src.index("    private fun "+start+"("):src.index("    private fun "+end+"(")]
turn=region("renderTurn","outputFileRow")
files=region("renderWorkResults","isCodingWebFile")
status=region("renderWorkProgress","showWorkDetails")
details=region("showWorkDetails","renderWorkEvents")
receipt=region("renderCodingReceipt","openCodingTerminal")
assert 'if(active)renderWorkProgress(' in turn and 'if(!active)renderWorkProgress(' in turn
assert 'renderWorkResults(body,task)' in turn and 'if(i<task.appliedAddenda)null' in turn
assert 'WorkFollowupContext.visibleAnswer(task)' in turn and 'renderQuestion(body,task,question,latest,staged!=null)' in turn
for technical in ('Exit code:', 'Terminal output', 'Output history', 'stdout', 'stderr'):
    assert all(technical not in block for block in (turn,files,status))
assert 'showWorkDetails(' in status and 'if(activeJob&&latest)' in status
assert 'WorkCoordinator.activeTaskId()==task.id' in turn
assert 'checkedCodingWorkspace(task.id,task.conversationId)' in files
assert 'WorkResultProjection.verify(expectedFiles)' in files
assert 'val preview=matched&&file.path in previewable' in files
assert 'previewCodingWeb(task,target,sourceFallback=true)' in files
assert 'if(matched){{exportCodingFile(target)}} else null' in files
assert 'renderCodingReceipt(details,receipt)' in details
assert 'renderHelperPresence(panel.body,task)' in details and 'renderWorkEvents(panel.body,events)' in details
assert 'WorkResultProjection.terminals(listOf(receipt))' in receipt and 'terminalOutput(body,it.result)' in receipt
assert 'renderCodingSources(body,sources)' in receipt
print("PASS: chat shows one outcome + local verified files; details own tools, helpers and logs.")
