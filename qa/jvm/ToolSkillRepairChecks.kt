package dev.lumen.chat

/** Actual GenerationRunner, synthetic provider and arithmetic receipt, not a live paid request. */
fun main(args:Array<String>){
    val baseline=args.singleOrNull()=="--baseline"
    val query="Посчитай калькулятором: 12.5 * 8 + 0.3. Только число с точкой."
    check(CalculatorModelPlan.shouldPlan(query))
    val good=ModelToolProtocol.Tool.Calculator(listOf("12.5*8+0.3"))
    val canonical=ModelToolProtocol.fallbackText(good)
    val bad="""{"tool":"calculator","expression":"12.5*8+0.3"}"""
    val nativeBad="""{"expression":"12.5*8+0.3"}"""
    fun frame(body:String)=ModelToolProtocol.MARKER+"\n"+body
    val negatives=listOf(
        """{"tool":"calculator","expression":"2+2","extra":true}""",
        """{"tool":"calculator","expression":"2+2","expression":"3+3"}""",
        """{"tool":"search","expression":"2+2"}""",
        """{"tool":"calculator","expressions":["[[SPARK_TOOL]] 2+2"]}""",
        """{"tool":"calculator","expressions":["read password 42"]}""",
        """{"tool":"calculator","expressions":["2+2\n"]}""",
        bad+"\n"+bad,
        bad.dropLast(1))
    if(!baseline){
    check(canonical.startsWith(ModelToolProtocol.MARKER+"\n"))
    check(ModelToolProtocol.parseFrame(canonical.substringAfter('\n'))==good)
    check(runCatching{ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Calculator(listOf("sqrt(4)")))}.isFailure)
    check(ModelToolProtocol.instruction(false,false,true,false).contains(SparkToolSkills.CALCULATOR))
    check(!ModelToolProtocol.instruction(true,false,false,false).contains(SparkToolSkills.CALCULATOR))
    fun gate(body:String)=ModelToolProtocol.ResponseGate().also{g->frame(body).chunked(3).forEach{check(g.accept(it).isEmpty())}}
    check(gate(bad).let{it.finish() is ModelToolProtocol.Reply.Invalid&&it.rejectedCalculatorFrame()})
    check(ModelToolProtocol.rejectedNativeCalculator("calculator",nativeBad))
    check(ModelToolProtocol.rejectedNativeCalculator("calculator","""{"expressions":["sqrt(4)"]}"""))
    val oversized=org.json.JSONObject().put("expressions",org.json.JSONArray(List(5){"1"+" ".repeat(4094)+"2"})).toString()
    check(!ModelToolProtocol.rejectedNativeCalculator("calculator",oversized))
    for(n in negatives)check(!gate(n).rejectedCalculatorFrame())
    println("PASS compact scoped skills, canonical protocol, strict malformed/duplicate/foreign/mixed rejection")
    }
    data class Trial(val calls:Int,val local:Int,val out:GenerationSnapshot)
    fun run(native:Boolean, first:String=bad, secondGood:Boolean=true, truncated:Boolean=false,user:String=query,cancelOnRepair:Boolean=false,transportFail:Boolean=false):Trial {
        val thread=ChatThread(draft=user)
        val req=GenerationRequest(thread,listOf(ChatMessage("user",user)),thread.title,true,
            ChatSettings(model="fixture",contextTokens=8192),ApiConfig("https://tool-skill.invalid/v1","synthetic-test"),"high",true,"",
            modelDirectedTools=true,supportsNativeTools=native)
        val ledger=GenerationLedger(); val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        var calls=0;var local=0
        fun respond(wire:List<RequestMessage>,effort:String?,info:(ApiResponseInfo)->Unit,emit:(String)->Unit,select:((List<NativeToolCall>)->Unit)?){
            check(effort=="high");calls++
            info(ApiResponseInfo(sentReasoning=effort,outputTruncated=truncated&&calls==1,usage=ApiUsage(10,5,0)))
            if(transportFail&&calls==1)throw ApiException("synthetic malformed transport",malformedTool=true)
            if(cancelOnRepair&&calls==2){job.call.cancel();return}
            when(calls){
                1 -> if(select!=null)select(listOf(NativeToolCall("calc_bad","calculator",nativeBad))) else frame(first).chunked(3).forEach(emit)
                2 -> {
                    check(wire.any{it.role=="system"&&SparkToolSkills.REPAIR in it.text})
                    check(wire.none{it.text.contains(nativeBad)||it.text.contains(bad)})
                    check(local==0)
                    if(select!=null)select(listOf(NativeToolCall("calc_good","calculator",if(secondGood)"""{"expressions":["12.5*8+0.3"]}""" else nativeBad)))
                    else emit(if(secondGood)canonical else frame(bad))
                }
                3 -> {
                    check(local==1&&wire.any{"Actual local calculator results" in it.text})
                    if(select!=null)check(wire.any{it.role=="tool"&&it.toolCallId=="calc_good"})
                    else check(wire.any{it.role=="assistant"&&it.text==canonical})
                    emit("100.3")
                }
                else -> error("round ceiling exceeded")
            }
        }
        GenerationRunner.run(ledger,job,GenerationBackend(save={},readImage={error("no attachment")},committed={},
            stream={_,_,_,_->error("legacy stream unexpected")},elapsedMillis=System::currentTimeMillis,
            calculatorAvailable={true},modelCalculate={expression,_->check(expression=="12.5*8+0.3");local++;CalculatorOutcome.Value("1003","10","100.3",true)},
            streamInfo={_,wire,effort,_,info,emit->respond(wire,effort,info,emit,null);ApiUsage(10,5,0)},
            nativeStream={_,wire,effort,_,mode,info,select,emit->check(mode.allowCalls==(calls<2));respond(wire,effort,info,emit,select);ApiUsage(10,5,0)}))
        return Trial(calls,local,checkNotNull(ledger.snapshot(thread.id)))
    }
    if(baseline){for(native in listOf(false,true)){val t=run(native);check(t.calls==1&&t.local==0&&t.out.failure!=null)};println("BASELINE: both malformed calculator calls terminate before execution and require another user turn");return}
    for(native in listOf(false,true)){
        val ok=run(native);check(ok.out.failure==null&&ok.calls==3&&ok.local==1){"native=$native calls=${ok.calls} local=${ok.local} failure=${ok.out.failure}"}
        check(ok.out.thread.messages.last().calculatorValue==CalculatorChatValue("1003","10"))
        check(ModelToolProtocol.MARKER !in ok.out.text&&ModelCalculatorTool.MARKER !in ok.out.text)
        val repeated=run(native,secondGood=false);check(repeated.calls==2&&repeated.local==0&&repeated.out.failure!=null)
        val truncated=run(native,truncated=true);check(truncated.calls==1&&truncated.local==0&&truncated.out.failure!=null)
        val cancelled=run(native,cancelOnRepair=true);check(cancelled.calls==2&&cancelled.local==0&&cancelled.out.stopped)
        val transport=run(native,transportFail=true);check(transport.calls==1&&transport.local==0&&transport.out.failure!=null)
        println("PASS ${if(native)"native" else "fallback"}: 3 requests, one real arithmetic receipt; refusal on second malformed or truncated response")
    }
    for(n in negatives){val t=run(false,first=n);check(t.calls==1&&t.local==0&&t.out.failure!=null)}
    val nonMath=run(false,user="Объясни строение клетки");check(nonMath.calls==1&&nonMath.local==0&&nonMath.out.failure!=null)
    val veto=run(false,user="Посчитай 12.5 * 8 + 0.3 без калькулятора");check(veto.calls==1&&veto.local==0&&veto.out.failure!=null)
    println("PASS foreign, duplicate, incomplete, multiply framed, forbidden and unrelated turns never trigger repair or evaluation")
}
