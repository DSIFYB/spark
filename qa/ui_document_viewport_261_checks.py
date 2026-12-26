#!/usr/bin/env python3
"""Source bindings, not a physical Android test."""
from pathlib import Path
src=(Path(__file__).parent.parent/'app/src/main/java/dev/lumen/chat/DocumentEditorActivity.kt').read_text()
assert 'DocumentPreviewViewport.accepts(previewMode,request,previewEpoch,stamp,revision,selectedVersion,parent)' in src
assert 'if(!visual&&previewMode)' in src and 'previewEpoch++;previewJob?.cancel(true)' in src
assert 'root.addOnLayoutChangeListener' in src and 'right-left!=oldRight-oldLeft' in src
assert 'DocumentPreviewViewport.clamp(previousPage,offset,plan.pages.size)' in src
assert 'selectVersion(updated.head,keepPlace=true)' in src
assert 'if(previewMode)showPage(previewScroll.scrollY)' in src
assert 'DocumentPreviewViewport.containsNoteStart(slices,it.start)' in src
assert 'DocumentPreviewViewport.caret(value,editor.selectionStart,editor.selectionEnd,value==text())' in src
assert 'outState.putInt("previewScrollY"' in src and 'getInt("previewScrollY",0)' in src
assert 'capturePaperAnchor()' in src and 'restorePaperAnchor(anchor:PaperAnchor)' in src
assert 'DocumentPreviewViewport.pageContaining(plan.pages.asSequence()' in src and 'anchor.sourceOffset' in src
assert 'if(piece.header&&!piece.firstOfBlock)emptyList()' in src
assert 'previewTouchEpoch++' in src and 'touch==previewTouchEpoch' in src
print('PASS document editor binds request/size guard, version/selection/scroll preservation, notes and state restoration')
