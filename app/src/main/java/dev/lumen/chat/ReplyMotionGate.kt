package dev.lumen.chat

/** One-shot presentation state tied only to a newly accepted local job.
 * Never infer an animation from restored history, partial text or another chat. */
internal class ReplyMotionGate {
    enum class Terminal { NONE, ACTIONS, FIRST_AND_ACTIONS }
    private var job:Long?=null
    private var chat:String?=null
    private var observedBody=false
    fun begin(jobId:Long,chatId:String){
        job=jobId;chat=chatId;observedBody=false
    }
    fun clear(){job=null;chat=null;observedBody=false}
    fun firstBody(jobId:Long,chatId:String,hasVisibleBody:Boolean,allowed:Boolean):Boolean{
        if(job!=jobId||chat!=chatId||!hasVisibleBody||observedBody)return false
        observedBody=true
        return allowed
    }
    fun finish(jobId:Long,chatId:String,durableSuccess:Boolean,allowed:Boolean):Terminal{
        if(job!=jobId||chat!=chatId)return Terminal.NONE
        val seen=observedBody
        clear()
        return when{
            !durableSuccess||!allowed->Terminal.NONE
            seen->Terminal.ACTIONS
            else->Terminal.FIRST_AND_ACTIONS
        }
    }
}
