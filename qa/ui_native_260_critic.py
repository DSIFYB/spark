#!/usr/bin/env python3
"""Independent call-site gates. Source-only, not Android visual verification."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
code=root/'app/src/main/java/dev/lumen/chat'
read=lambda n:(code/f'{n}.kt').read_text()
m,w,n,d=map(read,['MainActivity','WorkActivity','SparkCompactNavigation','SparkComposerDock'])
def region(s,start,end):
 return s[s.index(start):s.index(end,s.index(start)+len(start))]
def squeezed(s): return re.sub(r'\s+','',s)
def contains(s,*needles):
 ss=squeezed(s)
 for needle in needles: assert squeezed(needle) in ss,needle

# Actual construction and callbacks, not merely a declared helper which might be unused.
nav=region(n,'fun bottomBar(','fun hideWhileKeyboard(')
assert nav.count('bar.addView(destination(')==3
contains(nav,'selected.coerceIn(0,2)','onChat','onWork','onAgent','dp(c,48)','LinearLayout.LayoutParams(0,-2,1f)','isSelected=isCurrent')
assert all(x in nav for x in ('SparkLocale.t(c,"Чат","Chat")','"Work"','SparkLocale.t(c,"Агент","Agent")'))
chatnav=region(m,'private fun renderBottomNavigation(','private fun agentMascot(')
worknav=region(w,'private fun bottomNav(','private fun readHistory(')
contains(chatnav,'SparkCompactNavigation.bottomBar(','if(isAgentChat())2 else 0','onChat={openOrdinaryChats(forceChat=true)}','onWork=','openWorkMode()','onAgent={openAgent()}','SparkCompactNavigation.hideWhileKeyboard(root,bar)')
contains(worknav,'SparkCompactNavigation.bottomBar(this,1,','onChat={leaveWork()}','onWork={}','onAgent={leaveWork(true)}','SparkCompactNavigation.hideWhileKeyboard(outer,bar)')
contains(m,'WorkDestination.CHAT->openOrdinaryChats(forceChat=true)','WorkDestination.AGENT->openAgent()')
assert 'SparkCompactNavigation.modeSwitch(' not in m+w, 'old upper mode selector is still used'
assert 'SparkCompactNavigation.headerBar(' in m and 'SparkCompactNavigation.headerBar(' in w
contains(m,'rememberChatViewport()','Event.Snapshot(SparkNavigation.Route(navigationModeChat,chat.id)','restoreReadAnchor(scrolling,chat.id,savedAnchor)','savedAnchor.followingEnd','snapshot.selectionStart,snapshot.selectionEnd')
contains(w,'rememberPosition()','queueDraftSave(true)','rememberedScroll[routeKey()]','retainedContent')

# Stable native editor and send/cancel ownership. Match call sites in both work UI paths.
chat=region(m,'private fun renderComposer(','private fun refreshEffortChip(')
worknew=region(w,'private fun renderCompose(','private fun openWorkComposerTools(')
workdetail=region(w,'private fun renderDetail(task:WorkTask)','detailFolderControl?.visibility')
workactions=region(w,'private fun updateDetailComposer(','private fun pendingPrefs(')
assert chat.count('EditText(this)')==1
contains(chat,'SparkComposerDock(this,field,attach,researchControl,sendControl)','input=field','setText(chat.draft)','openComposerTools(this)','toggleResearchMode(ResearchMode.WEB)','if(runningHere())stopGeneration() else if(!inFlight())sendDraft()','remember(it.copy(draft=text))')
contains(worknew,'SparkComposerDock(','SparkComposerDock.prepareEditor','queueDraftSave()','submit()','previewText(','filterNot{it.id==file.id}')
contains(workdetail,'SparkComposerDock(','SparkComposerDock.prepareEditor','changeAddition(task.id,it)')
contains(workactions,'WorkCoordinator.cancel(task.id)','stageAddendum(task,text)','sendFollowup(task)')
assert all(x not in d for x in ('removeView(','hasFocus()','editor.text')), 'dock measurement must not replace editor or depend on focus/text'
contains(d,'ChatChromeSizing.composerLayout','MeasureSpec.EXACTLY','layoutDirection==LAYOUT_DIRECTION_RTL')

history=m[m.index('private fun openHistoryPanel('):]
assert history.index('pane.addView(projectRow,ww())') < history.index('pane.addView(searchRow,ww())'), 'projects are mounted above search, except intentionally temporary'
contains(history,'setOnClickListener{openProjects()}')
print('PASS source: direct three-way tab binding, no mounted top switch, shared header/dock, distinct route snapshots, stable editor, actual send/stop and project/search order')

# Approved v3 identity silhouette is identical in launcher and both mascots.
import hashlib
import xml.etree.ElementTree as ET
ns='{http://schemas.android.com/apk/res/android}'
manifest=ET.parse(root/'app/src/main/AndroidManifest.xml').getroot()
assert manifest.get('package')=='dev.lumen.chat.preview' and manifest.get(ns+'versionCode')=='44' and manifest.get(ns+'versionName')=='2.6.0-beta'
assert manifest.find('application').get(ns+'icon')=='@drawable/lumen_icon'
for resource in ['lumen_icon','spark_mascot','spark_mascot_dark','spark_launcher_foreground']:
 vector=ET.parse(root/f'app/src/main/res/drawable/{resource}.xml').getroot()
 paths=[x for x in vector.iter('path') if x.attrib.get(ns+'fillType')=='evenOdd']
 assert len(paths)==1,resource
 assert hashlib.sha256(paths[0].attrib[ns+'pathData'].encode()).hexdigest()=='6ca3a015543c781b2886022bf0e1c5265ffed9a1653d60f3eeba84be66fe1173',resource
adaptive=ET.parse(root/'app/src/main/res/drawable-v26/lumen_icon.xml').getroot()
assert adaptive.tag=='adaptive-icon' and adaptive.find('foreground').get(ns+'drawable')=='@drawable/spark_launcher_foreground'
assert adaptive.find('background').get(ns+'drawable')=='@color/spark_launcher_background'
mascot,timer,weather=map(read,['SparkMascotView','SparkTimerReceiptCard','WeatherChatTool'])
contains(mascot,'resources.getIdentifier("spark_mascot"','resources.getIdentifier("spark_mascot_dark"','fun setReducedMotion(','fun playVerifiedTerminal(')
contains(m,'setReducedMotion(!motionOn()||!resumed)','playVerifiedTerminal(terminal.second)','SparkTimerReceiptCard(')
contains(timer,'SparkTimers.status(context,receipt.id)','SparkSignalDigits(context)','time.visibility=if(isRunning)VISIBLE else GONE','SparkTimerCardPresentation.fraction(remaining,receipt.durationMs)','it.visibility=if(isRunning)VISIBLE else GONE')
assert 'register(' not in timer and 'execute(' not in timer
historic=region(weather,'fun make(context:Context,card:WeatherChatCard','fun make(context:Context,forecast:WeatherForecast')
contains(historic,'current(card.location,card.temperatureC,card.condition,card.feelsLikeC)','card.precipitationMaxPercent','card.observedAt')
assert all(x not in historic for x in ('fetch(', 'geocode(', 'ApiClient'))
print('PASS source: launcher/mascot use exact approved silhouette; read-only timer/weather render actual receipts and stored data')
# The critic rejected inconsistent prose before freeze; verify actual two call sites.
typo=read('SparkTypography');work_renderer=read('WorkAnswerRenderer')
contains(m,'SparkTypography.applyAnswerRhythm(this)','ChatMessagePresentation.answerStyle(getPreferences(MODE_PRIVATE).getString("answer_font",AnswerSizePreview.DEFAULT_STYLE))')
contains(work_renderer,'SparkTypography.applyAnswerRhythm(this)','if(run.bold||line.heading>0)700 else 400')
contains(w,'ChatMessagePresentation.answerStyle(prefs.getString("answer_font",AnswerSizePreview.DEFAULT_STYLE))=="book"')
contains(typo,'setLineSpacing(extra,SparkDesignTokens.Type.ANSWER_LINE_MULTIPLIER)','isFakeBoldText=false')
print('PASS source: both Chat and Work prose reach same typography helper and normalize stored reading font')
