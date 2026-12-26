package dev.lumen.chat

/** Small UI-only policy shared by the measured document pages. It never writes
 * files, changes version contents, remaps notes or guesses selected text. */
internal object DocumentPreviewViewport {
    data class Position(val page:Int,val scrollY:Int)

    fun accepts(visible:Boolean,request:Long,currentRequest:Long,revision:Long,currentRevision:Long,
                version:Int,currentVersion:Int):Boolean =
        visible&&request==currentRequest&&revision==currentRevision&&version==currentVersion

    /** Preserve reading position on recomputation; if page count shrinks,
     * explicitly start the surviving last page rather than carrying an offset
     * from a different page. Native ScrollView clamps the actual y after layout. */
    fun clamp(page:Int,scrollY:Int,pageCount:Int):Position{
        if(pageCount<=0)return Position(0,0)
        val current=page.coerceIn(0,pageCount-1)
        return Position(current,if(current==page)scrollY.coerceAtLeast(0) else 0)
    }

    data class Selection(val start:Int,val end:Int)

    /** Preserve exact manual selection when saved text is identical. When the
     * model changed content, preserve only a bounded caret rather than falsely
     * highlighting a different region in the new immutable version. */
    fun caret(text:String,start:Int,end:Int,sameText:Boolean):Selection {
        fun boundary(index:Int):Int{
            val p=index.coerceIn(0,text.length)
            return if(p>0&&p<text.length&&text[p-1].isHighSurrogate()&&text[p].isLowSurrogate())p-1 else p
        }
        val a=boundary(start)
        return Selection(a,if(sameText)boundary(end)else a)
    }

    /** Exact source-to-visible mappings, never a search by matching words. */
    fun sourceForVisible(slices:List<DocumentStructure.SourceSlice>,offset:Int):Int? =
        offset.takeIf{it>=0}?.let{value->slices.firstOrNull{
            it.length>0&&value>=it.visibleStart&&value.toLong()<it.visibleStart.toLong()+it.length
        }?.let{it.sourceStart+value-it.visibleStart}}

    fun visibleForSource(slices:List<DocumentStructure.SourceSlice>,offset:Int):Int? =
        offset.takeIf{it>=0}?.let{value->slices.firstOrNull{
            it.length>0&&value>=it.sourceStart&&value.toLong()<it.sourceStart.toLong()+it.length
        }?.let{it.visibleStart+value-it.sourceStart}}

    /** Reflow lookup across actual measured pages. Repeated table headers are
     * excluded by the caller so they cannot steal the reading anchor. */
    fun pageContaining(pages:List<List<DocumentStructure.SourceSlice>>,offset:Int):Int? =
        pageContaining(pages.asSequence(),offset)
    fun pageContaining(pages:Sequence<List<DocumentStructure.SourceSlice>>,offset:Int):Int? =
        pages.indexOfFirst{containsNoteStart(it,offset)}.takeIf{it>=0}

    /** Source slices can be noncontiguous (hidden markup/formulas). Do not
     * match the enclosing first-to-last range and place a note on a wrong row. */
    fun containsNoteStart(slices:List<DocumentStructure.SourceSlice>,offset:Int):Boolean =
        offset>=0&&slices.any{it.length>0&&offset>=it.sourceStart&&offset.toLong()<it.sourceStart.toLong()+it.length}
}
