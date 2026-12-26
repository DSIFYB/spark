package dev.lumen.chat

/** Coalesces only the transient, expensive native text projection. The service
 * still gets every delta, polls at the normal rate and renders terminal state immediately. */
internal object StreamRefreshPolicy {
    fun minimumInterval(length:Int):Long=when{
        length>=48_000->250L
        length>=12_000->170L
        else->0L
    }

    fun shouldProject(rawChanged:Boolean,contextChanged:Boolean,oldLength:Int,
                      newLength:Int,elapsedMs:Long):Boolean{
        if(contextChanged)return true
        if(!rawChanged)return false
        // New output, non-append reset, and small replies must not wait.
        if(oldLength==0||newLength<=oldLength)return true
        return elapsedMs>=minimumInterval(newLength)
    }
}
