#!/usr/bin/env python3
"""Read-only direct tool, truthful action stages and native card/Agent UI bindings."""
from pathlib import Path
import re
p=Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat"
m=(p/"MainActivity.kt").read_text();g=(p/"GenerationState.kt").read_text();svc=(p/"GenerationService.kt").read_text()
wi=(p/"WeatherChatTool.kt").read_text();ri=(p/"RouteChatTool.kt").read_text();mascot=(p/"SparkMascotView.kt").read_text()
def compact(s): return re.sub(r"\s+","",s)
def span(s,a,b):return s.split(a,1)[1].split(b,1)[0]
start=span(m,"private fun startCheck(","private fun prepareAndSend(")
assert start.index("if(directToolRequest")<start.index("if(key.isBlank")
assert "latest.attachments.isEmpty()&&mode==ResearchMode.OFF&&(active?.let{AgentActionIntent.resolve(it,messages,consumeDraft)}!=null||DirectToolIntent.parse(messages)!=null||ChatArtifactIntent.resolve(messages)?.needsTopic==true)" in compact(m)
direct=span(g,"if(direct!=null)","stage=\"prepare\"")
assert "backend.tool(direct,job.call,::progress)" in compact(direct)
assert "backend.stream" not in direct and "backend.committed" not in direct and "backend.search" not in direct
assert "current!!.text.contains(key)" in direct and "backend.save(userChat)" in direct
assert "answer.failed" in direct and "validatedWeatherCard(answer.weatherCard)" in direct and "validatedRouteCard(answer.routeCard)" in direct
tool=span(svc,"tool={ intent,call,progress ->","GenerationRunner.run(")
assert "WeatherChatTool.lookup(" in tool and "NativeCalculator.evaluate(intent.expression)" in tool and "RouteChatTool.lookup(" in tool
assert "ApiClient.stream" not in tool and "AgentWeatherStore.city(app)" in tool
assert 'target.protocol=="https"' in wi and "geocoding-api.open-meteo.com" in wi and "api.open-meteo.com" in wi
assert 'target.host=="routing.openstreetmap.de"' in ri
assert "call.attach(c)" in wi+ri and "call.detach(c)" in wi+ri
assert "Authorization" not in wi+ri and "instanceFollowRedirects=false" in wi+ri
assert "search(q)" in wi or "search(query)" in wi
assert "search(cityName)" in ri
assert "ExplicitWebIntent.parse" in g and "CalculatorIntent.toolsForbidden" in g and "backend.search(q,max,call)" in compact(g) and "backend.planInfo(req,messages,effort,call" in compact(g)
print("PASS: native direct tools before provider credentials/history consent, off/no attachments, scoped city-only HTTPS, cancel handles, explicit web only")
assert "visibleGenerationProgress(raw:" in g and "visibleResearchStatus(raw:" in g
assert 'else "Формирую ответ"' in g and 'progress("Обдумываю")' in g
assert "info.reasoningObserved&&!reasoningAnnounced&&firstOutputMillis==null" in compact(g)
assert 'progress("Ответ сохранён")' not in g and 'progress("API принял запрос")' not in g
assert "generationProgress=ledger.progressEntries(job)" in compact(g)
assert "visibleGenerationProgress(snapshot.progress)" in m and "addGenerationProgress(parent,msg.generationProgress)" in compact(m)
assert "expandedProgressJobId" in m and "progressRows(details,events,false)" in compact(m)
assert "validatedWeatherCard(msg.weatherCard)" in compact(m) and "WeatherForecastCard.make(this,weather,darkMode,sans)" in compact(m)
assert "validatedRouteCard(msg.routeCard)" in compact(m) and "RouteChatCardView.make(this,route,darkMode,sans)" in compact(m)
print("PASS: progress tied to actual provider signal, tool/stream/file actions without technical chatter, saved timeline expandable, validated native weather/route card only")
agentDraw=span(m,"if(isAgentChat()){\n            val scroll=ScrollView(this)", "val projectRow=row()")
assert "agentMascot(SparkMascotView.State.IDLE)" in agentDraw and "Личный диалог" in agentDraw and "Мои заметки" in agentDraw
assert 'entry("Мои заметки"' in agentDraw and "store.agentMemoryFor(endpoint)" in agentDraw
assert 'heading("Расписание")' in agentDraw and 'entry("Ежедневный прогноз",weatherDetail' in agentDraw
assert "AgentWeatherStore.schedule(applicationContext)" in compact(agentDraw) and "SparkAlarms.records(applicationContext)" in compact(agentDraw)
assert "RouteActivity::class.java" not in agentDraw and "openAgentCalculator" not in agentDraw and "Погода и расписание" not in agentDraw
state=span(m,"private fun agentOperationalState(","private fun updateAgentMascot(")
assert "!isAgentChat()" in compact(state) and "snapshot?.busy!=true" in compact(state)
assert "snapshot.text.isNotBlank()||snapshot.searching||visibleGenerationProgress(snapshot.progress).isNotEmpty()" in compact(state)
assert "SparkMascotView.State.WORKINGelseSparkMascotView.State.PREPARING" in compact(state)
assert "SparkMascotView.State.READY" in state
assert "attached&&visible&&!reduced&&systemEnabled" in compact(mascot) and 'getIdentifier("spark_mascot","drawable"' in mascot
assert "WebView" not in mascot and "URL(" not in mascot
print("PASS: distinct native Agent permanent chat and actual preparing/working/ready state (not fake events), reduced motion; no standalone tool buttons, scheduled-weather management only")
