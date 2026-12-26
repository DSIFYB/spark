#!/usr/bin/env python3
"""Independent 2.6.1+ screenshot-oriented source call-chain audit.
No claim of native Android layout/selection/keyboard rendering."""
from pathlib import Path
import re, hashlib, xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]
code=root/'app/src/main/java/dev/lumen/chat'
read=lambda n:(code/f'{n}.kt').read_text()
m,w,n,d,ty,r=map(read,['MainActivity','WorkActivity','SparkCompactNavigation','SparkComposerDock','SparkTypography','WorkAnswerRenderer'])
def region(s,start,end):
 return s[s.index(start):s.index(end,s.index(start)+len(start))]
def squeezed(s):return re.sub(r'\s+','',s)
def contains(s,*needles):
 ss=squeezed(s)
 for x in needles: assert squeezed(x) in ss,x

# Exactly one real three-way tab binding. The legacy overload may exist, not be mounted.
nav=region(n,'private fun navigationBar(','private class Destination(')
contains(nav,'ChatChromeSizing.stackNavigation(available,cells.size,','cells.forEach{it.reflow(stacked)}','destination(SparkLocale.t(c,"Чат","Chat")','if(onWork!=null)destination(','destination(SparkLocale.t(c,"Агент","Agent")','bar.addView(cell,LinearLayout.LayoutParams(0,-2,1f))')
assert 'canvas.drawRoundRect' not in nav,'enclosing capsule returned'
selected=region(n,'private class Destination(','/** Legacy source compatibility while existing call sites migrate. */')
contains(selected,'minimumHeight=dp(context,SparkDesignTokens.Shape.TAP_DP)','canvas.drawRoundRect','info.isSelected=current')
assert 'SparkCompactNavigation.modeSwitch(' not in m+w
for src in (m,w): contains(src,'SparkCompactNavigation.headerBar(','SparkCompactNavigation.bottomBar(','SparkCompactNavigation.hideWhileKeyboard(')
contains(m,'label(title,if(back)20f else 18f,face=if(back)headingFace() else SparkTypography.ui(this,650))')
contains(w,'label(title,18f,colors.ink,SparkTypography.ui(this,650))')
contains(m,'onChat={openOrdinaryChats(forceChat=true)}','onWork=','onAgent={openAgent()}','WorkDestination.CHAT->openOrdinaryChats(forceChat=true)','WorkDestination.AGENT->openAgent()')
contains(w,'onChat={leaveWork()}','onWork={}','onAgent={leaveWork(true)}','rememberPosition()','queueDraftSave(true)','rememberedScroll[routeKey()]')
contains(m,'rememberChatViewport()','Event.Snapshot(SparkNavigation.Route(navigationModeChat,chat.id)','restoreReadAnchor(scrolling,chat.id,savedAnchor)','snapshot.selectionStart,snapshot.selectionEnd')
assert m.index('pane.addView(projectRow,ww())')<m.index('pane.addView(searchRow,ww())')
contains(m,'DrawerSwipe.candidate(side,startX,width,','DrawerSwipe.Action.CLOSE_FILES->if(drawer!=null&&filesDrawer)closeDrawer()','DrawerSwipe.Action.CLOSE_START->if(drawer!=null&&!filesDrawer)closeDrawer()')
viewport=read('SparkConversationViewport')
contains(m,'conversationViewport.restoreReadAnchor(view,chatId,anchor)','conversationViewport.scrollEnd(smooth,automatic)','conversationViewport.clear()')
contains(region(viewport,'private fun afterThreadLayout(','fun restoreReadAnchor('),'OnPreDrawListener','view.isLaidOut','child.isLaidOut','removeOnPreDrawListener','onViewDetachedFromWindow')
contains(region(viewport,'fun restoreReadAnchor(','fun scrollEnd('),'queuedReadRestore!==request','touchEpoch==request.touchEpoch','child?.let{it.top+anchor.offsetPx}')

chat=region(m,'private fun renderComposer(','private fun refreshEffortChip(')
worknew=region(w,'private fun renderCompose(','private fun openWorkComposerTools(')
workdetail=region(w,'private fun renderDetail(task:WorkTask)','detailFolderControl?.visibility')
workactions=region(w,'private fun updateDetailComposer(','private fun pendingPrefs(')
assert chat.count('EditText(this)')==1
contains(chat,'SparkComposerDock(this,field,attach,researchControl,sendControl)','input=field','setText(chat.draft)','openComposerTools(this)','toggleResearchMode(ResearchMode.WEB)','if(runningHere())stopGeneration() else if(!inFlight())sendDraft()','remember(it.copy(draft=text))')
contains(worknew,'SparkComposerDock(','SparkComposerDock.prepareEditor','queueDraftSave()','submit()','previewText(','filterNot{it.id==file.id}')
contains(workdetail,'SparkComposerDock(','SparkComposerDock.prepareEditor','changeAddition(task.id,it)')
contains(workactions,'WorkCoordinator.cancel(task.id)','stageAddendum(task,text)','sendFollowup(task)')
measure=region(d,'override fun onMeasure(','override fun onLayout(')
assert all(x not in measure for x in ('removeView(','hasFocus()','editor.text')), 'measurement must not depend on editor focus/text or replace it'
contains(measure,'ChatChromeSizing.composerLayout','MeasureSpec.EXACTLY')
contains(d,'layoutDirection==LAYOUT_DIRECTION_RTL')
contains(n,'ChatChromeSizing.legacyImeVisible','WindowInsets.Type.ime()','removeOnGlobalLayoutListener')
contains(m,'SparkTypography.applyAnswerRhythm(this)','SparkTypography.book(this)')
contains(r,'SparkTypography.applyAnswerRhythm(this)','setTextIsSelectable(true)')
contains(w,'ChatMessagePresentation.answerStyle(prefs.getString("answer_font",AnswerSizePreview.DEFAULT_STYLE))=="book"')
contains(ty,'view.paint.isFakeBoldText=false','view.paint.fontSpacing','view.setLineSpacing(extra,1f)','SparkDesignTokens.Type.READING_FONT,350')
print('PASS source: light chrome without duplicate switch/outer capsule, actual three tabs, stable native editor+IME, shared measured prose rhythm, project before search')

cit=read('SparkCitationText')
md=region(m,'private fun addMarkdown(','private fun addInlineWidget(')
contains(md,'CitationPresentation.prose','projectUnknown=!sourceOnly','citationBindings[link.id]?:continue','CitationChipSpan','CitationLinkSpan(source)','openWebSource(source)','styled.subSequence(first,end)')
contains(m,'val paragraph=if(hasLinks)CitationSelectableTextView(this)','setTextIsSelectable(true)','enableQuoteSelection(this)','projectUnknown=!sourceOnly).text')
contains(region(m,'private fun openWebSource(','private fun addCodeBlock('),'validatedWebSources(listOf(source)).firstOrNull() ?: return','uri.scheme.equals("https"','Intent.ACTION_VIEW,uri')
contains(cit,'super.onTouchEvent(event)','ViewConfiguration.getLongPressTimeout()','link===linkAt(event)','CitationLinkSpan','ReplacementSpan')
assert 'LinkMovementMethod.getInstance' not in cit
print('PASS source: clickable compact trusted range → exact validated source, native selection/drag retained, neutral unknown tokens')

clock=region(w,'private fun updateWorkClock(','private fun localWorkStage(')
contains(clock,'WorkCoordinator.liveProgress(id)','projectWorkClock(','if(text.isBlank())View.GONE else View.VISIBLE')
contains(m,'WorkHistoryState.QUESTION','WorkHistoryState.PAUSED','WorkHistoryState.FAILED')
contains(read('WorkspaceRepository'),'presentationState:WorkHistoryState','fun from(task:WorkTask)','task.openQuestion!=null')
contains(read('WorkRunner'),'if(payload&&(phase==WorkLivePhase.WAITING||phase==WorkLivePhase.RECEIVING))','CodingToolProtocol.boundedTerminalData','backend.codingResultAllowed(rawResult)','remaining_model_calls_this_run')
print('PASS source: actual monotonic Work clock and differentiated history status, bounded verified terminal receipt')

ns='{http://schemas.android.com/apk/res/android}'
manifest=ET.parse(root/'app/src/main/AndroidManifest.xml').getroot()
assert manifest.get('package')=='dev.lumen.chat.preview' and manifest.get(ns+'versionCode')=='45' and manifest.get(ns+'versionName')=='2.6.1-beta'
# The audit does not add phone/app permissions. Keep the approved baseline
# capabilities exact; no silent contacts/storage/location/API permission.
permissions={el.get(ns+'name') for el in manifest.findall('uses-permission')}
assert permissions=={'android.permission.INTERNET','android.permission.SCHEDULE_EXACT_ALARM','android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED','android.permission.VIBRATE','android.permission.FOREGROUND_SERVICE','android.permission.FOREGROUND_SERVICE_DATA_SYNC','android.permission.POST_NOTIFICATIONS','android.permission.RECEIVE_BOOT_COMPLETED','android.permission.WAKE_LOCK'},permissions
assert manifest.find('application').get(ns+'icon')=='@drawable/lumen_icon'
for resource in ['lumen_icon','spark_mascot','spark_mascot_dark','spark_launcher_foreground']:
 vector=ET.parse(root/f'app/src/main/res/drawable/{resource}.xml').getroot()
 paths=[x for x in vector.iter('path') if x.attrib.get(ns+'fillType')=='evenOdd']
 assert len(paths)==1,resource
 assert hashlib.sha256(paths[0].attrib[ns+'pathData'].encode()).hexdigest()=='6ca3a015543c781b2886022bf0e1c5265ffed9a1653d60f3eeba84be66fe1173',resource
adaptive=ET.parse(root/'app/src/main/res/drawable-v26/lumen_icon.xml').getroot()
assert adaptive.tag=='adaptive-icon' and adaptive.find('foreground').get(ns+'drawable')=='@drawable/spark_launcher_foreground'
assert adaptive.find('background').get(ns+'drawable')=='@color/spark_launcher_background'
contains(read('SparkTimerReceiptCard'),'SparkTimers.status(context,receipt)','SparkSignalDigits','SparkTimerCardPresentation.dial(true,receipt.startedElapsed,receipt.deadlineElapsed,now,animate)')
contains(read('AgentLocalActions'),'AgentWeatherStore.claimScheduleTurn(context,latest.id)','AgentWeatherStore.enableIfCurrent(context,existing')
contains(read('SparkAlarms'),'AlarmTurnJournal.claim(it,requestId)','AlarmTurnJournal.finish(it,requestId,result.success,result.alarmReceipt)')
print('PASS source: approved mascot/launcher identity remains; live timer full-receipt validation and durable local-action fences')
