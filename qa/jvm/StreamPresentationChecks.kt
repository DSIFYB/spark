package dev.lumen.chat

fun main(args:Array<String>){
    fun parse(input:String)=StreamPresentation.parse(input).also{r->
        check(r.spans.all{it.start>=0&&it.end<=r.text.length&&it.start<it.end}){"Invalid span bounds for ${input.take(100)}"}
    }
    fun text(input:String,expect:String){val r=parse(input);check(r.text==expect){"Input '$input': '${r.text}', expected '$expect'"}}
    val heading=parse("## Решение")
    check(heading.text=="Решение"&&heading.spans.any{it.style==StreamPresentation.Style.HEADING&&it.level==2})
    listOf("*","**","***","#","##","```","``").forEach{text(it,"")}
    val bold=parse("**Задача:** найти ответ")
    check(bold.text=="Задача: найти ответ")
    check(bold.spans.any{it.style==StreamPresentation.Style.BOLD&&bold.text.substring(it.start,it.end)=="Задача:"})
    val sample="**Задача:** найти ответ, *быстро* и **точно**."
    for(i in 0..sample.length){check('*' !in parse(sample.take(i)).text){"Delimiter escaped at prefix $i"}}
    text("**bold*","bold")
    text("Текст ** ","Текст  ")
    val nested=parse("**bold *ital***")
    check(nested.text=="bold ital"&&nested.spans.any{it.style==StreamPresentation.Style.BOLD}&&nested.spans.any{it.style==StreamPresentation.Style.ITALIC})
    text("* пункт\n- ещё\n---\n**Ответ:**","• пункт\n• ещё\nОтвет:")
    text("2 * 3 and 2*3 and snake_case","2 * 3 and 2*3 and snake_case")
    text("\\*literal\\*","*literal*")
    val code=parse("```kotlin\nval text = \"**\"\n```")
    check(code.text=="val text = \"**\"\n"&&code.spans.single().style==StreamPresentation.Style.CODE)
    text("```kotlin\nval text = \"**\"\n``","val text = \"**\"\n")
    text("`a*b` and `x*y","a*b and x*y")
    text("See [**источник**](https://example.com)","See источник")
    text("See [источник](https://exa","See источник")
    text("[1] цитата","[1] цитата")
    text("Радиус \\(x^2\\)","Радиус x²")
    text("Радиус \\(x^","Радиус Формула…")
    val integral=parse("\\[\\int_0^1 x^2\\,dx\\]")
    check(integral.text=="∫₀¹ x² dx\n"&&integral.spans.single().style==StreamPresentation.Style.MATH)
    text("Цена $100 и $200","Цена $100 и $200")
    text("Формула $2+2$","Формула 2+2")
    text("\uD83C\uDF19 **ок**","🌙 ок")
    val endsHigh="emoji \uD83D"
    text(endsHigh,"emoji ")
    val payload="""<!DOCTYPE html>
<html><body><svg id="circle"></svg>
<input type="range" min="1" max="10" value="6">
<script>const secret = "WIDGET_SOURCE_SENTINEL"; let radius=6;</script>
</body></html>"""
    val marker=WidgetProtocol.CREATING
    val preface="**Готово:**\n"
    val fences=listOf("```lumen-widget", "```html", "```")
    for((n,fence) in fences.withIndex()){
        val expected=n!=0
        val fixture="$preface$fence\n$payload\n```\nДвигай ползунок."
        for(i in 0..fixture.length){
            val partial=fixture.take(i)
            val r=StreamPresentation.parse(partial,expected)
            check(r.spans.all{it.start>=0&&it.end<=r.text.length&&it.start<it.end})
            check('<' !in r.text && "WIDGET_SOURCE_SENTINEL" !in r.text && "radius=6" !in r.text){"Widget source leaked at $n/$i: ${r.text}"}
            if(i>=preface.length+fence.length+2)check(marker in r.text){"Missing widget status at $n/$i: ${r.text}"}
        }
        val finished=StreamPresentation.parse(fixture,expected)
        check(finished.text=="Готово:\n$marker\nДвигай ползунок.")
        check(WidgetProtocol.fences(fixture).single().let{it.closed&&it.code==payload&&WidgetProtocol.isWidgetFence(it.header,it.code,expected)})
    }
    for(i in 1..payload.length){
        val prefix=payload.take(i)
        check(StreamPresentation.parse(prefix,true).text==marker){"Raw HTML leaked at $i"}
    }
    check(WidgetProtocol.isRawWidget(payload,true)&&!WidgetProtocol.isRawWidget(payload,false))
    check(!WidgetProtocol.isRawWidget(payload.dropLast(7),true)&&WidgetProtocol.isPartialRawWidget(payload.dropLast(7),true))
    check(StreamPresentation.parse(payload,false).text==payload)
    val source="```html\n$payload\n```"
    val normal=StreamPresentation.parse(source)
    check(normal.text=="$payload\n"&&normal.spans.single().style==StreamPresentation.Style.CODE)
    check(!WidgetProtocol.containsCompleteWidget(source,false))
    for(i in 0..source.length){
        val visible=StreamPresentation.parse(source.take(i),false).text
        check(marker !in visible)
        if(i>="```html\n".length+payload.length)check(payload in visible)
    }
    val nestedWidgetExample="````markdown\n```lumen-widget\n$payload\n```\n````"
    check(WidgetProtocol.fences(nestedWidgetExample).single().header=="markdown")
    check(!WidgetProtocol.containsCompleteWidget(nestedWidgetExample,false))
    check(payload in StreamPresentation.parse(nestedWidgetExample).text)
    check(StreamPresentation.parse("~~~lumen-widget\n$payload\n~~~").text.trim()==marker)
    val windows="```lumen-widget\r\n"+payload.replace("\n","\r\n")+"\r\n```"
    check(StreamPresentation.parse(windows).text.trim()==marker&&WidgetProtocol.containsCompleteWidget(windows,false))
    val stopped="```lumen-widget\n<script>WIDGET_SOURCE_SENTINEL"
    check(WidgetProtocol.fences(stopped).single().let{!it.closed&&WidgetProtocol.isWidgetFence(it.header,it.code,false)})
    check(StreamPresentation.parse(stopped).text.trim()==marker)
    check(!WidgetProtocol.containsCompleteWidget(stopped,false))
    val huge="```lumen-widget\n<script>/*"+"x".repeat(220_000)
    check(StreamPresentation.parse(huge).text.trim()==marker)
    check(StreamPresentation.parse("```html\n<p>ordinary</p>\n```").text=="<p>ordinary</p>\n")
    check(StreamPresentation.parse("```python\nprint('ok')\n```",true).text=="print('ok')\n")
    check(StreamPresentation.parse("Пример <html> в тексте",true).text=="Пример <html> в тексте")
    // Real model variants: noncanonical labels and complete raw documents with
    // normal explanation on either side. Every streamed prefix must stay prose/status.
    val mixed="Меняй радиус прямо здесь:\n\n"+payload+"\n\nРезультат меняется сразу."
    val block=WidgetProtocol.responseBlocks(mixed,true).single()
    check(block.raw&&block.closed&&block.code==payload&&WidgetProtocol.renderableHtml(block.code))
    check(mixed.substring(0,block.start).contains("Меняй радиус")&&mixed.substring(block.end).contains("Результат меняется"))
    check(WidgetProtocol.containsCompleteWidget(mixed,true)&&!WidgetProtocol.containsCompleteWidget(mixed,false))
    for(i in 0..mixed.length){
        val text=StreamPresentation.parse(mixed.take(i),true).text
        check("WIDGET_SOURCE_SENTINEL" !in text&&'<' !in text){"Embedded raw HTML leaked at $i: $text"}
    }
    val mixedPreview=StreamPresentation.parse(mixed,true).text
    check("Меняй радиус" in mixedPreview&&marker in mixedPreview&&"Результат меняется" in mixedPreview)
    val secondWidget="<svg><text>SECOND_WIDGET_SOURCE</text></svg>"
    val twoWidgets="**До**\n$payload\nМежду\n$secondWidget\n*После*"
    val twoPreview=StreamPresentation.parse(twoWidgets,true)
    check(twoPreview.text=="До\n$marker\n\nМежду\n$marker\n\nПосле")
    check(twoPreview.spans.count{it.style==StreamPresentation.Style.ITALIC}==3)
    check(WidgetProtocol.responseBlocks(twoWidgets,true).map{it.code}==listOf(payload,secondWidget))
    // No '<' before a canonical widget's body arrives is common in live
    // streams. The fast path must still reserve a widget, not show code.
    check(StreamPresentation.parse("```lumen-widget\n",true).text=="$marker\n")
    val rawSameLine=payload+"  Готово."
    check(WidgetProtocol.responseBlocks(rawSameLine,true).single().end==payload.length)
    check("Готово." in StreamPresentation.parse(rawSameLine,true).text)

    for(header in listOf("html5","HTML+CSS","{.html}","widget","lumen_widget","spark-widget","unrecognized-label")){
        val fixture="Объяснение.\n```"+header+"\n"+payload+"\n```\nИтог."
        check(WidgetProtocol.responseBlocks(fixture,true).single().let{it.closed&&it.code==payload&&WidgetProtocol.isWidgetFence(it.header,it.code,true)})
        check(!WidgetProtocol.containsCompleteWidget(fixture,false))
        for(i in 0..fixture.length){
            val text=StreamPresentation.parse(fixture.take(i),true).text
            check('<' !in text&&"WIDGET_SOURCE_SENTINEL" !in text){"Noncanonical $header leaked at $i"}
        }
        check("Итог." in StreamPresentation.parse(fixture,true).text)
    }
    val explicitSource="```lumen-widget\n"+payload+"\n```"
    check(payload in StreamPresentation.parse(explicitSource,true,sourceOnly=true).text)
    check(marker !in StreamPresentation.parse(explicitSource,true,sourceOnly=true).text)
    check(!WidgetProtocol.isWidgetFence("lumen-widget",payload,true,sourceOnly=true))
    check(!WidgetProtocol.containsCompleteWidget(explicitSource,true,sourceOnly=true))

    val fakeClose="""<!doctype html><html><body><script>window.fake = "</html>";</script><!-- </html> -->"""
    val malformed=WidgetProtocol.responseBlocks("Описание:\n"+fakeClose,true).single()
    check(malformed.raw&&!malformed.closed&&!WidgetProtocol.renderableHtml(malformed.code))
    check(marker in StreamPresentation.parse("Описание:\n"+fakeClose,true).text)
    check("window.fake" !in StreamPresentation.parse("Описание:\n"+fakeClose,true).text)
    val realClose=fakeClose+"</body></html>"
    check(WidgetProtocol.responseBlocks(realClose,true).single().let{it.closed&&it.code==realClose&&WidgetProtocol.renderableHtml(it.code)})
    check(!WidgetProtocol.renderableHtml("const x = 1;"))
    check(WidgetProtocol.renderableHtml("<!doctype html><input type=range><svg></svg>"))
    val tooLarge="Описание:\n<!doctype html><html><body>"+"x".repeat(181_000)+"</body></html>"
    check(WidgetProtocol.responseBlocks(tooLarge,true).single().let{!it.closed&&it.code.length<=180_001})
    check(marker in StreamPresentation.parse(tooLarge,true).text&&"xxxxxx" !in StreamPresentation.parse(tooLarge,true).text)
    println("PASS: noncanonical HTML labels, bare documents with surrounding prose, explicit source preference, script/comment fake closings, incomplete and oversized input")

    if(args.isNotEmpty()){
        val oldCircle=java.io.File(args.single()).readText()
        val legacy="Изменяй радиус прямо здесь.\n\n```html\n$oldCircle\n```"
        for(i in 0..legacy.length){
            val result=StreamPresentation.parse(legacy.take(i),true)
            check('<' !in result.text&&"getElementById" !in result.text){"Actual old circle source leaked at $i"}
        }
        check(WidgetProtocol.fences(legacy).single().code==oldCircle.trimEnd())
        check(WidgetProtocol.containsCompleteWidget(legacy,true))
        check(oldCircle in StreamPresentation.parse(legacy,false).text)
        println("PASS: existing old-circle HTML fixture, every prefix, exact final source unchanged")
    }
    println("PASS: every prefix of new/legacy/unlabeled/bare widgets hidden, closed/unfinished boundaries, quoted widget source, ordinary code, CRLF and oversized stream")
    val long="**жирный** список *текст*; ".repeat(10_000)
    val start=System.nanoTime();val large=parse(long);val millis=(System.nanoTime()-start)/1_000_000
    check(large.text.length<160_010&&large.spans.size<=8_000&&'*' !in large.text)
    println("PASS: every streaming prefix, nested formatting, literal code/asterisks, links, TeX preview, UTF-16 and bounded long stream ($millis ms JVM)")
}
