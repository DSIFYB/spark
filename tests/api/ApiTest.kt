package dev.lumen.chat

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private const val testKey = "test-dummy-never-live"
private val config = ApiConfig("https://lumen.example/api/llm/v1/", testKey)
private val messages = listOf(RequestMessage("user", "Привет"))

private class FakeHttp(
    url: URL,
    private val status: Int = 200,
    private val rawBody: String = "",
    private val responseType: String = "application/json",
    private val readStream: InputStream? = null,
    private val onClose: () -> Unit = {}
) : HttpURLConnection(url) {
    val sent = ByteArrayOutputStream()
    val headers = mutableMapOf<String, String>()
    @Volatile var disconnected = false
    override fun connect() {}
    override fun disconnect() { disconnected = true; onClose() }
    override fun usingProxy() = false
    override fun getResponseCode() = status
    override fun getContentType() = responseType
    override fun setRequestProperty(key: String, value: String) { headers[key] = value }
    override fun getInputStream() = readStream ?: ByteArrayInputStream(rawBody.toByteArray(Charsets.UTF_8))
    override fun getOutputStream() = sent
}

private inline fun <reified E : Throwable> fails(block: () -> Unit): E {
    val thrown = runCatching(block).exceptionOrNull()
    check(thrown is E) { "Expected " + E::class.java.simpleName + ", got " + thrown?.javaClass?.simpleName }
    return thrown
}

fun main() {
    var count = 0
    fun test(name: String, body: () -> Unit) {
        body()
        println("PASS $name")
        count++
    }

    test("model GET, base URL path, Bearer, named models and explicit capabilities") {
        lateinit var http: FakeHttp
        val t = OpenAiTransport { url ->
            check(url.toExternalForm() == "https://lumen.example/api/llm/v1/models")
            FakeHttp(url, rawBody = """
                {"data":[
                    {"id":"alpha","display_name":"Alpha","reasoning":{"supported_efforts":["low","high","bogus"]},"input_modalities":["text","image"],"context_window":32768},
                    {"id":"alpha"},
                    {"id":"vision-name-is-not-capability"},
                    {"id":"text-only","capabilities":{"supports_images":false}},
                    {"id":null}
                ]}""").also { http = it }
        }
        val models = t.listModels(config)
        check(models == listOf(
            ModelInfo("alpha", "Alpha", listOf("low", "high"), true, 32768),
            ModelInfo("vision-name-is-not-capability"),
            ModelInfo("text-only", supportsImages = false)
        ))
        check(http.requestMethod == "GET" && http.headers["Authorization"] == "Bearer $testKey")
        check(!http.instanceFollowRedirects && !http.useCaches && http.disconnected)
        check(testKey !in config.toString())
    }

    test("empty list distinguished from invalid payload") {
        check(OpenAiTransport { FakeHttp(it, rawBody = "{\"data\":[]}") }.listModels(config).isEmpty())
        check(OpenAiTransport { FakeHttp(it, rawBody = "{\"models\":[\"text\"]}") }.listModels(config).single().id == "text")
        fails<ApiException> {
            OpenAiTransport { FakeHttp(it, rawBody = "{\"data\":42}") }.listModels(config)
        }
    }

    test("SSE, comments, multiline JSON, UTF-8, report usage and do not display reasoning") {
        lateinit var http: FakeHttp
        val sse = """
            : keepalive

            data: {"choices":[{"delta":{"reasoning_content":"not visible","content":"При"}}]}

            data: {"choices":[
            data: {"delta":{"content":[{"type":"text","text":"вет!"}]},"finish_reason":"stop"}]}

            data: {"choices":[],"usage":{"prompt_tokens":12,"completion_tokens":4,"prompt_tokens_details":{"cached_tokens":8}}}

            data: [DONE]

        """.trimIndent()
        val t = OpenAiTransport { FakeHttp(it, rawBody = sse, responseType = "text/event-stream; charset=utf-8").also { h -> http = h } }
        val out = ArrayList<String>()
        val used = t.stream(config, "alpha", messages, reasoningEffort = "high", temperature = 0.4) { out += it }
        check(out == listOf("При", "вет!"))
        check(used == ApiUsage(12, 4, 8))
        check(http.url.path == "/api/llm/v1/chat/completions" && http.requestMethod == "POST")
        val params = JSONObject(http.sent.toString("UTF-8"))
        check(params.getBoolean("stream") && params.getString("reasoning_effort") == "high")
        check(params.getDouble("temperature") == 0.4)
        check(params.getJSONArray("messages").length() == 1)
        check(params.getJSONArray("messages").getJSONObject(0).getString("content") == "Привет")
    }

    test("default reasoning and unconfigured temperature omitted; JSON fallback") {
        lateinit var http: FakeHttp
        val out = ArrayList<String>()
        val t = OpenAiTransport { FakeHttp(it,
            rawBody = """{"choices":[{"message":{"content":"Готово"}}],"usage":{"input_tokens":3,"output_tokens":2}}"""
        ).also { h -> http = h } }
        val used = t.stream(config, "alpha", messages, reasoningEffort = "default") { out += it }
        val params = JSONObject(http.sent.toString("UTF-8"))
        check(!params.has("reasoning_effort") && !params.has("temperature"))
        check(out == listOf("Готово") && used == ApiUsage(3, 2, null))
    }

    test("selected images use multimodal shape with no upload URL") {
        lateinit var http: FakeHttp
        val t = OpenAiTransport { FakeHttp(it,
            rawBody = """{"choices":[{"message":{"content":"Картинка"}}]}"""
        ).also { h -> http = h } }
        val message = RequestMessage("user", "Изображение", listOf(ApiImage("image/png", byteArrayOf(1, 2, 3))))
        t.stream(config, "alpha", listOf(message)) {}
        val parts = JSONObject(http.sent.toString("UTF-8")).getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        check(parts.getJSONObject(0).getString("text") == "Изображение")
        check(parts.getJSONObject(1).getJSONObject("image_url").getString("url") == "data:image/png;base64,AQID")
    }

    test("provider redirects not followed, status preserved, bodies not exposed") {
        for (code in listOf(301, 400, 401, 402, 403, 404, 413, 429, 503)) {
            lateinit var http: FakeHttp
            val t = OpenAiTransport { FakeHttp(it, status = code, rawBody = "sensitive $testKey").also { h -> http = h } }
            val e = fails<ApiException> { t.listModels(config) }
            check(e.statusCode == code && testKey !in e.message.orEmpty() && !http.instanceFollowRedirects)
        }
    }

    test("insecure URLs and keys rejected before any transport request") {
        var opened = 0
        val t = OpenAiTransport { opened++; FakeHttp(it) }
        val invalid = listOf(
            "http://lumen.example/v1", "https://bad:bad@lumen.example/v1",
            "https://lumen.example/?q=$testKey", "https://lumen.example/#$testKey",
            "https:///v1", "https://lumen.example:65536/v1"
        )
        invalid.forEach { fails<ApiException> { t.listModels(ApiConfig(it, testKey)) } }
        fails<ApiException> { t.listModels(config.copy(apiKey = "secret\r\nInjected: true")) }
        check(opened == 0)
    }

    test("SSE empty response and malformed event safely fail") {
        for (raw in listOf("data: [DONE]\n\n", "data: {not JSON $testKey}\n\n")) {
            val t = OpenAiTransport { FakeHttp(it, rawBody = raw, responseType = "text/event-stream") }
            val err = fails<ApiException> { t.stream(config, "alpha", messages) {} }
            check(testKey !in err.message.orEmpty())
        }
    }

    test("incomplete SSE raises error without discarding delivered text") {
        val raw = "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n"
        val t = OpenAiTransport { FakeHttp(it, rawBody = raw, responseType = "text/event-stream") }
        val out = ArrayList<String>()
        fails<ApiException> { t.stream(config, "alpha", messages) { out += it } }
        check(out == listOf("partial"))
    }

    test("CR line endings and finish_reason can terminate without [DONE]") {
        val raw = "\uFEFFdata: {\"choices\":[{\"delta\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}]}\r\r"
        val t = OpenAiTransport { FakeHttp(it, rawBody = raw, responseType = "text/event-stream") }
        val out = ArrayList<String>()
        t.stream(config, "alpha", messages) { out += it }
        check(out == listOf("ok"))
    }

    test("SSE errors do not echo server payload") {
        val t = OpenAiTransport { FakeHttp(it, rawBody = "event: error\ndata: $testKey\n\n", responseType = "text/event-stream") }
        val err = fails<ApiException> { t.stream(config, "alpha", messages) {} }
        check(testKey !in err.message.orEmpty() && err.message.orEmpty().contains("ошибкой"))
    }

    test("cancel before request never opens connection") {
        val call = ApiCall()
        call.cancel()
        val t = OpenAiTransport { error("Opened transport after cancellation") }
        fails<CancellationException> { t.listModels(config, call) }
        check(call.isCanceled)
    }

    test("cancel unblocks pending connection and propagates CancellationException") {
        val reading = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val stop = CountDownLatch(1)
        val result = AtomicReference<Throwable?>()
        val call = ApiCall()
        val input = object : InputStream() {
            override fun read(): Int {
                reading.countDown()
                check(closed.await(2, TimeUnit.SECONDS))
                throw IOException("network was disconnected")
            }
        }
        val t = OpenAiTransport { FakeHttp(it, responseType = "text/event-stream", readStream = input, onClose = { closed.countDown() }) }
        Thread {
            result.set(runCatching { t.stream(config, "alpha", messages, call = call) {} }.exceptionOrNull())
            stop.countDown()
        }.start()
        check(reading.await(2, TimeUnit.SECONDS))
        call.cancel()
        check(stop.await(2, TimeUnit.SECONDS))
        check(result.get() is CancellationException)
    }


    val lachuga = ApiConfig("https://lachuga.shop/api/llm/v1", testKey)
    test("Kimi Flash and Pro profiles, declared metadata has priority") {
        val standard = ReasoningProfiles.choices(lachuga.baseUrl, ModelInfo("kimi-k3.2-flash"))
        check(standard.map { it.id } == listOf("", "low", "medium", "high", "xhigh", "max"))
        check(standard.drop(1).all { it.source == ReasoningSource.PROFILE })
        val pro = ReasoningProfiles.choices(lachuga.baseUrl, ModelInfo("kimi-k3.1-pro"))
        check(pro.map { it.id } == listOf("", "low", "high", "max"))
        val declared = ReasoningProfiles.choices(lachuga.baseUrl, ModelInfo("kimi-k3.2-flash", reasoningEfforts = listOf("high")))
        check(declared.map { it.id } == listOf("", "high"))
        check(declared.last().source == ReasoningSource.DECLARED)
        val none = ReasoningProfiles.choices(lachuga.baseUrl, ModelInfo("kimi-k3.2-flash", reasoningEffortsDeclared = true))
        check(none.single().id == "")
    }

    test("unknown or differently routed aliases use explicit experimental mode only") {
        for (u in listOf("https://proxy.example/v1", "https://lachuga.shop.example/v1", "https://lachuga.shop/other/v1")) {
            val model = ModelInfo("kimi-k3.2-flash")
            check(ReasoningProfiles.choices(u, model).single().id.isEmpty())
            val extra = ReasoningProfiles.choices(u, model, experimental = true)
            check(extra.map { it.id }.containsAll(listOf("low", "medium", "high", "xhigh", "max")))
            check(extra.drop(1).all { it.source == ReasoningSource.EXPERIMENTAL })
        }
    }

    test("nested metadata wins over empty placeholders; disabled capability wins over a profile") {
        val native = ApiConfig("https://api.deepseek.com", testKey)
        val t = OpenAiTransport { FakeHttp(it, rawBody = """
            {"data":[{"id":"deepseek-flash","reasoning_efforts":[],"effort":{"supported_levels":["low","high","max"]}},
            {"id":"deepseek-v4-pro","effort":{"supported_levels":[]}},
            {"id":"deepseek-v4.1-flash-1214","capabilities":{"reasoning":false}}]}
        """) }
        val models = t.listModels(native)
        check(models.first().reasoningEfforts == listOf("low", "high", "max"))
        check(!models[1].reasoningEffortsDeclared && models[1].reasoningEfforts.isEmpty())
        check(ReasoningProfiles.choices(native.baseUrl, models.first()).map { it.id }.toSet() == setOf("", "none", "low", "high", "max"))
        check(ReasoningProfiles.choices(native.baseUrl, models[1]).drop(1).all { it.source == ReasoningSource.PROFILE })
        check(models.last().reasoningEffortsDeclared && ReasoningProfiles.choices(native.baseUrl, models.last()).single().id == "")
    }

    test("Kimi on Lachuga sends the exact chosen JSON and omits fixed sampling fields") {
        for (effort in listOf("", "low", "medium", "high", "xhigh", "max")) {
            lateinit var http: FakeHttp
            val t = OpenAiTransport { FakeHttp(it,
                rawBody = """{"choices":[{"message":{"content":"OK"}}]}"""
            ).also { h -> http = h } }
            t.stream(lachuga, "kimi-k3.2-flash", messages, reasoningEffort = effort, temperature = 0.3) {}
            val req = JSONObject(http.sent.toString("UTF-8"))
            if (effort.isBlank()) check(!req.has("reasoning_effort")) else check(req.getString("reasoning_effort") == effort)
            check(!req.has("temperature") && !req.has("thinking") && !req.has("reasoning") && !req.has("top_p"))
        }
    }

    test("native Gemini compatibility gets reasoning_effort, native Claude gets no ignored JSON") {
        val gemini = ApiConfig("https://generativelanguage.googleapis.com/v1beta/openai", testKey)
        val anthropic = ApiConfig("https://api.anthropic.com/v1", testKey)
        val model = ModelInfo("gemini-4-neon")
        check(ReasoningProfiles.choices(gemini.baseUrl, model).map { it.id } == listOf("", "low", "medium", "high", "xhigh"))
        check(ReasoningProfiles.choices(anthropic.baseUrl, ModelInfo("claude-sonnet-5"), true).single().id == "")
        lateinit var http: FakeHttp
        val t = OpenAiTransport { FakeHttp(it,
            rawBody = """{"choices":[{"message":{"content":"OK"}}]}"""
        ).also { h -> http = h } }
        t.stream(gemini, model.id, messages, reasoningEffort = "high") {}
        check(JSONObject(http.sent.toString("UTF-8")).getString("reasoning_effort") == "high")
        fails<ApiException> {
            OpenAiTransport { error("must not connect") }.stream(anthropic, "claude-sonnet-5", messages, reasoningEffort = "high") {}
        }
        t.stream(anthropic, "claude-sonnet-5", messages) {}
        val req = JSONObject(http.sent.toString("UTF-8"))
        check(!req.has("reasoning_effort") && !req.has("thinking"))
    }

    test("known Lachuga aliases have documented advisory profiles, not inferred generic ones") {
        val expected = mapOf(
            "kimi-k3" to listOf("low", "high", "max"),
            "grok-4.5" to listOf("low", "medium", "high"),
            "grok-4.6" to listOf("low", "medium", "high", "xhigh"),
            "grok-4.7" to listOf("low", "medium", "high", "xhigh"),
            "minimax-m4" to listOf("low", "medium", "high", "xhigh", "max"),
            "minimax-m3.1-flash" to listOf("low", "medium", "high", "xhigh", "max"),
            "glm-5.3-flash" to listOf("low", "high", "max"),
            "glm-5.4" to listOf("low", "high", "max"),
            "qwen4-max" to listOf("low", "high", "xhigh"),
            "step-5" to listOf("low", "medium", "high", "xhigh", "max"),
            "gemini-4-neon" to listOf("low", "medium", "high", "xhigh"),
            "claude-sonnet-5" to emptyList(),
            "unknown-family" to emptyList()
        )
        for ((id, levels) in expected) {
            val choices = ReasoningProfiles.choices(lachuga.baseUrl, ModelInfo(id)).drop(1)
            check(choices.map { it.id } == levels && choices.all { it.source == ReasoningSource.PROFILE })
        }
        check(!ReasoningProfiles.supportsTemperature(lachuga.baseUrl, "minimax-m4"))
    }

    test("a rejected chosen level is never silently retried") {
        var requests = 0
        val t = OpenAiTransport { requests++; FakeHttp(it, status = 400) }
        val error = fails<ApiException> {
            t.stream(lachuga, "kimi-k3.2-flash", messages, reasoningEffort = "max") {}
        }
        check(requests == 1 && error.statusCode == 400)
    }


    println("$count API cases passed")
}

