package dev.lumen.chat

import java.math.BigInteger

/** Full-input deterministic calculator commands. No model-produced text, shell/code
 * execution or arbitrary expression extraction. The only evaluator is the native Rust
 * calculator; nearest-integer rounding is exact on its bounded rational result. */
internal object CalculatorSequence {
    enum class Operator(val symbol:String){ADD("+"),SUBTRACT("-"),MULTIPLY("*"),DIVIDE("/"),POWER("^")}
    sealed interface Step{
        data object RoundInteger:Step
        data object TruncateInteger:Step
        /** "Без запятой" alone does not choose between rounding and truncation. */
        data object WithoutDecimals:Step
        data class Apply(val op:Operator,val operand:String):Step
    }
    sealed interface Request{
        data class Plan(val first:String,val steps:List<Step>,val fromPreviousUser:Boolean=false,val fromPreviousValue:Boolean=false):Request
        data object Clarify:Request
    }
    data class Result(val text:String,val failed:Boolean=false,val value:CalculatorChatValue?=null)
    private const val MAX_STEPS=6
    private const val B="(?<![\\p{L}\\p{M}\\p{N}_])"
    private const val E="(?![\\p{L}\\p{M}\\p{N}_])"
    private val opts=RegexOption.IGNORE_CASE
    private val toolPrefix=Regex(
        """^(?:(?:а\s+)?(?:теперь|пожалуйста|please)\s*[, ]\s*)?(?:(?:можешь|можете|can\s+you|could\s+you)\s+)?(?:(?:провер(?:ь|ьте|ить)|перепровер(?:ь|ьте|ить)|посчитай(?:те)?|посчитать|пересчитай(?:те)?|пересчитать|вычисли(?:те)?|вычислить|рассчитай(?:те)?|рассчитать)(?:\s+(?:это|результат|ответ|свой\s+ответ|предыдущий\s+расч[её]т))?\s+(?:(?:на|через|с\s+помощью|при\s+помощи)\s+)?(?:встроенн\p{L}*\s+|локальн\p{L}*\s+)?калькулятор\p{L}*|(?:используй(?:те)?|воспользуйся|воспользуйтесь)\s+(?:встроенн\p{L}*\s+|локальн\p{L}*\s+)?калькулятор\p{L}*|(?:check|verify|calculate|compute|recalculate)(?:\s+it)?\s+(?:with|using|on)\s+(?:a\s+|the\s+)?calculator|use\s+(?:a\s+|the\s+)?calculator(?:\s+to\s+(?:check|verify|calculate))?)${E}\s*[:,]?\s*""",opts)
    private val reference=Regex("""^(?:(?:это|его|свой\s+ответ|предыдущий\s+ответ|предыдущий\s+расч[её]т|мой\s+пример|ответ|результат|этот\s+пример|для\s+этого|правильно\s+ли\s+это|it|that|the\s+result|the\s+answer|your\s+answer)(?:\s*,?\s*(?:пожалуйста|please))?)?$""",opts)
    private val lead=Regex("""^(?:(?:пожалуйста|please)\s*[, ]\s*)?(?:(?:можешь|можете|can\s+you|could\s+you)\s+)?(?:посчитай(?:те)?|посчитать|вычисли(?:те)?|вычислить|рассчитай(?:те)?|рассчитать|проверь(?:те)?|проверить|сколько(?:\s+будет)?|чему\s+равно|найди(?:те)?\s+значение|calculate|compute|evaluate|what\s+is|how\s+much\s+is)${E}\s*[:,]?\s*(?:(?:пример|выражение|expression)\s*[:：]?\s*)?""",opts)
    // The explicitly named tool can follow, as well as precede, the expression.
    // Strip only the exact trailing phrase, not arbitrary task text.
    private val toolSuffix=Regex("""\s+(?:на|через|с\s+помощью|при\s+помощи|with|using|on)\s+(?:(?:встроенн\p{L}*|локальн\p{L}*|the|a|an)\s+)?(?:калькулятор\p{L}*|calculator)$""",opts)
    private val firstCue=Regex("""^(?:сначала|сперва|first)\s*[:,]?\s*""",opts)
    private val mixed=Regex("""${B}(?:докажи\p{L}*|объясни\p{L}*|напиши\p{L}*|код\p{L}*|скрипт\p{L}*|программ\p{L}*|отправ\p{L}*|погода\p{L}*|расскажи\p{L}*|prove|explain|write|script|code|function|send|weather|search|browse)${E}|https?://""",opts)
    // A natural Russian continuation can put the prior-result object before the
    // supported verb: "полученное округли", "результат умножь". Only these exact
    // reference words may be consumed, never arbitrary leading prose.
    private const val RESULT_BEFORE="(?:полученное(?:\\s+(?:число|значение))?|получившееся(?:\\s+(?:число|значение))?|результат(?:\\s+деления)?|его)"
    private const val WITHOUT_DECIMALS="(?:без\\s+(?:запятой|дробной\\s+части|дробных\\s+знаков|десятичных\\s+знаков|знаков\\s+после\\s+запятой)|without\\s+(?:(?:a|the)\\s+)?(?:decimal\\s+point|decimals|fractional\\s+part))"
    private const val TRUNC_VERB="(?:отброс\\p{L}*|убер\\p{L}*|удал\\p{L}*|остав\\p{L}*|возьм\\p{L}*|усек\\p{L}*|truncate|trunc|drop|discard|remove|take)"
    private val continuation=Regex(
        """(?:\s*[,;]\s*|\s*\.\s+|\s+)(?:(?:и\s+затем|и\s+потом|затем|потом|после\s+этого|после|далее|и|and\s+then|then|and)\s+)*(?:$RESULT_BEFORE\s+)?(?=(?:округл\p{L}*|$TRUNC_VERB|умнож\p{L}*|раздел\p{L}*|подел\p{L}*|прибав\p{L}*|добав\p{L}*|вычт\p{L}*|отн\p{L}*|возвед\p{L}*|round|multiply|divide|add|subtract|raise)${E})""",opts)
    private val leadingResult=Regex("""^$RESULT_BEFORE\s+(?=(?:округл\p{L}*|$TRUNC_VERB|$WITHOUT_DECIMALS|умнож\p{L}*|раздел\p{L}*|подел\p{L}*|прибав\p{L}*|добав\p{L}*|вычт\p{L}*|отн\p{L}*|возвед\p{L}*)${E})""",opts)
    // A bare formatting cue can be its own step after a numeric expression or
    // separator. Do not split "округли результат без запятой" in the middle.
    private val withoutContinuation=Regex("""(?:\s*[,;]\s*|\s+(?:и\s+затем|затем|потом|далее|и|and\s+then|then|and)\s+|(?<=[0-9)])\s+)(?:$RESULT_BEFORE\s+)?(?=$WITHOUT_DECIMALS${E})""",opts)
    private val symbolicContinuation=Regex("""(?:\s*[,;]\s*(?=[+−*×/÷^-])|\s+(?:и\s+затем|затем|потом|далее|после\s+этого|and\s+then|then)\s+(?=[+−*×/÷^-]))""",opts)

    private const val ROUND="(?:округли(?:те|ть)?|round)"
    private const val TARGET="(?:результат\\p{L}*(?:\\s+деления)?|полученн\\p{L}*\\s+(?:числ\\p{L}*|значен\\p{L}*|результат\\p{L}*)|получивш\\p{L}*\\s+(?:числ\\p{L}*|значен\\p{L}*)|числ\\p{L}*|значен\\p{L}*|итог\\p{L}*|его|это|нему|него|it|(?:the\\s+)?(?:result|number|value))"
    private const val INTEGER="(?:(?:до|к)\\s+(?:ближайш\\p{L}*\\s+)?(?:цел\\p{L}*(?:\\s+числ\\p{L}*)?|единиц\\p{L}*|(?:0|нуля)\\s+знак\\p{L}*(?:\\s+после\\s+запятой)?)|to\\s+(?:(?:the|an?|nearest)\\s+)*(?:whole\\s+number|integer|0\\s+decimal\\s+places))"
    private val roundStep=Regex("""^$ROUND(?:\s+$TARGET)?\s+(?:$INTEGER|$WITHOUT_DECIMALS)$""",opts)
    private val roundFirst=Regex("""^$ROUND\s+(.+?)\s+(?:$INTEGER|$WITHOUT_DECIMALS)$""",opts)
    private val withoutStep=Regex("""^$WITHOUT_DECIMALS$""",opts)
    private val roundChoice=Regex("""^(?:округли(?:те|ть)?|округление|до\s+ближайшего\s+целого(?:\s+числа)?|round)$""",opts)
    private val truncateChoice=Regex("""^(?:отбрось(?:те)?|отбросить|без\s+округления|усечь|truncate|trunc)$""",opts)
    private const val FRACTION_PART="(?:дробн\\p{L}*\\s+част\\p{L}*|(?:вс[её]|цифр\\p{L}*|знак\\p{L}*|числ\\p{L}*)\\s+после\\s+запятой|десятичн\\p{L}*\\s+част\\p{L}*)"
    private val truncateStep=Regex("""^(?:(?:отбрось(?:те)?|отбросить|убери(?:те)?|убрать|удали(?:те)?|удалить|усеки(?:те)?|усечь)\s+(?:$TARGET\s+)?$FRACTION_PART(?:\s+$TARGET)?|(?:оставь(?:те)?|оставить|возьми(?:те)?|взять)\s+(?:только\s+)?целую\s+часть(?:\s+$TARGET)?|(?:truncate|trunc)(?:\s+$TARGET)?(?:\s+to\s+(?:(?:an?|the)\s+)?(?:integer|whole\s+number))?|(?:drop|discard|remove)\s+(?:the\s+)?(?:fractional|decimal)\s+part(?:\s+of\s+$TARGET)?|take\s+(?:the\s+)?integer\s+part(?:\s+of\s+$TARGET)?)$""",opts)
    private val divideBase=Regex("""^(?:раздели(?:те|ть)?|подели(?:те|ть)?|divide)\s+(.+?)\s+(?:на|by)\s+(.+)$""",opts)
    private val divideInfix=Regex("""^(.+?)\s+(?:разделить\s+на|поделить\s+на|divided\s+by)\s+(.+)$""",opts)
    private val multiplyBase=Regex("""^(?:умнож(?:ь|ьте|ить)|multiply)\s+(.+?)\s+(?:на|by)\s+(.+)$""",opts)
    private val multiplyInfix=Regex("""^(.+?)\s+(?:умножить\s+на|multiplied\s+by)\s+(.+)$""",opts)
    private val addBase=Regex("""^(?:сложи(?:те|ть)?|add)\s+(.+?)\s+(?:и|and)\s+(.+)$""",opts)
    private val addToBase=Regex("""^(?:прибав(?:ь|ьте|ить)|добав(?:ь|ьте|ить)|add)\s+(.+?)\s+(?:к|to)\s+(.+)$""",opts)
    private val subtractBase=Regex("""^(?:выч(?:ти|тите|есть)|отними(?:те)?|отнять|subtract)\s+(.+?)\s+(?:из|от|from)\s+(.+)$""",opts)
    private val plusInfix=Regex("""^(.+?)\s+(?:плюс|plus)\s+(.+)$""",opts)
    private val minusInfix=Regex("""^(.+?)\s+(?:минус|minus)\s+(.+)$""",opts)
    private val percentOf=Regex("""^(.+?)\s*(?:%|процент(?:а|ов)?|percent)\s*(?:от|of)\s+(.+)$""",opts)

    private val multiplyStep=Regex("""^(?:умнож(?:ь|ьте|ить)|multiply)(?:\s+$TARGET)?\s+(?:на|by)\s+(.+)$""",opts)
    private val divideStep=Regex("""^(?:раздели(?:те|ть)?|подели(?:те|ть)?|divide)(?:\s+$TARGET)?\s+(?:на|by)\s+(.+)$""",opts)
    private val addBefore=Regex("""^(?:прибав(?:ь|ьте|ить)|добав(?:ь|ьте|ить)|add)\s+(?:к|to)\s+$TARGET\s+(.+)$""",opts)
    private val addAfter=Regex("""^(?:прибав(?:ь|ьте|ить)|добав(?:ь|ьте|ить)|add)\s+(.+?)\s+(?:к|to)\s+$TARGET$""",opts)
    private val addStep=Regex("""^(?:прибав(?:ь|ьте|ить)|добав(?:ь|ьте|ить)|add)\s+(.+)$""",opts)
    private val subtractBefore=Regex("""^(?:выч(?:ти|тите|есть)|отними(?:те)?|отнять|subtract)\s+(?:из|от|from)\s+$TARGET\s+(.+)$""",opts)
    private val subtractAfter=Regex("""^(?:выч(?:ти|тите|есть)|отними(?:те)?|отнять|subtract)\s+(.+?)\s+(?:из|от|from)\s+$TARGET$""",opts)
    private val subtractStep=Regex("""^(?:выч(?:ти|тите|есть)|отними(?:те)?|отнять|subtract)\s+(.+)$""",opts)
    private val powerStep=Regex("""^(?:возведи(?:те)?|возвести|raise)(?:\s+$TARGET)?\s+(?:в\s+степень|to\s+(?:the\s+)?power(?:\s+of)?)\s+(.+)$""",opts)
    private val largeQuotient=Regex("""^[+-−]?\d{5,}\s*/\s*[+-−]?\d{3,}$""")

    private fun safe(raw:String):Boolean=raw.length in 1..4300&&!CalculatorIntent.toolsForbidden(raw)&&!mixed.containsMatchIn(raw)&&
        !raw.any{it=='`'||it=='\\'||it=='{'||it=='}'||it=='['||it==']'||it=='<'||it=='>'||it=='"'||it.isISOControl()&&it !in "\r\n\t"}
    private fun clean(raw:String):String=raw.trim().trimEnd('?', '!', '.', ',',';').trim()
    private fun normalize(raw:String):String=raw.trim().replace(Regex("[\\t\\r\\n]+")," ")
    private fun expr(raw:String):String?=CalculatorIntent.arithmeticExpression(raw)
    private fun binary(left:String,right:String,op:Operator):String?{
        val a=expr(left)?:return null;val b=expr(right)?:return null
        return expr("($a)${op.symbol}($b)")
    }
    private data class Base(val expression:String,val natural:Boolean,val rounded:Boolean=false)
    private fun base(raw:String):Base?{
        val part=clean(firstCue.replaceFirst(raw,""))
        val rounded=roundFirst.matchEntire(part)
        if(rounded!=null){
            val value=expr(rounded.groupValues[1])?:return null
            return Base(value,true,true)
        }
        // "17% от 230" is an explicit complete arithmetic construction and
        // does not need a model to translate it. The exact native evaluator
        // receives the mathematical product divided by 100.
        percentOf.matchEntire(part)?.let{m->
            val fraction=expr(m.groupValues[1])?:return null
            val total=expr(m.groupValues[2])?:return null
            return expr("($total)*($fraction)/100")?.let{Base(it,true)}
        }
        val variants=listOf(
            divideBase to Operator.DIVIDE,divideInfix to Operator.DIVIDE,
            multiplyBase to Operator.MULTIPLY,multiplyInfix to Operator.MULTIPLY,
            addBase to Operator.ADD,addToBase to Operator.ADD,
            plusInfix to Operator.ADD,minusInfix to Operator.SUBTRACT
        )
        for((pattern,op)in variants){
            val m=pattern.matchEntire(part)?:continue
            val joined=binary(m.groupValues[1],m.groupValues[2],op)?:return null
            return Base(joined,true)
        }
        subtractBase.matchEntire(part)?.let{m->
            // "вычти B из A" is A-B, not B-A.
            return binary(m.groupValues[2],m.groupValues[1],Operator.SUBTRACT)?.let{Base(it,true)}
        }
        return expr(part)?.let{Base(it,false)}
    }

    private fun split(raw:String):List<String>{
        val pieces=ArrayList<String>()
        val matches=(continuation.findAll(raw).toList()+symbolicContinuation.findAll(raw).toList()+withoutContinuation.findAll(raw).toList()).sortedBy{it.range.first}
        var at=0
        for(m in matches){
            if(m.range.first<at)continue
            val part=clean(raw.substring(at,m.range.first))
            if(part.isEmpty())return emptyList()
            pieces.add(part)
            if(pieces.size>MAX_STEPS)return emptyList()
            at=m.range.last+1
        }
        val last=clean(raw.substring(at))
        if(last.isEmpty())return emptyList()
        pieces.add(last)
        // A formatting cue immediately following an explicit round command is
        // part of that command, not a second ambiguous rounding operation.
        val merged=ArrayList<String>()
        for(piece in pieces){
            val combined=merged.lastOrNull()?.let{"$it $piece"}
            if(withoutStep.matches(piece)&&combined!=null&&(roundStep.matches(combined)||roundFirst.matches(combined)))
                merged[merged.lastIndex]=combined
            else merged.add(piece)
        }
        return merged
    }
    private fun step(raw:String):Step?{
        val part=leadingResult.replaceFirst(raw,"")
        if(roundStep.matches(part))return Step.RoundInteger
        if(truncateStep.matches(part))return Step.TruncateInteger
        if(withoutStep.matches(part))return Step.WithoutDecimals
        // Explicit symbolic operation on the immediately preceding exact result.
        val symbol=when(part.firstOrNull()){
            '+'->Operator.ADD;'-','−'->Operator.SUBTRACT;'*','×'->Operator.MULTIPLY;'/', '÷'->Operator.DIVIDE;'^'->Operator.POWER;else->null
        }
        if(symbol!=null){
            val op=if(part.startsWith("**"))Operator.POWER else symbol
            val skip=if(part.startsWith("**"))2 else 1
            return expr(part.substring(skip))?.let{Step.Apply(op,it)}
        }
        val variants=listOf(
            multiplyStep to Operator.MULTIPLY,divideStep to Operator.DIVIDE,
            addBefore to Operator.ADD,addAfter to Operator.ADD,addStep to Operator.ADD,
            subtractBefore to Operator.SUBTRACT,subtractAfter to Operator.SUBTRACT,subtractStep to Operator.SUBTRACT,
            powerStep to Operator.POWER
        )
        for((pattern,op)in variants){
            val m=pattern.matchEntire(part)?:continue
            return expr(m.groupValues[1])?.let{Step.Apply(op,it)}
        }
        return null
    }
    /** A formatting cue and an immediately adjacent explicit rounding choice
     * refer to the same integer conversion, not two different operations.
     * Never merge across an arithmetic step (whose intermediate value matters). */
    private fun coalesceIntegerChoices(steps:List<Step>):List<Step>{
        val result=ArrayList<Step>(steps.size)
        val explicit=listOf(Step.RoundInteger,Step.TruncateInteger)
        for(step in steps){
            val prior=result.lastOrNull()
            when{
                step in explicit&&prior==Step.WithoutDecimals->result[result.lastIndex]=step
                step==Step.WithoutDecimals&&(prior in explicit||prior==Step.WithoutDecimals)->Unit
                else->result.add(step)
            }
        }
        return result
    }
    private fun plan(raw:String,allowSingle:Boolean):Request.Plan?{
        val text=clean(firstCue.replaceFirst(lead.replaceFirst(raw,""),""))
        if(text.isBlank())return null
        val parts=split(text)
        if(parts.isEmpty())return null
        val initial=base(parts.first())?:return null
        val steps=ArrayList<Step>()
        if(initial.rounded)steps.add(Step.RoundInteger)
        for(part in parts.drop(1)){steps.add(step(part)?:return null)}
        val resolved=coalesceIntegerChoices(steps)
        if(resolved.size>MAX_STEPS||resolved.count{it==Step.WithoutDecimals}>1)return null
        if(!allowSingle&&!initial.natural&&resolved.isEmpty())return null
        return Request.Plan(initial.expression,resolved)
    }

    private fun continuationSteps(raw:String):List<Step>?{
        val clauses=split(raw)
        if(clauses.isEmpty()||clauses.size>MAX_STEPS)return null
        return clauses.mapNotNull(::step).takeIf{it.size==clauses.size}?.let(::coalesceIntegerChoices)
    }

    /** Explicit tool request with no usable expression is a local clarification, not
     * an invitation to guess, run the model's answer, or spend model tokens. */
    fun parse(raw:String):Request?{
        if(!safe(raw))return null
        val original=normalize(raw)
        val prefix=toolPrefix.find(original)
        val suffix=if(prefix==null)toolSuffix.find(clean(original))else null
        val value=if(suffix!=null)clean(original).substring(0,suffix.range.first).trim()else original
        if(prefix!=null){
            val body=clean(value.substring(prefix.range.last+1))
            if(reference.matches(body))return Request.Clarify
            val direct=plan(body,true)
            if(direct!=null)return direct
            // Do not guess missing inputs or unsupported ordered/rounding requests.
            // A substantive simple verbal request may use the caller's separately
            // authorized strict single-expression model planner, never arbitrary code.
            if(step(body)!=null||Regex("""(?iu)округл|round|затем|потом|после|далее|then|step""").containsMatchIn(body))
                return Request.Clarify
            return null
        }
        if(suffix!=null)return plan(value,true)
        // Long, non-date-shaped numeric quotients are unambiguous: a bare 1/2 or
        // 12/23 remains ambiguous, but 1737281/2781 is a direct local calculation.
        clean(value).takeIf(largeQuotient::matches)?.let(::expr)?.let{return Request.Plan(it,emptyList())}
        return plan(value,false)?:if(continuationSteps(value)!=null)Request.Clarify else null
    }

    private fun previousExpression(value:CalculatorChatValue):String =
        if(value.denominator=="1")value.numerator else "(${value.numerator}/${value.denominator})"

    /** Only the immediately prior real USER request or validated native exact result
     * is eligible. Assistant prose is never passed into this function. */
    fun resolve(current:String,previousUser:String?,previousValue:CalculatorChatValue?=null):Request?{
        if(!safe(current))return null
        val parsed=parse(current)
        if(parsed is Request.Plan)return parsed
        val prefix=toolPrefix.find(normalize(current))
        val body=clean(if(prefix!=null)normalize(current).substring(prefix.range.last+1) else normalize(current))
        val exact=validatedCalculatorChatValue(previousValue)
        fun priorUserPlan():Request.Plan?=previousUser?.takeIf(::safe)?.let{raw->
            parse(raw) as? Request.Plan?:CalculatorIntent.parse(raw)?.let{Request.Plan(it,emptyList())}
                ?:clean(raw).takeIf(largeQuotient::matches)?.let(::expr)?.let{Request.Plan(it,emptyList())}
        }
        if(prefix!=null&&reference.matches(body)){
            // Prefer a complete re-evaluation of the actual previous user request.
            return priorUserPlan()?.copy(fromPreviousUser=true)
                ?:exact?.let{Request.Plan(previousExpression(it),emptyList(),fromPreviousValue=true)}
                ?:Request.Clarify
        }
        // A clear operation-only continuation uses a genuine typed local fraction,
        // or recomputes the complete immediately prior USER arithmetic request. Do
        // not recover values from intervening model statements, even if they look exact.
        val next=continuationSteps(body)
        // The immediately prior USER requested "без запятой", and its two paths
        // did not establish one exact result. A single explicit rounding choice
        // resolves that step IN PLACE, rather than appending another operation
        // after both old branches. Subsequent arithmetic steps are preserved.
        // Never reinterpret a selected typed result or extract from assistant prose.
        if(exact==null){
            val choice=when{
                next?.size==1&&next.single() in listOf(Step.RoundInteger,Step.TruncateInteger)->next.single()
                roundChoice.matches(body)->Step.RoundInteger
                truncateChoice.matches(body)->Step.TruncateInteger
                else->null
            }
            if(choice!=null){
                val prior=priorUserPlan()
                if(prior!=null&&prior.steps.count{it==Step.WithoutDecimals}==1)
                    return prior.copy(steps=prior.steps.map{if(it==Step.WithoutDecimals)choice else it},fromPreviousUser=true)
            }
        }
        if(next!=null){
            if(exact!=null)return Request.Plan(previousExpression(exact),next,fromPreviousValue=true)
            val prior=priorUserPlan()
            if(prior!=null&&prior.steps.size+next.size<=MAX_STEPS)
                return prior.copy(steps=coalesceIntegerChoices(prior.steps+next),fromPreviousUser=true)
            return Request.Clarify
        }
        return parsed
    }

    private val bounded=Regex("-?(?:0|[1-9][0-9]{0,38})")
    private val positive=Regex("[1-9][0-9]{0,38}")
    private val max=BigInteger("170141183460469231731687303715884105727")
    private fun rational(value:CalculatorOutcome.Value):Pair<BigInteger,BigInteger>?{
        if(!bounded.matches(value.numerator)||!positive.matches(value.denominator)||value.numerator=="-0")return null
        val n=BigInteger(value.numerator);val d=BigInteger(value.denominator)
        return (n to d).takeIf{n.abs()<=max&&d<=max}
    }
    /** Nearest integer, exact ties away from zero (HALF_UP for signed rationals). No
     * Double/float approximation or decimal preview drives the rounding decision. */
    internal fun roundInteger(value:CalculatorOutcome.Value):CalculatorOutcome.Value?{
        val (n,d)=rational(value)?:return null
        val qr=n.divideAndRemainder(d)
        val rounded=if(qr[1].abs().shiftLeft(1)>=d)qr[0].add(BigInteger.valueOf(n.signum().toLong()))else qr[0]
        if(rounded.abs()>max)return null
        val s=rounded.toString()
        return CalculatorOutcome.Value(s,"1",s,true)
    }
    /** Drop the fractional part toward zero, including signed negative values. */
    internal fun truncateInteger(value:CalculatorOutcome.Value):CalculatorOutcome.Value?{
        val (n,d)=rational(value)?:return null
        val s=n.divide(d).toString()
        return CalculatorOutcome.Value(s,"1",s,true)
    }
    private fun errorResult(expression:String,outcome:CalculatorOutcome.Error):Result{
        val technical=outcome.code in setOf("native_unavailable","bridge_protocol","invalid_pointer","internal","bridge_output_limit")
        return Result(CalculatorIntent.format(expression,outcome),failed=technical)
    }
    private fun display(value:CalculatorOutcome.Value):String=if(value.denominator=="1")value.numerator else
        if(value.decimalExact)"${value.exactFraction} = ${value.decimal}" else "${value.exactFraction} ≈ ${value.decimal}"
    private fun operand(value:CalculatorOutcome.Value):String=if(value.denominator=="1")value.numerator else "${value.numerator}/${value.denominator}"

    /** Every arithmetic operation executes real local Rust using only validated input
     * and prior exact native fractions. A rounding step is local exact integer math.
     * Native errors stop the sequence; no invented result or paid fallback. */
    fun execute(request:Request,evaluate:(String)->CalculatorOutcome=NativeCalculator::evaluate,
                check:()->Unit={},progress:(String)->Unit={}):Result{
        check()
        if(request==Request.Clarify)return Result("Напиши само выражение или шаги расчёта. Например: раздели 1737281 на 2781, округли результат до целого и умножь на 5.")
        request as Request.Plan
        if(request.steps.size>MAX_STEPS||request.steps.count{it==Step.WithoutDecimals}>1||expr(request.first)==null)
            return Result("Не удалось разобрать весь расчёт. Укажи выражение и точные шаги.")
        progress("Вычисляю выражение на устройстве")
        val first=evaluate(request.first);check()
        if(first is CalculatorOutcome.Error)return errorResult(request.first,first)
        val initial=first as CalculatorOutcome.Value
        if(rational(initial)==null)return Result("Локальный калькулятор вернул некорректный результат.",true)
        if(Step.WithoutDecimals in request.steps){
            fun chosen(step:Step)=request.copy(steps=request.steps.map{if(it==Step.WithoutDecimals)step else it})
            val truncated=executeResolved(chosen(Step.TruncateInteger),initial,evaluate,check,progress)
            check()
            val rounded=executeResolved(chosen(Step.RoundInteger),initial,evaluate,check,progress)
            // Both branches were actually computed. Never persist one arbitrary
            // answer for a follow-up when the user's rounding convention is unclear.
            val common=truncated.value?.takeIf{it==rounded.value&&!truncated.failed&&!rounded.failed}
            return Result("«Без запятой» можно понять двумя способами:\n\n**Если отбросить дробную часть:**\n\n${truncated.text}\n\n**Если округлить до ближайшего целого:**\n\n${rounded.text}" +
                if(common==null)"\n\nКакой способ имелся в виду?" else "\n\nОба способа дают один и тот же итог.",
                failed=truncated.failed||rounded.failed,value=common)
        }
        return executeResolved(request,initial,evaluate,check,progress)
    }
    private fun executeResolved(request:Request.Plan,initial:CalculatorOutcome.Value,evaluate:(String)->CalculatorOutcome,
                                check:()->Unit,progress:(String)->Unit):Result{
        var value=initial
        val lines=ArrayList<String>()
        if(request.steps.isEmpty()){
            progress("Вычисление завершено")
            val answer=CalculatorIntent.format(request.first,value)
            val prefix=when{
                request.fromPreviousUser->"Проверил выражение из твоего предыдущего сообщения локальным калькулятором.\n\n"
                request.fromPreviousValue->"Проверил сохранённый точный результат предыдущего локального расчёта.\n\n"
                else->""
            }
            return Result(prefix+answer,value=validatedCalculatorChatValue(CalculatorChatValue(value.numerator,value.denominator)))
        }
        fun short(expression:String)=if(expression.length<=180)"`$expression`" else "Исходное выражение"
        lines.add("1. ${short(request.first)} = ${display(value)}")
        for((i,step)in request.steps.withIndex()){
            check()
            when(step){
                Step.RoundInteger->{
                    progress("Округляю точную дробь до целого")
                    val next=roundInteger(value)?:return Result("Не удалось округлить результат в допустимых пределах.",true)
                    lines.add("${i+2}. Округляем до ближайшего целого: **${next.numerator}**.")
                    value=next
                }
                Step.TruncateInteger->{
                    progress("Отбрасываю дробную часть")
                    val next=truncateInteger(value)?:return Result("Не удалось отбросить дробную часть.",true)
                    lines.add("${i+2}. Отбрасываем дробную часть (к нулю): **${next.numerator}**.")
                    value=next
                }
                Step.WithoutDecimals->return Result("Уточни, нужно округлить или отбросить дробную часть.")
                is Step.Apply->{
                    val input=expr(step.operand)?:return Result("Не удалось разобрать следующий шаг. Расчёт остановлен.")
                    val expression="(${operand(value)})${step.op.symbol}($input)"
                    progress("Выполняю следующий шаг расчёта")
                    val next=evaluate(expression);check()
                    if(next is CalculatorOutcome.Error){
                        val error=errorResult(expression,next)
                        return Result(lines.joinToString("\n")+"\n\n"+error.text,error.failed)
                    }
                    val result=next as CalculatorOutcome.Value
                    if(rational(result)==null)return Result("Локальный калькулятор вернул некорректный результат.",true)
                    lines.add("${i+2}. ${short(expression)} = ${display(result)}")
                    value=result
                }
            }
        }
        check();progress("Вычисление завершено")
        val prefix=when{
            request.fromPreviousUser->"Проверил расчёт из твоего предыдущего сообщения.\n\n"
            request.fromPreviousValue->"Продолжаю с точного результата предыдущего локального расчёта.\n\n"
            else->""
        }
        val roundNote=if(request.steps.any{it==Step.RoundInteger})" Округление: ближайшее целое, ровно половина — от нуля." else ""
        return Result(prefix+lines.joinToString("\n")+"\n\n**Ответ: ${display(value)}.**\n\nРасчёт выполнен локально.$roundNote",
            value=validatedCalculatorChatValue(CalculatorChatValue(value.numerator,value.denominator)))
    }
}
