#!/usr/bin/env python3
"""Source checks for Work compact visual hierarchy; not Android screenshot verification."""
from pathlib import Path
import re
source=(Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat/WorkActivity.kt").read_text()
def span(a,b):return source.split(a,1)[1].split(b,1)[0]
def c(s):return re.sub(r"\s+","",s)
base=span("private fun base(","private fun bottomNav(")
assert "minimumHeight=dp(48)" in c(base) and "lp(-2,dp(48))" in c(base)
assert 'if(page=="list")addView(label(title' in c(base)
bubble=span("private fun userBubble(","private fun renderDetail(")
assert "line.addView(bubble,lp(-2,-2))" in c(bubble) and "maxWidth=maxText" in c(bubble) and "setTextIsSelectable(true)" in bubble
detail=span("private fun renderDetail(","private fun renderHelperPresence(")
assert 'label("Spark"' not in detail and "composerRow.addView(editor,lp(0,-2,1f))" in c(detail)
assert "composerRow.addView(actions,lp(-2,-2))" in c(detail) and "renderHelperPresence(body,task)" not in c(detail)
progress=span("private fun renderWorkProgress(","private fun showWorkJournal(")
assert "expandedWorkDetails" in progress and "visibility=View.GONE" in progress and "if(expanded)fillDetails()" in c(progress)
assert 'block.addView(header,ww());renderHelperPresence(block,task);block.addView(details,ww())' in c(progress)
assert 'showWorkJournal(events)' in c(progress)
assert 'events.takeLast' not in progress and 'events.joinToString' not in progress
assert 'task.steps.count(::done)' in progress and 'visibleWorkEvents(task.events)' in progress
journal=span("private fun showWorkJournal(","private fun renderWorkAnswer(")
assert "DateFormat.getTimeInstance(DateFormat.SHORT)" in journal and "day!=lastDay&&day!=today" in c(journal)
assert "event.text,13f,colors.ink,sans" in journal and "dp(350)" in journal and "setTextIsSelectable(true)" in journal
assert 'contentDescription="Закрыть журнал"' in journal and "lp(dp(48),dp(48))" in c(journal)
composer=span("private fun updateDetailComposer(","private fun pendingPrefs(")
assert 'button("■")' in composer and 'Остановить Work' in composer and 'lp(dp(48),dp(48))' in c(composer)
assert "WorkCoordinator.cancel(task.id)" in composer and "stageAddendum(task,text)" in c(composer)
assert "actions.addView(View(this)" not in composer
print("PASS: compact header, content-width user bubble, one-line composer with accessible controls, collapsed actual progress and compact event journal")
