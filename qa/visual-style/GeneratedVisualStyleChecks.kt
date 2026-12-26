package dev.lumen.chat

import org.json.JSONObject

private const val VIS="Построй интерактивный график температуры с ползунком."
private const val SOURCE="Покажи исходный HTML-код интерактивного графика."
private const val DOC="Создай файл DOCX с научным отчётом."
private const val HTML="<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 100 80\"><circle cx=\"50\" cy=\"40\" r=\"10\" fill=\"red\"/><text x=\"2\" y=\"12\" fill=\"blue\">A</text></svg>"

private fun captured(prompt:String):Pair<List<RequestMessage>,String?>{
    val thread=ChatThread(title="fixture",draft=prompt)
    val request=GenerationRequest(thread,listOf(ChatMessage("user",prompt)),thread.title,true,
        ChatSettings(baseUrl="https://fixture.invalid/v1",model="fixture-test",contextTokens=8192,memoryEnabled=false),
        ApiConfig("https://fixture.invalid/v1","fixture-not-live"),"high",false,"",modelDirectedTools=false)
    val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
    var wire:List<RequestMessage>?=null
    GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("no image")},
        elapsedMillis={1L},stream={_,_,_,_->error("Use fixture")},
        streamInfo={_,m,_,_,_,cb->wire=m;cb(if(prompt==VIS)"```lumen-widget\n"+HTML+"\n```" else "Fixture answer");null}))
    return checkNotNull(wire) to ledger.snapshot(thread.id)?.failure
}
fun main(){
    val vis=captured(VIS)
    val exact=vis.first.joinToString("\n"){it.text}
    check(vis.second==null && "Spark visual defaults" in exact && "--spark-ink" in exact && "No hard-coded blue/violet panels" in exact)
    check("reserved lumen-widget fence" in exact && VIS in exact)
    check(vis.first.last().role=="user" && "[Spark widget visual contract:" in vis.first.last().text)
    check(vis.first.filter{it.role=="system"}.none{"Spark visual defaults" in it.text})
    val source=captured(SOURCE).first.joinToString("\n"){it.text}
    check("Spark visual defaults" !in source && SOURCE in source)
    val document=captured(DOC).first.joinToString("\n"){it.text}
    check("Spark visual defaults" !in document && "spark-document" in document && DOC in document)
    val original=ChatMessage("user",VIS)
    val context=PreparedContext(listOf(ChatMessage("system","Project instructions","system"))+
        ChatCapabilities.prepare(listOf(original)),200,0,"")
    val tight=SparkHarnessInstructions.visualChat(context,200,artifact=false,widget=true,sourceOnly=false)
    check(tight===context)
    val spare=SparkHarnessInstructions.visualChat(context,8192,artifact=false,widget=true,sourceOnly=false)
    check(spare.estimatedTokens>context.estimatedTokens&&spare.messages.last().text.startsWith(context.messages.last().text))
    check(spare.messages.first()==context.messages.first()&&"Spark visual defaults" in spare.messages.last().text&&original.text==VIS)
    check(SparkHarnessInstructions.visualChat(spare,8192,false,true,false)===spare)
    val ordinary=PreparedContext(listOf(ChatMessage("system","Project instructions","system"),ChatMessage("user","Сравни числа")),200,0,"")
    val ordinaryStyle=SparkHarnessInstructions.visualChat(ordinary,8192,false,false,false)
    check(ordinaryStyle.messages.first().text.contains("Spark visual defaults")&&ordinaryStyle.messages.last()==ordinary.messages.last())
    check(SparkHarnessInstructions.visualChat(context,8192,true,true,false)===context)
    check(SparkHarnessInstructions.visualChat(context,8192,false,true,true)===context)
    val work=listOf(RequestMessage("system","Exact JSON document protocol"),RequestMessage("user","Original user scope"))
    check(SparkHarnessInstructions.work(work,SparkHarnessInstructions.WorkPhase.COMPOSE,8192).joinToString{it.text}.contains("Spark visual defaults").not())
    check(SparkHarnessInstructions.work(work,SparkHarnessInstructions.WorkPhase.COMPOSE,8192,SparkGeneratedVisuals.ANSWER)
        .joinToString{it.text}.contains("Spark visual defaults"))
    println("PASS 1: actual Chat model request receives visual/default/negative guidance; source-only and DOCX exempt; tight context unchanged; Work document envelope exempt")

    val dark=SparkGeneratedVisuals.variables(true);val light=SparkGeneratedVisuals.variables(false)
    check("--spark-bg:#141517;" in dark&&"--spark-highlight:#FF765E;" in dark&&"--spark-ink:#F3F4F6;" in dark)
    check("--spark-bg:#F7F8F9;" in light&&"--spark-highlight:#B7361E;" in light&&"--spark-ink:#131416;" in light)
    val themedDark=InlineWidgetMarkup.page(HTML,true);val themedLight=InlineWidgetMarkup.page(HTML,false)
    check(dark in themedDark&&light in themedLight&&dark !in themedLight&&light !in themedDark)
    check("sandbox=\"allow-scripts\"" in themedDark&&"allow-same-origin" !in themedDark&&"connect-src &#39;none&#39;" in themedDark)
    check("fill=&quot;red&quot;" in themedDark&&"fill=&quot;blue&quot;" in themedLight)
    val css=SparkGeneratedVisuals.css(true)
    check("svg" !in css&&"path" !in css&&"!important" !in css&&":where(button" in css)
    val legacyDark=InlineWidgetMarkup.page(HTML,true,sparkDefaults=false)
    val legacyLight=InlineWidgetMarkup.page(HTML,false,sparkDefaults=false)
    check("--spark-" !in legacyDark&&"#F2F2F1" in legacyDark&&"fill=&quot;red&quot;" in legacyDark)
    check("--spark-" !in legacyLight&&"#191919" in legacyLight)
    check(SparkGeneratedVisuals.requestsVisualUi("Создай сайт с удобной панелью")&&
        SparkGeneratedVisuals.requestsVisualUi("Build a website dashboard"))
    check(!SparkGeneratedVisuals.requestsVisualUi("Напиши interface TypeScript для данных")&&
        !SparkGeneratedVisuals.requestsVisualUi("Объясни что такое веб-приложение"))
    val downloaded=WidgetProtocol.exportFile(HTML)
    check(downloaded?.mime=="image/svg+xml"&&downloaded.content==HTML)
    println("PASS 2: exact native dark/light theme, sandbox unchanged, authored geometry/paint retained, standalone SVG exact export, defaults low-specificity")
}
