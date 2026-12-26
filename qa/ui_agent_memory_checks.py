#!/usr/bin/env python3
"""Static source integration gates; view behavior is not emulator/device coverage."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

root=Path(__file__).resolve().parents[1]
s=root/'app/src/main/java/dev/lumen/chat'
activity=(s/'AgentMemoryActivity.kt').read_text()
main=(s/'MainActivity.kt').read_text()
data=(s/'Data.kt').read_text()
generation=(s/'GenerationService.kt').read_text()
manifest=ET.parse(root/'app/src/main/AndroidManifest.xml').getroot()
n='{http://schemas.android.com/apk/res/android}'
node=next(x for x in manifest.findall('.//activity') if x.get(n+'name')=='dev.lumen.chat.AgentMemoryActivity')
assert node.get(n+'exported')=='false' and node.find('intent-filter') is None
assert {'orientation','screenSize','keyboardHidden','smallestScreenSize','screenLayout'} <= set(node.get(n+'configChanges').split('|'))
assert 'uiMode' not in node.get(n+'configChanges')

drawer=main.split('private fun openHistory()',1)[1].split('val projectRow=',1)[0]
assert re.search(r'if\(isAgentChat\(\)\).*?entry\("Мои заметки".*?agentProfile\?\.projectId.*?editScopedMemory\(scope\)',drawer,re.S)
routing=main.split('private fun editScopedMemory(',1)[1].split('private fun openProjectFiles(',1)[0]
assert re.search(r'if\(projectId!=null&&agentProfile\?\.projectId==projectId\)\{.*?startActivityForResult\(AgentMemoryActivity\.intent\(this,endpoint,darkMode\),AGENT_MEMORY_REQUEST\).*?return',routing,re.S)
assert 'store.saveMemoryFor(endpoint,raw.trim(),projectId)' in routing
result=main.split('if(requestCode==AGENT_MEMORY_REQUEST)',1)[1].split('if(requestCode==75)',1)[0]
assert 'if(active==null)reloadAgentMemoryOnLoad=true' in result and 'else if(isAgentChat())reloadScopedMemory(force=true)' in result
assert 'if(isAgentChat())reloadScopedMemory(force=true)' in main.split('if(reloadAgentMemoryOnLoad)',1)[1][:200]
assert main.count('AGENT_MEMORY_REQUEST=76')==1
print('PASS private Agent-only editor reachable from its drawer, scoped memory reload, ordinary project editor unchanged')

assert all(x not in activity for x in ('ApiClient','GenerationCoordinator.start','saveMemoryFor(','store.getChat(', 'store.listChats(', 'startForegroundService','accessToken','android.permission.INTERNET'))
assert all(x in activity for x in ('store.agentMemoryFor(endpoint)','normalize(settings.baseUrl)==endpoint',
    'GenerationCoordinator.mutateIfIdle(listOf(agent.chatId))','store.saveAgentMemoryFor(endpoint,expected,value)',
    'setResult(RESULT_OK)','onBackPressed(){if(writing)','SaveResult.CONFLICT'))
assert 'if(!GenerationCoordinator.isBusy(agent.chatId)){edit();return}' in activity and 'setTextIsSelectable(true)' in activity
assert 'confirmDelete(' in activity and 'История чата и остальные заметки останутся' in activity
assert 'agentMemorySnapshot(o,baseUrl).contextText()' in data
assert re.search(r'if\(request.settings.memoryEnabled\s*&&\s*store.memoryFor\(request.config.baseUrl,request.projectScope\)!=request.memory\)',generation)
print('PASS local explicit notes only, can read during answer, idle and endpoint CAS for edits, scoped send revalidation')
