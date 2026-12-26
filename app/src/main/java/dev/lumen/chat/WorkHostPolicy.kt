package dev.lumen.chat

/** Pure local routing/ownership policy for the retained Work controller.
 * IDs are already validated by the caller. No I/O, model requests or inferred execution. */
internal object WorkHostPolicy {
    enum class OffsetSource { SAVED, LAST, NONE }
    data class Route(val page:String,val selected:String?,val offset:OffsetSource)
    fun initialRoute(requested:String?,savedPage:String?,savedSelected:String?,lastPage:String?,lastSelected:String?,fresh:Boolean,legacyHistory:Boolean):Route {
        if(requested!=null)return Route("detail",requested,
            if(savedPage=="detail"&&savedSelected==requested)OffsetSource.SAVED else OffsetSource.NONE)
        if(fresh)return Route("compose",null,OffsetSource.NONE)
        if(savedPage in setOf("compose","list","detail")){
            if(savedPage=="detail"&&savedSelected==null)return Route("compose",null,OffsetSource.NONE)
            return Route(savedPage!!,savedSelected,OffsetSource.SAVED)
        }
        if(legacyHistory)return Route("list",null,OffsetSource.NONE)
        return if(lastPage=="detail"&&lastSelected!=null)Route("detail",lastSelected,OffsetSource.LAST)
        else Route("compose",null,OffsetSource.LAST)
    }
    fun acceptsDocument(owner:String,currentDraft:String,page:String)=owner==currentDraft&&page=="compose"
    enum class InitialLoad { RENDER, RETRY_TARGET, SHOW_LIST }
    fun initialLoad(page:String,selected:String?,explicitTarget:String?,resolved:Boolean):InitialLoad=when{
        page!="detail"||resolved->InitialLoad.RENDER
        explicitTarget!=null&&explicitTarget==selected->InitialLoad.RETRY_TARGET
        else->InitialLoad.SHOW_LIST
    }
}

/** Only explicit navigation gets a bounded second local history read.
 * A ticket belongs to the exact requested ID, not whichever detail happens
 * to be selected when a background read finishes. */
internal class WorkTargetLookup {
    class Ticket internal constructor(val target:String)
    var pending:Ticket?=null
        private set
    var revision:Long=0
        private set
    fun begin(target:String):Ticket{
        pending?.takeIf{it.target==target}?.let{return it}
        revision++
        return Ticket(target).also{pending=it}
    }
    fun cancel(){revision++;pending=null}
    fun finish(ticket:Ticket):Boolean{
        if(pending!==ticket)return false
        pending=null
        return true
    }
}

/** Common mode-header geometry for the two native conversation layouts. */
internal data class SparkHeaderGeometry(val compactModes:Boolean,val showFiles:Boolean,val edgeDp:Int=6) {
    companion object {
        fun from(widthDp:Int,fontScale:Float)=SparkHeaderGeometry(
            compactModes=widthDp>=320 && fontScale<=1.3f,
            // A phone keeps only one trailing slot. The file drawer is also
            // reachable by gesture and the conversation's action menu.
            showFiles=widthDp>=600 && fontScale<=1.3f)
    }
}
