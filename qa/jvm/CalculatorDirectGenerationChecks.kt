package dev.lumen.chat

import java.math.BigInteger
import java.math.BigDecimal
import java.math.RoundingMode

private const val ENDPOINT="https://calc-sequence-fixture.invalid/v1"
private const val QUOTIENT="1737281/2781"
private const val FOLLOW="Округли до целого и умножь на 5"
private const val COMPOUND="Раздели 1737281 на 2781, полученное округли до целого и умножь на 5"
private const val FAKE="999999*999999"
/** Independent exact arithmetic fixture for the narrow operations in this test.
 * It rejects anything else; production execution constructs/validates operations.
 * Actual Android JNI/host-Rust execution is covered by calculator specialist. */
private fun fixtureEvaluate(raw:String):CalculatorOutcome{
    val s=raw.replace(Regex("[\\s()]"),"")
    val m=Regex("(-?\\d+)([/\\*])(-?\\d+)").matchEntire(s)
    val pct=Regex("(\\d+)\\*(\\d+)/(\\d+)").matchEntire(s)
    val afterFraction=Regex("(-?\\d+)/(\\d+)\\*(-?\\d+)").matchEntire(s)
    val single=s.toBigIntegerOrNull()
    var n:BigInteger;var d=BigInteger.ONE
    if(single!=null)n=single
    else if(pct!=null){n=BigInteger(pct.groupValues[1])*BigInteger(pct.groupValues[2]);d=BigInteger(pct.groupValues[3])}
    else if(afterFraction!=null){n=BigInteger(afterFraction.groupValues[1])*BigInteger(afterFraction.groupValues[3]);d=BigInteger(afterFraction.groupValues[2])}
    else if(m!=null){
        n=BigInteger(m.groupValues[1]);val b=BigInteger(m.groupValues[3]);if(m.groupValues[2]=="*")n*=b else d=b
    }else error("fixture received unexpected arithmetic expression: $raw")
    if(d==BigInteger.ZERO)return CalculatorOutcome.Error("division_by_zero","division by zero")
    if(d.signum()<0){n=n.negate();d=d.negate()}
    val gcd=n.gcd(d);n/=gcd;d/=gcd
    val dec=BigDecimal(n).divide(BigDecimal(d),24,RoundingMode.DOWN).stripTrailingZeros().toPlainString()
    val exact=try{BigDecimal(n).divide(BigDecimal(d));true}catch(_:ArithmeticException){false}
    return CalculatorOutcome.Value(n.toString(),d.toString(),dec,exact)
}

fun main(){
    var groups=0
    fun test(label:String,f:()->Unit){f();groups++;println("PASS: $label")}
    fun run(c:ChatThread,evaluations:MutableList<String>,failedNative:Boolean=false):GenerationSnapshot{
        val req=GenerationRequest(c,c.messages+ChatMessage("user",c.draft,attachments=c.draftAttachments),c.title,true,
            ChatSettings(model="",contextTokens=8192),ApiConfig(ENDPOINT,""),null,true,"")
        val ledger=GenerationLedger();val job=ledger.begin(req)!!;check(ledger.claim(job.id)===job)
        var tools=0
        val eval:(String)->CalculatorOutcome={expr->
            evaluations+=expr
            if(failedNative)CalculatorOutcome.Error("native_unavailable","fixture native unavailable") else fixtureEvaluate(expr)
        }
        GenerationRunner.run(ledger,job,GenerationBackend(save={},readImage={error("unexpected attachment")},committed={error("unexpected provider commit")},
            stream={_,_,_,_->error("unexpected paid generation")},elapsedMillis={System.nanoTime()/1_000_000L},
            search={_,_,_->error("unexpected web search")},tool={intent,call,p->
                tools++;call.check()
                when(intent){
                    is DirectToolIntent.Calculate->{
                        p("Вычисляю выражение на устройстве")
                        val outcome=eval(intent.expression);call.check()
                        if(outcome is CalculatorOutcome.Value)p("Вычисление завершено")
                        GenerationToolResult(CalculatorIntent.format(intent.expression,outcome),failed=failedNative,
                            calculatorValue=(outcome as? CalculatorOutcome.Value)?.let{CalculatorChatValue(it.numerator,it.denominator)})
                    }
                    is DirectToolIntent.CalculateSequence->{
                        val result=CalculatorSequence.execute(intent.request,eval,call::check,p)
                        GenerationToolResult(result.text,failed=result.failed,calculatorValue=result.value)
                    }
                    else->error("unexpected tool $intent")
                }
            }))
        return checkNotNull(ledger.snapshot(c.id)).also{check(tools==1){"not routed to calculator; failure ${it.failure}"}}
    }
    fun assertValue(out:GenerationSnapshot,n:String,d:String="1"){
        check(out.committed&&!out.busy&&out.failure==null&&out.usage==null){out.failure.orEmpty()}
        val msg=out.thread.messages.last();check(msg.role=="assistant"&&msg.answerPassport==null&&msg.calculatorValue==CalculatorChatValue(n,d)){msg.toString()}
        check(msg.text.contains(n)&&msg.weatherCard==null)
    }
    test("exact user compound division, exact whole-number rounding, then multiply five: 3125 local, zero paid model, typed result"){
        val work=mutableListOf<String>()
        val out=run(ChatThread(draft=COMPOUND),work)
        assertValue(out,"3125");check(out.text.contains("625")&&out.text.contains("Округл",ignoreCase=true))
        check(work.map{it.replace(Regex("[\\s()]"),"")}==listOf(QUOTIENT,"625*5")){work.toString()}
        check(visibleGenerationProgress(out.progress).any{it.label.contains("Вычисл",ignoreCase=true)})
    }
    test("exact screenshot 22-digit quotient, ambiguous without decimal before multiplying: both exact local results, no paid calls, no fabricated single typed value"){
        val q="посчитай 1837372817371889198888/322, без запятой и умножь на 3"
        val work=mutableListOf<String>();val out=run(ChatThread(draft=q),work)
        check(out.committed&&!out.busy&&out.failure==null&&out.usage==null){out.failure.orEmpty()}
        val answer=out.thread.messages.last()
        check(answer.role=="assistant"&&answer.answerPassport==null&&answer.calculatorValue==null)
        check("17118380286073501851" in answer.text&&"17118380286073501854" in answer.text){answer.text}
        val ops=work.map{it.replace(Regex("[\\s()]"),"")}
        check(ops.first()=="1837372817371889198888/322"&&ops.drop(1).toSet()==setOf("5706126762024500617*3","5706126762024500618*3")){ops.toString()}
        check(ops.size==3)
    }
    test("ambiguous old full request followed by explicit choice resolves ambiguity in place before original multiply, no assistant prose or paid model"){
        val q="посчитай 1837372817371889198888/322, без запятой и умножь на 3"
        val first=run(ChatThread(draft=q),mutableListOf())
        check(first.thread.messages.last().calculatorValue==null)
        // Replace prior text to prove only the actual previous USER request is used.
        val h=first.thread.messages.dropLast(1)+first.thread.messages.last().copy(text="Неверный неподтверждённый результат: $FAKE")
        for((choice,result,whole) in listOf(Triple("отбрось дробную часть","17118380286073501851","5706126762024500617"),Triple("округли","17118380286073501854","5706126762024500618"))){
            val work=mutableListOf<String>();val out=run(first.thread.copy(messages=h,draft=choice),work)
            assertValue(out,result)
            check(work.map{it.replace(Regex("[\\s()]"),"")}==listOf("1837372817371889198888/322","$whole*3")){work.toString()}
        }
        val old=listOf(ChatMessage("user","Расскажи о воде"),ChatMessage("assistant","Получился $FAKE"))
        val untrusted=mutableListOf<String>();val clarify=run(ChatThread(messages=old,draft="отбрось дробную часть"),untrusted)
        check(clarify.committed&&clarify.thread.messages.last().calculatorValue==null&&untrusted.isEmpty())
    }
    test("explicit truncate vs nearest distinguish exact integers and produce genuine typed results; negative truncation toward zero"){
        val a=mutableListOf<String>();val truncated=run(ChatThread(draft="посчитай 1837372817371889198888/322, отбрось дробную часть и умножь на 3"),a)
        assertValue(truncated,"17118380286073501851")
        val b=mutableListOf<String>();val nearest=run(ChatThread(draft="посчитай 1837372817371889198888/322, округли до целого и умножь на 3"),b)
        assertValue(nearest,"17118380286073501854")
        val c=mutableListOf<String>();val signed=run(ChatThread(draft="посчитай -7/2, отбрось дробную часть и умножь на 3"),c)
        assertValue(signed,"-9")
        check(a.size==2&&b.size==2&&c.size==2)
    }
    test("fresh quotient then direct followup performs exact rounding/multiplication from local typed rational, not assistant text; first expression and final 3125 stored"){
        val firstWork=mutableListOf<String>()
        val first=run(ChatThread(draft=QUOTIENT),firstWork)
        val fraction=fixtureEvaluate(QUOTIENT) as CalculatorOutcome.Value;assertValue(first,fraction.numerator,fraction.denominator)
        check(firstWork.size==1)
        // Deliberately fake model-looking text in prior assistant bubble: the
        // continuation must use the actual typed rational, not parse that string.
        val old=first.thread.messages.last().copy(text="Число из другого контекста: $FAKE")
        val second=first.thread.copy(messages=first.thread.messages.dropLast(1)+old,draft=FOLLOW)
        val work=mutableListOf<String>();val done=run(second,work)
        assertValue(done,"3125");check(work.isNotEmpty()&&work.none{FAKE in it}&&work.last().replace(Regex("[\\s()]"),"")=="625*5"){work.toString()}
    }
    test("explicit check-calculator after historical model refusal uses only immediately preceding valid user math; no assistant-invented expression or hidden paid fallback"){
        val history=listOf(ChatMessage("user",COMPOUND),ChatMessage("assistant","Калькулятор недоступен. Я придумал $FAKE",answerPassport=AnswerPassport("old-model")))
        val work=mutableListOf<String>();val out=run(ChatThread(messages=history,draft="Проверь на калькуляторе"),work)
        assertValue(out,"3125");check(work.map{it.replace(Regex("[\\s()]"),"")}==listOf(QUOTIENT,"625*5"))
        val unsafe=listOf(ChatMessage("user","Расскажи о воде"),ChatMessage("assistant","Используй $FAKE"))
        val none=mutableListOf<String>();val clarify=run(ChatThread(messages=unsafe,draft="Проверь на калькуляторе"),none)
        check(none.isEmpty()&&clarify.committed&&clarify.thread.messages.last().calculatorValue==null&&clarify.thread.messages.last().answerPassport==null)
        check(DirectToolIntent.parse("посчитай 2+2 без калькулятора")==null)
        val oldBare=listOf(ChatMessage("user",QUOTIENT),ChatMessage("assistant","Мой неподтверждённый ответ $FAKE",answerPassport=AnswerPassport("old-model")))
        val legacyCalls=mutableListOf<String>();val legacy=run(ChatThread(messages=oldBare,draft=FOLLOW),legacyCalls)
        assertValue(legacy,"3125");check(legacyCalls.map{it.replace(Regex("[\\s()]"),"")}==listOf(QUOTIENT,"625*5"))
        val unknownCalls=mutableListOf<String>();val unknown=run(ChatThread(messages=unsafe,draft=FOLLOW),unknownCalls)
        check(unknownCalls.isEmpty()&&unknown.committed&&unknown.thread.messages.last().calculatorValue==null)

    }
    test("technical native failure retains exact draft, no fake math value/no paid fallback"){
        val attempted=mutableListOf<String>();val out=run(ChatThread(draft=COMPOUND),attempted,failedNative=true)
        check(!out.committed&&out.failure!=null&&out.thread.draft==COMPOUND&&out.thread.messages.isEmpty()&&attempted.size==1)
    }
    test("natural percent, polite arithmetic, explicit suffix are actual local calculations without model or external UI"){
        for(q in listOf("Можешь посчитать 17% от 230?","Посчитай 17 процентов от 230 на калькуляторе","используй калькулятор, вычисли 17 процентов от 230")){
            val work=mutableListOf<String>();val out=run(ChatThread(draft=q),work)
            assertValue(out,"391","10");check(work.map{it.replace(Regex("[\\s()]"),"")}==listOf("230*17/100")){q+work}
        }
        val direct=mutableListOf<String>();assertValue(run(ChatThread(draft="Можешь посчитать 8*7 на калькуляторе?"),direct),"56")
        check(DirectToolIntent.parse("посчитай 17% от 230 и напиши рассказ о воде")==null)
        check(DirectToolIntent.parse("посчитай 17% от 230 без калькулятора")==null)
        val spoken="посчитай на калькуляторе двадцать плюс пять"
        check(DirectToolIntent.parse(spoken)==null&&CalculatorModelPlan.shouldPlan(spoken))

    }
    test("explicit complex calculator uses generic two-call tool round trip, private latest-only context; no old chat or raw envelope visible"){
        val q="используй калькулятор, вычисли произведение 230 и 17, делённое на 100"
        val natural="вычисли произведение 230 и 17, делённое на 100"
        for(text in listOf(q,natural))check(DirectToolIntent.parse(text)==null&&CalculatorModelPlan.shouldPlan(text)){text}
        fun planner(envelope:String,available:Boolean=true,question:String=q):Triple<GenerationSnapshot,Int,List<String>>{
            val c=ChatThread(messages=listOf(ChatMessage("user","OLD_USER_PRIVATE"),ChatMessage("assistant","OLD_ASSISTANT_PRIVATE $FAKE")),draft=question)
            val req=GenerationRequest(c,c.messages+ChatMessage("user",question),c.title,true,
                ChatSettings(model="fixture-model",contextTokens=8192,systemPrompt="GLOBAL_PRIVATE_SYSTEM"),ApiConfig(ENDPOINT,"fixture-not-live"),null,true,"PRIVATE_MEMORY")
            val ledger=GenerationLedger();val job=ledger.begin(req)!!;check(ledger.claim(job.id)===job)
            var calls=0;val eval=mutableListOf<String>()
            GenerationRunner.run(ledger,job,GenerationBackend(save={},readImage={error("unexpected attachment")},committed={},
                stream={_,msgs,_,delta->
                    calls++;val wire=msgs.joinToString("\n"){it.text};check(question in wire)
                    check(listOf("OLD_USER_PRIVATE","OLD_ASSISTANT_PRIVATE","GLOBAL_PRIVATE_SYSTEM","PRIVATE_MEMORY",FAKE).none{it in wire})
                    if(calls==1){
                        check(ModelCalculatorTool.MARKER in wire)
                        envelope.chunked(3).forEach { chunk->delta(chunk);if(envelope.startsWith(ModelCalculatorTool.MARKER))check(ledger.snapshot(c.id)?.text.orEmpty().isEmpty()) }
                    }else{
                        check(calls==2&&wire.contains("\"numerator\":\"391\"")&&wire.contains("\"denominator\":\"10\""))
                        delta("Пояснение модели; ошибочное число: 999.")
                    }
                    ApiUsage(10,4,0)
                },elapsedMillis={System.nanoTime()/1_000_000L},
                tool={_,_,_->error("unexpected old isolated calculator planner")},
                calculatorAvailable={available},modelCalculate={expr,_->eval+=expr;fixtureEvaluate(expr)}))
            return Triple(checkNotNull(ledger.snapshot(c.id)),calls,eval)
        }
        val marker=ModelCalculatorTool.MARKER+"\n"
        val (done,calls,eval)=planner(marker+"""{"expressions":["230*17/100"]}""")
        check(done.committed&&done.failure==null&&calls==2&&eval==listOf("230*17/100")&&done.thread.messages.last().calculatorValue==CalculatorChatValue("391","10"))
        check(done.text.contains("39.1")&&done.text.contains("230*17/100")&&done.text.contains("Локальный расчёт")&&ModelCalculatorTool.MARKER !in done.text&&done.usage==ApiUsage(20,8,0))
        check(done.thread.messages.none{ModelCalculatorTool.MARKER in it.text})
        val naturalDone=planner(marker+"""{"expressions":["230*17/100"]}""",question=natural)
        check(naturalDone.second==2&&naturalDone.first.thread.messages.last().calculatorValue==CalculatorChatValue("391","10"))
        val follow=run(done.thread.copy(draft="умножь результат на 10"),mutableListOf())
        assertValue(follow,"391")

        for(invalid in listOf(marker+"""{"expressions":["eval(1)"]}""",marker+"""{"expressions":["230*17/100"],"secret":"bad"}""",marker+"""{"expressions":["1"],"expressions":["2"]}""","model says 39.1")){
            val (bad,seen,executed)=planner(invalid);check(bad.failure!=null&&seen==1&&executed.isEmpty())
        }
        val (unavailable,seen,executed)=planner(marker+"""{"expressions":["230*17/100"]}""",false)
        check(!unavailable.committed&&unavailable.failure!=null&&seen==0&&executed.isEmpty()&&unavailable.thread.draft==q)
    }
    test("general model chooses calculator for mixed task, two bounded rounds, truthful summed usage, no intermediate typed marker"){
        val q="Сравни цены двух товаров и объясни экономию"
        val c=ChatThread(messages=listOf(ChatMessage("user","Предыдущая цена 30"),ChatMessage("assistant","Сравним цены")),draft=q)
        val req=GenerationRequest(c,c.messages+ChatMessage("user",q),c.title,true,ChatSettings(model="fixture-model",contextTokens=8192),ApiConfig(ENDPOINT,"fixture-key"),null,true,"")
        val ledger=GenerationLedger();val job=ledger.begin(req)!!;check(ledger.claim(job.id)===job)
        var calls=0;val eval=mutableListOf<String>()
        GenerationRunner.run(ledger,job,GenerationBackend(save={},readImage={error("no image")},committed={},stream={_,wire,_,delta->
            calls++;val text=wire.joinToString("\n"){it.text};check("Предыдущая цена 30" in text)
            when(calls){
                1->{check(ModelCalculatorTool.MARKER in text);delta(ModelCalculatorTool.MARKER+"\n"+"""{"expressions":["2*3"]}""")}
                2->{check(text.contains("\"numerator\":\"6\""));delta(ModelCalculatorTool.MARKER+"\n"+"""{"expressions":["6*5"]}""")}
                3->{check(text.contains("\"numerator\":\"30\""));check("No further calculator calls" in text);delta("Экономия составляет ");check(ledger.snapshot(c.id)!!.text.contains("Экономия"));delta("30.")}
                else->error("unexpected paid retry")
            }
            ApiUsage(3,2,1)
        },elapsedMillis={System.nanoTime()/1_000_000L},calculatorAvailable={true},
            modelCalculate={expr,_->eval+=expr;fixtureEvaluate(expr)}))
        val out=ledger.snapshot(c.id)!!;check(calls==3&&eval==listOf("2*3","6*5")&&out.failure==null&&out.text.startsWith("Экономия составляет 30.")&&out.text.contains("2*3")&&out.text.contains("6*5"))
        check(out.usage==ApiUsage(9,6,3)&&out.thread.messages.last().calculatorValue==null&&out.thread.messages.none{ModelCalculatorTool.MARKER in it.text})
    }
    test("model's completely fenced leading tool frame supports bounded round/trunc arithmetic atoms; all actual evaluation arithmetic only, result round trip never raw UI"){
        val q="Объясни разницу методов округления большого числа"
        fun scenario(frame:String,valid:Boolean):Triple<GenerationSnapshot,Int,List<String>> {
            val c=ChatThread(draft=q);val req=GenerationRequest(c,listOf(ChatMessage("user",q)),c.title,true,
                ChatSettings(model="fixture",contextTokens=8192),ApiConfig(ENDPOINT,"fixture-key"),null,true,"")
            val ledger=GenerationLedger();val job=ledger.begin(req)!!;check(ledger.claim(job.id)===job)
            var calls=0;val eval=mutableListOf<String>()
            GenerationRunner.run(ledger,job,GenerationBackend(save={},readImage={error("no image")},committed={},stream={_,wire,_,delta->
                calls++
                if(calls==1){frame.chunked(1).forEach{delta(it);check(ledger.snapshot(c.id)!!.text.isEmpty())}}
                else{
                    check(valid&&calls==2)
                    val payload=wire.joinToString("\n"){it.text}
                    check("17118380286073501851" in payload&&"17118380286073501854" in payload)
                    delta("Оба результата вычислены локально; выбор зависит от округления.")
                }
                null
            },elapsedMillis={System.nanoTime()/1_000_000L},calculatorAvailable={true},modelCalculate={expression,_->
                check(valid&&expression.none{it.isLetter()})
                eval+=expression;fixtureEvaluate(expression)
            }))
            return Triple(ledger.snapshot(c.id)!!,calls,eval)
        }
        val mark=ModelCalculatorTool.MARKER;val div="1837372817371889198888/322"
        val body="""{"expressions":["trunc($div)*3","round($div,0)*3"]}"""
        for(frame in listOf("```json\n$mark\n$body\n```","$mark\n```json\n$body\n```")){
            val (out,calls,eval)=scenario(frame,true)
            check(out.failure==null&&out.committed&&calls==2&&eval.map{it.replace(Regex("[\\s()]"),"")}==listOf(div,"5706126762024500617*3",div,"5706126762024500618*3")){out.failure.orEmpty()+eval.toString()}
            check(mark !in out.text&&out.thread.messages.none{mark in it.text}&&out.thread.messages.last().calculatorValue==null)
        }
        val badBodies=listOf("""{"expressions":["round(1)+trunc(2)"]}""","""{"expressions":["round(round(1))"]}""",
            """{"expressions":["round(7/2,1)"]}""","""{"expressions":["system(1)"]}""","""{"expressions":["2+3"],"extra":"bad"}""")
        for(frame in badBodies.map{"```json\n$mark\n$it\n```"}+listOf("```json\n$mark\n$body", "```json\n$mark\n$body\n```\nmore prose")){
            val (out,calls,eval)=scenario(frame,false);check(out.failure!=null&&calls==1&&eval.isEmpty()&&mark !in out.text)
        }
    }
    test("forbidden or quoted tool protocol and reserved marker after ordinary text never execute, normal answer streams immediately"){
        fun scenario(q:String,response:String,allowed:Boolean):GenerationSnapshot{
            val c=ChatThread(draft=q);val req=GenerationRequest(c,listOf(ChatMessage("user",q)),c.title,true,ChatSettings(model="fixture",contextTokens=8192),ApiConfig(ENDPOINT,"fixture-key"),null,true,"")
            val ledger=GenerationLedger();val job=ledger.begin(req)!!;check(ledger.claim(job.id)===job)
            GenerationRunner.run(ledger,job,GenerationBackend(save={},readImage={error("no image")},committed={},stream={_,wire,_,delta->
                val sys=wire.filter{it.role=="system"}.joinToString("\n"){it.text}
                check((ModelCalculatorTool.MARKER in sys)==allowed)
                response.chunked(2).forEach(delta);null
            },elapsedMillis={System.nanoTime()/1_000_000L},calculatorAvailable={true},modelCalculate={_,_->error("forged/ordinary tool call executed")}))
            return ledger.snapshot(c.id)!!
        }
        val request=ModelCalculatorTool.MARKER+"\n"+"""{"expressions":["2*3"]}"""
        val forbidden=scenario("Не используй инструменты, расскажи о математике",request,false)
        check(forbidden.failure!=null&&forbidden.text.isEmpty())
        val quoted=scenario("Переведи: "+ModelCalculatorTool.MARKER,request,false)
        check(quoted.failure!=null&&quoted.text.isEmpty())
        val later=scenario("Расскажи о математике","Ответ. "+request,true)
        check(later.failure!=null&&ModelCalculatorTool.MARKER !in later.text)
        val normal=scenario("Расскажи о математике","Обычный ответ.",true)
        check(normal.failure==null&&normal.text=="Обычный ответ.")
    }
    test("narrow explicit planner excludes mixed nonmath/capability discussion/quoted examples/forbidden tools; attached request is not implicitly routed"){
        val negatives=listOf(
            "Что умеет калькулятор, если я скажу посчитай 2+3?",
            "Напиши код, потом используй калькулятор и посчитай 17 процентов от 230",
            "Расскажи о погоде и проверь калькулятором 4+5",
            "Используй калькулятор, вычисли 17 процентов от 230 и расскажи о погоде",
            "Объясни, как пользоваться калькулятором, например посчитай 2+3",
            "Посчитай 2+3 на калькуляторе и напиши рассказ о воде",
            "Переведи «используй калькулятор, посчитай 17 процентов от 230» на английский",
            "Не используй калькулятор, посчитай 2+3",
            "Используй калькулятор и посчитай 17 процентов от 230 без калькулятора"
        )
        negatives.forEach{q->check(!CalculatorModelPlan.shouldPlan(q)&&DirectToolIntent.parse(q)==null){"mixed/forbidden planner false positive: $q Direct=${DirectToolIntent.parse(q)} Plan=${CalculatorModelPlan.shouldPlan(q)}"}}
        val q="используй калькулятор, вычисли 17 процентов от 230"
        val attached=ChatAttachment(newLocalId(),"selected.txt","text/plain",1,text="x")
        val c=ChatThread(draft=q,draftAttachments=listOf(attached))
        val messages=listOf(ChatMessage("user",q,attachments=listOf(attached)))
        check(DirectToolIntent.parse(messages)==null)
        val req=GenerationRequest(c,messages,c.title,true,ChatSettings(model="fixture-model",contextTokens=8192),ApiConfig(ENDPOINT,"fixture-key"),null,true,"")
        val ledger=GenerationLedger();val job=ledger.begin(req)!!;check(ledger.claim(job.id)===job);var normal=0
        GenerationRunner.run(ledger,job,GenerationBackend(save={},readImage={error("no image")},committed={},stream={_,wire,_,delta->
            normal++;check(wire.any{ModelCalculatorTool.MARKER in it.text});check(wire.any{"selected.txt" in it.text});delta("Обычный ответ с выбранным файлом");null
        },elapsedMillis={System.nanoTime()/1_000_000L},tool={_,_,_->error("attached prompt must not execute calculator")},calculatorAvailable={true}))
        val done=ledger.snapshot(c.id)!!;check(normal==1&&done.committed&&done.failure?.contains("не запросила") == true&&done.thread.messages.last().calculatorValue==null)
    }
    println("$groups calculator direct-generation scenario groups passed (production runner/sequence, injected independent exact rational evaluator, no network/paid API)")
}
