package dev.lumen.chat

fun main() {
    val svg="""<svg width="800" height="500" viewBox="0 0 800 500"><defs><linearGradient id="wing"><stop offset="0" stop-color="#fff"/><stop offset="1" stop-color="#aaa"/></linearGradient></defs><path d="M 50 240 Q 300 30 460 180 L 730 220 L 570 240" fill="url(#wing)" stroke="#222"/><circle cx="550" cy="170" r="7"/><text x="20" y="470">Пеликан</text></svg>"""
    val prompts=listOf("нарисуй SVG пеликан","нарисуй SVG пеликана","нарисуй круг без интерактива","сделай svg файл пеликана")
    for(raw in prompts){
        val history=listOf(ChatMessage("user",raw))
        check(ChatCapabilities.shouldPresentWidget(history)&&!ChatCapabilities.sourceOnly(history)){"drawing not recognized: $raw"}
        check(ChatCapabilities.prepare(history).last().text.contains("complete self-contained SVG"))
    }
    for(raw in listOf("покажи код SVG пеликана","покажи SVG-код","напиши HTML-код интерактива")){
        val history=listOf(ChatMessage("user",raw))
        check(ChatCapabilities.sourceOnly(history)&&!ChatCapabilities.shouldPresentWidget(history)){"Source request lost: $raw"}
    }
    val interactive=ChatCapabilities.prepare(listOf(ChatMessage("user","нарисуй график с ползунком"))).last().text
    check(!interactive.contains("without sliders or animation"))
    val declared="<?xml version=\"1.0\" encoding=\"UTF-8\"?>"+svg
    check(WidgetProtocol.renderableHtml(declared))
    check(WidgetProtocol.exportFile(declared)?.extension=="svg")
    for(i in 1..declared.length)check(WidgetProtocol.CREATING in StreamPresentation.parse(declared.take(i),true).text)
    for(payload in listOf(svg,"Представляю рисунок.\n"+svg+"\nИтог.","До рисунка.\n```svg\n$svg\n```\nПосле рисунка.")){
        val found=WidgetProtocol.responseBlocks(payload,true).single()
        check(found.closed&&found.code==svg&&WidgetProtocol.renderableHtml(found.code))
        for(i in 0..payload.length){
            val visible=StreamPresentation.parse(payload.take(i),true).text
            check('<' !in visible&&"viewBox=" !in visible&&"path d=" !in visible){"leaked SVG prefix $i"}
        }
        check(WidgetProtocol.CREATING in StreamPresentation.parse(payload,true).text)
        if(payload.startsWith("До рисунка"))check(StreamPresentation.parse(payload,true).text=="До рисунка.\n"+WidgetProtocol.CREATING+"\nПосле рисунка.")
    }
    check(WidgetProtocol.renderableHtml("<svg viewBox=\"0 0 10 10\"/>"))
    check(!WidgetProtocol.renderableHtml(svg.dropLast(6)))
    val file=checkNotNull(WidgetProtocol.exportFile(svg))
    check(file.extension=="svg"&&file.mime=="image/svg+xml"&&file.content.replace(" xmlns=\"http://www.w3.org/2000/svg\"","")==svg)
    check(WidgetProtocol.exportFile(file.content)?.content==file.content)
    for(bad in listOf(
        "<svg><script>alert(1)</script></svg>",
        "<svg onload='alert(1)'/>",
        "<svg><use href='https://invalid.invalid/x.svg#x'/></svg>",
        "<svg><style>path { fill:url(https://invalid.invalid/x) }</style></svg>",
        "<svg><foreignObject><p>foreign</p></foreignObject></svg>"
    )){
        val unsafe=checkNotNull(WidgetProtocol.exportFile(bad));check(unsafe.extension=="html")
        val shell=InlineWidgetMarkup.page(unsafe.content,false)
        check("sandbox=\"allow-scripts\"" in shell&&"default-src 'none'" in shell&&"allow-same-origin" !in shell)
    }
    println("PASS exact pelican request routes to a complete actual SVG, raw/fenced every stream prefix hidden; explicit source stays literal; downloadable SVG namespace and bytes preserved, active SVG falls back to isolated HTML.")
    val quoted="Факт [1][2]. Формула \\(A[1]\\). Код `foo[1]`. [1](https://example.test) и [1, 2]. Массив A[2]."
    val labels=mapOf("0123456789abcdef" to "example.test")
    check(CitationPresentation.prose(quoted,labels).text==quoted)
    val raw="**Факт** [[src:0123456789abcdef]].\n```kotlin\nval a = x[1]\n```\nФормула \\(A[1]\\)."
    val visible=StreamPresentation.parse(raw,false,false,labels)
    check("Факт ‹example.test›." in visible.text&&"x[1]" in visible.text&&"A[1]" in visible.text)
    check(visible.spans.all{it.start>=0&&it.end<=visible.text.length&&it.start<it.end})
    println("PASS source-bound citation and exact code/math/link/array preservation")
}
