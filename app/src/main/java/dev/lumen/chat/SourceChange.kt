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

internal object DocumentFind {
    data class Hit(val start:Int,val number:Int,val total:Int)
    fun next(text:String,query:String,from:Int):Hit?{
        if(query.isBlank())return null
        var first=-1
        var selected=-1
        var number=0
        var total=0
        var offset=0
        while(offset<text.length){
            if(Thread.currentThread().isInterrupted)return null
            val pos=text.indexOf(query,offset,ignoreCase=true)
            if(pos<0)break
            total++
            if(first<0)first=pos
            if(selected<0 && pos>=from){selected=pos;number=total}
            offset=pos+query.length
        }
        return when{
            first<0->null
            selected<0->Hit(first,1,total)
            else->Hit(selected,number,total)
        }
    }
}
