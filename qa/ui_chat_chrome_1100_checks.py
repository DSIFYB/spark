#!/usr/bin/env python3
"""Source integration and sizing contracts; not physical-device rendering."""
from pathlib import Path
import re
base=Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat"
m=(base/"MainActivity.kt").read_text()
n=(base/"SparkCompactNavigation.kt").read_text()
def span(a,b):return m.split(a,1)[1].split(b,1)[0]
def c(s):return re.sub(r"\s+","",s)
head=span("private fun header(","private fun TextView.accessibilityHeadingCompat")
assert "screenWidthDp>=348" in head and "fontScale<=1.2f" in head
assert "if(modePicker!=null&&compactModes)" in head and "if(compactModes&&modePicker!=null)" in head
assert "SparkCompactNavigation.modeSwitch" in head and "minimumHeight=dp(48)" in c(head)
assert "maxOf(dp(c,124)" in c(n) and "labelPaint.measureText" in n
assert "View.MeasureSpec.AT_MOST->minOf(width,View.MeasureSpec.getSize(widthMeasureSpec))" in c(n)
assert n.count("bar.addView(destination(")==2
assert "WindowInsets.Type.ime()" in n and "removeOnGlobalLayoutListener(listener)" in n
assert "SparkCompactNavigation.hideWhileKeyboard(root,bar)" in c(span("private fun renderBottomNavigation(","private fun agentMascot("))
print("PASS single-row compact normal header with scaled fallback, two native destinations and lifecycle-scoped IME reclaim")
comp=span("private fun renderComposer(","private fun refreshEffortChip(")
for x in ("ChatChromeSizing.condenseComposer","field.hasFocus()","field.text.isNotEmpty()","active?.modeSelection!=null",
          "researchModeNext==ResearchMode.DEEP","active?.draftAttachments?.isNotEmpty()==true",
          "composeBody.orientation=if(collapse)LinearLayout.HORIZONTALelseLinearLayout.VERTICAL",
          "inputRow.layoutParams=if(collapse)lp(0,-2,1f)elseww()","tools.layoutParams=if(collapse)lp(toolsWidth,dp(48))elseww()",
          'if(runningHere())stopGeneration()elseif(!inFlight())sendDraft()'):
    assert x in c(comp),x
assert "removeView(" not in comp and "setContentView(" not in comp
assert "dp(48),dp(48)" in c(comp) and "badgeHeight" in comp and "badgeWidth" in comp
web=span("private fun renderResearchMode(","private fun chooseSearchProvider(")
assert "strip.visibility=if(researchModeNext==ResearchMode.DEEP)View.VISIBLEelseView.GONE" in c(web)
researchIcon=c(span("private fun refreshResearchIcon(","private fun renderResearchMode("))
assert "diskColor=if(enabled)SparkAccent.color(this@MainActivity,darkMode,colors.ink)elsenull" in researchIcon and "glyphColor=if(enabled)colors.paperelsecolors.muted" in researchIcon
for text in ("otherJobStrip","renderOtherJob(","Work выполняет задачу · Открыть","Ответ готовится в другом чате · Открыть"):
    assert text not in m,text
assert "chatBusy(chat.id)" in span("private fun openHistory()","private fun drawerButton(")
print("PASS same native draft field, direct tool targets, responsive compact composer, no global Work/other-job banner, WEB badge not duplicated")
messages=span("private fun addMessage(","private fun addChatArtifact(")
assert "ChatChromeSizing.fitSourceAction" in messages and "sourceButton.measuredWidth" in messages
assert "HorizontalScrollView" in messages
assert "bubble.measuredWidth+dp(48)*actions.childCount<=available" in c(messages)
assert "enableQuoteSelection(this)" in messages and "showAnswerPassport(passport)" in messages
history=span("private fun openHistory()","private fun drawerButton(")
assert history.index("head.addView(searchAction")<history.index("pane.addView(projectRow")<history.index("pane.addView(sc,lp(-1,0,1f))")
assert "if(active?.projectId!=null)addView(label(projectLabel(active?.projectId)" in c(history)
assert 'status+":"+work.title' in c(history)
assert "WorkCoordinator.activeTaskId()==work.latestTaskId" in c(history)
assert "Действия с Work" in history and "Действия с чатом" in history
assert "pendingSearch?.let(ui::removeCallbacks)" in history and "ui.postDelayed(next,110L)" in c(history)
print("PASS measured action layout, direct copy/edit/sources, one-tap header search and Projects above history, compact stable-root Work/history management")
