package dev.lumen.chat

private val linePrompt="Нарисуй график в чате: пять точек (0;0), (1;2), (2;4), (3;6), (4;8), прямую y=2x, оси x и y, деления и подписи. Без демонстрации кода."
private val barPrompt="Сделай интерактивную столбчатую диаграмму прямо в чате: A=20, B=40, C=60. Переключатель меняет абсолютные значения на проценты от суммы. Сохрани пропорциональные столбцы и подписи. Без демонстрации кода."
private val svgPrompt="Нарисуй статический SVG-график в чате: пять точек (0;0), (1;2), (2;4), (3;6), (4;8), прямую y=2x, оси x и y, деления и подписи. Используй viewBox, без анимации, без элементов управления, без внешних ресурсов и без демонстрации кода."
private val lineJson="""{"type":"line","xLabel":"x","yLabel":"y","points":[[-2,-4],[0,0],[1,2],[4,8]]}"""
private val barJson="""{"type":"bar","yLabel":"Продажи, шт.","bars":[["A",20],["B",40],["C",60]],"percentToggle":true}"""
private fun one(text:String)=listOf(ChatMessage("user",text))
private fun frame(json:String)="```spark-chart\n"+json+"\n```"
private fun captured(prompt:String,reply:String):Pair<List<RequestMessage>,String?>{
    val thread=ChatThread(title="fixture",draft=prompt)
    val request=GenerationRequest(thread,one(prompt),thread.title,true,
        ChatSettings(baseUrl="https://fixture.invalid/v1",model="fixture-test",contextTokens=8192,memoryEnabled=false),
        ApiConfig("https://fixture.invalid/v1","fixture-not-live"),"high",false,"",modelDirectedTools=false)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
    var wire:List<RequestMessage>?=null
    GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("no image")},
        elapsedMillis={1L},stream={_,_,_,_->error("Use fixture")},
        streamInfo={_,m,_,_,_,cb->wire=m;cb(reply);null}))
    return checkNotNull(wire) to ledger.snapshot(thread.id)?.failure
}
fun main(){
    for(prompt in listOf(linePrompt,barPrompt,"Построй график функции y=2x по точкам (0;0), (1;2), (3;6).",
        "Построй столбчатую диаграмму: A=12, B=5, C=9.","Please draw a line chart for points (0,0), (1,2).")){
        check(NativeChartProtocol.requested(one(prompt))){"Native route missed: $prompt"}
        check(ChatCapabilities.shouldPresentWidget(one(prompt)))
    }
    for(prompt in listOf(svgPrompt,"Покажи исходный HTML-код интерактивного графика.",
        "Построй график y=2x с ползунком для x.","Построй график в CSV-файле по точкам (1,2), (2,4).",
        "Сделай DOCX с графиком y=2x.","Покажи график занятий 1 и 2 января.","Show work schedule graph with hours 1,2",
        "Нарисуй график y=2x жёлтым цветом.","Нарисуй график функции y=2x пунктиром.",
        "Объясни что такое график функции y=2x.","Нарисуй две линии графика по точкам 1 и 2.",
        "Нарисуй SVG схему окружности.","Запиши три точки графика y=2x как JSON-массив.")){
        check(!NativeChartProtocol.requested(one(prompt))){"Unexpected native route: $prompt"}
    }
    val chartMessage=one(linePrompt)
    val prepared=ChatCapabilities.prepare(chartMessage)
    check(chartMessage.single().text==linePrompt&&prepared.single().text.startsWith(linePrompt))
    for((prompt,json) in listOf(linePrompt to lineJson,barPrompt to barJson)){
        val(actual,failure)=captured(prompt,frame(json))
        check(failure==null)
        val wire=actual.joinToString("\n"){it.text}
        check("[Spark native chart:" in wire&&"spark-chart" in wire&&"exact numeric data" in wire)
        check("[Lumen client capability:" !in wire&&"Spark visual defaults" !in wire)
        check(prompt in wire)
        println("native wire hint bytes="+(actual.last().text.toByteArray().size-prompt.toByteArray().size))
    }
    val old=captured(svgPrompt,"example").first.joinToString("\n"){it.text}
    check("[Lumen client capability:" in old&&"Spark widget visual contract:" in old&&"[Spark native chart:" !in old)
    check(ChatCapabilities.prepare(one(svgPrompt)).single().text.contains("complete self-contained SVG"))
    val doc=captured("Создай файл DOCX с научным отчётом и графиком.", "example").first.joinToString("\n"){it.text}
    check("spark-document" in doc&&"[Spark native chart:" !in doc)
    val later=chartMessage+ChatMessage("assistant",frame(lineJson))+ChatMessage("user","Что это означает?")
    check(!NativeChartProtocol.requested(later))
    println("PASS 1: actual production route, native short capability, SVG/source/doc/complex exclusions, no history mutations.")

    val l=NativeChartProtocol.parse(lineJson) as NativeChartProtocol.Line
    val b=NativeChartProtocol.parse(barJson) as NativeChartProtocol.Bar
    check(l.points.map{it.x.text}==listOf("-2","0","1","4"))
    check(l.points.map{it.y.text}==listOf("-4","0","2","8"))
    val x=NativeChartGeometry.x(l);val y=NativeChartGeometry.y(l)
    check(x.at(-2.0)==0.0&&x.at(4.0)==1.0&&kotlin.math.abs(x.at(0.0)-1.0/3)<1e-12)
    check(y.at(-4.0)==0.0&&y.at(8.0)==1.0)
    val yBars=NativeChartGeometry.y(b)
    check(yBars.low==0.0&&yBars.high==60.0&&yBars.at(20.0)==1.0/3)
    check(b.bars.map{b.percentText(it)}==listOf("≈16.67%","≈33.33%","50%"))
    check(NativeChartGeometry.y(b,true).high==100.0)
    check(b.percent(b.bars[2])==50.0)
    val negative=NativeChartProtocol.parse("""{"type":"bar","yLabel":"Value","bars":[["A",-3],["B",0],["C",7]]}""") as NativeChartProtocol.Bar
    check(NativeChartGeometry.y(negative).low==-3.0&&NativeChartGeometry.y(negative).high==7.0)
    val zeros=NativeChartProtocol.parse("""{"type":"bar","yLabel":"Zero","bars":[["A",0]]}""") as NativeChartProtocol.Bar
    check(NativeChartGeometry.y(zeros).let{it.low==0.0&&it.high>0.0})
    check(NativeChartGeometry.domain(listOf(1e-12,1e-12)).ticks().all{it.isFinite()})
    val exact=NativeChartProtocol.parse("""{"type":"bar","yLabel":"Value","bars":[["A",0.000000000001],["B",1234567.890123456789]]}""") as NativeChartProtocol.Bar
    check(exact.bars[1].value.text=="1234567.890123456789")
    for(bad in listOf(lineJson.replace("[0,0]","[-2,1]"),lineJson.replace("[-2,-4]","[-2,NaN]"),
        lineJson.replace("[-2,-4]","[-2,\"-4\"]"),lineJson.replace("[-2,-4]","[-2,1e300]"),
        lineJson.replace("[-2,-4]","[-2,1e-300]"),lineJson.replace("[-2,-4]","[-2,01]"),
        lineJson.replace("[-2,-4]","[-2,-4,9]"),lineJson.replace("\"type\":\"line\"","\"type\":\"line\",\"type\":\"bar\""),
        lineJson.replace("\"type\":\"line\"","\"type\":\"line\",\"exec\":\"alert(1)\""),lineJson+"{}",
        barJson.replace("\"B\",40","\"B\",-40"),barJson.replace("\"B\",40","\"A\",40"),
        barJson.replace("20","0").replace("40","0").replace("60","0"),barJson.replace("true","\"true\""),
        barJson.replace("Продажи, шт.","\\uD800"),lineJson.replace("\"xLabel\":\"x\"","\"xLabel\":\"x\""+",\"extra\":1"),
        "{'type':'line'}",lineJson.replace("\"x\"","\""+ "x".repeat(65)+"\""),
        """{"type":"line","xLabel":"x","yLabel":"y","points":["""+(0..64).joinToString(","){"[$it,$it]"}+"]}")){
        check(NativeChartProtocol.parse(bad)==null){"Accepted invalid JSON: "+bad.take(150)}
    }
    val reply="Введение.\n"+frame(lineJson)+"\nИтог."
    for(i in 0..reply.length){
        val prefix=reply.take(i)
        val projection=StreamPresentation.parse(prefix,true,false,tableProjection=MarkdownTables::preview,chartExpected=true).text
        check(!projection.contains("xLabel")&&!projection.contains("[[-2")){"Raw JSON leaked at $i: $projection"}
    }
    val done=StreamPresentation.parse(reply,true,false,chartExpected=true).text
    check(done.count{it=='…'}==1&&done.count{it=='В'}==1&&"Итог." in done)
    check("xLabel" in StreamPresentation.parse(reply,true,true,chartExpected=true).text)
    check("xLabel" in StreamPresentation.parse(reply,true,false,chartExpected=false).text)
    check(WidgetProtocol.responseBlocks(reply,true).single().let{it.header=="spark-chart"&&it.closed&&it.code==lineJson})
    println("PASS 2: strict bounded parser, exact decimals, numeric axes/bar geometry, percent, all streaming prefixes and literal source exclusion.")
}
