#!/usr/bin/env python3
"""Full-width, flat history UI contract; actual Android hierarchy/device still required."""
from pathlib import Path
import re
src=(Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat/MainActivity.kt").read_text()
def span(a,b):return src.split(a,1)[1].split(b,1)[0]
def c(s):return re.sub(r"\s+","",s)
d=span("private fun openHistory()","private fun drawerButton(")
x=c(d)
assert 'valwidth=minOf(available,dp(520))' in x and 'valfullWidth=width==available' in x
assert 'FrameLayout.LayoutParams(if(fullWidth)-1elsewidth,-1,Gravity.START)' in x
assert "setBackgroundColor(colors.bg)" in d and "cornerRadii" not in d
assert 'label(if(isAgentChat())"Agent"else"Spark",20f' in x
assert 'head.addView(searchAction,lp(dp(48),dp(48)))' in x
assert 'head.addView(icon("close","Закрытьисторию",tint=colors.muted){closeDrawer()},lp(dp(48),dp(48)))' in x
assert 'searchBox' not in d and 'clearSearch' not in d
search=d.split('val search=edit("","Поиск по чатам")',1)[1].split('pane.addView(head',1)[0]
assert "visibility=View.GONE" in search and "search.requestFocus()" in search
assert 'search.visibility=if(show)View.VISIBLEelseView.GONE' in c(search)
assert 'historyTitle.visibility=if(show)View.GONEelseView.VISIBLE' in c(search)
assert 'if(drawer===overlay&&search.visibility==View.VISIBLE&&search.isAttachedToWindow)' in c(search)
assert 'showSoftInput(search,InputMethodManager.SHOW_IMPLICIT)' in c(search)
assert 'search.setText("");hideIme();pane.requestFocus()' in c(search)
assert 'GenerationCoordinator.start' not in search and 'sendDraft(' not in search
ordinary=d.split('val projectRow=row()',1)[1]
assert ordinary.index('pane.addView(projectRow')<ordinary.index('pane.addView(label("История"')<ordinary.index('pane.addView(sc,lp(-1,0,1f))')
assert 'pane.addView(drawerButton("settings","Настройки",false)' in ordinary
assert 'footer.addView(drawerButton("new","Новыйчат",true){newChat()},lp(-2,-2))' in c(ordinary)
button=span("private fun drawerButton(","private fun workMenu(")
assert 'background=tap(Color.TRANSPARENT,10)' in c(button) and 'minimumHeight=dp(48)' in c(button)
assert 'card(if(chat.id==active?.id)' not in ordinary
assert 'isSelected=chat.id==active?.id' in ordinary
assert 'valsingleLine=width>=dp(340)&&resources.configuration.fontScale<=1.2f' in x
assert 'status+":"+work.title' in x and 'WorkCoordinator.activeTaskId()==work.latestTaskId' in x
assert 'compareByDescending<HistoryRow>{it.pinned}.thenByDescending{it.updatedAt}' in x
assert 'if(drawer===overlay&&page=="chat"&&active?.projectId==null&&serial==workHistorySerial)' in x
assert 'WorkspaceRepository(applicationContext).listWorkHistory()' in d and 'WorkCoordinator.recover(applicationContext)' in d
assert 'setOnClickListener{openWorkMode(work.id)}' in x and 'setOnClickListener{browseChat(chat)}' in x
assert 'chatMenu(chat)' in d and 'workMenu(work)' in d
assert all(fake not in d for fake in ("Библиотека","Видео","Блокноты","Library","Notebook"))
agent=d.split('if(isAgentChat()){\n            val scroll',1)[1].split('val projectRow=row()',1)[0]
assert 'store.agentMemoryFor(endpoint)' in agent and 'editScopedMemory(scope)' in agent
assert 'AgentWeatherStore.schedule(applicationContext)' in agent and 'SparkAlarms.records(applicationContext)' in agent
assert 'SparkAlarms.managementIntent(this)' in agent and 'scheduledWeather' in agent
assert 'background=tap(Color.TRANSPARENT,10)' in c(agent)
print("PASS phone-wide themed history, header Spark/search/close, explicit IME, flat actual navigation/history and compact New chat; exact local Work/Agent scopes retained")
