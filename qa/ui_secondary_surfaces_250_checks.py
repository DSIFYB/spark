#!/usr/bin/env python3
"""Source-wiring acceptance for 2.5 drawer, files and settings; no device UI."""
from pathlib import Path
import re

root = Path(__file__).resolve().parents[1] / "app/src/main/java/dev/lumen/chat"
main = (root / "MainActivity.kt").read_text()
controls = (root / "SparkSettingsControls.kt").read_text()


def block(start, end):
    return main.split(start, 1)[1].split(end, 1)[0]


def compact(value):
    return re.sub(r"\s+", "", value)


drawer = block("private fun openHistoryPanel", "private fun drawerButton")
ordinary = drawer.split("val projectRow=row()", 1)[1]
assert ordinary.index("pane.addView(projectRow") < ordinary.index("pane.addView(searchRow")
assert drawer.count('icon("settings",tr("Настройки","Settings")') == 1
assert 'pane.addView(drawerButton("settings"' not in drawer
assert "clearSearch.visibility=if(query.isEmpty())View.GONE else View.VISIBLE" in drawer
assert 'HistoryDrawerState(drawerScope,search.text.toString(),sc.scrollY' in drawer
assert 'compareByDescending<HistoryRow>{it.pinned}.thenByDescending{it.updatedAt}' in drawer
assert 'setOnClickListener{openWorkMode(work.id)}' in drawer
assert 'setOnClickListener{browseChat(chat)}' in drawer and 'chatMenu(chat)' in drawer
assert 'workMenu(work)' in drawer and 'searchable.contains(query,true)' in drawer
assert 'required<=View.MeasureSpec.getSize(widthMeasureSpec)-paddingStart-paddingEnd' in drawer
assert 'store.agentMemoryFor(endpoint)' in drawer and 'AgentWeatherStore.schedule(applicationContext)' in drawer
assert 'SparkAlarms.records(applicationContext)' in drawer and 'activeAlarms.count{it.enabled}' in drawer
assert "WorkCoordinator.start" not in drawer and "sendDraft(" not in drawer
print("PASS: one searchable pinned Chat/Work list, Projects before search, actual Agent state and compact reachable Settings")

files = block("private fun openChatFiles()", "private fun jumpToWidget")
assert 'ChatFileProjection.list(chat)' in files and 'ChatFileProjection.resolve(it,entry)' in files
assert 'beginWidgetExport(entry.messageId,entry.start)' in files
assert 'beginOriginalExport(entry.file,owner)' in files
assert 'previewChatArtifact(owner,actual.messageId,record,format)' in files
assert 'drawer!==overlay||active?.id!=owner||serial!=refreshSerial||!filesDrawer' in files
assert 'DrawerSwipe.Action.OPEN_FILES' in main and 'DrawerSwipe.Action.CLOSE_FILES' in main
projects = block("private fun openProjects()", "private fun selectProject")
assert 'setView(body)' in projects and 'val sc=ScrollView' not in projects
assert 'historyScope()==id' in projects and 'selectProject(id)' in projects
assert 'setPositiveButton(tr("Новый проект","New project"))' in projects
print("PASS: single-scroll projects and scoped file opens/exports; drawer gestures unchanged")

settings = block("private fun openSettings()", "private fun addApiDiagnostics")
groups = block("private fun section(", "private var settingsScroll")
assert 'background=card' not in groups and '.also{parent.addView(it,ww())}' in groups
assert "val tabsHost=HorizontalScrollView(this)" in settings
assert 'view.isSelected=selected' in settings and 'SettingsChrome.selectionRipple' in settings
assert 'SettingsLayout.tabMinWidth(tabLabels.maxOf{tabPaint.measureText(it)}' in settings
assert "view.requestRectangleOnScreen" in settings and "settingsTabOffsets" in settings
assert 'SparkVisualStyle.save(this,values[i])' in settings and 'SparkLocale.save(this,values[i])' in settings
assert 'SparkAccent.save(this,value)' in settings and 'AnswerSizePreview.show' in settings
for callback in ("chooseModel()", "chooseEffort()", "showTemperature", "showContextBudget"):
    assert callback in settings
sheet = block("private inner class SheetBuilder", "private fun View.accessiblePane")
assert 'SettingsLayout.stackFooter(' in sheet and 'View.MeasureSpec.UNSPECIFIED' in sheet
assert 'ACTION_CREATE_DOCUMENT' in main and 'selectAction' in sheet
assert 'fun choiceTap(radius:Int)=SettingsChrome.selectionRipple(Color.TRANSPARENT,' in controls
assert 'val bar=s.thinSlider' in controls and 's.footer' in controls
print("PASS: flat settings hierarchy, wide-text tabs and measured sheet actions; palette and settings controls stay wired")
