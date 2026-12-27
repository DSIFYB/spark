package dev.lumen.chat

/** Exact wire sizes without constructing a second copy of large Work messages. */
internal object Utf8Size {
    private val loaded=try{System.loadLibrary("monolith_size");true}
        catch(_:UnsatisfiedLinkError){false}
        catch(_:SecurityException){false}
    private external fun countNative(text:String):Long

    fun bytes(text:String):Int{
        if(loaded && text.length>=4096){
            try{
                val n=countNative(text)
                require(n in 0L..Int.MAX_VALUE.toLong())
                return n.toInt()
            }catch(_:UnsatisfiedLinkError){ /* incompatible ABI, use portable counter */ }
        }
        var high=false
        var n=0L
        for(c in text){
            n+=when{
                c.code<128->1
                c.code<2048->2
                high&&c.isLowSurrogate()->3
                c.isSurrogate()->1
                else->3
            }
            high=c.isHighSurrogate()
        }
        require(n<=Int.MAX_VALUE)
        return n.toInt()
    }
}
