#!/usr/bin/env python3
"""Read-only wiring checks for explicit native Settings controls."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/dev/lumen/chat'
raw_m=(src/'MainActivity.kt').read_text()
raw_c=(src/'SparkSettingsControls.kt').read_text()
def russian_literals(s):
    literal=r'"(?:\\.|[^"\\])*"'
    return re.sub(r'(?:tr\(|SparkLocale\.t\(activity,)('+literal+r'),'+literal+r'\)',r'\1',s)
m=russian_literals(raw_m)
c=russian_literals(raw_c)
a=(src/'AnswerSizePreview.kt').read_text()
alarms=(src/'SparkAlarmActivity.kt').read_text()
accent=(src/'SparkAccent.kt').read_text()
nav=(src/'SparkCompactNavigation.kt').read_text()
assert 'SparkLocale.current(this)' in raw_m and 'SparkLocale.save(this,values[i])' in raw_m
assert 'tr("Язык интерфейса","Interface language")' in raw_m
assert 'tr("Память профиля","Profile memory")' in raw_m and 'ProfileMemoryActivity.intent' in raw_m
assert raw_c.count('SparkLocale.t(activity,')>=40
def compact(s):return re.sub(r'\s+','',s)
x=compact(m)
assert 'SparkSettingsControls.showTemperature(activity=this,current=before.temperature' in x
assert 'onSave={temp->' in x and 'changeSettings(settings.copy(temperature=temp))' in x
assert 'inputDialog("Температура"' not in m
assert 'SparkSettingsControls.showContextBudget(activity=this,current=before.contextTokens,modelLimit=modelBudget(before)' in x
assert 'inputDialog("Бюджет контекста"' not in m
assert 'Лимит модели неизвестен' in m and 'Это потолок приложения, а не гарантия API' in m
assert 'if(n>settings.contextTokens&&modelBudget(settings)==null)' in x
assert 'setPositiveButton("Установить"){_,_->saveBudget()}' in x
assert 'SparkSettingsControls.showReasoning(activity=this,current=chosen,choices=rows' in x
reason=m.split('private fun chooseEffort(quick:Boolean=false){',1)[1].split('private fun renderFiles()',1)[0]
assert 'effortChoices(s,experiment)' in reason and 'ReasoningSource.DECLARED' in reason and 'ReasoningSource.PROFILE' in reason and 'ReasoningSource.EXPERIMENTAL' in reason
quick,detail=reason.split('fun present(experiment:Boolean,selection:String)',1)
assert detail.index('onSave={value->')<detail.index('putBoolean(prefScope("experimental-effort:"')
assert 'getPreferences' not in detail.split('val experimentAction:',1)[1].split('onSave={value->',1)[0]
assert 'chooseEffort(quick=true)' in x and 'if(quick){presentQuick(activeExperiment);return}' in compact(quick)
assert 'SparkSettingsControls.showQuickReasoning' in quick and 'onSelect={value->' in quick
assert 'effortChoices(settings,experiment).firstOrNull{it.id==value}' in compact(quick)
assert 'activeExperiment||chosen.source==ReasoningSource.EXPERIMENTAL' in compact(quick)
picker=c.split('fun showQuickReasoning(',1)[1].split('fun showReasoning(',1)[0]
assert 'QuickReasoningPolicy.requiresWarning(choice,selected)' in picker and 'onSelect(choice.id)' in picker
assert 'setPositiveButton("Использовать")' in picker and 'setPositiveButton(' not in quick
assert 'val ordered=QuickReasoningPolicy.ranked(options)' in picker
assert 'val separate=options.filter{choice->ordered.none{it.id==choice.id}}' in picker
assert 'val bar=s.reasoningSlider(ordered.lastIndex,original,"Уровень рассуждений")' in picker
assert 'if(!dragging)choose(choice)' in picker and 'MotionEvent.ACTION_CANCEL' in picker
assert 'QuickReasoningPolicy.at(ordered,it.progress)' in picker
assert 'setLayerHeight(i,dp(3))' in c and 'setSize(dp(16),dp(16))' in c
assert 'bar.setOnClickListener{QuickReasoningPolicy.at(ordered,bar.progress)?.let(::choose)}' in picker
assert 'setting(aesthetics,"accent","Цветакцента",accent.localizedLabel(this))' in x
assert 'SparkAccent.save(this,value)' in m and 'monochrome.copy(accent=SparkAccent.color' in m
colorPreview=c.split('fun showAccent(',1)[1].split('fun showAnswerSize(',1)[0]
assert 'selected=value;update()' in colorPreview and 's.footer{if(selected!=current)onSave(selected)}' in colorPreview
assert 'SparkAccent.save' not in colorPreview and 'getSharedPreferences' not in colorPreview
assert 'context.applicationContext.getSharedPreferences(PREFS,Context.MODE_PRIVATE)' in accent
assert 'p.edit()' not in accent and 'prefs(context).edit().putString(KEY,value).commit()' in accent
assert 'if(current()==value)true else write(value.id)' in accent
assert 'SparkVisualStyle.palette(c,darkMode)' in nav and 'caption,icon,p.selection,p.highlight' in nav
assert 'setEffort(value)' in reason and 'effortChoices(settings,experiment).any{it.id==value}' in compact(reason)
assert 'Если сервис его отклонит, приложение не повторит запрос с другим значением.' in reason
assert 'AnswerSizePreview.show' in m
assert 'minimumHeight=dp(SettingsLayout.ROW_DP)' in x
assert 'decorative(kind).apply{visualScale=.98f},lp(dp(SettingsLayout.ICON_SLOT_DP),dp(SettingsLayout.ICON_SLOT_DP))' in x
assert 'header(root,"Настройки",back=true' in x and 'header(root,"APIиключ",back=true' in x
assert 'dp(55*choices.size)' not in x
assert 'SettingsLayout.heightCap(resources.displayMetrics.heightPixels)' in x and 'SettingsLayout.width(resources.displayMetrics.widthPixels' in x
assert 'sheet.addView(outer,lp(-1,0,1f))' in x and 'sheet.addView(buttons,ww())' in x
assert 'manualPanel.visibility=if(draft.auto)View.GONEelseView.VISIBLE' in compact(c)
assert 'SettingsLayout.TAP_DP' in c and 'View.MeasureSpec.AT_MOST' in c and 'footerRow?.let{frame.addView(it,ww())}' in compact(c)
assert 'MIN_SP = 16' in a and 'MAX_SP = 21' in a and 'SparkSettingsControls.showAnswerSize' in a
assert 'sample.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,size.toFloat())' in c
assert 's.footer{if(size!=current)onSave(size)}' in c
assert 'Поиск и Deep Research обычно используют два вызова модели: план и ответ. Платного резервного поиска нет.' in m
assert 'fun chooseModel()' in m and 'if(page=="settings")' in m
assert 'shell.addView(button(tr("Остановить звонок","Stop ringing"),true)' in compact(alarms).replace('Остановитьзвонок','Остановить звонок').replace('Stopringing','Stop ringing') and 'SparkAlarms.stopPlayback(this)' in alarms
assert 'past.forEach(::record)' in alarms and 'expandedPast' in alarms and 'SparkAlarms.disable(this,r.id)' in alarms
assert 'getPreferences' not in c and 'changeSettings' not in c and 'ApiClient' not in c
assert 'draft.setAuto(checked)' in c and 'draft.move(p)' in c
assert 'SettingsControlScale.parseBudget' in c and 'SettingsControlScale.budgetLimit' in c
assert 'SettingsSelectionMark' in c and 'INDICATOR_DP=32' in c and 'available.any' in c
assert 's.footer' in c
assert 'setting(model,"temperature","Температура"' in m and 'enabled=supportsTemperature' in x
assert 'if(enabled)option.setOnClickListener' in x
assert 'else if(page=="settings"&&jobsChanged)refreshSettingsGenerationNotice()' in m
notice=m.split('private fun refreshSettingsGenerationNotice()',1)[1].split('private fun screenBody(',1)[0]
assert 'settingsGenerationNotice?.visibility=' in notice and 'openSettings(' not in notice
for body in (c.split('fun showTemperature(',1)[1].split('fun showContextBudget(',1)[0],
             c.split('fun showContextBudget(',1)[1].split('fun showReasoning(',1)[0]):
    assert 'override fun onStopTrackingTouch(view:SeekBar?)=Unit' in body
print('PASS: compact adaptive native settings sheets and fixed actions, slider preservation, aligned rows, live shared answer preview, truthful search disclosure and alarm controls')
