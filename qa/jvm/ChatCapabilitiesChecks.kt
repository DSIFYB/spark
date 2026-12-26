package dev.lumen.chat

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

private const val capability = "[Lumen client capability:"
private const val example = "покажи мне интерактивный круг с изменением радиуса"
private const val completed = "Вот круг:\n```html\n<!doctype html><input type=range><svg></svg>\n```"
private fun user(text: String) = ChatMessage("user", text)
private fun assistant(text: String) = ChatMessage("assistant", text)
private fun prepared(text: String): String = ChatCapabilities.prepare(listOf(user(text))).single().text
private class CaptureHttp(url: URL, private val reply: String) : HttpURLConnection(url) {
    val bytes = ByteArrayOutputStream()
    override fun connect() { }
    override fun disconnect() { }
    override fun usingProxy() = false
    override fun getResponseCode() = 200
    override fun getContentType() = "text/event-stream"
    override fun getInputStream(): InputStream = ByteArrayInputStream(reply.toByteArray(Charsets.UTF_8))
    override fun getOutputStream() = bytes
    override fun setRequestProperty(key: String, value: String) { }
}

fun main() {
    val positives = listOf(
        example,
        "ПОКАЖИ МНЕ ИНТЕРАКТИВНЫЙ КРУГ",
        "интерактивный график",
        "Сделай интерактив: кинетическая модель",
        "сделай график, чтобы я мог менять коэффициент",
        "покажи график где можно менять параметры",
        "сделай интерактивный круг без кода",
        "сделай интерактивный график прямо в чате, не показывай код",
        "сделай диаграмму, добавь ползунок",
        "нарисуй график с ползунком",
        "make an interactive circle",
        "show an adjustable chart",
        "interactive graph",
        "创建一个可拖动的圆",
        "展示一个交互式图表",
        "интерактив",
        "интерактивная таблица",
        "нарисуй круг схемы и нтерактивный",
        "сделай в чате виджет с кнопкой",
        "сделай интерактивную HTML-страницу прямо в чате",
        "покажи интерактивный круг, а не сам код",
        "сделай круг без интерактива", "не нужно интерактивно, сделай круг", "интерактив не нужен, покажи круг",
        "draw a non-interactive circle", "make a graph, no interactivity", "不要交互，画一个圆", "нарисуй SVG пеликан"
    )
    positives.forEach { text ->
        val result = prepared(text)
        check(result.startsWith(text + "\n\n" + capability)) { "Missing hint for $text" }
        check(result.contains("```lumen-widget") && result.contains("directly in this chat") &&
            result.contains("Do not tell the user to save/open") && result.contains("no external resources or network"))
        check(result.contains("exactly one complete block and no other text") &&
            result.contains("transparent background") && result.contains("no outer card/border/header") &&
            result.contains("prefers-color-scheme") && result.contains("compact intrinsic height"))
    }
    println("PASS ${positives.size} user-facing interactive intents including exact screenshot query")

    val negatives = listOf(
        "привет, кто ты", "кто создал тебя?", "найди интеграл \\(x^2\\)",
        "что такое интерактивность", "как сделать интерактивный круг?", "я люблю интерактивные сайты",
        "переведи интерактивный круг", "сделай перевод слова slider",
        "what is an interactive graph?", "не рисуй круг", "покажи график занятий",
        "翻译互动式圆", "напиши Kotlin-приложение", "реши интеграл от 0 до 1",
        "покажи код интерактивного круга", "сделай HTML-код интерактивного круга",
        "создай интерактивный html файл", "сделай интерактивный HTML-сайт",
        "show me HTML code for an interactive circle", "create an interactive HTML page",
        "展示交互式图表的源代码",
        "покажи HTML-код интерактивного круга прямо в чате",
        "только исходный код виджета",
        "не нужен интерактив, напиши пример"
    )
    negatives.forEach { check(prepared(it) == it) { "Unrequested hint for $it" } }
    println("PASS ${negatives.size} ordinary, mathematical, explanatory, no-drawing and source-only prompts unchanged")

    val history = listOf(user(example), assistant(completed), user("добавь ещё секущую"))
    val followUp = ChatCapabilities.prepare(history)
    check(followUp.last().text.contains(capability) && followUp.dropLast(1) == history.dropLast(1))
    check(history.last().text == "добавь ещё секущую")
    for (text in listOf("привет", "сделай конспект", "объясни что такое секущая", "не надо интерактивно")) {
        val regular = history.dropLast(1) + user(text)
        check(ChatCapabilities.prepare(regular) === regular)
    }
    val ordinaryCode = listOf(user("сделай страницу сайта"), assistant(completed), user("исправь CSS"))
    check(ChatCapabilities.prepare(ordinaryCode) === ordinaryCode)
    val noCompletedCode = listOf(user(example), assistant("```html\n<input type=range>"), user("исправь CSS"))
    check(ChatCapabilities.prepare(noCompletedCode) === noCompletedCode)
    val newCompleted=completed.replace("```html","```lumen-widget")
    val chain=listOf(user(example),assistant(completed),user("добавь ещё секущую"),assistant(newCompleted),user("увеличь радиус"))
    check(ChatCapabilities.shouldPresentWidget(chain))
    check(!ChatCapabilities.shouldPresentWidget(chain.dropLast(1)+user("покажи код интерактивного круга")))
    val unrelated=listOf(user(example),assistant(completed),user("напиши простой HTML сайт"),assistant(completed),user("исправь CSS"))
    check(!ChatCapabilities.shouldPresentWidget(unrelated))
    check(ChatCapabilities.shouldPresentWidget(history.dropLast(1)+user("это просто код, сделай нормально")))
    val explicitSource=listOf(user("покажи код интерактивного круга"))
    check(ChatCapabilities.sourceOnly(explicitSource))
    check(!ChatCapabilities.shouldPresentWidget(explicitSource))
    check(!ChatCapabilities.shouldPresentWidget(explicitSource+assistant(newCompleted)+user("исправь CSS")))
    check(!ChatCapabilities.sourceOnly(listOf(user("сделай круг без интерактива"))))
    check(!ChatCapabilities.sourceOnly(listOf(user("сделай интерактив в чате, а не сам код"))))
    println("PASS follow-up edits and repair only in recent interactive exchange, source-only override, original history untouched")

    val inputAttachment = ChatAttachment("file","note.txt","text/plain",6,text="текст")
    val original = listOf(user("Привет"), assistant("Привет!"), user(example).copy(attachments=listOf(inputAttachment)))
    val settings = ChatSettings(contextTokens=1024, systemPrompt="Пиши по-русски.")
    val altered = ChatCapabilities.prepare(original)
    val context = ContextBuilder.build(altered, settings)
    val base = ContextBuilder.build(original, settings)
    check(context.estimatedTokens > base.estimatedTokens && context.estimatedTokens <= settings.contextTokens && !context.latestTruncated)
    check(original.last().text == example && altered.last().id == original.last().id && altered.last().createdAt == original.last().createdAt)
    check(altered.last().attachments == original.last().attachments && context.messages.last().text.contains("[Файл: note.txt]"))
    check(context.messages.first().role == "system" && context.messages.first().text == settings.systemPrompt)
    check(context.messages.last().text.contains(capability))
    println("PASS ephemeral hint included in context budget without mutating saved message, custom system instruction or attachments")

    lateinit var mockHttp: CaptureHttp
    val fixture = "Вот круг:\n```html\n<!doctype html><input type=range><svg></svg>\n```"
    val first = JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("delta", JSONObject().put("content",fixture.substringBefore("```")))))
    val rest = JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("delta", JSONObject().put("content",fixture.substring(fixture.indexOf("```")))).put("finish_reason","stop")))
    val sse = "data: $first\n\ndata: $rest\n\ndata: [DONE]\n\n"
    val transport = OpenAiTransport { url ->
        check(url.host == "fixture.invalid")
        CaptureHttp(url,sse).also { mockHttp=it }
    }
    val remote = context.messages.map { RequestMessage(it.role,it.text) }
    val streamed = StringBuilder()
    transport.stream(ApiConfig("https://fixture.invalid/v1","mock-only"),"mock-model",remote) { streamed.append(it) }
    val wire = JSONObject(mockHttp.bytes.toString("UTF-8"))
    val wireMessages = wire.getJSONArray("messages")
    check(wireMessages.getJSONObject(0).getString("content") == settings.systemPrompt)
    check(wireMessages.getJSONObject(wireMessages.length()-1).getString("content") == context.messages.last().text)
    check(wire.getBoolean("stream") && wire.getString("model") == "mock-model")
    check(streamed.toString() == fixture)
    println("PASS mock wire receives exact interactive capability and returns full fenced HTML across SSE chunks")

    val plain = ContextBuilder.build(ChatCapabilities.prepare(listOf(user("кто ты"))), ChatSettings(contextTokens=1024))
    transport.stream(ApiConfig("https://fixture.invalid/v1","mock-only"),"mock-model",plain.messages.map { RequestMessage(it.role,it.text) }) {}
    val ordinary = JSONObject(mockHttp.bytes.toString("UTF-8")).getJSONArray("messages")
    check(ordinary.length() == 1 && ordinary.getJSONObject(0).getString("content") == "кто ты")
    println("PASS mock wire ordinary chat retains exactly one unmodified user message and no new system prompt")
}
