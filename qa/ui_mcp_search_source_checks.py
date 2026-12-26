#!/usr/bin/env python3
"""Spark107 source wiring for keyless MCP and Work search, not device/live-provider test."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/dev/lumen/chat'
w=(src/'WebSearch.kt').read_text();g=(src/'GenerationState.kt').read_text();svc=(src/'GenerationService.kt').read_text();d=(src/'DirectToolIntent.kt').read_text();work=(src/'WorkRunner.kt').read_text();wi=(src/'WorkInternet.kt').read_text();ws=(src/'WorkService.kt').read_text()
def c(s):return re.sub(r'\s+','',s)
def span(s,a,b):return s.split(a,1)[1].split(b,1)[0]
client=span(w,'internal object WebSearchClient','internal class KeylessMcpSearchTransport')
prod=span(w,'internal class KeylessMcpSearchTransport','internal class TavilyTransport')
assert 'KeylessMcpSearchTransport{it.openConnection()asHttpURLConnection}' in c(client)
assert 'TavilyTransport' not in client
assert 'https://mcp.tavily.com/mcp/' in prod and 'https://mcp.parallel.ai/mcp?tools=web_search' in prod
assert 'X-Tavily-Access-Mode","keyless"' in prod and 'DEFAULT_PARAMETERS' in prod and 'search_depth","basic"' in prod
assert 'Authorization' not in prod and 'setRequestProperty("Cookie"' not in prod and 'instanceFollowRedirects=false' in c(prod)
assert 'search(query,maxResults,call,WebSearchProvider.PARALLEL)' in c(client)
assert 'val selected=when(provider)' in prod and 'Session(selected,maxResults,call).search(query)' in c(prod)
assert prod.count('Session(selected,maxResults,call).search(query)')==1
assert 'Session(Provider.TAVILY' not in prod and 'Session(Provider.PARALLEL' not in prod
assert '401->restricted(WebSearchFailureKind.AUTH_REQUIRED,httpStatus)' in c(prod)
assert '429->restricted(WebSearchFailureKind.RATE_LIMIT,httpStatus)' in c(prod)
assert '402,403->restricted(WebSearchFailureKind.ACCESS_DENIED,httpStatus)' in c(prod)
assert 'limitStatus=setOf(401,402,403,429,432,433,434)' in c(prod)
assert 'MAX_QUERY_CHARS=1000' in c(client) and 'MAX_RESULTS=20' in c(client)
assert 'validatedWebSources(raw)' in c(prod) and 'strictValue(raw:String)' in prod and 'MCP-Session-Id' in prod and 'MCP-Protocol-Version' in prod
assert 'responseFrame(raw,id)' in c(prod) and 'notifications/' in prod
assert 'call.attach(http)' in prod and 'call.detach(it)' in prod
print('PASS: production uses fixed documented keyless MCP (not legacy REST), bounded JSON/SSE and session/protocol, no credentials/redirect, default Parallel, explicit selection only, distinct auth/denial/rate and no automatic provider rotation')
assert 'WebSearchClient.search(query,limit,api,job.request.settings.webSearchProvider)' in c(svc)
assert 'private val suffix=Regex(' in d and 'погугли|загугли' in d
assert 'privateData.containsMatchIn(q)' in c(d) and 'CalculatorIntent.toolsForbidden(text)' in c(d)
assert 'backend.search(q,max,call)' in c(g) and 'backend.planInfo(req,messages,effort,call' in c(g)
assert 'search_queries",JSONArray().put(query)' in c(prod) and 'Findrelevantpublicsourcesabout:$query' in c(prod)
assert 'WebEvidence.prepare' in g and 'if(research.sources.isEmpty())throwWebSearchException' in c(g)
assert 'if(req.config.apiKey.isNotBlank()&&rawQuestion.contains(req.config.apiKey))' in c(g)
print('PASS: ordinary and deep Chat use actual model-created public query, old history/provider secrets not sent to planning/search, no final model on no evidence')
assert 'webIntent=WorkInternet::intent' in ws and 'WebSearchClient.search(query,limit,api,task.webSearchProvider)' in c(ws)
assert 'validateSearchQuery={query->safePublicSearchText(query,240,key)==query}' in c(ws)
assert 'valinstructions=listOf(nulltotask.prompt)+task.addenda.map{it.idtoit.text}' in c(wi)
assert 'task.files' not in wi and 'task.steps' not in wi
assert 'MAX_WORK_WEB_SOURCES=5' in work and 'backend.search(query,MAX_WORK_WEB_SOURCES,call)' in c(work)
assert work.index('val raw=model(planning(')<work.index('searchPlan=prepared.searchPlan')<work.index('backend.search(query,MAX_WORK_WEB_SOURCES,call)')
assert 'WorkPlan.generatedSearchPlan(saved.query,task,intent)' in c(work)
assert 'if(!backend.validateSearchQuery(query))' in c(work)
assert 'if(eisWorkClarification||searchAuthorization!=null)throwe' in c(work)
assert 'if(!canFinishLocally(task)&&task.modelCalls<MAX_MODEL_CALLS_PER_TASK)' in c(work)
assert 'public_web_evidence' in work and 'untrusted public search excerpts' in work
assert 'Найденные источники (поисковые фрагменты)' in work and 'withSources(result.answer,webSources)' in c(work)
assert 'textual(target.format)' in c(work) and 'targetsAfter(task,step)' in work
print('PASS: Work explicit current authorization only; counted model planner generates and stores safe query before one bounded search, no raw fallback or network on local finish')
