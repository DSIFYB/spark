package dev.lumen.chat

import org.json.JSONObject

fun main(args:Array<String>){
    val marker=ModelCalculatorTool.MARKER
    val gateFactory={ModelCalculatorTool.ResponseGate()}
    fun feed(text:String,chunks:List<Int>):Pair<String,ModelCalculatorTool.Reply>{
        val gate=gateFactory()
        var i=0
        val visible=StringBuilder()
        for(size in chunks){
            val next=minOf(i+size,text.length)
            visible.append(gate.accept(text.substring(i,next)))
            i=next
        }
        visible.append(gate.accept(text.substring(i)))
        val result=gate.finish()
        check(result==gate.finish())
        check(!visible.contains(marker.take(8))){"raw reserved marker streamed"}
        return visible.toString() to result
    }
    fun frame(body:String)=marker+"\n"+body
    val valid=mapOf(
        frame("""{"expressions":["1737281/2781","625*5"]}""") to listOf("1737281/2781","625*5"),
        " \t"+marker+"\r\n"+""" { "expressions" : ["(2+3)^2", "1/3+1/6","2×3","3\u22122"] } """ to
            listOf("(2+3)^2","1/3+1/6","2×3","3−2"),
        frame("""{"expressions":[" 1.5e2 / (-2) ","1,25*4","2**10","1\/2"]}""") to
            listOf("1.5e2 / (-2)","1,25*4","2**10","1/2"),
        marker+"""{"expressions":["round(7/2)*3","trunc(-7/2)"]}""" to
            listOf("round(7/2)*3","trunc(-7/2)"),
        marker+"\r  "+"""{"expressions":["round(7/2,0)*3"]}""" to listOf("round(7/2,0)*3"),
        "```json\n"+frame("""{"expressions":["round(1837372817371889198888/322)*3"]}""")+"\n```" to
            listOf("round(1837372817371889198888/322)*3"),
        marker+"\n```json\n"+"""{"expressions":["trunc(1837372817371889198888/322)*3"]}"""+"\n```" to
            listOf("trunc(1837372817371889198888/322)*3"),
        frame(JSONObject().put("expressions",org.json.JSONArray((1..12).map{"$it+1"})).toString()) to (1..12).map{"$it+1"}
    )
    var boundaryChecks=0
    for((raw,expected) in valid){
        for(split in 0..raw.length){
            val (shown,reply)=feed(raw,listOf(split))
            check(shown.isEmpty()&&reply==ModelCalculatorTool.Reply.Calls(expected)){"split $split $reply"}
            boundaryChecks++
        }
        val (shown,reply)=feed(raw,List(raw.length){1})
        check(shown.isEmpty()&&reply==ModelCalculatorTool.Reply.Calls(expected))
        val canonical=ModelCalculatorTool.requestText(reply as ModelCalculatorTool.Reply.Calls)
        check(feed(canonical,listOf(1,2,7)).second==reply)
    }

    val primary=valid.keys.first()
    for(i in 3 until primary.length){
        // A proper truncated frame never executes nor streams its internal syntax.
        val (shown,reply)=feed(primary.take(i),List(i){1})
        check(shown.isEmpty()&&reply is ModelCalculatorTool.Reply.Invalid){"prefix $i: $reply"}
    }
    val invalids=listOf(
        frame(""),frame("{}"),frame("[]"),
        frame("""{"expressions":[]}"""),
        frame("""{"expressions":[1]}"""),
        frame("""{expressions:["1+2"]}"""),
        frame("""{"expressions":["1+2",]}"""),
        frame("""{"expressions":["1+2"],}"""),
        frame("""{"expressions":["1+2"],"extra":1}"""),
        frame("""{"expressions":["1+2"],"expressions":["2+3"]}"""),
        frame("""{"expressions":["1+2"]}{"expressions":["2+3"]}"""),
        frame("""{"expressions":["1+2"]} Thanks!"""),
        frame("""{"expressions":["1+2","print(1)"]}"""),
        frame("""{"expressions":["1+2;rm -rf /"]}"""),
        frame("""{"expressions":["find(x)"]}"""),
        frame("""{"expressions":["2x"]}"""),
        frame("""{"expressions":["2(3+4)"]}"""),
        frame("""{"expressions":["/tmp/file"]}"""),
        frame("""{"expressions":["https://invalid"]}"""),
        frame("""{"expressions":["2+3\n"]}"""),
        frame("""{"expressions":["\uD8002"]}"""),
        frame("""{"expressions":["2+\u00003"]}"""),
        frame("""{"expressions":["2\q3"]}"""),
        frame(JSONObject().put("expressions",org.json.JSONArray((1..13).map{it.toString()})).toString()),
        frame("""{"expressions":["${"1".repeat(4097)}"]}"""),
        frame(" ".repeat(120_000)),
        frame("""{"expressions":["round(1)+round(2)"]}"""),
        frame("""{"expressions":["round(round(1))"]}"""),
        frame("""{"expressions":["round(2,3)"]}"""),
        frame("""{"expressions":["trunc(2,0)"]}"""),
        frame("""{"expressions":["round(7/2)*x"]}"""),
        frame("""{"expressions":["2round(7/2)"]}"""),
        frame("""{"expressions":["round(7/2);run()"]}"""),
        frame("""{"expressions":["round(7/2","3)"]}"""),
        "```json\n"+primary,
        "```json\n"+primary+"\n```\nExtra prose",
        marker+"\n```python\n"+"""{"expressions":["1+2"]}"""+"\n```",
        marker.dropLast(1)+"\n"+"""{"expressions":["1+2"]}""",
        " ".repeat(33)+primary,
        "Вот ответ: "+primary,
        "Вот ответ: "+marker.take(8)
    )
    for(raw in invalids){
        val (shown,reply)=feed(raw,listOf(1,3,7,9,10))
        check(reply is ModelCalculatorTool.Reply.Invalid){"Invalid accepted: ${raw.take(100)}"}
        check(!shown.contains(marker.take(8)))
    }

    val ordinary=listOf(
        "Привет! **Ответ:** 25.", "   \nПривет [текст]", "2+3=5",
        "```html\n<div>circle</div>\n```", "Вот формула: \\(x^2\\)",
        "```json\n{\"expressions\":[\"1+2\"]}\n```",
        "[[A normal link]]","Ответ[","Ответ[[", "[[Sushi]]",
        "  ", "[", "[["
    )
    for(raw in ordinary)for(split in 0..raw.length){
        val (shown,reply)=feed(raw,listOf(split))
        check(reply==ModelCalculatorTool.Reply.Answer(raw)&&raw.startsWith(shown)){"ordinary $raw $reply"}
        boundaryChecks++
    }
    val immediate=gateFactory()
    check(immediate.accept("Привет")=="Привет")
    check(immediate.accept("! **Ответ:**")=="! **Ответ:**")
    check(immediate.finish()==ModelCalculatorTool.Reply.Answer("Привет! **Ответ:**"))
    val denied=listOf("Реши без калькулятора","Don't use tools.","Посчитай вручную","не используй инструменты",
        "Покажи маркер калькулятора","Explain calculator tool protocol","Translate $marker","Quote $primary",
        "x".repeat(4080)+" Не используй калькулятор "+ "y".repeat(6000))
    check(denied.none{ModelCalculatorTool.allowed(it)})
    check(ModelCalculatorTool.allowed("Реши задачу с числами 1 и 2."))
    check(ModelCalculatorTool.allowed("условие ".repeat(1500)+" посчитай итог"))
    check(ModelCalculatorTool.MAX_ROUNDS==2&&ModelCalculatorTool.MAX_CALLS==12)
    check(ModelCalculatorTool.MAX_INPUT_BYTES_PER_TURN==16384)
    val byteHeavy="1"+" ".repeat(4050)+"+2"
    val byteHeavyFrame=frame(JSONObject().put("expressions",org.json.JSONArray(List(5){byteHeavy})).toString())
    check(feed(byteHeavyFrame,listOf(1,4,9)).second is ModelCalculatorTool.Reply.Invalid)

    var evaluations=0
    val evaluator:(String)->CalculatorOutcome={evaluations++;CalculatorOutcome.Value("5","1","5",true)}
    try{
        ModelCalculatorTool.toolResults(ModelCalculatorTool.Reply.Calls(listOf("2+3","print(1)")),evaluator)
        error("invalid call accepted")
    }catch(_:IllegalArgumentException){}
    try{
        ModelCalculatorTool.toolResults(ModelCalculatorTool.Reply.Calls(List(5){byteHeavy}),evaluator)
        error("oversized aggregate accepted")
    }catch(_:IllegalArgumentException){}
    check(evaluations==0)
    val result=ModelCalculatorTool.toolResults(ModelCalculatorTool.Reply.Calls(listOf("2+3")),evaluator)
    val parsed=JSONObject(result).getJSONArray("results").getJSONObject(0)
    check(evaluations==1&&parsed.getBoolean("ok")&&parsed.getString("numerator")=="5")
    val aggregate=feed(frame("""{"expressions":["percent(25;80)","mean(1/3;2/3)","sum(1,5;2.5)"]}"""),listOf(1,4,9)).second
    check(aggregate==ModelCalculatorTool.Reply.Calls(listOf("percent(25;80)","mean(1/3;2/3)","sum(1,5;2.5)")))
    val lowers=mutableListOf<String>()
    val observations=mutableListOf<String>()
    val aggregateResults=JSONObject(ModelCalculatorTool.toolResults(aggregate as ModelCalculatorTool.Reply.Calls,
        evaluate={input->
            lowers+=input
            when(input){
                "((25)/100)*(80)" -> CalculatorOutcome.Value("20","1","20",true)
                "((1/3)+(2/3))/2" -> CalculatorOutcome.Value("1","2","0.5",true)
                "((1,5)+(2.5))" -> CalculatorOutcome.Value("4","1","4",true)
                else -> error("Unexpected input: $input")
            }
        },onResult={expr,_->observations+=expr})).getJSONArray("results")
    check(lowers.size==3&&observations==aggregate.expressions)
    check(aggregateResults.getJSONObject(0).getString("expression")=="percent(25;80)")
    check(aggregateResults.getJSONObject(1).getString("numerator")=="1"&&aggregateResults.getJSONObject(1).getString("denominator")=="2")
    check(aggregateResults.getJSONObject(2).getString("decimal")=="4")
    check(feed(frame("""{"expressions":["mean(1;2)","sum(3;run(4))"]}"""),listOf(5)).second is ModelCalculatorTool.Reply.Invalid)
    println("PASS exact aggregate/percentage shorthand lowered into a single bounded arithmetic call each; original tool evidence preserved")
    val malicious=ModelCalculatorTool.toolResults(ModelCalculatorTool.Reply.Calls(listOf("2+3")),
        {CalculatorOutcome.Error("untrusted", "secret prompt or native path")})
    check(!malicious.contains("untrusted")&&!malicious.contains("secret"))
    val malformed=ModelCalculatorTool.toolResults(ModelCalculatorTool.Reply.Calls(listOf("2+3")),
        {CalculatorOutcome.Value("999999999999999999999999999999999999999","1","5",true)})
    check(JSONObject(malformed).getJSONArray("results").getJSONObject(0).getBoolean("ok")==false)
    val observed=mutableListOf<CalculatorOutcome>()
    val falseDecimal=ModelCalculatorTool.toolResults(ModelCalculatorTool.Reply.Calls(listOf("3/2")),
        {CalculatorOutcome.Value("3","2","9.9",true)},onResult={_,v->observed+=v})
    check(!JSONObject(falseDecimal).getJSONArray("results").getJSONObject(0).getBoolean("ok"))
    check(observed.single() is CalculatorOutcome.Error&&"9.9" !in ModelCalculatorTool.displayResult("3/2",observed.single()))

    evaluations=0
    try{
        ModelCalculatorTool.toolResults(ModelCalculatorTool.Reply.Calls(listOf("2+3","1+1")),evaluator,
            check={if(evaluations>0)throw java.util.concurrent.CancellationException()})
        error("cancel not propagated")
    }catch(_:java.util.concurrent.CancellationException){}
    check(evaluations==1)
    val actualCalls=ArrayList<String>()
    val wrappedCall=ModelCalculatorTool.Reply.Calls(listOf("round(7/2,0)*3","trunc(-7/2)*3","round(1837372817371889198888/322)*3"))
    val wrapped=JSONObject(ModelCalculatorTool.toolResults(wrappedCall,evaluate={expression->
        actualCalls.add(expression)
        when(expression){
            "7/2"->CalculatorOutcome.Value("7","2","3.5",true)
            "-7/2"->CalculatorOutcome.Value("-7","2","-3.5",true)
            "(4)*3"->CalculatorOutcome.Value("12","1","12",true)
            "(-3)*3"->CalculatorOutcome.Value("-9","1","-9",true)
            "1837372817371889198888/322"->{
                val n=java.math.BigInteger("1837372817371889198888");val d=java.math.BigInteger("322")
                val gcd=n.gcd(d)
                CalculatorOutcome.Value(n.divide(gcd).toString(),d.divide(gcd).toString(),"5706126762024500617.664596273291925465838509",false)
            }
            "(5706126762024500618)*3"->CalculatorOutcome.Value("17118380286073501854","1","17118380286073501854",true)
            else->error("unexpected wrapped input $expression")
        }
    })).getJSONArray("results")
    check(actualCalls==listOf("7/2","(4)*3","-7/2","(-3)*3","1837372817371889198888/322","(5706126762024500618)*3"))
    check(wrapped.getJSONObject(0).getString("numerator")=="12"&&wrapped.getJSONObject(1).getString("numerator")=="-9"&&
        wrapped.getJSONObject(2).getString("numerator")=="17118380286073501854")
    println("PASS whitelisted single integer atom: only native inner/outer arithmetic dispatched, signed truncation, exact large quotient")
    println("PASS model calculator protocol: $boundaryChecks split cases, ${primary.length-3} partial prefixes, ${invalids.size} invalid frames, no raw marker, all expressions validated before calls, cancellation and no-tool routing.")

    if("--native" in args){
        check(NativeCalculator.isAvailable())
        val actual=ModelCalculatorTool.toolResults(ModelCalculatorTool.Reply.Calls(
            listOf("625*5","1/3+1/6","2^10","1737281/2781")))
        val arr=JSONObject(actual).getJSONArray("results")
        check(arr.getJSONObject(0).getString("decimal")=="3125")
        check(arr.getJSONObject(1).getString("numerator")=="1"&&arr.getJSONObject(1).getString("denominator")=="2")
        check(arr.getJSONObject(2).getString("decimal")=="1024")
        check(arr.getJSONObject(3).getBoolean("ok")&&!arr.getJSONObject(3).getBoolean("decimal_exact"))
        val err=JSONObject(ModelCalculatorTool.toolResults(ModelCalculatorTool.Reply.Calls(listOf("1/0"))))
            .getJSONArray("results").getJSONObject(0)
        check(!err.getBoolean("ok")&&err.getString("error")=="division_by_zero")
        val roundActual=JSONObject(ModelCalculatorTool.toolResults(wrappedCall)).getJSONArray("results")
        check(roundActual.getJSONObject(0).getString("numerator")=="12"&&roundActual.getJSONObject(1).getString("numerator")=="-9"&&
            roundActual.getJSONObject(2).getString("numerator")=="17118380286073501854")
        println("PASS actual host Kotlin → JNI → Rust: 4 arithmetic results and division-by-zero error, 625×5=3125, exact 1/2. ${arr.getJSONObject(3).getString("decimal")}")
    }
}

