package dev.lumen.chat

/** Smallest contiguous edit window, including unchanged lines between edits. */
internal data class SourceChange(val line:Int,val removed:String,val added:String){
    fun preview():String {
        fun part(s:String)=if(s.length>1600)s.take(800)+"\n…\n"+s.takeLast(800) else s
        return "− "+part(removed).replace("\n","\n− ")+"\n\n+ "+part(added).replace("\n","\n+ ")
    }
    companion object{
        fun between(before:String,after:String):SourceChange{
            val start=before.commonPrefixWith(after).length
            val a=before.substring(start)
            val b=after.substring(start)
            val end=a.commonSuffixWith(b).length
            return SourceChange(1+before.take(start).count{it=='\n'},a.dropLast(end),b.dropLast(end))
        }
    }
}
