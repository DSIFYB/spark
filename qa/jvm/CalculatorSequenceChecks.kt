package dev.lumen.chat

fun main(args:Array<String>){
    val variants=listOf(
        "раздели 1737281 на 2781, округли до целого, умножь на 5",
        "Раздели 1737281 на 2781, полученное округли до целого и умножь на 5",
        "Раздели 1737281 на 2781. Округли полученное число до целого и умножь его на 5.",
        "1737281/2781 округли до целого числа и умножь на 5",
        "посчитай 1737281 / 2781, округли результат до целого и умножь его на 5",
        "1737281 разделить на 2781, затем округлить до целого числа, затем умножить на 5",
        "Divide 1737281 by 2781, round to nearest integer, then multiply by 5",
        "округли 1737281/2781 до целого, затем умножь на 5",
        "проверь калькулятором: раздели 1737281 на 2781, округли результат до целого, умножь на 5",
        "1737281/2781, округли до ближайшего целого, затем ×5"
    )
    val exact=variants.first()
    for((i,raw)in variants.withIndex()){
        val plan=CalculatorSequence.parse(raw) as? CalculatorSequence.Request.Plan?:error("Missing plan $i: $raw")
        // Infix division may be expressed as an initial 1737281 and a first Divide step.
        check(plan.steps.takeLast(2)==listOf(CalculatorSequence.Step.RoundInteger,CalculatorSequence.Step.Apply(CalculatorSequence.Operator.MULTIPLY,"5"))){"Unexpected plan $i: $plan"}
        check(plan.first.contains("1737281"))
    }
    val rejected=listOf(
        "без калькулятора раздели 1737281 на 2781, округли до целого, умножь на 5",
        "раздели 1737281 на 2781, округли до десятых, умножь на 5",
        "реши x^2+2x+1=0","докажи формулу", "вычисли интеграл",
        "раздели 2 на 3, затем отправь сообщение", "раздели 2 на 3 и расскажи историю",
        "раздели 2 на 3, умножь на x", "раздели 2 на 3, затем открой сайт https://example.com",
        "1/2","2026-12-23","привет","2+3",
        "проверь калькулятором без калькулятора","проверь калькулятором и напиши код",
        "проверь калькулятором `2+3`","проверь калькулятором 2+3 и расскажи о биологии"
    )
    for(raw in rejected)check(CalculatorSequence.parse(raw)==null){"Unwanted sequence: $raw"}
    check(CalculatorSequence.parse("проверь калькулятором")===CalculatorSequence.Request.Clarify)
    check(CalculatorSequence.parse("посчитай на калькуляторе")===CalculatorSequence.Request.Clarify)
    check(CalculatorSequence.parse("проверь через калькулятор")===CalculatorSequence.Request.Clarify)
    check(CalculatorSequence.parse("проверь через калькулятор: 2+3") is CalculatorSequence.Request.Plan)
    check(CalculatorSequence.parse("посчитай на калькуляторе двадцать плюс пять")==null)
    val follow=CalculatorSequence.resolve("проверь через калькулятор",exact) as CalculatorSequence.Request.Plan
    check(follow.fromPreviousUser&&follow.steps.size==2)
    check(CalculatorSequence.resolve("проверь калькулятором","погода в Москве")===CalculatorSequence.Request.Clarify)
    check(CalculatorSequence.resolve("проверь калькулятором",null)===CalculatorSequence.Request.Clarify)
    check(CalculatorSequence.resolve("проверь калькулятором","1737281/2781") is CalculatorSequence.Request.Plan)
    check(CalculatorSequence.resolve("проверь калькулятором","2026-12-23")===CalculatorSequence.Request.Clarify)
    val continuation=CalculatorSequence.resolve("умножь результат на 5",null,CalculatorChatValue("625","1")) as CalculatorSequence.Request.Plan
    check(continuation.fromPreviousValue&&continuation.first=="625"&&continuation.steps.single()==CalculatorSequence.Step.Apply(CalculatorSequence.Operator.MULTIPLY,"5"))
    check(CalculatorSequence.resolve("умножь результат на 5",null,null)===CalculatorSequence.Request.Clarify)
    check(CalculatorSequence.resolve("умножь результат на 5",null,CalculatorChatValue("2","0"))===CalculatorSequence.Request.Clarify)
    val bare=CalculatorSequence.parse("1737281/2781") as CalculatorSequence.Request.Plan
    check(bare.first=="1737281/2781"&&bare.steps.isEmpty())
    val previousOnly=CalculatorSequence.resolve("округли до целого и умножь на 5","1737281/2781",null) as CalculatorSequence.Request.Plan
    check(previousOnly.fromPreviousUser&&previousOnly.first=="1737281/2781"&&previousOnly.steps.size==2)
    check(CalculatorSequence.resolve("округли до целого и умножь на 5","не знаю число",null)===CalculatorSequence.Request.Clarify)
    val checked=CalculatorSequence.resolve("проверь калькулятором",null,CalculatorChatValue("3","2")) as CalculatorSequence.Request.Plan
    check(checked.fromPreviousValue&&checked.first=="(3/2)"&&checked.steps.isEmpty())
    check(CalculatorSequence.resolve("не используй калькулятор, умножь на 5",null,CalculatorChatValue("625","1"))==null)
    fun value(n:String,d:String,dec:String=n,exact:Boolean=d=="1")=CalculatorOutcome.Value(n,d,dec,exact)
    for((n,d,rounded)in listOf(Triple("3","2","2"),Triple("-3","2","-2"),Triple("1","2","1"),Triple("-1","2","-1"),
        Triple("4","3","1"),Triple("-4","3","-1"),Triple("0","1","0"),Triple("170141183460469231731687303715884105727","1","170141183460469231731687303715884105727"))){
        check(CalculatorSequence.roundInteger(value(n,d))?.numerator==rounded)
    }
    check(CalculatorSequence.roundInteger(value("4","0"))==null)
    val calls=ArrayList<String>()
    val plan=CalculatorSequence.parse(exact) as CalculatorSequence.Request.Plan
    val mocked=CalculatorSequence.execute(plan,evaluate={expression->
        calls.add(expression)
        when(expression){
            "(1737281)/(2781)"->value("1737281","2781","624.696512046026609133405609",false)
            "(625)*(5)"->value("3125","1")
            else->error("unexpected arithmetic call $expression")
        }
    })
    check(calls==listOf("(1737281)/(2781)","(625)*(5)"))
    check(!mocked.failed&&mocked.value==CalculatorChatValue("3125","1")&&"625" in mocked.text&&"3125" in mocked.text&&"от нуля" in mocked.text)
    check(CalculatorSequence.execute(CalculatorSequence.Request.Clarify,evaluate={error("must not evaluate")}).value==null)
    val failure=CalculatorSequence.execute(plan,evaluate={CalculatorOutcome.Error("native_unavailable","missing")})
    check(failure.failed&&failure.value==null)
    val ambiguous="посчитай 1837372817371889198888/322, без запятой и умножь на 3"
    val ambiguousPlan=CalculatorSequence.parse(ambiguous) as? CalculatorSequence.Request.Plan?:error("Screenshot arithmetic not parsed")
    check(ambiguousPlan.steps==listOf(CalculatorSequence.Step.WithoutDecimals,CalculatorSequence.Step.Apply(CalculatorSequence.Operator.MULTIPLY,"3")))
    val variantCases=mapOf(
        "посчитай 7/2 без запятой и умножь на 3" to CalculatorSequence.Step.WithoutDecimals,
        "посчитай 7/2 и без дробной части, затем умножь на 3" to CalculatorSequence.Step.WithoutDecimals,
        "раздели 7 на 2, отбрось дробную часть и умножь на 3" to CalculatorSequence.Step.TruncateInteger,
        "посчитай -7/2, оставь только целую часть, потом умножь на 3" to CalculatorSequence.Step.TruncateInteger,
        "вычисли 7/2, убери всё после запятой и умножь на 3" to CalculatorSequence.Step.TruncateInteger,
        "посчитай 7/2, округли результат без запятой и умножь на 3" to CalculatorSequence.Step.RoundInteger,
        "округли 7/2 без запятой, умножь на 3" to CalculatorSequence.Step.RoundInteger,
        "Divide 7 by 2, without decimals, multiply by 3" to CalculatorSequence.Step.WithoutDecimals,
        "Divide -7 by 2, truncate, then multiply by 3" to CalculatorSequence.Step.TruncateInteger
    )
    for((raw,expected)in variantCases){
        val actual=CalculatorSequence.parse(raw) as? CalculatorSequence.Request.Plan?:error("Missing integer plan: $raw")
        check(actual.steps.first()==expected){"Unexpected rounding for $raw: $actual"}
    }
    val largeCalls=ArrayList<String>()
    val large=CalculatorSequence.execute(ambiguousPlan,evaluate={expression->
        largeCalls.add(expression)
        when(expression){
            "1837372817371889198888/322"->{
                val n=java.math.BigInteger("1837372817371889198888");val d=java.math.BigInteger("322")
                val gcd=n.gcd(d)
                CalculatorOutcome.Value(n.divide(gcd).toString(),d.divide(gcd).toString(),"5706126762024500617.664596273291925465838509",false)
            }
            "(5706126762024500617)*(3)"->value(java.math.BigInteger("5706126762024500617").multiply(java.math.BigInteger("3")).toString(),"1")
            "(5706126762024500618)*(3)"->value(java.math.BigInteger("5706126762024500618").multiply(java.math.BigInteger("3")).toString(),"1")
            else->error("unexpected large call $expression")
        }
    })
    check(largeCalls.size==3&&large.value==null&&!large.failed)
    check("17118380286073501851" in large.text&&"17118380286073501854" in large.text)
    val selectedTrunc=CalculatorSequence.resolve("отбрось дробную часть",ambiguous,null) as? CalculatorSequence.Request.Plan
        ?:error("Explicit truncation choice lost")
    val selectedRound=CalculatorSequence.resolve("округли",ambiguous,null) as? CalculatorSequence.Request.Plan
        ?:error("Explicit round choice lost")
    check(selectedTrunc.fromPreviousUser&&selectedTrunc.steps==listOf(CalculatorSequence.Step.TruncateInteger,CalculatorSequence.Step.Apply(CalculatorSequence.Operator.MULTIPLY,"3")))
    check(selectedRound.fromPreviousUser&&selectedRound.steps==listOf(CalculatorSequence.Step.RoundInteger,CalculatorSequence.Step.Apply(CalculatorSequence.Operator.MULTIPLY,"3")))
    check(CalculatorSequence.resolve("без округления",ambiguous,null)==selectedTrunc)
    check(CalculatorSequence.resolve("первый",ambiguous,null)==null)
    check(CalculatorSequence.resolve("округли без калькулятора",ambiguous,null)==null)
    val oneExact=CalculatorChatValue("9","1")
    val newRound=CalculatorSequence.resolve("округли до целого",ambiguous,oneExact) as CalculatorSequence.Request.Plan
    check(newRound.fromPreviousValue&&newRound.first=="9"&&newRound.steps==listOf(CalculatorSequence.Step.RoundInteger))
    println("PASS explicit rounding-choice follow-up replaces ambiguous step; typed result and no-tools boundaries preserved.")
    check(CalculatorSequence.truncateInteger(value("-7","2"))?.numerator=="-3")
    check(CalculatorSequence.roundInteger(value("-7","2"))?.numerator=="-4")
    val explicitNearest=CalculatorSequence.parse("посчитай -7/2, без запятой, округли до целого и умножь на 3") as CalculatorSequence.Request.Plan
    val explicitTrunc=CalculatorSequence.parse("посчитай -7/2, отбрось дробную часть, без запятой и умножь на 3") as CalculatorSequence.Request.Plan
    check(explicitNearest.steps==listOf(CalculatorSequence.Step.RoundInteger,CalculatorSequence.Step.Apply(CalculatorSequence.Operator.MULTIPLY,"3")))
    check(explicitTrunc.steps==listOf(CalculatorSequence.Step.TruncateInteger,CalculatorSequence.Step.Apply(CalculatorSequence.Operator.MULTIPLY,"3")))
    fun signedMock(expression:String):CalculatorOutcome=when(expression){
        "-7/2"->CalculatorOutcome.Value("-7","2","-3.5",true)
        "(-4)*(3)"->value("-12","1")
        "(-3)*(3)"->value("-9","1")
        else->error("unexpected signed arithmetic $expression")
    }
    check(CalculatorSequence.execute(explicitNearest,::signedMock).value==CalculatorChatValue("-12","1"))
    check(CalculatorSequence.execute(explicitTrunc,::signedMock).value==CalculatorChatValue("-9","1"))
    val separate=CalculatorSequence.parse("посчитай 7/2, без запятой и умножь на 3, округли до целого") as CalculatorSequence.Request.Plan
    check(separate.steps==listOf(CalculatorSequence.Step.WithoutDecimals,CalculatorSequence.Step.Apply(CalculatorSequence.Operator.MULTIPLY,"3"),CalculatorSequence.Step.RoundInteger))
    println("PASS explicit adjacent rounding preference removes unnecessary ambiguity, negative truncation/nearest correct; arithmetic boundaries unchanged.")
    check(CalculatorSequence.parse("посчитай 7/2 без калькулятора, без запятой и умножь на 3")==null)
    check(CalculatorSequence.parse("посчитай 7/2, без запятой и умножь на x")==null)
    println("PASS exact screenshot dual interpretation, ${variantCases.size} integer grammar variants, signed truncation, no guessed typed answer; mock evaluator with independent BigInteger arithmetic.")
    println("PASS ${variants.size} compound grammars, ${rejected.size} excluded requests, explicit verification/typed exact continuation, exact signed rounding and mock arithmetic call order")
    if(args.contains("--native")){
        check(NativeCalculator.isAvailable()){"Native host JNI unavailable"}
        for(raw in variants){
            val p=CalculatorSequence.parse(raw)!!
            val result=CalculatorSequence.execute(p)
            check(!result.failed&&result.value==CalculatorChatValue("3125","1")){"Actual Rust mismatch: $raw : $result"}
        }
        val more=linkedMapOf(
            "вычти 7 из 3, умножь на -5, прибавь 2" to CalculatorChatValue("22","1"),
            "Divide -3 by 2, round to nearest integer, then multiply by 5" to CalculatorChatValue("-10","1"),
            "1/2, округли до целого, затем вычти 3" to CalculatorChatValue("-2","1"),
            "посчитай 3^2, затем вычти 2, умножь на 4" to CalculatorChatValue("28","1"),
            "2+3, затем **2" to CalculatorChatValue("25","1"),
            "вычисли 1/3, затем прибавь 1/6" to CalculatorChatValue("1","2")
        )
        for((raw,expected)in more){
            val p=checkNotNull(CalculatorSequence.parse(raw)){"Missing plan $raw"}
            val result=CalculatorSequence.execute(p)
            check(result.value==expected&&!result.failed){"Actual Rust mismatch: $raw : $result"}
        }
        check(CalculatorSequence.execute(follow).value==CalculatorChatValue("3125","1"))
        check(CalculatorSequence.execute(continuation).value==CalculatorChatValue("3125","1"))
        check(CalculatorSequence.execute(previousOnly).value==CalculatorChatValue("3125","1"))
        val bad=CalculatorSequence.execute(checkNotNull(CalculatorSequence.parse("раздели 1 на 0")))
        check(bad.value==null&&!bad.failed&&"Деление на ноль" in bad.text)
        val largeNative=CalculatorSequence.execute(ambiguousPlan)
        check(largeNative.value==null&&!largeNative.failed&&"17118380286073501851" in largeNative.text&&"17118380286073501854" in largeNative.text)
        check(CalculatorSequence.execute(selectedTrunc).value==CalculatorChatValue("17118380286073501851","1"))
        check(CalculatorSequence.execute(selectedRound).value==CalculatorChatValue("17118380286073501854","1"))
        println("PASS actual host Kotlin/JNI/Rust: ${variants.size+more.size+2} complete calculations, including screenshot exact quotient→625→3125, signed tie, prior user recompute and typed result continuation")
    }
}
