package dev.lumen.chat

/** Frozen v7, then only GenerationState overlay; all transport/calculator data
 * synthetic. No API contact. */
fun main(args:Array<String>){
    val baseline=args.singleOrNull()=="--baseline"
    val t03="Используй калькулятор: 137 умножить на 58. Ответь только целым числом без дополнительных слов."
    val mul=CalculatorOutcome.Value("7946","1","7946",true)
    fun run(prompt:String,expressions:List<String>,values:List<CalculatorOutcome>,reply:String,cancel:Boolean=false):ChatMessage{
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
        val out=checkNotNull(ledger.snapshot(thread.id))
        check(calls==2&&local==expressions.size) {"calls=$calls,local=$local,failure=${out.failure}"}
        check(out.stopped==cancel)
        val msg=out.thread.messages.last()
        check(msg.role=="assistant"&&msg.answerPassport?.requestedReasoning=="high")
        if(!cancel)check(msg.answerPassport?.status=="completed"&&out.failure==null)
        return msg
    }
    fun success(label:String,prompt:String,expression:String,value:CalculatorOutcome.Value,answer:String,alreadyCompact:Boolean=false){
        val msg=run(prompt,listOf(expression),listOf(value),answer)
        check(msg.calculatorValue==CalculatorChatValue(value.numerator,value.denominator))
        check(msg.generationProgress.any{it.label.contains("Расчёт готов")})
        if(baseline&&!alreadyCompact)check("Локальный расчёт" in msg.text){"$label: ${msg.text}"}
        else check(msg.text==answer){"$label: ${msg.text}"}
        println("PASS $label: ${if(baseline&&!alreadyCompact)"previous proof" else "bare answer"}, typed rational, progress, high; same 2 rounds")
    }
    success("frozen acceptance T03",t03,"137*58",mul,"7946")
    success("literal expression previous behavior","Используй калькулятор для 6*7. Ответь только целым числом.","6*7",CalculatorOutcome.Value("42","1","42",true),"42",true)
    success("word division exact decimal","Используй калькулятор: 9 разделить на 4. Только число.","9/4",CalculatorOutcome.Value("9","4","2.25",true),"2.25")
    success("word plus decimals","Используй калькулятор: 12.5 плюс 0.3. Только число с точкой.","12.5+0.3",CalculatorOutcome.Value("64","5","12.8",true),"12.8")
    success("word subtraction operand order","Воспользуйся калькулятором: 9 минус 4. Ответь только целым числом без дополнительных слов.","9-4",CalculatorOutcome.Value("5","1","5",true),"5")
    success("English divided by","Use the calculator for 63 divided by 3. Answer only the integer without extra words.","63/3",CalculatorOutcome.Value("21","1","21",true),"21")
    fun preserve(label:String,prompt:String,expressions:List<String>,values:List<CalculatorOutcome>,answer:String,cancel:Boolean=false){
        val msg=run(prompt,expressions,values,answer,cancel)
        check("Локальный расчёт" in msg.text){"$label: ${msg.text}"}
        println("PASS $label: real proof retained")
    }
    preserve("wrong final",t03,listOf("137*58"),listOf(mul),"7947")
    preserve("wrong expression though correct receipt",t03,listOf("3+4"),listOf(CalculatorOutcome.Value("7","1","7",true)),"7")
    preserve("reordered subtraction","Используй калькулятор: 9 минус 4. Ответь только целым числом без дополнительных слов.",listOf("4-9"),listOf(CalculatorOutcome.Value("-5","1","-5",true)),"-5")
    preserve("unrequested model prose",t03,listOf("137*58"),listOf(mul),"Ответ 7946")
    preserve("additional task",t03+" Объясни формулу.",listOf("137*58"),listOf(mul),"7946")
    preserve("chain of word operations","Используй калькулятор: 137 умножить на 58 плюс 2. Только число.",listOf("137*58+2"),listOf(CalculatorOutcome.Value("7948","1","7948",true)),"7948")
    preserve("inexact decimal","Используй калькулятор: 1 разделить на 3. Только число.",listOf("1/3"),listOf(CalculatorOutcome.Value("1","3","0.333333333333333333333333",false)),"0.333333333333333333333333")
    preserve("fraction despite integer request","Используй калькулятор: 1 разделить на 2. Ответь только целым числом без дополнительных слов.",listOf("1/2"),listOf(CalculatorOutcome.Value("1","2","0.5",true)),"0.5")
    preserve("local failure",t03,listOf("137*58"),listOf(CalculatorOutcome.Error("internal","local failure")),"7946")
    preserve("multiple observations",t03,listOf("137*58","2+2"),listOf(mul,CalculatorOutcome.Value("4","1","4",true)),"7946")
    preserve("cancelled second round",t03,listOf("137*58"),listOf(mul),"7946",true)
}
