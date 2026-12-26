#!/usr/bin/env python3
"""Read-only wiring checks, not a Samsung, TalkBack or pixel test."""
from pathlib import Path
root=Path(__file__).resolve().parents[1]/'app/src/main/java/dev/lumen/chat'
main=(root/'MainActivity.kt').read_text()
controls=(root/'SparkSettingsControls.kt').read_text()
def part(content,start,end): return content.split(start,1)[1].split(end,1)[0]
opts=part(main,'private fun settingsOption(','private var settingsScroll')
prefs=part(main,'private fun openSettings()','private fun addApiDiagnostics')
switch=part(controls,'fun switchRow(','fun announceSwitchChange(')
assert 'SettingsLayout.ROW_TEXT_INSET_DP' in opts and 'marginStart=dp(SettingsLayout.ROW_TEXT_INSET_DP)' in opts
assert 'option.tag=settingsOptionTag' in opts and 'getChildAt(parent.childCount-1).tag===settingsOptionTag' in opts
assert 'IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS' in opts and 'if(enabled)option.setOnClickListener' in opts
assert 'SettingsChrome.selectionRipple' in opts and 'SettingsChrome.switchTints' in opts
assert 'info.className=Switch::class.java.name' in switch and 'info.isChecked=control.isChecked' in switch
assert 'control.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO' in switch
assert 'row.setOnClickListener{control.isChecked=!control.isChecked}' in switch
assert 'HorizontalScrollView(this)' in prefs and 'SettingsLayout.tabMinWidth(tabLabels.maxOf{tabPaint.measureText(it)}' in prefs
assert 'view.requestRectangleOnScreen' in prefs and 'settingsTabOffsets[settingsTabIndex]=scroll.scrollY' in prefs
for marker in ('openConnection()', 'chooseModel()', 'chooseSearchProvider()', 'SparkSettingsControls.showTemperature',
               'SparkSettingsControls.showContextBudget', 'ProfileMemoryActivity.intent', 'SparkVisualStyle.save',
               'SparkLocale.save', 'SparkAccent.save', 'AnswerSizePreview.show', 'changeSettings(settings.copy(memoryEnabled=it))'):
    assert marker in prefs, marker
assert 'setLayerHeight(i,dp(3))' in controls and 'setSize(dp(16),dp(16))' in controls
assert 'SparkTypography.applyAnswerRhythm(sample)' in controls and 'if(size!=current)onSave(size)' in controls
assert 'SettingsChrome.switchRow(modeRow,auto,autoLabel)' in controls
assert 'ValueAnimator.areAnimatorsEnabled()' in controls and 'setWindowAnimations(0)' in controls
beta=part(prefs,'val experiments=section(','val context=section(')
assert 'settingSwitch(experiments' in beta and 'setting(experiments,"speed"' in beta
assert 'Display speed, not model speed' in beta and 'ApiClient' not in beta and 'changeSettings' not in beta
logs=part(main,'private fun addApiDiagnostics(','private fun behaviorToneLabel(')
for marker in ('SparkApiDiagnostics.start()', 'SparkApiDiagnostics.stopSnapshot()', 'ACTION_CREATE_DOCUMENT', 'Time to first text',
               'No keys, message text or files.', 'nothing is sent automatically'):
    assert marker in logs, marker
assert 'ApiClient.' not in logs and 'startActivityForResult' in logs
print('PASS native Settings source routes: one accessible checked switch, preserved controls, measured tabs/scrolls, live preview and opt-in private export')
