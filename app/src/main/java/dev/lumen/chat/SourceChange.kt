package dev.lumen.chat

/** Smallest contiguous edit window, including unchanged lines between edits. */
internal data class SourceChange(val line:Int,val removed:String,val added:String){
    fun preview():String {
        fun part(s:String):String{
            if(s.length<=1600)return s
            val left=if(s[799].isHighSurrogate())799 else 800
            val right=if(s[s.length-800].isLowSurrogate())799 else 800
            return s.take(left)+"\n…\n"+s.takeLast(right)
        }
        return "− "+part(removed).replace("\n","\n− ")+"\n\n+ "+part(added).replace("\n","\n+ ")
    }
    companion object{
        fun between(before:String,after:String):SourceChange{
            val limit=minOf(before.length,after.length)
            var start=0
            var line=1
            while(start<limit && before[start]==after[start]){
                if(before[start]=='\n')line++
                start++
            }
            if(start>0 && before[start-1].isHighSurrogate())start--
            var suffix=0
            while(suffix<limit-start && before[before.lastIndex-suffix]==after[after.lastIndex-suffix])suffix++
            if(suffix>0 && before[before.length-suffix].isLowSurrogate())suffix--
            return SourceChange(line,before.substring(start,before.length-suffix),after.substring(start,after.length-suffix))
        }
    }
}

private fun checkSearchActive(){
    if(Thread.currentThread().isInterrupted)throw java.util.concurrent.CancellationException()
}

/** Scan the same editable ranges for find and replace. Keep absolute UTF-16
 * offsets into the original, including unmodified CR, LF and CRLF bytes. */
private fun scanMatches(text:String,body:Int,query:String,onHit:(Int)->Unit){
    var start=body
    while(start<text.length){
        checkSearchActive()
        var end=start
        while(end<text.length&&text[end]!='\r'&&text[end]!='\n')end++
        var left=start
        var right=end
        while(left<right&&text[left].isWhitespace())left++
        while(right>left&&text[right-1].isWhitespace())right--
        val marker=WorkDocumentText.PAGE_BREAK
        if(right-left!=marker.length||!text.startsWith(marker,left)){
            var pos=start
            var remaining=0
            while(pos<=end-query.length){
                if(remaining--==0){checkSearchActive();remaining=255}
                if(text.regionMatches(pos,query,0,query.length,ignoreCase=true)){
                    onHit(pos)
                    pos+=query.length
                }else pos++
            }
        }
        start=end+1
        if(start<text.length&&text[end]=='\r'&&text[start]=='\n')start++
    }
    checkSearchActive()
}

internal object DocumentFind {
    data class Hit(val start:Int,val number:Int,val total:Int)
    fun next(text:String,query:String,from:Int,backward:Boolean=false):Hit?{
        if(query.isBlank())return null
        var first=-1
        var last=-1
        var selected=-1
        var number=0
        var total=0
        // An unfinished directive must remain searchable while editing.
        val body=try{DocxLayoutDirective.decode(text).bodyOffset}catch(_:IllegalArgumentException){0}
        try{
            scanMatches(text,body,query){pos->
                total++
                if(first<0)first=pos
                last=pos
                if(if(backward)pos<from else selected<0 && pos>=from){selected=pos;number=total}
            }
        }catch(_:java.util.concurrent.CancellationException){return null}
        return when{
            first<0->null
            selected<0&&backward->Hit(last,total,total)
            selected<0->Hit(first,1,total)
            else->Hit(selected,number,total)
        }
    }
}

internal data class DocumentReplacement(val value:String,val count:Int){
    companion object{
        fun prepare(format:ArtifactFormat,raw:String,query:String,replacement:String,onlyAt:Int?=null):DocumentReplacement{
            require(query.isNotBlank()&&query.length<=128&&replacement.length<=512)
            require((query+replacement).none{it=='\n'||it=='\r'})
            val limit=WorkDocumentText.MAX_DOCUMENT_CHARS
            require(raw.length<=limit)
            checkSearchActive()
            val layout=DocxLayoutDirective.decode(raw)
            val result=StringBuilder(raw.length)
            var copied=0
            var count=0
            scanMatches(raw,layout.bodyOffset,query){hit->
                if(onlyAt!=null&&onlyAt!=hit)return@scanMatches
                require(result.length+hit-copied+replacement.length<=limit)
                result.append(raw,copied,hit).append(replacement)
                copied=hit+query.length
                count++
            }
            require(onlyAt==null||count==1)
            require(result.length+raw.length-copied<=limit)
            val value=result.append(raw,copied,raw.length).toString()
            require(WorkDocumentText.validStored(format,value))
            require(DocxLayoutDirective.decode(value).bodyOffset==layout.bodyOffset)
            // Existing marker lines are never touched. Reject new ones as well.
            fun breaks(s:String)=s.lineSequence().count{it.trim()==WorkDocumentText.PAGE_BREAK}
            require(breaks(value)==breaks(raw))
            checkSearchActive()
            return DocumentReplacement(value,count)
        }
    }
}
