#!/usr/bin/env python3
"""Source integration gates for exact local Agent turns and durable schedule state."""
from pathlib import Path
import re
p=Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat"
m=(p/"MainActivity.kt").read_text();g=(p/"GenerationState.kt").read_text()
i=(p/"DirectToolIntent.kt").read_text();s=(p/"GenerationService.kt").read_text()
a=(p/"AgentLocalActions.kt").read_text();w=(p/"AgentWeather.kt").read_text();q=(p/"AgentWeatherJobService.kt").read_text()
def c(x):return re.sub(r"\s+","",x)
def span(x,b,e):return x.split(b,1)[1].split(e,1)[0]
resolve=span(i,"fun resolve(thread:ChatThread,messages:List<ChatMessage>,consumeDraft:Boolean)","return parse(latest.text)")
assert "!consumeDraft||!isPermanentAgent(thread)" in c(resolve)
assert 'it.role=="user"&&it.attachments.isEmpty()&&it.text==thread.draft.trim()' in c(resolve)
assert "messages.dropLast(1)!=thread.messages" in c(resolve)
block=span(g,"val agentAction=AgentActionIntent.resolve","val direct=if(")
assert block.index("backend.save(userChat)")<block.index("backend.agentAction(")<block.index("collected.append(localText)")
assert "req.researchMode!=ResearchMode.OFF" in block
guard=span(g,"if(!validMessages)","// Preserve only the validated current-chat draft")
assert "if(!req.consumeDraft&&isPermanentAgent(req.thread)" in c(guard)
assert "AgentActionIntent.parse(current.text)!=null" in c(guard)
assert not any(x in block for x in ("backend.stream","backend.search","backend.committed"))
assert "AgentLocalActions.execute(app,store,request,command,call,progress)" in s
assert "require(expected==command&&store.getAgentProfile()?.chatId==request.thread.id&&request.researchMode==ResearchMode.OFF)" in c(a)
assert "store.saveAgentMemoryFor(endpoint,snapshot,next)" in c(a) and "store.agentMemoryFor(endpoint)" in a
assert "AgentWeather.searchUrl(name,20)" in a and "call::check,progress" in a
assert "AgentWeatherStore.enableIfCurrent(context,existing,city,h,m,request.messages.last().id)" in c(a)
assert "AgentWeatherStore.disableIfCurrent(context,expected)" in c(a)
assert "if(schedule(c)!=expected)returnfalse" in c(w)
assert "pending(c)" in w and "previouslyPending" in w
assert "finishIfCurrent(this,token)" in q and "enqueueCurrent(this,s)" in q
print("PASS: actual Agent-only explicit local commands, save-before-effect and truthful receipt, scoped memory CAS and exact schedule mutation, bounded weather-only transport")
drawer=span(m,"if(isAgentChat()){\n            val scroll=ScrollView(this)","val projectRow=")
assert all(x in drawer for x in ("store.agentMemoryFor(endpoint)","AgentWeatherStore.schedule(applicationContext)","SparkAlarms.records(applicationContext)","SparkAlarms.status","states.removeAllViews()","drawer!==overlay","settings.baseUrl!=endpoint"))
assert "isFillViewport=false" in drawer and "lp(-1,0,1f)" in c(drawer)
assert "routeActivity" not in drawer and "Калькулятор" not in drawer
assert "homeAgentMascot?.setReducedMotion(true)" in m and "setReducedMotion(reduced||homeAgentMascot!=null)" in c(m)
assert "(homeAgentMascot?:headerMascot)" in c(m)
assert "pendingAgentTerminal=pending.message.id.hashCode().toLong()" in c(m)
assert "Прогноз не назначен: Android не разрешает уведомления Spark." in m
assert "reloadScopedMemory(force=true)" in span(m,"observedTerminals[id]=snapshot.id\n            if(changed&&viewing","showGenerationNotes(snapshot)")
# Exact original B vector hash is verified separately in run_mascot_checks.sh.
print("PASS: Agent's drawer projects persisted local state, scoped refresh/management, one active mascot and verified completion, explicit Android permission path")
