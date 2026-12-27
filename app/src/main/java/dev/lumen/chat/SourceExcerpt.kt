package dev.lumen.chat

/** Collapsed source is paint-only. Copy/export always receives the entire source. */
internal object SourceExcerpt {
    fun fold(source:String):String? {
        var lines=0
        for(i in 0 until minOf(560,source.length)){
            if(source[i]=='\n'&&++lines==6&&i+1<source.length)return source.substring(0,i)+"\n…"
        }
        if(source.length<=560)return null
        val at=if(source[559].isHighSurrogate()&&source[560].isLowSurrogate())559 else 560
        return source.substring(0,at)+"…"
    }
}
