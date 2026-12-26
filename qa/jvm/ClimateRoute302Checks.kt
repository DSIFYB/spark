package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject

// Exact originally suggested prompt. This fixture does not infer a live model's
// private middle-round content, and uses synthetic data, not climate facts.
private const val prompt = "Проведи исследование изменения климата в Бузулуке, Оренбурге и Самаре за 2015–2025 годы. Найди реальные данные об осадках и температуре из открытых источников. Рассчитай средние значения, процентные изменения и линейные тренды. Построй интерактивные графики с выбором города и показателя. Объясни результаты с точки зрения экологии, проверь расчёты и укажи ограничения исследования. Создай научный отчёт Word на 8–10 страниц и отдельный CSV с исходными данными. Приведи ссылки на источники. Не выдумывай недостающие данные."
private val terms = listOf("Оренбург температура 2015 2025", "Самара Бузулук осадки 2015 2025")
private val first = WebSource("Синтетическая температура", "https://example.org/climate-a",
    "Fixture only; temperatures for synthetic cities A: 10, 20, 30; B: 12, 15, 18; C: 30, 60, 90. Three evenly separated years; not observations.")
private val second = WebSource("Синтетические осадки", "https://example.org/climate-b",
    "Fixture only; precipitation endpoints for synthetic cities A: 5 and 15; B: 40 and 60; C: 25 and 50; not observations.")
private val allExpressions = listOf("(10+20+30)/3", "(15-5)/5*100", "(30-10)/2", "(12+15+18)/3",
    "(60-40)/40*100", "(18-12)/2", "(30+60+90)/3", "(50-25)/25*100", "(90-30)/2")
private val values = listOf("20", "200", "10", "15", "50", "3", "60", "100", "30")

private fun climateCycle(count:Int,native:Boolean,baselineRejects:Boolean=false) {
    val expressions=allExpressions.take(count)
    val chat = ChatThread(draft = prompt)
    val input = ChatMessage("user", prompt)
    val request = GenerationRequest(chat, listOf(input), chat.title, true,
        ChatSettings(baseUrl = "https://fixture.invalid/v1", model = "fixture-test", contextTokens = 65536),
        ApiConfig("https://fixture.invalid/v1", "fixture-not-live"), "max", false, "",
        modelDirectedTools = true,supportsNativeTools=native)
    check(ChatArtifactIntent.resolve(request.messages) == null)
    check(!ChatArtifact.asksForWebLookup(prompt))
    check(ExplicitWebIntent.parse(prompt) == null)
    check(!UnifiedWorkspaceDispatch.authorized(request))
    val ledger = GenerationLedger()
    val job = checkNotNull(ledger.begin(request))
    check(ledger.claim(job.id) === job)
    val events = mutableListOf<String>()
    var calls = 0
    var save: ChatThread? = null
    var actualError: Throwable? = null
    fun calculatePayload()=JSONObject().put("expressions",JSONArray(expressions)).toString()
    fun respond(r:GenerationRequest,wire:List<RequestMessage>,effort:String?,
                info:(ApiResponseInfo)->Unit,delta:(String)->Unit,select:((List<NativeToolCall>)->Unit)?=null):ApiUsage? {
        try {
            calls++
            events += "model:$calls"
            check(r == request && effort == "max")
            val context = wire.joinToString("\n") { it.text }
            info(ApiResponseInfo(reasoningObserved=true))
            val reply = when(calls) {
                1 -> {
                    check(wire.last().text == prompt || prompt in wire.last().text)
                    if(select!=null) {
                        select(listOf(NativeToolCall("search1","search",JSONObject().put("queries",JSONArray(terms)).toString())))
                        ""
                    } else ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Search(terms))
                }
                2 -> {
                    check("Fixture only; temperatures" in context && "Fixture only; precipitation" in context)
                    if(select!=null) {
                        select(listOf(NativeToolCall("calc2","calculator",calculatePayload())))
                        ""
                    } else ModelCalculatorTool.MARKER+"\n"+calculatePayload()
                }
                3 -> {
                    check("Actual local calculator results" in context)
                    check(expressions.indices.all { expressions[it] in context && "\"numerator\":\"${values[it]}\"" in context })
                    "Синтетическая проверка: среднее 20, изменение 200%, наклон 10. Источники ${WebCitationEvidence.marker(first)} и ${WebCitationEvidence.marker(second)}. Не реальные данные."
                }
                else -> error("Unexpected model request")
            }
            reply.chunked(13).forEach(delta)
            return null
        } catch (e: Throwable) {
            actualError = e
            throw e
        }
    }
    val backend = GenerationBackend(
        save = { save = it }, readImage = { error("No image expected") }, committed = {},
        elapsedMillis = { 1L }, stream = { _, _, _, _ -> error("Use streamInfo fixture") },
        calculatorAvailable = { true },
        search = { query, _, _ ->
            events += "search:$query"
            listOf(if(query == terms[0]) first else if(query == terms[1]) second else error("Unplanned query"))
        },
        modelCalculate = { expression, call ->
            call.check()
            events += "calculate:$expression"
            val n = values[expressions.indexOf(expression)]
            CalculatorOutcome.Value(n, "1", n, true)
        },
        planInfo = { _, _, _, _, _, _ -> error("No search planning request expected") },
        createArtifact = { error("Literal prompt is not a typed file request in this release") },
        streamInfo = { r, wire, effort, _, info, delta -> respond(r,wire,effort,info,delta) },
        nativeStream = { r,wire,effort,_,mode,info,select,delta ->
            val all=mode.definitions
            val calc=(0 until all.length()).map{all.getJSONObject(it).getJSONObject("function")}.single{it.getString("name")=="calculator"}
            check(calc.getJSONObject("parameters").getJSONObject("properties").getJSONObject("expressions").getInt("maxItems")>=count)
            check(calls>=2||mode.allowCalls)
            respond(r,wire,effort,info,delta,select)
        }
    )
    GenerationRunner.run(ledger, job, backend)
    check(actualError == null) { "Fixture failed: ${actualError?.message}" }
    val snapshot = checkNotNull(ledger.snapshot(chat.id))
    val searchOnly = listOf("model:1") + terms.map { "search:$it" } + listOf("model:2")
    if(baselineRejects) {
        check(snapshot.failure!=null && !snapshot.busy && events==searchOnly)
        println("BASELINE rejects the nine-expression frame before any calculation; three-round success is impossible at its four-expression per-turn ceiling.")
        return
    }
    check(snapshot.failure == null && snapshot.committed && !snapshot.busy && save == snapshot.thread) {
        "Failed: ${snapshot.failure}; events: $events"
    }
    check(snapshot.text.contains("Синтетическая проверка") && snapshot.text.contains("наклон 10"))
    check(snapshot.thread.messages.last().webSources.size == 2)
    val expected = searchOnly + expressions.map { "calculate:$it" } + listOf("model:3")
    check(events == expected) { "Expected $expected, got $events" }
    println("PASS exact climate prompt uses normal tool path; neither typed artifact, separate workspace, nor special planning.")
    println("PASS ${if(native)"native" else "fallback"}: one Max search request, two evidence receipts, one Max batch of $count calculations, one Max final answer.")
}

private fun cumulativeBatchLimit() {
    // Both frames individually fit; their decoded total must not execute a
    // second local batch (and must not send a third provider request).
    val expr="1"+" ".repeat(2996)+"+2"
    val expressions=List(3){expr}
    val q="Сравни два условных набора чисел и проверь арифметику."
    val chat=ChatThread(draft=q)
    val req=GenerationRequest(chat,listOf(ChatMessage("user",q)),chat.title,true,
        ChatSettings(model="fixture-test",contextTokens=65536),ApiConfig("https://fixture.invalid","fixture-not-live"),"max",false,"")
    var calculations=0
    var calls=0
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val frame=ModelCalculatorTool.MARKER+"\n"+JSONObject().put("expressions",JSONArray(expressions)).toString()
    check(ModelToolProtocol.ResponseGate().also{it.accept(frame)}.finish() is ModelToolProtocol.Reply.Call)
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={},readImage={error("No image expected")},committed={},elapsedMillis={1L},
        stream={_,_,_,delta->calls++;delta(frame);null},
        calculatorAvailable={true},
        modelCalculate={_,_->calculations++;CalculatorOutcome.Value("3","1","3",true)}
    ))
    check(calls==2 && calculations==3 && ledger.snapshot(chat.id)?.failure?.contains("предел локальных расчётов")==true)
    println("PASS two individually valid batches cannot exceed cumulative 16 KiB; no second local execution or third provider call.")
}

fun main(args:Array<String>) {
    if(args.singleOrNull()=="baseline") {
        climateCycle(3,false)
        climateCycle(9,false,true)
    }else{
        climateCycle(9,false)
        climateCycle(9,true)
        cumulativeBatchLimit()
    }
    println("Offline plausibility check, not attribution of the live log's middle response, test of actual file outputs, or measurement of provider speed.")
}
