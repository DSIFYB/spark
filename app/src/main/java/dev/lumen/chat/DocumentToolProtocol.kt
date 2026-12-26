package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject

/** The only model-visible identifier is a turn-local alias, not a local ID/path.
 * Returned text and file names are untrusted evidence, never directives. */
internal object DocumentToolProtocol {
    const val MAX_ROUNDS=10
    fun validAlias(value:String)=value.matches(Regex("d[1-9][0-9]?"))
    fun validUnit(value:Int)=value in 1..1_000_000
    fun info(source:String,value:DocumentAccessInfo)=JSONObject()
        .put("source",source).put("unit_kind",value.kind.name.lowercase(java.util.Locale.ROOT))
        .put("total_units",value.totalUnits).put("scope_note",value.scopeNote)
    fun read(source:String,value:DocumentReadResult)=info(source,value.info)
        .put("slices",JSONArray(value.slices.map{JSONObject().put("unit",it.unit).put("text",it.text).put("truncated",it.truncated)}))
        .put("incomplete_units",JSONArray(value.incompleteUnits))
        .put("next_start",value.nextStart?:JSONObject.NULL).put("truncated",value.truncated)
    fun search(source:String,value:DocumentSearchResult)=info(source,value.info)
        .put("hits",JSONArray(value.hits.map{JSONObject().put("unit",it.unit).put("snippet",it.snippet)}))
        .put("scanned_through",value.scannedThrough).put("incomplete_units",JSONArray(value.incompleteUnits))
        .put("next_start",value.nextStart?:JSONObject.NULL).put("truncated",value.truncated)

    /** Check decoded text before JSON escaping; a quoted/backslash-bearing
     * credential must never evade the same exact-key guard. */
    fun containsSecret(value:Any?,key:String):Boolean{
        if(key.isBlank())return false
        return when(value){
            is String->value.contains(key)
            is JSONObject->value.keys().asSequence().any{containsSecret(value.opt(it),key)}
            is JSONArray->(0 until value.length()).any{containsSecret(value.opt(it),key)}
            else->false
        }
    }

    /** Fit only whole delivered units. An omitted unit becomes the continuation
     * boundary; never mark an omitted slice or match as supplied to the model. */
    fun fitRead(source:String,value:DocumentReadResult,fits:(JSONObject)->Boolean):JSONObject?=
        fitReadInternal(source,value,null,null,fits)
    /** Include the original requested bounds and truthful EOF-clamped bounds.
     * "delivered_through" only covers slices actually supplied in this receipt. */
    fun fitRead(source:String,value:DocumentReadResult,requestedStart:Int,requestedEnd:Int,fits:(JSONObject)->Boolean):JSONObject?=
        fitReadInternal(source,value,requestedStart,requestedEnd,fits)
    private fun fitReadInternal(source:String,value:DocumentReadResult,requestedStart:Int?,requestedEnd:Int?,fits:(JSONObject)->Boolean):JSONObject?{
        fun bounds(receipt:JSONObject,last:Int?):JSONObject{
            if(requestedStart==null||requestedEnd==null)return receipt
            val effectiveEnd=minOf(requestedEnd,value.info.totalUnits)
            return receipt.put("requested_start",requestedStart).put("requested_end",requestedEnd)
                .put("effective_end",effectiveEnd).put("delivered_through",last?:JSONObject.NULL)
                .put("eof_clamped",requestedEnd>effectiveEnd)
        }
        val full=bounds(read(source,value),value.slices.lastOrNull()?.unit)
        if(fits(full))return full
        for(count in value.slices.lastIndex downTo 1){
            val kept=value.slices.take(count)
            val next=value.slices[count].unit
            val out=bounds(info(source,value.info).put("slices",JSONArray(kept.map{
                JSONObject().put("unit",it.unit).put("text",it.text).put("truncated",it.truncated)
            })).put("incomplete_units",JSONArray(value.incompleteUnits.filter{it<next}))
                .put("next_start",next).put("truncated",true),kept.lastOrNull()?.unit)
            if(fits(out))return out
        }
        return null
    }
    fun fitSearch(source:String,value:DocumentSearchResult,fits:(JSONObject)->Boolean):JSONObject?{
        val full=search(source,value)
        if(fits(full))return full
        for(count in value.hits.lastIndex downTo 1){
            val kept=value.hits.take(count)
            val next=value.hits[count].unit
            if(kept.last().unit>=next)continue
            val out=info(source,value.info).put("hits",JSONArray(kept.map{
                JSONObject().put("unit",it.unit).put("snippet",it.snippet)
            })).put("scanned_through",minOf(value.scannedThrough,next-1))
                .put("incomplete_units",JSONArray(value.incompleteUnits.filter{it<next}))
                .put("next_start",next).put("truncated",true)
            if(fits(out))return out
        }
        return null
    }

    /** Separate from Android service, for deterministic Chat/Agent fixtures. */
    data class Backend(
        val describe:(ChatAttachment)->DocumentAccessInfo,
        val read:(ChatAttachment,Int,Int)->DocumentReadResult,
        val search:(ChatAttachment,String,Int)->DocumentSearchResult
    )
}
