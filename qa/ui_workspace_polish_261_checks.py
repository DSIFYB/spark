#!/usr/bin/env python3
from pathlib import Path
src=(Path(__file__).parent.parent/'app/src/main/java/dev/lumen/chat/WorkspaceActivity.kt').read_text()
assert 'ApiClient.streamWithInfo(cfg' in src and 'if(info.outputTruncated)truncated=true' in src
assert 'if(truncated)throw ApiException' in src and src.index('if(truncated)throw ApiException') < src.index('result = WsProposal')
assert 'if(prompt.contains(key))throw ApiException' in src
assert 'settings.reasoning!="default" && reasoning == null' in src
assert 'WorkspaceText.safePrefix(parsed.optString("text"),WorkspaceText.MAX_CHARS)' in src
assert 'if(!WorkspaceText.validUnicode(text))throw ApiException' in src and 'ArtifactEncoding.validateSource(format,text)' in src
assert 'editorDigest' in src and 'chatArtifactDigest(doc.text)' in src and 'pendingCaret=next.rev' in src
assert 'SparkCompactNavigation.headerBar(this,bg,stroke)' in src
assert 'if(resultCode==RESULT_OK)toast(tr("Подготовленная копия недоступна.' in src
print('PASS Workspace explicit bounded proposal, truncated stream rejection, default reasoning, safe Unicode, shared header and restore state')
