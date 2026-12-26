#!/usr/bin/env python3
"""Source seam checks: fixtures inject sockets; Android service binds actual provider/model.
No live provider or device network is implied."""
from pathlib import Path
import re
src=Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat"
def read(name): return (src/(name+".kt")).read_text()
def compact(s): return re.sub(r"\s+","",s)
generation=compact(read("GenerationService"));work=compact(read("WorkService"))
assert "WebSearchClient.search(query,limit,api,job.request.settings.webSearchProvider)" in generation
assert "WebSearchClient.search(query,limit,api,task.webSearchProvider)" in work
assert "if(safePublicSearchText(query,240,key)!=query)throwWorkFailure(" in work
assert "validateSearchQuery={query->safePublicSearchText(query,240,key)==query}" in work
assert "planInfo=" in generation and "ApiClient.streamWithInfo(" in generation
g=read("GenerationState");r=read("DeepResearch");mcp=read("WebSearch")
assert "backend.search(query,20,job.call)" not in g
assert "backend.planInfo(" in g
assert "ModelSearchPlan.messages(question,maxQueries)" in r
assert "plan=listOfNotNull(query(rawQuestion)" not in compact(r)
assert "outputTruncated" in r or "outputTruncated" in g
assert 'put("search_queries",JSONArray().put(query))' in compact(mcp)
assert 'put("objective","Find relevant public sources about: $query")' in mcp
assert "instanceFollowRedirects=false" in compact(mcp)
assert 'setRequestProperty("Authorization"' not in compact(mcp)
repo=read("WorkspaceRepository");runner=read("WorkRunner")
assert "sourceAddendumId" in repo and "searchPlan" in repo
assert runner.index("backend.validateSearchQuery(it.query)") < runner.index("searchPlan=prepared.searchPlan")
assert runner.index("backend.validateSearchQuery(plan.query)") < runner.index("searchPlan=generated")
assert "backend.validateSearchQuery(query)" in runner
print("PASS Android service binds actual frozen selected provider/model, usage metadata, strict validated model-authored query and no raw forwarding or transport auto-switch")
