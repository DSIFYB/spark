#!/usr/bin/env python3
"""Focused source guards for provider-specific UI/dispatch. Not Android UI tests."""
from pathlib import Path
root=Path(__file__).resolve().parents[1]/'app/src/main/java/dev/lumen/chat'
main=(root/'MainActivity.kt').read_text(); work=(root/'WorkActivity.kt').read_text(); service=(root/'WorkService.kt').read_text(); arena=(root/'ArenaActivity.kt').read_text()
def between(s,a,b):return s[s.index(a):s.index(b,s.index(a)+len(a))]
assert 'Провайдер ИИ' in main and 'chooseModelProvider()' in main
switch=between(main,'private fun selectModelProvider','private fun openConnection')
assert 'store.connectionSettingsFor(provider.baseUrl)' in switch and 'store.apiKeyFor(provider.baseUrl)' in switch
assert 'store.saveSettings(selected)' in switch and 'if(secret.isNotBlank())refreshModels(null)' in switch
assert 'connectionBusy=true' in switch and 'reloadScopedMemory(force=true)' in switch
check=between(main,'private fun checkConnection','private fun changeSettings')
assert 'ApiClient.listModels(ApiConfig(base,secret))' in check
assert 'store.saveApiKeyFor(base,secret)' in check and 'store.saveSettings(updated)' in check
assert check.index('store.saveApiKeyFor(base,secret)')<check.index('store.saveSettings(updated)')
assert 'recoverConnectionAfterSaveFailure()' in check
send=between(main,'private fun startCheck','private fun prepareAndSend')
assert 'providerSwitchBusy()' in send and 'val approvedKey=key' in send
assert "settings.baseUrl.trimEnd('/')!=target||key!=approvedKey||connectionBusy" in send
assert 'prepareAndSend(c,messages,title,consumeDraft)' in send
assert 'if(providerSwitchBusy())return' in between(main,'private fun openAdvancedWork','private fun renderBottomNavigation')
assert 'chatStore.apiKeyFor(endpoint)' in work and 'settings.baseUrl==endpoint' in work
assert 'ChatStore(app).apiKeyFor(task.baseUrl)' in service and 'val config=ApiConfig(task.baseUrl,key)' in service
assert 'verifyCatalogAndStart(cfg, ids, text)' in arena and 'store.apiKeyFor(settings.baseUrl)==cfg.apiKey' in arena
assert 'Provider: ${ModelProvider.display(cfg.baseUrl)}' in arena
print('PASS provider selector, scoped key, frozen Work endpoint, stale consent and Arena source guards; Android UI not exercised')
