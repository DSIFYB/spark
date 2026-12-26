package dev.lumen.chat

import java.math.BigDecimal

/**
 * Local fast path for one complete, self-contained interactive affine chart.
 * No expression interpreter, model reply, external data, or inferred bounds.
 * Unsupported prompts keep their normal model/widget path.
 */
internal object LocalAffineChart {
    private const val MAX_INPUT=256
    private const val WS="[ \\t]"
    private const val DECIMAL="[0-9]{1,6}(?:[.,][0-9]{1,6})?"
    private const val INTEGER="[+\\-−]?[0-9]{1,6}"
    private const val EQUATION="y${WS}*=${WS}*([+\\-−]?${WS}*(?:$DECIMAL)?)${WS}*x(?:${WS}*([+\\-−])${WS}*($DECIMAL))?"
    private val russian by lazy {
        Regex("""^(?:построй|нарисуй|покажи|сделай|создай)[ \t]+интерактивный[ \t]+(?:линейный[ \t]+)?график[ \t]+(?:функции[ \t]+)?$EQUATION[ \t]+с[ \t]+x[ \t]+от[ \t]+($INTEGER)[ \t]+до[ \t]+($INTEGER)[.!]?$""",RegexOption.IGNORE_CASE)
    }
    private val english by lazy {
        Regex("""^(?:plot|draw|build|show|create)[ \t]+(?:an?[ \t]+|the[ \t]+)?interactive[ \t]+(?:line[ \t]+)?(?:graph|chart)[ \t]+(?:of[ \t]+)?$EQUATION[ \t]+(?:with[ \t]+)?x[ \t]+from[ \t]+($INTEGER)[ \t]+to[ \t]+($INTEGER)[.!]?$""",RegexOption.IGNORE_CASE)
    }

    internal data class Intent(val slope:BigDecimal,val intercept:BigDecimal,val first:Int,val last:Int,val en:Boolean,val svg:String?=null) {
        private fun BigDecimal.literal()=if(signum()==0)"0" else stripTrailingZeros().toPlainString()

        fun answer():String {
            if(svg!=null)return "График построен на устройстве.\n\n```lumen-widget\n$svg\n```"
            val m=when {
                slope.compareTo(BigDecimal.ONE)==0->""
                slope.compareTo(BigDecimal.ONE.negate())==0->"-"
                else->slope.literal()
            }
            val equation="y=${m}x"+when {
                intercept.signum()>0 -> "+"+intercept.literal()
                intercept.signum()<0 -> intercept.literal()
                else -> ""
            }
            return buildString {
                append(if(en)"Plotted on this device." else "График построен на устройстве.")
                append("\n\n```spark-chart\n")
                append("{\"type\":\"line\",\"title\":\"").append(equation)
                append("\",\"xLabel\":\"x\",\"yLabel\":\"y\",\"points\":[")
                for(x in first..last){
                    if(x!=first)append(',')
                    append('[').append(x).append(',').append((slope*BigDecimal.valueOf(x.toLong())+intercept).literal()).append(']')
                }
                append("]}\n```")
            }
        }
    }

    private fun number(raw:String)=raw.filterNot{it==' '||it=='\t'}.replace('−','-').replace(',','.')
    fun parse(text:String):Intent? {
        if(text.contains("точ",true)&&text.contains("график",true)){
            StaticAffinePlot.parse(text)?.let{return it}
        }
        if(text.length !in 24..MAX_INPUT)return null
        // Cheap probes keep both optional regexes lazy for nonvisual turns.
        val en=!text.contains("график",true)
        if(en&&(!text.contains("interactive",true)||!text.contains("from",true)))return null
        if(!en&&!text.contains("интерактивный",true))return null
        val match=(if(en)english else russian).matchEntire(text.trim())?:return null
        // A decimal comma is Russian only: don't interpret English 1,000 as 1.
        if(en&&',' in text)return null
        val slope=when(val value=number(match.groupValues[1])){
            "", "+"->BigDecimal.ONE
            "-"->BigDecimal.ONE.negate()
            else->value.toBigDecimalOrNull()?:return null
        }
        val hasIntercept=match.groupValues[2].isNotEmpty()
        val intercept=if(hasIntercept)number(match.groupValues[2]+match.groupValues[3]).toBigDecimalOrNull()?:return null
            else BigDecimal.ZERO
        val first=number(match.groupValues[4]).toIntOrNull()?:return null
        val last=number(match.groupValues[5]).toIntOrNull()?:return null
        if(last-first !in 1 until NativeChartProtocol.MAX_POINTS)return null
        return Intent(slope,intercept,first,last,en)
    }

    fun forTurn(thread:ChatThread,messages:List<ChatMessage>,mode:ResearchMode):Intent? {
        if(thread.temporary||thread.projectId!=null||thread.modeSelection!=null||mode!=ResearchMode.OFF)return null
        val latest=messages.lastOrNull()?.takeIf{it.role=="user"&&it.attachments.isEmpty()}?:return null
        return parse(latest.text)
    }

    /** Reopen only an exact locally computable frame for this preceding turn,
     * not a model's free-form claim, wrong samples or an arbitrary code block. */
    fun matchesReply(preceding:List<ChatMessage>,reply:String):Boolean {
        if(!reply.startsWith("График построен на устройстве.\n\n")&&!reply.startsWith("Plotted on this device.\n\n"))return false
        val request=preceding.lastOrNull()?.takeIf{it.role=="user"&&it.attachments.isEmpty()}?:return false
        return parse(request.text)?.answer()==reply
    }
}
