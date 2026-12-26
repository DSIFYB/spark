package dev.lumen.chat
private const val G="\nRemaining local document tool calls: 10. Use only the catalogue aliases: d1, d2, d3, d4."
private const val C="\nRemaining local expressions: 12."
private const val OFF="No further tool calls are available in this answer. Use the actual results already supplied, or explain missing information. Do not output a tool request."
fun main(){
    val one=mapOf("weather" to 1,"search" to 2,"calculator" to 4,"route" to 8,"read_page" to 16,"workspace_task" to 32)
    fun instruction(mask:Int,native:Boolean,explicit:Boolean,doc:Boolean,profile:Boolean):String {
        fun has(name:String)=mask.and(one.getValue(name))!=0
        return ModelToolProtocol.instruction(has("weather"),has("search"),has("calculator"),has("route"),
            if(profile)"profile_fact" else null,native,has("read_page"),explicit,doc,has("workspace_task"))
    }
    fun estimate(t:String)=ContextBuilder.estimate(ChatMessage("system",t))
    var maxBaseDelta=0;var maxBodyDelta=Int.MIN_VALUE;var tested=0
    for(native in listOf(false,true))for(doc in listOf(false,true))for(profile in listOf(false,true))
    for(explicit in listOf(false,true))for(full in 0..63)for(remaining in 0..63){
        if(full.and(remaining)!=remaining||full==0&&!doc&&!profile)continue
        val initial=instruction(full,native,explicit,doc,profile)
        val cap=if(remaining!=0||doc||profile){
            val used=one.filterValues{full.and(it)!=0&&remaining.and(it)==0}.keys
            val qualifier=if(native&&used.isNotEmpty())"\nUnavailable now: "+used.joinToString(", ")+"." else ""
            instruction(remaining,native,explicit,doc,profile)+qualifier
        }else OFF
        val suffix=(if(doc)G else "")+(if(remaining.and(4)!=0)C else "")
        val delta=estimate("\n\n"+cap+suffix)-estimate(initial)
        check(delta<=48){"Out of reserve: $delta, initial=$initial, follow-up=$cap"}
        if(cap!=OFF)check(estimate(cap)<=estimate(initial)){"Generated capability list unexpectedly grew"}
        maxBodyDelta=maxOf(maxBodyDelta,cap.toByteArray().size-initial.toByteArray().size)
        maxBaseDelta=maxOf(maxBaseDelta,delta)
        tested++
    }
    check(estimate("\n\n"+ModelCalculatorTool.instruction()+C)<=estimate(ModelCalculatorTool.instruction())+48)
    check(estimate("\n\n"+OFF)<=estimate(ModelCalculatorTool.instruction())+48)
    println("PASS: $tested capability subsets, max round cost delta = $maxBaseDelta / 48 reserved, initial text dominates follow-up bytes (max delta=$maxBodyDelta).")
}
