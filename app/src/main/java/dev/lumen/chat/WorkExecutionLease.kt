package dev.lumen.chat

/** Work has its own single-task owner and may coexist with ordinary Chat/Agent
 * (up to two chats). The file editor and Arena retain their exclusive execution
 * boundary; their launch checks must still reject active chat/work owners. */
internal object WorkExecutionLease {
    private val lock=Any()
    private var work:Any?=null
    private var editor:Any?=null
    fun <T> whileFree(reserve:()->T?):T?=synchronized(lock){
        if(work!=null||editor!=null)null else reserve()
    }
    fun <T> whileChatAllowed(reserve:()->T?):T?=synchronized(lock){
        if(editor!=null)null else reserve()
    }
    fun tryAcquireWork(token:Any,canStart:()->Boolean):Boolean=synchronized(lock){
        if(work!=null||editor!=null||!canStart())false else {work=token;true}
    }
    fun tryAcquireEditor(token:Any,canStart:()->Boolean):Boolean=synchronized(lock){
        if(work!=null||editor!=null||!canStart())false else {editor=token;true}
    }
    fun releaseWork(token:Any){synchronized(lock){if(work===token)work=null}}
    fun releaseEditor(token:Any){synchronized(lock){if(editor===token)editor=null}}
    fun isBusy():Boolean=synchronized(lock){work!=null||editor!=null}
    fun isEditorBusy():Boolean=synchronized(lock){editor!=null}
}
