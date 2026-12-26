"""Exact Kotlin construction/entry point audit; not an emulator view test."""
from pathlib import Path
src=Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat"
main=(src/"MainActivity.kt").read_text()
work=(src/"WorkActivity.kt").read_text()
runner=(src/"WorkRunner.kt").read_text()
service=(src/"WorkService.kt").read_text()
view=(src/"SparkActivityTrailView.kt").read_text()
assert "addGenerationProgress(parent,msg.generationProgress,msg.id)" in main
assert "if(!ChatMessagePresentation.showHistoryStages" in main
assert "visibleGenerationProgress(snapshot.progress)" in main and "SparkActivityTrail.activeStep(current,history)" in main
assert 'key!=null&&key in expandedChatActivity' in main
assert 'if(stepTap!=null&&android.os.SystemClock.uptimeMillis()-stepTap in 0L..350L)return' in main
assert 'val follow=conversation(targetTask)?.turns?.none{it.id in expandedWorkActivity}!=false' in work
assert 'if(selected!=task.id)return' in work
assert 'activeWorkTrailFallback=initial' in work and 'showWorkDetails(tasks.firstOrNull{it.id==task.id}?:task)' in work
assert 'WorkStreamSignal.Reasoning->backend.observeProgress(WorkLiveModelActivity.REASONING)' in runner
assert 'WorkStreamSignal.Output->backend.observeProgress(WorkLiveModelActivity.OUTPUT)' in runner
assert 'observeProgress=run.progress::observe' in service
assert 'isClickable=canExpand' in view and 'minimumHeight=dp(48)' in view
assert 'AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE' in view and 'header.stateDescription=' in view
assert 'if(show&&(renderedSteps!=steps||renderedAction!=hasAction))' in view
assert '(!show||steps.none{it.mark==SparkActivityTrail.Mark.ACTIVE})' in view
assert 'ValueAnimator.areAnimatorsEnabled()' in view and 'if(animate)postInvalidateOnAnimation()' in view
assert 'isShown&&getLocalVisibleRect(visibleRect)' in view and 'requestLayout()' not in view
assert 'SparkDesignTokens.Type.PROGRESS_WEIGHT' in view and 'Color.WHITE' in view and 'GradientDrawable.Orientation' not in view
print("PASS 6 — three native routes, accessible 48dp disclosure, reduced motion, no 60fps layouts or auto-scroll on manual expansion")
