package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

private val config = ApiConfig("https://fixture.invalid/v1", "fixture-key-not-live")
private val user = listOf(RequestMessage("user", "Reference"))
private const val pageUrl = "https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/JSON"

private class FixtureHttp(url: URL, val raw: String, val media: String, val code: Int) : HttpURLConnection(url) {
    val sent = ByteArrayOutputStream()
    var errorReads = 0
    override fun connect() {}
    override fun disconnect() {}
    override fun usingProxy() = false
    override fun getResponseCode() = code
    override fun getContentType() = media
    override fun getInputStream() = ByteArrayInputStream(raw.toByteArray(Charsets.UTF_8))
    override fun getErrorStream() = getInputStream().also { errorReads++ }
    override fun getOutputStream() = sent
    fun payload() = JSONObject(sent.toString("UTF-8"))
}

private fun api(raw: String, media: String = "text/event-stream", code: Int = 200) =
    OpenAiTransport { FixtureHttp(it, raw, media, code) }
private fun frame(raw: String) = "data: $raw\n\n"
private const val done = "data: [DONE]\n\n"
private fun textFrame(text: String, reason: Any? = null) =
    frame(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", text))
        .apply { if (reason != null) put("finish_reason", reason) })).toString())
private fun callFrame(name: String, args: String) =
    frame(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("tool_calls",
        JSONArray().put(JSONObject().put("index", 0).put("id", "fixture_call_1").put("type", "function")
            .put("function", JSONObject().put("name", name).put("arguments", args))))))).toString())

private fun runAgentPageWithNativeTransport() {
    val prompt = "Прочитай $pageUrl и объясни JSON"
    val thread = ChatThread(id = "00000000-0000-4000-8000-000000000002",
        projectId = "00000000-0000-4000-8000-000000000001", title = "Agent", draft = prompt)
    val request = GenerationRequest(thread, listOf(ChatMessage("user", prompt)), "", true,
        ChatSettings(model = "fixture-native", contextTokens = 8192), config, "high", false, "",
        projectScope = thread.projectId, memoryEndpoint = config.baseUrl, modelDirectedTools = true, supportsNativeTools = true)
    val ledger = GenerationLedger()
    val job = checkNotNull(ledger.begin(request))
    check(ledger.claim(job.id) === job)
    val page = PublicPageReader.Page(pageUrl, "JSON reference", "A static explanation of JSON.", emptyList(), false)
    val sockets = mutableListOf<FixtureHttp>()
    val transport = OpenAiTransport { url ->
        val raw = when (sockets.size) {
            0 -> callFrame("read_page", """{"source":"user"}""") + textFrame("", "tool_calls") + done
            1 -> textFrame("JSON described " + WebCitationEvidence.marker(page.source()) + ".", "stop") + done
            else -> error("Unexpected repeat")
        }
        FixtureHttp(url, raw, "text/event-stream", 200).also(sockets::add)
    }
    var visited = 0
    var saved: ChatThread? = null
    GenerationRunner.run(ledger, job, GenerationBackend(
        save = { saved = it }, readImage = { error("No image") }, committed = {},
        stream = { _, _, _, _ -> error("Native path required") },
        nativeStream = { r, messages, effort, call, mode, info, calls, emit ->
            transport.streamNative(r.config, r.settings.model, messages, effort, r.settings.temperature, call, mode, info, calls, emit)
        },
        elapsedMillis = { 0L },
        readPage = { url, key, call ->
            call.check()
            check(url == pageUrl && key == config.apiKey)
            visited++
            page
        }
    ))
    check(visited == 1 && sockets.size == 2) { "Native reader did not complete: visits=$visited posts=${sockets.size}" }
    val first = sockets[0].payload()
    val second = sockets[1].payload()
    check(first.getString("tool_choice") == "auto" && "read_page" in first.getJSONArray("tools").toString())
    val messages = second.getJSONArray("messages")
    val declaration = messages.getJSONObject(messages.length() - 2).getJSONArray("tool_calls").getJSONObject(0)
    val receipt = messages.getJSONObject(messages.length() - 1)
    check(declaration.getJSONObject("function").getString("name") == "read_page")
    check(declaration.getString("id") == receipt.getString("tool_call_id"))
    check(receipt.getString("role") == "tool" && page.text in receipt.getString("content"))
    val last = checkNotNull(saved).messages.last()
    check(last.role == "assistant" && last.webSources.single().url == pageUrl)
}

fun main() {
    var failed = 0
    fun test(label: String, body: () -> Unit) {
        try {
            body()
            println("PASS $label")
        } catch (e: Exception) {
            failed++
            println("FAIL $label [${e.javaClass.simpleName}: ${e.message}]")
        }
    }

    test("Agent → native model → allowed page → receipt round-trip → cited answer", ::runAgentPageWithNativeTransport)
    test("all six native declarations fit without guessing support or exposing new tools") {
        val definitions = ModelToolProtocol.definitions(true, true, true, true, "profile_fact", true)
        val declared = (0 until definitions.length()).map {
            definitions.getJSONObject(it).getJSONObject("function").getString("name")
        }.toSet()
        check(declared == setOf("weather", "search", "read_page", "calculator", "route", "agent_action"))
        var output = ""
        api(textFrame("ok", "stop") + done).streamNative(config, "fixture", user, null, null, ApiCall(),
            NativeToolMode(definitions), {}, { error("unexpected tool") }) { output += it }
        check(output == "ok")
    }
    test("a valid but unadvertised tool never reaches the execution callback") {
        val definitions = ModelToolProtocol.definitions(true, false, false, false)
        val raw = callFrame("calculator", """{"expressions":["2+2"]}""") + textFrame("", "tool_calls") + done
        var calls = 0
        val error = runCatching {
            api(raw).streamNative(config, "fixture", user, null, null, ApiCall(),
                NativeToolMode(definitions), {}, { calls++ }) { error("unexpected text") }
        }.exceptionOrNull()
        check(error is ApiException && calls == 0) { "Unadvertised tool passed transport" }
    }
    test("bounded JSON nesting is rejected consistently through models, one-shot and streaming") {
        // Moderately nested fixture exercises the limit without trying to induce a stack fault.
        val extra = "[".repeat(72) + "0" + "]".repeat(72)
        val list = """{"data":[{"id":"fixture"}],"metadata":$extra}"""
        val json = """{"choices":[{"message":{"content":"not delivered"},"finish_reason":"stop"}],"metadata":$extra}"""
        val sse = """{"choices":[{"delta":{"content":"not delivered"},"finish_reason":"stop"}],"metadata":$extra}"""
        check(runCatching { api(list, "application/json").listModels(config) }.exceptionOrNull() is ApiException)
        for ((raw, type) in listOf(json to "application/json", frame(sse) + done to "text/event-stream")) {
            val text = StringBuilder()
            val failure = runCatching { api(raw, type).stream(config, "fixture", user) { text.append(it) } }.exceptionOrNull()
            check(failure is ApiException && text.isEmpty())
        }
    }
    test("usage-only terminal frame merges metadata; streams still complete normally") {
        val raw = frame("""{"choices":[{"delta":{"content":"part"}}],"usage":{"prompt_tokens":12}}""") +
            textFrame("ial", "stop") +
            frame("""{"choices":[],"usage":{"output_tokens":4,"input_tokens_details":{"cached_tokens":8}}}""") + done
        var info: ApiResponseInfo? = null
        var output = ""
        val usage = api(raw).streamWithInfo(config, "fixture", user, null, null, ApiCall(), { info = it }) { output += it }
        check(output == "partial" && usage == ApiUsage(12, 4, 8) && usage == info?.usage)
    }
    test("a finish state cannot deliver later text or become another finish reason") {
        for (late in listOf(textFrame("must not be shown"), textFrame("", "tool_calls"))) {
            var output = ""
            val failure = runCatching {
                api(textFrame("partial", "stop") + late + done).stream(config, "fixture", user) { output += it }
            }.exceptionOrNull()
            check(failure is ApiException && output == "partial")
        }
    }
    test("non-string finish state is not accepted via DONE") {
        var output = ""
        val failure = runCatching {
            api(textFrame("partial") + textFrame("must not be shown", true) + done).stream(config, "fixture", user) { output += it }
        }.exceptionOrNull()
        check(failure is ApiException && output == "partial")
    }
    test("request not carrying reasoning does not wait for HTTP rejection details") {
        val raw = """{"error":{"param":"reasoning_effort","code":"unsupported_value"}}"""
        val sockets = mutableListOf<FixtureHttp>()
        val transport = OpenAiTransport { FixtureHttp(it, raw, "application/json", 400).also(sockets::add) }
        val absent = runCatching { transport.stream(config, "fixture", user) {} }.exceptionOrNull()
        check(absent is ApiException && absent.statusCode == 400 && !absent.unsupportedReasoning && sockets[0].errorReads == 0)
        val sent = runCatching { transport.stream(config, "fixture", user, reasoningEffort = "high") {} }.exceptionOrNull()
        check(sent is ApiException && sent.statusCode == 400 && sent.unsupportedReasoning && sockets[1].errorReads == 1)
    }
    check(failed == 0) { "$failed network refactor scenarios failed" }
}
