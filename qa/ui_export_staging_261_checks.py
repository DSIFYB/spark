#!/usr/bin/env python3
from pathlib import Path
d=Path(__file__).parent.parent/'app/src/main/java/dev/lumen/chat'
a=(d/'ArtifactStore.kt').read_text();s=(d/'ExportStaging.kt').read_text()
for name in ['DocumentEditorActivity.kt','WorkspaceActivity.kt']:
    f=(d/name).read_text()
    assert 'ExportStaging.stage(app,' in f
    assert 'ExportStaging.restore(this,' in f
    assert 'ExportStaging.release(' in f
    assert 'ExportStaging.commit(app,' in f and 'ACTION_CREATE_DOCUMENT' in f
    assert 'openDestination={app.contentResolver.openOutputStream(uri,"wt")}' in f
    assert 'readDestination={app.contentResolver.openInputStream(uri)}' in f
assert 'ownsGeneratedArtifactFilename(it.name)' in a and 'workspace-export-staging' not in a
assert 'context.noBackupFilesDir' in s and 'it.name !in live' in s
assert 'target.createNewFile()' in s and '(expected==null||copied==expected)&&fingerprint(target)==copied' in s
assert 'renameTo(' not in s and 'src.delete()' not in s
assert 'transfer(input)==proof' in s and 'fingerprint(file)==proof' in s
assert 'ExportStaging.Proof(size,sha)' in (d/'DocumentEditorActivity.kt').read_text()
for name in ['MainActivity.kt','WorkActivity.kt']:
    f=(d/name).read_text()
    assert f.count('openOutputStream(uri,"wt")')==f.count('readDestination=')
    assert 'ExportStaging.commit(' in f and 'ExportStaging.writeVerifiedBytes(' in f
assert 'ExportStaging.stageOwnedStream(' in (d/'WorkActivity.kt').read_text()
print('PASS independent staged SAF copies and all direct selected export bindings; no physical SAF test claimed')
