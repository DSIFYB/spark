#!/usr/bin/env python3
"""Read-only production service wiring audit; not live Android or provider execution."""
from pathlib import Path
src=Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat"
g=(src/"GenerationService.kt").read_text()
w=(src/"WorkService.kt").read_text()
a=(src/"WorkActivity.kt").read_text()
d=(src/"Data.kt").read_text()
r=(src/"WorkspaceRepository.kt").read_text()
assert "WebSearchClient.search(query,limit,api,job.request.settings.webSearchProvider)" in g
assert "search=WebSearchClient::search" not in g
assert "WebSearchClient.search(query,limit,api,task.webSearchProvider)" in w
assert "if(safePublicSearchText(query,240,key)!=query)" in w
assert "validateSearchQuery={query->safePublicSearchText(query,240,key)==query}" in w
assert "webSearchProvider=frozen.webSearchProvider" in a
assert "putExtra(EXTRA_WEB_SEARCH_PROVIDER,options.webSearchProvider.id)" in a
assert "settings=settings.copy(webSearchProvider=it)" in a
scope=a.index('intent.getStringExtra(EXTRA_SCOPE_BASE)!=options.baseUrl.trimEnd')
capture=a.index('intent.getStringExtra(EXTRA_WEB_SEARCH_PROVIDER)')
assert scope<capture
assert "settings=settings.copy(reasoning=it)" in a

assert 'put("webSearchProvider", value.webSearchProvider.id)' in d
assert 'put("webSearchProvider", task.webSearchProvider.id)' in r
assert "WebSearchProvider.fromId(o.opt" in d and "WebSearchProvider.fromId(o.opt" in r
print("PASS production Chat/Agent and Work service search use immutable captured provider, Work submit freezes it, private settings store only stable public ID")
