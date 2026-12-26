#!/usr/bin/env python3
"""Source-level interaction/privacy checks complement WorkFollowupChecks and SDK compilation."""
from pathlib import Path
src=(Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat/WorkActivity.kt").read_text()
def block(start,end):
    return src.split(start,1)[1].split(end,1)[0]
follow=block("private fun prepareFollowup(","private fun base(")
assert "!canFollowup(task)" in follow and "draftParentId=task.id" in follow
assert "WorkFollowupContext.material(task)" in follow and "draftFiles=listOf(material)" in follow
assert "draftPrompt=prompt" in follow and "queueDraftSave(true)" in follow and "renderCompose()" in follow
assert "repository.createWorkTask" not in follow and "WorkCoordinator.start" not in follow
assert "Замен" in follow or "будет заменён" in follow
submit=block("private fun submit(","private fun canFinishLocally(")
assert "repository.createWorkTask" in submit and "continueFromTaskId=parent" in submit and "if(resumed&&canLaunch())" in submit and "WorkCoordinator.start(this,task.id)" in submit
direct=block("private fun sendFollowup(","private fun stepStatus(")
assert "continueFromTaskId=task.id" in direct and "WorkFollowupContext.material(task)?.takeIf{includePrevious(task)}" in direct
assert direct.index("repository.createWorkTask")<direct.index("WorkCoordinator.start(this,next.id)")
assert "stillHere&&resumed&&canLaunch()" in direct and direct.count("WorkCoordinator.start")==1
assert "clearSentFollowup(task.id,prompt)" in direct
composer=block("private fun updateDetailComposer(","private fun pendingPrefs()")
assert "val canFollowup=complete" in composer and "canAmend||canFollowup" in composer
assert 'button("↑",true){sendFollowup(task)}' in composer
assert 'additionPrefs().edit().putBoolean(task.id+":context",!enabled)' in composer
assert "Вложения и уровень рассуждений" in composer and "prepareFollowup(task,additionText(task.id))" in composer
assert "task.modelCalls<6" in composer and "canFinishLocally(task)" in composer
restore=block("private fun restoreStagedDraft(","private fun stageAddendum(")
assert restore.index("additionPrefs().edit().putString") < restore.rindex("pendingPrefs().edit().remove")
assert "WorkCoordinator.start" not in restore
artifact=block("private fun openArtifact(","private fun export(")
assert "}else export(task,artifact)" in artifact and "previewText(artifact.name" in artifact
result=block("override fun onActivityResult(","private fun importDocument(")
assert result.index("exportTask=null;exportArtifact=null") < result.index("data?.data") < result.index("saveArtifact")
assert 'taskId!=null&&artifactId!=null&&uri!=null' in result and "Не получено место сохранения" in result
render=block("private fun render(){","private fun showList()")
assert "serial!=renderSerial||scroll!==target||page!=targetPage||selected!=targetTask" in render
assert "target.scrollY!=y" in render
fingerprint=block("private fun fingerprint()","private fun render(){")
assert 'if(page=="detail")conversation(selected)?.turns?.joinToString' in fingerprint
assert 'val completedDetail=page=="detail"&&tasks.any{it.id==selected&&it.status==WorkStatus.COMPLETE}' in src
assert '"detail"->leaveWork(history=true)' in block("override fun onBackPressed(){","private fun readDraftEffort(")
setup=block("override fun onCreate(state:Bundle?){","override fun onSaveInstanceState(")
assert 'selected=if(state!=null)state.getString("work_selected")' in setup
assert 'page=state?.getString("work_page")?.takeIf' in setup and 'requested!=null->"detail"' in setup
readHistory=block("private fun readHistory():ReadableWorkTasks{","private fun refresh(")
assert "repository.listReadableWorkTasks()" in readHistory and "applyPendingAddenda(history.tasks)" in readHistory
assert "history.presentation[it.id]?.pinned==true" in readHistory
assert "val answer=WorkFollowupContext.visibleAnswer(task)" in src
stage=block("private fun renderWorkProgress(","private fun renderWorkAnswer(")
assert "changed&&activeJob&&resumed" in stage and "ValueAnimator.areAnimatorsEnabled()" in stage
assert "stageText.animate().alpha(1f).setDuration(150L).start()" in stage
assert 'turns.takeLast(shown)' in src and 'renderTurn(body,turn,turn.id==task.id)' in src and "Показать предыдущие сообщения" in src
assert "resolveSelection()" in setup and "selected=chat.latest.id" in src
print("Work follow-up UX source checks PASS (same root conversation, explicit single Send, removable context, on-demand old turns, local recovery, direct export)")
