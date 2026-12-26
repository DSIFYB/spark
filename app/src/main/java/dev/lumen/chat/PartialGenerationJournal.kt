package dev.lumen.chat

import org.json.JSONObject
import java.security.MessageDigest

/** Only visible text and stable local identities. No provider URL, credentials,
 * raw tool envelopes, receipts, request payload or automatic-resume instructions. */
internal data class PartialGenerationAnchor(
    val chatId:String,val projectId:String?,val userId:String,val assistantId:String,
    val endpointHash:String,val recordHash:String
)

internal data class PartialGenerationRecord(val anchor:PartialGenerationAnchor,val text:String,val createdAt:Long)
internal data class PartialRecoveryReport(val restored:Int=0,val unreadable:Int=0)

internal object PartialGenerationJournal {
    const val MAX_CHARS=128*1024
    const val MAX_BYTES=1024*1024
    private val hash=Regex("[0-9a-f]{64}")
    fun endpointHash(endpoint:String)=MessageDigest.getInstance("SHA-256")
        .digest(endpoint.trim().trimEnd('/').toByteArray(Charsets.UTF_8)).toLowerHex()
    fun encode(record:PartialGenerationRecord):JSONObject=JSONObject().apply{
        put("version",1)
        val a=record.anchor
        put("chatId",a.chatId);put("projectId",a.projectId?:JSONObject.NULL)
        put("userId",a.userId);put("assistantId",a.assistantId)
        put("endpointHash",a.endpointHash);put("recordHash",a.recordHash)
        put("text",record.text);put("createdAt",record.createdAt)
    }
    fun decode(value:JSONObject):PartialGenerationRecord {
        require(value.keys().asSequence().toSet()==setOf("version","chatId","projectId","userId","assistantId","endpointHash","recordHash","text","createdAt"))
        require(value.optInt("version",-1)==1)
        fun id(key:String)= (value.opt(key) as? String)?.also{require(validLocalId(it))}?:error("Invalid local ID")
        fun digest(key:String)=(value.opt(key) as? String)?.also{require(hash.matches(it))}?:error("Invalid digest")
        val a=PartialGenerationAnchor(id("chatId"),if(value.isNull("projectId"))null else id("projectId"),
            id("userId"),id("assistantId"),digest("endpointHash"),digest("recordHash"))
        require(a.userId!=a.assistantId)
        val text=value.opt("text") as? String?:error("Invalid partial text")
        require(text.isNotBlank()&&text.length<=MAX_CHARS&&text.lastOrNull()?.isHighSurrogate()!=true)
        val created=value.optLong("createdAt",-1L)
        require(created>0L)
        return PartialGenerationRecord(a,text,created)
    }
    /** A key echoed by the model is not a credential store. Also erase a
     * possible trailing *prefix* of an echoed key, including at the size cap. */
    fun visiblePrefix(body:CharSequence,secret:String):String {
        var result=body.subSequence(0,minOf(body.length,MAX_CHARS)).toString()
        if(result.lastOrNull()?.isHighSurrogate()==true)result=result.dropLast(1)
        if(secret.isNotEmpty()){
            // Same bound as ChatStore's credential input. Unknown oversized
            // credentials fail closed. Prefix-function matching is linear
            // even for a long/repetitive key and a repeatedly echoed prefix.
            if(secret.length>8192)return ""
            val prefix=IntArray(secret.length)
            for(i in 1 until secret.length){
                var k=prefix[i-1]
                while(k>0&&secret[k]!=secret[i])k=prefix[k-1]
                if(secret[k]==secret[i])k++
                prefix[i]=k
            }
            val out=StringBuilder(result.length)
            var matched=0;var copied=0
            for(i in result.indices){
                while(matched>0&&secret[matched]!=result[i])matched=prefix[matched-1]
                if(secret[matched]==result[i])matched++
                if(matched==secret.length){
                    out.append(result,copied,i+1-matched).append("[скрыто]")
                    copied=i+1;matched=0
                }
            }
            out.append(result,copied,result.length-matched)
            if(matched>0)out.append("[скрыто]")
            result=out.toString()
            // A custom, unusual key could appear in the replacement marker
            // itself (or across concatenation). Do not publish that result.
            matched=0
            for(c in result){
                while(matched>0&&secret[matched]!=c)matched=prefix[matched-1]
                if(secret[matched]==c)matched++
                if(matched==secret.length)return ""
            }
        }
        return result.take(MAX_CHARS).let{if(it.lastOrNull()?.isHighSurrogate()==true)it.dropLast(1)else it}
    }
}

