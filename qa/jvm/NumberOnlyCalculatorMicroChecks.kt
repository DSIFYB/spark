package dev.lumen.chat

/** Source-overlay regression: real GenerationRunner, synthetic transport/local
 * arithmetic fixtures. Never contacts a provider. --baseline proves old output. */
fun main(args:Array<String>){
    val baseline=args.singleOrNull()=="--baseline"
    val integer="Используй калькулятор для 987654321 * 123456789. Ответь только вычисленным целым числом."
    val product="121932631112635269"
    val productValue=CalculatorOutcome.Value(product,"1",product,true)
    val decimal="Используя калькулятор, вычисли 12.5 * 8 + 0.3. Только число с точкой."
    val decimalSupported="Посчитай калькулятором: 12.5 * 8 + 0.3. Только число с точкой."
    val exactDecimal=CalculatorOutcome.Value("1003","10","100.3",true)
    data class Result(val out:GenerationSnapshot,val calls:Int,val local:Int)
    fun run(prompt:String,expressions:List<String>,values:List<CalculatorOutcome>,reply:String,cancel:Boolean=false):Result {
        val thread=ChatThread(draft=prompt)
        val req=GenerationRequest(thread,listOf(ChatMessage("user",prompt)),thread.title,true,
            ChatSettings(model="fixture",contextTokens=8192),ApiConfig("https://number-only.invalid/v1","synthetic"),"high",true,"",
            modelDirectedTools=true)
        val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        var calls=0;var local=0
        GenerationRunner.run(ledger,job,GenerationBackend(
            save={},readImage={error("no attachment")},committed={},
            stream={_,_,_,_->error("unexpected legacy stream")},elapsedMillis=System::currentTimeMillis,
            calculatorAvailable={true},modelCalculate={expression,_->
                check(expression==expressions[local]);values[local++]
            },
            streamInfo={_,wire,effort,call,info,emit->
                check(effort=="high")
                info(ApiResponseInfo(sentReasoning=effort,usage=ApiUsage(10,5,0)))
                if(++calls==1){
                    emit(ModelCalculatorTool.requestText(ModelCalculatorTool.Reply.Calls(expressions)))
                }else{
                    check(calls==2&&wire.any{"Actual local calculator results" in it.text})
                    emit(reply)
                    if(cancel)call.cancel()
                }
                ApiUsage(10,5,0)
            }))
        return Result(checkNotNull(ledger.snapshot(thread.id)),calls,local)
    }
    fun Result.message()=out.thread.messages.last().also {
        check(it.role=="assistant"&&calls==2&&local>0) {"calls=$calls,local=$local,failure=${out.failure}"}
    }
    fun successfulCase(label:String,prompt:String,expression:String,value:CalculatorOutcome.Value,answer:String){
        val result=run(prompt,listOf(expression),listOf(value),answer)
        val msg=result.message()
        check(result.out.failure==null&&result.local==1&&msg.calculatorValue==CalculatorChatValue(value.numerator,value.denominator))
        check(msg.answerPassport?.requestedReasoning=="high"&&msg.answerPassport?.status=="completed")
        check(msg.generationProgress.any{it.label.contains("Расчёт готов")})
        if(baseline)check("Локальный расчёт" in msg.text&&"Пояснение модели" in msg.text)
        else check(msg.text==answer){"$label: ${msg.text}"}
        println("PASS $label: ${if(baseline)"baseline proof" else "bare answer"}, typed rational, progress, high and 2 rounds")
    }
    successfulCase("exact previous high product",integer,"987654321*123456789",productValue,product)
    successfulCase("exact finite decimal",decimalSupported,"12.5*8+0.3",exactDecimal,"100.3")
    successfulCase("English integer-only","Use the calculator for 6*7. Answer only the integer.","6*7",CalculatorOutcome.Value("42","1","42",true),"42")
    fun preserve(label:String,prompt:String,expressions:List<String>,values:List<CalculatorOutcome>,answer:String,cancel:Boolean=false){
        val result=run(prompt,expressions,values,answer,cancel)
        val msg=result.message()
        check("Локальный расчёт" in msg.text){"$label: ${msg.text}"}
        if(cancel)check(result.out.stopped)
        println("PASS $label: real proof retained")
    }
    preserve("wrong model answer",integer,listOf("987654321*123456789"),listOf(productValue),"123")
    preserve("model prose, even correct",integer,listOf("987654321*123456789"),listOf(productValue),"Ответ: $product")
    preserve("model computes wrong expression",integer,listOf("2+2"),listOf(CalculatorOutcome.Value("4","1","4",true)),"4")
    preserve("explanation requested","Используй калькулятор для 2+2. Объясни расчёт.",listOf("2+2"),listOf(CalculatorOutcome.Value("4","1","4",true)),"4")
    preserve("extra wording not silently dropped",decimal,listOf("12.5*8+0.3"),listOf(exactDecimal),"100.3")
    preserve("rounded/inexact fraction","Используй калькулятор для 1/3. Только число.",listOf("1/3"),listOf(CalculatorOutcome.Value("1","3","0.333333333333333333333333",false)),"0.333333333333333333333333")
    preserve("integer requested but actual is fractional","Используй калькулятор для 1/2. Ответь только целым числом.",listOf("1/2"),listOf(CalculatorOutcome.Value("1","2","0.5",true)),"0.5")
    preserve("inconsistent decimal preview",decimalSupported,listOf("12.5*8+0.3"),listOf(CalculatorOutcome.Value("1003","10","100.4",true)),"100.4")
    preserve("multiple observations",integer,listOf("987654321*123456789","2+2"),listOf(productValue,CalculatorOutcome.Value("4","1","4",true)),product)
    preserve("local error","Используй калькулятор для 1/0. Только число.",listOf("1/0"),listOf(CalculatorOutcome.Error("division_by_zero","division by zero")),"0")
    preserve("cancel during second round",integer,listOf("987654321*123456789"),listOf(productValue),product,true)
}
