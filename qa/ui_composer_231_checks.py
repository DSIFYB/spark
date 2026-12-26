#!/usr/bin/env python3
"""Native composer integration acceptance, not Android visual verification."""
from pathlib import Path
import re
r=Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat"
read=lambda n: (r / (n+".kt")).read_text()
m,w,d,n=map(read,("MainActivity","WorkActivity","SparkComposerDock","SparkCompactNavigation"))
def block(s,start,end): return s.split(start,1)[1].split(end,1)[0]
def squeeze(s): return re.sub(r"\s+","",s)
chat=block(m,"private fun renderComposer(","private fun refreshEffortChip(")
assert chat.count("EditText(this)")==1 and "input=field" in chat
assert "SparkComposerDock(this,field,attach,researchControl,sendControl)" in chat
for needle in ("setText(chat.draft)","setSelection(text.length)","renderFiles()","renderResearchMode()","renderChatModeBadge(forceSkillReload=true)",
               "openComposerTools(this)","pickAttachment()","openEffortMenu()","toggleResearchMode(ResearchMode.WEB)","scrollEnd(true)",
               "remember(it.copy(draft=text))","if(runningHere())stopGeneration()elseif(!inFlight())sendDraft()",
               "if(isAgentChat(chat.id))"):
    assert needle in squeeze(chat),needle
assert "tooltipText=contentDescription" in block(m,"private fun updateSend()","private fun showContext()")
assert "chatBusy(chat.id)" in chat and "removeView(" not in chat
assert "reserveToolsWidth" not in chat and "contextRow" not in chat and "SparkContextMeter" not in chat
assert "footer.addView(go" in chat and "selections.addView(effort" in chat
summary=block(m,"private fun openContextSummary()","private fun modelBudget(")
assert "SparkContextMeter" in summary and "setOnDismissListener" in summary
tools=block(m,"private fun openComposerTools(","private fun prepareInteractiveDraft()")
assert "openEffortMenu()" in tools and "openContextSummary()" in tools and "openChatFiles()" in tools
work_new=block(w,"private fun renderCompose()","private fun pickFile()")
work_detail=block(w,"private fun renderDetail(task:WorkTask)","detailFolderControl?.visibility")
work_actions=block(w,"private fun updateDetailComposer(","private fun pendingPrefs()")
assert "SparkComposerDock(this,field,attach,trailing=sendControl)" in work_new
assert "HorizontalScrollView" in work_new and "previewText(" in work_new and "filterNot{it.id==file.id}" in work_new
assert "submit()" in work_new and "queueDraftSave()" in work_new
assert "SparkComposerDock(this,editor,leading=context,trailing=actions)" in work_detail
assert "changeAddition(task.id,it)" in work_detail
assert "WorkCoordinator.cancel(task.id)" in work_actions and "stageAddendum(task,text)" in work_actions and "sendFollowup(task)" in work_actions
assert "detailRecovery?.addView(detailRetry" in work_actions and "actions.addView(detailRetry" not in work_actions
assert "SparkGlassMaterial.surface" not in n and "InsetDrawable" not in n and "selectedFill" not in n
assert n.count("bar.addView(destination(")==2
assert "SparkCompactNavigation.hideWhileKeyboard(root,bar)" in m and "SparkCompactNavigation.hideWhileKeyboard(outer,bar)" in w
for needle in ("MeasureSpec.EXACTLY","addView(editor,LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.WRAP_CONTENT))",
               "ChatChromeSizing.composerLayout","layoutDirection==LAYOUT_DIRECTION_RTL","SparkDesignTokens.Shape.TAP_DP",
               "info.className=\"android.widget.Button\"","if(rows==0)0", "val childWidth=v.layoutParams.width"):
    assert needle in d,needle
assert "removeView(" not in d and "hasFocus()" not in d and "editor.text" not in d
print("PASS native Chat/Agent and both Work routes: stable editor, visible actions, preserved drafts/files/send/cancel")
