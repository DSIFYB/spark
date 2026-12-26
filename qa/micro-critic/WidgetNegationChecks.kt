package dev.lumen.chat

/** Actual ChatCapabilities and saved/transient widget projections; no model or network. */
fun main(args:Array<String>){
    val payload="<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 100 100\"><circle cx=\"50\" cy=\"50\" r=\"25\"/></svg>"
    val visual="```lumen-widget\n$payload\n```"
    fun user(q:String)=ChatMessage("user",q)
    fun assistant(a:String)=ChatMessage("assistant",a)
    val cases=listOf(
        "Сделай интерактивный круг, не показывай исходный код" to true,
        "Нарисуй схему клетки; не надо показывать исходный код." to true,
        "Нарисуй SVG, не выводи исходный HTML-код" to true,
        "Сделай интерактивный график без исходного SVG-кода" to true,
        "Покажи интерактивный круг, а не исходный код" to true,
        "Make an interactive circle; don't show the source code" to true,
        "Draw an SVG circle without SVG code" to true,
        "Show interactive graph, not the raw HTML code" to true,
        "Сделай интерактивный круг, а не сам код" to true,
        "Сделай круг без интерактива" to true,
        "Покажи код интерактивного круга" to false,
        "Покажи только исходный код SVG" to false,
        "Дай HTML-код прямо в чате" to false,
        "Не показывай исходный код, но пришли SVG-код" to false,
        "Не выводи HTML-код, но создай HTML-файл с интерактивным кругом" to false,
        "Сделай интерактивный круг; don't show HTML code, but give CSS code" to false,
        "Make interactive SVG, but show source code" to false,
        "Создай интерактивный html файл" to false,
        "Не надо интерактивно, напиши пример" to false)
    fun verify(q:String,history:List<ChatMessage>,expected:Boolean,source:Boolean=!expected){
        val actual=ChatCapabilities.shouldPresentWidget(history)
        val actualSource=ChatCapabilities.sourceOnly(history)
        check(actual==expected&&actualSource==source){"intent $q: widget=$actual, source=$actualSource"}
        val prepared=ChatCapabilities.prepare(history)
        check(prepared.last().text.startsWith(q))
        check(prepared.dropLast(1)==history.dropLast(1))
        check((prepared.last().text.contains("Lumen client capability:")==expected))
        check(history.last().text==q)
        val rendered=StreamPresentation.parse(visual,actual,actualSource)
        check((WidgetProtocol.CREATING in rendered.text)==expected){"stream: $q -> ${rendered.text}"}
        check((payload in rendered.text)==!expected){"source visibility: $q"}
        val thread=ChatThread(title="fixture",messages=history+assistant(visual))
        check((ChatFileProjection.list(thread).any{it is ChatFileRef.Widget&&it.messageIndex==history.size})==expected){"saved projection: $q"}
    }
    if(args.firstOrNull()=="baseline"){
        val q=cases.first().first
        val h=listOf(user(q))
        check(ChatCapabilities.sourceOnly(h)&&!ChatCapabilities.shouldPresentWidget(h))
        println("BASELINE reproduces false source-only classification")
        return
    }
    cases.forEach{(q,expected)->verify(q,listOf(user(q)),expected)}
    val h=listOf(user("Сделай интерактивный круг"),assistant(visual))
    for(q in listOf("Исправь ползунок, не показывай исходный код","не выводи исходный HTML-код","не надо показывать исходный код.","Не показывай исходный код.","Don't show the source code"))verify(q,h+user(q),true)
    for(q in listOf("покажи только исходный код","не надо интерактивно, покажи пример"))verify(q,h+user(q),false)
    val unrelated=listOf("Напиши план изучения биологии без исходного кода.","Напиши объяснение алгоритма без кода.","Объясни что такое SVG, без исходного кода.","Что такое митоз? Без исходного кода.","Составь учебное расписание, без кода.","Сделай новую задачу по географии, не показывай исходный код.","Переведи «не показывай исходный код».")
    for(q in unrelated){
        val next=h+user(q)
        check(!ChatCapabilities.shouldPresentWidget(next)&&!ChatCapabilities.sourceOnly(next)){"Unrelated follow-up: $q"}
        check(ChatCapabilities.prepare(next)===next)
    }
    for(q in listOf("Что такое HTML?","не показывай исходный код","не нужен интерактив, напиши пример")){
        val ordinary=listOf(user(q))
        check(!ChatCapabilities.shouldPresentWidget(ordinary)&&!ChatCapabilities.sourceOnly(ordinary))
        check(ChatCapabilities.prepare(ordinary)===ordinary)
    }
    println("PASS ${cases.size} direct intent/projection cases, 7 follow-ups, 7 unrelated follow-up regressions and 3 ordinary controls; no API")
}
