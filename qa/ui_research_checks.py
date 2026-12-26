#!/usr/bin/env python3
"""Read-only UI contract regression for optional, one-shot search/Deep Research."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
src=(root/"app/src/main/java/dev/lumen/chat/MainActivity.kt").read_text()
compact=re.sub(r"\s+","",src)
assert "privatevarresearchModeNext=ResearchMode.OFF" in compact
assert 'putString("researchMode' not in compact and 'putBoolean("research' not in compact
assert "if(active?.id!=thread.id||active?.projectId!=thread.projectId){pendingAgentAlarm=null;alarmNotice=nullpendingAgentTerminal=null;terminalMascotView=null;pendingAgentSendAck=nullresearchModeNext=ResearchMode.OFF" in compact
assert "if(consumeDraft)researchModeNextelseResearchMode.OFF" in compact
toggle=src.split("private fun toggleResearchMode(",1)[1].split("private fun openComposerTools(",1)[0]
assert "researchModeNext=if(researchModeNext==mode)ResearchMode.OFFelsemode" in compact
assert "toggleResearchMode(ResearchMode.WEB)" in src and "toggleResearchMode(ResearchMode.DEEP)" in src
assert "dialog()" not in toggle and "GenerationCoordinator.start" not in toggle
assert "Включён на один запрос" in src and "settings.webSearchProvider.label" in src and "без истории, памяти и файлов" in src
assert "WebSearchProvider.PARALLEL,WebSearchProvider.TAVILY" in compact and "settings.copy(webSearchProvider=choice)" in compact
assert 'setNeutralButton("Сервис")' not in src and 'Сервис интернет-поиска' in src
assert src.count("chooseSearchProvider()")==2 and 'chooseResearchMode' not in src
assert "два вызова модели" in src and "платного резервного поиска нет" in src.lower()
assert "latest.text.codePointCount(0,latest.text.length)>1000" in compact
assert "researchMode=selectedMode,researchEfforts=researchEfforts" in compact
assert "it.source==ReasoningSource.DECLARED||it.source==ReasoningSource.PROFILE" in compact
assert "if(selectedMode!=ResearchMode.OFF){GenerationCoordinator.snapshot(c.id)?.id?.let{researchJobs[c.id]=it}researchModeNext=ResearchMode.OFFrenderResearchMode()}" in compact
assert "valfinishedResearch=researchJobs[id]==snapshot.id&&!snapshot.busy" in compact
assert "if(finishedResearch)researchJobs.remove(id)" in compact
assert "Для повторного поиска включи режим заново" in src
assert "snapshot.researchPlan" in src and "snapshot.researchStatus" in src and "snapshot.searching" in src
assert "renderTransient(job)" in src and "generationText(snapshot)" in src
assert "validatedWebSources(msg.webSources)" in src
assert "setOnClickListener{openWebSource(source)}" in compact
assert "valchecked=validatedWebSources(listOf(source)).firstOrNull()?:return" in compact
assert 'if(!uri.scheme.equals("https",ignoreCase=true)||uri.host.isNullOrBlank())return' in compact
assert "Intent(Intent.ACTION_VIEW,uri).addCategory(Intent.CATEGORY_BROWSABLE)" in compact
assert "chat.draft.isBlank()&&chat.draftAttachments.isEmpty()" in compact
assert "addResearchPlan(parent,msg.researchPlan)" in compact and "addResearchPlan(story,unsaved.researchPlan)" in compact
plan_ui=src.split("private fun addResearchPlan(",1)[1].split("private fun showWebSources(",1)[0]
assert 'label(plan,' in plan_ui and 'setTextIsSelectable(true)' in plan_ui and 'visibility=View.GONE' in plan_ui
assert "addMarkdown" not in plan_ui and "WebView" not in plan_ui
assert "s.contextTokens.coerceIn(ContextBuilder.MIN_BUDGET,ContextBuilder.MAX_BUDGET)" in compact
assert "(it-1024L).coerceIn(0L,ContextBuilder.MAX_BUDGET.toLong())" in compact
assert 'Лимит модели неизвестен' in src and 'Это потолок приложения, а не гарантия API' in src
assert "if(!directTool&&effectiveBudget<ContextBuilder.MIN_BUDGET)" in compact and "contextTokens=effectiveBudget" in compact
print("PASS: optional one-shot research mode OFF by default, explicit selected-provider/privacy/token disclosure; no implicit search on retry")
print("PASS: plan/progress observed, accepted start consumes one-shot mode and search failure preserves unsent draft")
print("PASS: source display revalidation and explicit HTTPS-only action")
print("PASS: actual Deep Research plan retained as collapsed plain text, never executable")
print("PASS: 1M configured context ceiling preserves known model reserve and warns if unknown")
