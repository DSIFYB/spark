#!/usr/bin/env python3
"""Static guard of Arena's privacy, explicit multi-request action and catalog selection."""
from pathlib import Path
import xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/dev/lumen/chat'
a=(src/'ArenaActivity.kt').read_text()
r=(src/'ArenaRunner.kt').read_text()
assert 'ApiClient.listModels(cfg, call)' in a
assert 'store.apiKeyFor(settings.baseUrl)' in a
assert 'selected.retainAll(ids)' in a and 'catalog.any { it.id == id }' in a
assert 'ids.size !in 2..3' in a and 'modelIds.distinct().size == modelIds.size' in r
assert 'setPositiveButton("Сравнить")' in a and 'потенциально платных вызовах' in a
assert 'val messages = listOf(RequestMessage("user", prompt))' in r
assert 'reasoningEffort = null, temperature = null' in r
assert 'Executors.newFixedThreadPool(modelIds.size)' in r and 'calls.values.forEach(ApiCall::cancel)' in r
assert 'check(started.compareAndSet(false, true))' in r
assert 'batch?.cancel()' in a and 'catalogWorker.shutdownNow()' in a
assert all(v in a for v in ('u?.inputTokens','u?.outputTokens','u?.cachedTokens','API не сообщил usage'))
for forbidden in ['store.listChats(', 'store.getChat(', 'store.memory(', 'store.saveChat(', 'ChatCapabilities.prepare(', 'ContextBuilder.build(', 'ApiImage(']:
    assert forbidden not in a+r, forbidden
assert 'for (model in modelIds)' in r and r.count('usage = transport(')==1
assert 'ArenaComparisonLease.tryAcquire()' in a and 'GenerationCoordinator.activeCount() > 0' in a
assert 'remaining.decrementAndGet() == 0' in a and 'owner.compareAndSet(token, null)' in r
assert 'ArenaComparisonLease.release' not in a.split('override fun onDestroy()',1)[1]
assert 'modelIds.drop(submitted)' in r
manifest=ET.parse(root/'app/src/main/AndroidManifest.xml').getroot()
A='{http://schemas.android.com/apk/res/android}'
node=manifest.find(".//activity[@"+A+"name='dev.lumen.chat.ArenaActivity']")
# Manifest integration is owned by root; check once entry is present.
if node is not None:
    assert node.get(A+'exported')=='false'
    assert node.find('intent-filter') is None
print('PASS Arena catalog + explicit billing + private same prompt + no context + usage + cancellation')
print('Manifest integration ' + ('PASS' if node is not None else 'pending root integration'))
# Geometry changes must not destroy ongoing paid comparison or its displayed results.
config=a.split('override fun onConfigurationChanged(',1)[1].split('private fun sizeChooser(',1)[0]
assert 'super.onConfigurationChanged(newConfig)' in config and 'sizeChooser' in config
assert all(x not in config for x in ('cancel(', 'startRound(', 'loadCatalog(', 'batch =', 'results.clear()', 'config ='))
handled=set(node.get(A+'configChanges','').split('|'))
assert {'orientation','screenSize','keyboardHidden','smallestScreenSize','screenLayout'} <= handled
assert 'uiMode' not in handled # unavoidable recreation still honestly cancels; no silent resume
saved=a.split('override fun onSaveInstanceState(',1)[1].split('override fun onConfigurationChanged',1)[0]
assert 'arena_prompt' in saved and 'arena_selected_models' in saved and 'arena_selection_initialized' in saved
assert all(x not in saved for x in ('putParcelable','apiKey','results','batch','config'))
assert 'selected.addAll(ArenaUiState.restoreSelection(savedInstanceState?.getStringArrayList("arena_selected_models")))' in a
assert 'selected.retainAll(ids)' in a and 'config = null; catalog = emptyList(); selected.clear()' in a
assert 'batch?.cancel(); batch = null' in a.split('override fun onDestroy()',1)[1]
assert 'panel.addView(sc, LinearLayout.LayoutParams(-1, 0, 1f))' in a
assert 'sizeChooser(dialog)' in a and 'conf.screenWidthDp' in a and 'conf.screenHeightDp' in a
assert 'coerceAtLeast(dp(280))' not in a and 'dp(290)' not in a
print('PASS Arena geometry-only config changes retain actual comparison and results; bounded selection restored, revalidated catalog, actual exit cancels; adaptive model chooser')
