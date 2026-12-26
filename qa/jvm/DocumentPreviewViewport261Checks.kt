package dev.lumen.chat

/** Exact compiled production viewport policy. Nothing here mocks Android layout;
 * the source binding is checked separately and real UI still needs a device. */
fun main(){
    check(DocumentPreviewViewport.accepts(true,4,4,12,12,2,2))
    check(!DocumentPreviewViewport.accepts(true,3,4,12,12,2,2)) // same revision, replaced layout request
    check(!DocumentPreviewViewport.accepts(false,4,4,12,12,2,2))
    check(!DocumentPreviewViewport.accepts(true,4,4,11,12,2,2))
    check(!DocumentPreviewViewport.accepts(true,4,4,12,12,1,2))
    println("PASS document preview rejects superseded width/tab requests, stale text/versions, hidden page")
    check(DocumentPreviewViewport.clamp(7,188,11)==DocumentPreviewViewport.Position(7,188))
    check(DocumentPreviewViewport.clamp(7,188,5)==DocumentPreviewViewport.Position(4,0))
    check(DocumentPreviewViewport.clamp(-2,99,5)==DocumentPreviewViewport.Position(0,0))
    check(DocumentPreviewViewport.clamp(0,99,0)==DocumentPreviewViewport.Position(0,0))
    check(DocumentPreviewViewport.clamp(2,-1,5)==DocumentPreviewViewport.Position(2,0))
    val text="Я😀бв"
    check(DocumentPreviewViewport.caret(text,1,3,true)==DocumentPreviewViewport.Selection(1,3))
    check(DocumentPreviewViewport.caret(text,2,4,true)==DocumentPreviewViewport.Selection(1,4))
    check(DocumentPreviewViewport.caret(text,3,4,false)==DocumentPreviewViewport.Selection(3,3))
    check(DocumentPreviewViewport.caret(text,99,-1,false)==DocumentPreviewViewport.Selection(text.length,text.length))
    println("PASS page/offset retention and clamping; exact same-text selection, changed-text caret, UTF-16 boundaries")
    val slices=listOf(DocumentStructure.SourceSlice(0,10,3),DocumentStructure.SourceSlice(3,20,5))
    check(DocumentPreviewViewport.containsNoteStart(slices,10))
    check(DocumentPreviewViewport.containsNoteStart(slices,12))
    check(!DocumentPreviewViewport.containsNoteStart(slices,13))
    check(!DocumentPreviewViewport.containsNoteStart(slices,15)) // hidden markup gap
    check(DocumentPreviewViewport.containsNoteStart(slices,20))
    check(DocumentPreviewViewport.containsNoteStart(slices,24))
    check(!DocumentPreviewViewport.containsNoteStart(slices,25))
    check(!DocumentPreviewViewport.containsNoteStart(emptyList(),10))
    check(DocumentPreviewViewport.sourceForVisible(slices,0)==10)
    check(DocumentPreviewViewport.sourceForVisible(slices,3)==20)
    check(DocumentPreviewViewport.visibleForSource(slices,24)==7)
    check(DocumentPreviewViewport.visibleForSource(slices,15)==null)
    val reflow=listOf(listOf(DocumentStructure.SourceSlice(0,10,3)),
        listOf(DocumentStructure.SourceSlice(0,20,5)))
    check(DocumentPreviewViewport.pageContaining(reflow,22)==1)
    check(DocumentPreviewViewport.pageContaining(reflow,15)==null)
    println("PASS source note anchoring, exact reverse mapping and measured-width page lookup exclude hidden markup/formulas")
}
