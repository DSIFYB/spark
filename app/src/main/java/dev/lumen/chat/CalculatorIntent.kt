package dev.lumen.chat

/**
 * Conservative, pure routing for direct arithmetic. This is NOT a second calculator
 * or language-model prompt. The entire request must be a short arithmetic expression
 * (optionally introduced by an explicit RU/EN calculation request). All arithmetic,
 * limits, domains and exactness are decided by the actual local Rust implementation.
 */
internal object CalculatorIntent {
    private const val MAX_RAW_CHARS=4300
    private const val START="(?<![\\p{L}\\p{M}\\p{N}_])"
    private const val END="(?![\\p{L}\\p{M}\\p{N}_])"
    private val forbidden=Regex(
        """(?:${START}(?:без|не\s+(?:(?:надо|нужно|стоит)\s+)?(?:использ\p{L}*|применя\p{L}*|включа\p{L}*|запус\p{L}*|вызыва\p{L}*|пользу\p{L}*|задейству\p{L}*|обращайся\s+к)|не\s+(?:надо|нужно|хочу))\s+(?:(?:никак\p{L}*|люб\p{L}*|внешн\p{L}*|локальн\p{L}*|дополнительн\p{L}*|помощи|использования|вызова|запуска|подключения\s+к)\s+){0,4}(?:калькулятор\p{L}*|инструмент\p{L}*|код\p{L}*|программ\p{L}*|скрипт\p{L}*|интернет\p{L}*|веб\p{L}*|поиск\p{L}*)${END}|${START}(?:without|no|do\s+not\s+(?:use|call|run)|don['’]t\s+(?:use|call|run)|never\s+use|avoid\s+using)\s+(?:(?:any|the|a|an|external|local|online|using)\s+){0,4}(?:calculator|tools?|code|programs?|scripts?|internet|web|search)${END}|${START}(?:вручную|в\s+уме|by\s+hand|mentally)${END})""",
        RegexOption.IGNORE_CASE
    )
    private val additionalBan=Regex(
        """(?:${START}не\s+(?:ищи|искать|гугли|гуглить)${END}|${START}(?:инструмент\p{L}*|калькулятор\p{L}*|интернет\p{L}*|поиск\p{L}*|код\p{L}*)\s+не\s+(?:нуж\p{L}*|надо|использ\p{L}*|применя\p{L}*|запус\p{L}*)${END}|${START}никак\p{L}*\s+(?:инструмент\p{L}*|калькулятор\p{L}*|код\p{L}*|поиск\p{L}*|интернет\p{L}*)${END}|${START}(?:don't|don’t|do\s+not|never)\s+(?:browse|search|google)${END})""",
        RegexOption.IGNORE_CASE
    )
    private val opener=Regex(
        """^(?:(?:пожалуйста|please)\s*[, ]\s*)?(?:(?:можешь|можете|can\s+you|could\s+you)\s+)?(?:посчитай(?:те)?|посчитать|вычисли(?:те)?|вычислить|рассчитай(?:те)?|рассчитать|реши(?:те)?(?:\s+(?:пример|выражение))?|найди(?:те)?\s+значение(?:\s+выражения)?|сколько\s+равно|сколько(?:\s+будет)?|чему\s+равно|calculate|compute|evaluate|what\s+is|what['’]s|how\s+much\s+is)${END}\s*(?:(?:[,：:]\s*)?(?:пожалуйста|please)${END}\s*)?[,：:]?\s*(?:(?:выражение|пример|(?:the\s+)?expression)\s*[:：]?\s*)?""",
        RegexOption.IGNORE_CASE
    )
    private val politeEnd=Regex("""\s*,\s*(?:пожалуйста|please)\s*[?!.]?\s*$""",RegexOption.IGNORE_CASE)
    private val ending=Regex("""\s*(?:=\s*\?|=|\?)\s*$""")
    private val proofOrCode=Regex("""${START}(?:докажи\p{L}*|обоснуй\p{L}*|объясни\p{L}*|пошагово|алгоритм\p{L}*|код\p{L}*|prove|explain|step[- ]by[- ]step|code|function)${END}""",RegexOption.IGNORE_CASE)

    /** Shared explicit ban: generic direct-tool dispatch can use this before any tool. */
    fun toolsForbidden(raw:String):Boolean =
        raw.length>MAX_RAW_CHARS||forbidden.containsMatchIn(raw)||additionalBan.containsMatchIn(raw)

    private data class Syntax(val binary:Boolean,val clearBare:Boolean)

    private fun syntax(s:String):Syntax?{
        var i=0
        var operand=true
        var depth=0
        var binary=false
        var distinct=false
        var parens=false
        fun spaces(){while(i<s.length&&s[i].isWhitespace())i++}
        fun number():Boolean{
            val start=i
            while(i<s.length&&s[i] in '0'..'9')i++
            var digits=i-start
            if(s.getOrNull(i)=='.'||s.getOrNull(i)==','){
                i++
                val fractional=i
                while(i<s.length&&s[i] in '0'..'9')i++
                digits+=i-fractional
            }
            if(digits==0)return false
            if(s.getOrNull(i)=='e'||s.getOrNull(i)=='E'){
                i++
                val sign=s.getOrNull(i)
                if(sign=='+'||sign=='-'||sign=='−')i++
                val exponent=i
                while(i<s.length&&s[i] in '0'..'9')i++
                if(i==exponent)return false
            }
            return true
        }
        while(i<s.length){
            spaces()
            if(i==s.length)break
            val c=s[i]
            if(operand){
                when(c){
                    '+','-','−' -> i++ // unary sign; Rust checks recursion/size
                    '(' -> {depth++;parens=true;i++}
                    else -> {if(!number())return null;operand=false}
                }
            }else{
                when(c){
                    ')' -> {if(depth<=0)return null;depth--;i++}
                    '+','-','−','*','×','/','÷','^' -> {
                        binary=true
                        // A bare date/range/phone like 12-23 or 12/23 is not a clear
                        // calculation. A real request prefix can still disambiguate it.
                        if(c in "+−*×÷^" ||
                            (c=='-'||c=='/')&&s.getOrNull(i-1)?.isWhitespace()==true&&s.getOrNull(i+1)?.isWhitespace()==true)
                            distinct=true
                        i+=if(c=='*'&&s.getOrNull(i+1)=='*')2 else 1
                        operand=true
                    }
                    else -> return null // no implicit multiplication, variables, text, assignments, etc.
                }
            }
        }
        if(operand||depth!=0)return null
        return Syntax(binary,distinct||parens&&binary)
    }

    // Named shorthand is a strictly syntactic lowering, not a second evaluator.
    // The Rust core receives only explicit arithmetic; semicolons distinguish list
    // arguments from decimal commas. No nesting of named functions or loose prose.
    private val convenience = Regex("""^(sum|mean|percent)\s*\((.*)\)$""", RegexOption.IGNORE_CASE)
    private const val LITERAL = """[+\-−]?(?:[0-9]+(?:[.,][0-9]*)?|[.,][0-9]+)(?:[eE][+\-−]?[0-9]+)?"""
    private val ofPercent = Regex("""^($LITERAL)\s*%\s+(?:от|of)\s+($LITERAL)$""", RegexOption.IGNORE_CASE)
    private fun lowerConvenience(value:String):String? {
        val percent=ofPercent.matchEntire(value)
        if(percent!=null)return "((${percent.groupValues[1]})/100)*(${percent.groupValues[2]})"
        val call=convenience.matchEntire(value)?:return null
        val name=call.groupValues[1].lowercase(java.util.Locale.ROOT)
        val items=call.groupValues[2].split(';').map(String::trim)
        val allowed=if(name=="percent")2..2 else 1..16
        if(items.size !in allowed||items.any{it.isEmpty()||syntax(it)==null})return null
        return when(name){
            "percent" -> "((${items[0]})/100)*(${items[1]})"
            "mean" -> items.joinToString("+",prefix="(",postfix=")/${items.size}"){"($it)"}
            else -> items.joinToString("+",prefix="(",postfix=")"){"($it)"}
        }
    }

    /** A complete expression used as a typed operand of an already explicit calculation.
     * Unlike ordinary chat routing, a single literal or fraction is unambiguous here. */
    internal fun arithmeticExpression(raw:String):String?{
        val value=raw.trim()
        if(value.isBlank()||value.length>NativeCalculator.MAX_INPUT_BYTES||
            value.toByteArray(Charsets.UTF_8).size>NativeCalculator.MAX_INPUT_BYTES||
            value.any{it=='\n'||it=='\r'||it=='`'||it=='\\'||it.isISOControl()&&it!='\t'})return null
        if(syntax(value)!=null)return value
        val lowered=lowerConvenience(value)?:return null
        return lowered.takeIf{it.toByteArray(Charsets.UTF_8).size<=NativeCalculator.MAX_INPUT_BYTES&&syntax(it)!=null}
    }

    /** Returns the exact expression to pass to Rust, never a partial extraction or rewrite. */
    fun parse(raw:String):String?{
        if(raw.isBlank()||raw.length>MAX_RAW_CHARS||raw.any{it=='\n'||it=='\r'||it=='`'||it=='\\'||it.isISOControl()&&it!='\t'})return null
        if(toolsForbidden(raw)||proofOrCode.containsMatchIn(raw))return null
        val text=raw.trim()
        val prefix=opener.find(text)
        val explicit=prefix!=null&&prefix.range.first==0
        var body=if(explicit)text.substring(prefix!!.range.last+1).trim() else text
        if(explicit)body=politeEnd.replace(body,"").trimEnd()
        val question=ending.find(body)
        val requestMarker=question?.value?.contains('=')==true
        if(question!=null)body=body.substring(0,question.range.first).trimEnd()
        if(body.isBlank()||body.length>NativeCalculator.MAX_INPUT_BYTES||body.toByteArray(Charsets.UTF_8).size>NativeCalculator.MAX_INPUT_BYTES)return null
        val lowered=lowerConvenience(body)
        if(lowered!=null)return arithmeticExpression(lowered)
        val parsed=syntax(body)?:return null
        if(!explicit&&(!parsed.binary||(!parsed.clearBare&&!requestMarker)))return null
        return body
    }

    /** A truthful local result; errors do not silently pretend to be a paid/model result. */
    fun format(expression:String,outcome:CalculatorOutcome):String=when(outcome){
        is CalculatorOutcome.Value -> {
            val value=if(outcome.denominator=="1")outcome.numerator else
                if(outcome.decimalExact)"${outcome.exactFraction} = ${outcome.decimal}" else
                    "${outcome.exactFraction} ≈ ${outcome.decimal}"
            // The input is already visible as the user's message. Do not repeat a very
            // long expression or interpret '*' as Markdown in the result.
            if(expression.length<=160&&syntax(expression)!=null)"`$expression` = **$value**" else "**Ответ:** $value"
        }
        is CalculatorOutcome.Error -> when(outcome.code){
            "division_by_zero" -> "Деление на ноль не определено."
            "domain" -> "Локальный калькулятор поддерживает только целые показатели степени. Ноль в нулевой степени не определён."
            "overflow" -> "Точный результат выходит за числовые пределы локального калькулятора."
            "limit" -> "Выражение превышает допустимую сложность локального калькулятора."
            "syntax","empty_input" -> "Не удалось разобрать выражение. Используй числа, явные операторы и скобки."
            "native_unavailable" -> "Локальный калькулятор недоступен на этом устройстве. Расчёт не выполнен."
            "invalid_utf8" -> "В выражении есть неподдерживаемые символы. Расчёт не выполнен."
            else -> "Локальный расчёт не выполнен из-за ошибки."
        }
    }
}
