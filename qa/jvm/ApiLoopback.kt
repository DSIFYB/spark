package dev.lumen.chat

import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException
import kotlin.system.measureTimeMillis

fun main() {
    val port = System.getenv("LUMEN_FIXTURE_PORT").toInt()
    val key = "lumen-fixture-key"
    val messages = listOf(RequestMessage("user", "Проверка 你好"))
    val image = ApiImage("image/png",
        java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a0VUAAAAASUVORK5CYII="))
    val imageMessages = listOf(RequestMessage("user", "Проверка изображения", listOf(image)))
    var requests = 0
    var checks = 0
    fun pass(name: String) {
        checks += 1
        println("PASS: $name")
    }
    val transport = OpenAiTransport { url ->
        check(url.protocol == "https")
        check(url.host == "fixture.invalid")
        requests++
        URL("http://127.0.0.1:$port" + url.path).openConnection() as HttpURLConnection
    }
    fun config(prefix: String = "") = ApiConfig("https://fixture.invalid$prefix/v1", key)
    fun expectError(status: Int? = null, block: () -> Unit): ApiException {
        val err = runCatching { block() }.exceptionOrNull()
        check(err is ApiException && err.statusCode == status) { "Unexpected error: ${err?.javaClass?.simpleName}" }
        check(!err.message.orEmpty().contains(key))
        return err
    }

    val models = transport.listModels(config())
    check(models.map { it.id } == listOf("lumen-fixture-text", "lumen-fixture-vision", "lumen-fixture-default"))
    check(models[0].reasoningEfforts == listOf("low", "medium", "high"))
    check(models[0].contextWindow == 4096)
    check(listOf(false, true, null) == models.map { it.supportsImages })
    pass("GET /models, ordered model IDs and capabilities")
    check(transport.listModels(config("/empty")).isEmpty())
    expectError { transport.listModels(config("/invalid-json")) }
    expectError(401) { transport.listModels(config().copy(apiKey = "invalid")) }
    expectError(429) { transport.listModels(config("/rate")) }
    pass("empty and malformed directory, invalid key 401, limit 429")

    val oldRequests = requests
    expectError { transport.listModels(ApiConfig("http://fixture.invalid/v1", key)) }
    expectError { transport.listModels(ApiConfig("https://a@fixture.invalid/v1", key)) }
    expectError { transport.listModels(ApiConfig("https://fixture.invalid/v1?x=y", key)) }
    check(requests == oldRequests)
    check(!config().toString().contains(key))
    pass("rejects cleartext and ambiguous addresses before opening connection; secret redacted")

    for (path in listOf("", "/fragment", "/crlf", "/no-usage", "/non-stream")) {
        val text = StringBuilder()
        val usage = transport.stream(config(path), models[0].id, messages, reasoningEffort = "high") { text.append(it) }
        check(text.toString() == "Привет! 你好 🌙")
        check(usage == if (path == "/no-usage") null else ApiUsage(23, 8, 11))
    }
    pass("UTF-8 stream, fragmented/CRLF events, JSON fallback, reported/missing usage")

    for ((prefix, status) in listOf("/rate" to 429, "/denied" to 403, "/offline" to 503)) {
        expectError(status) { transport.stream(config(prefix), models[0].id, messages) { error("unexpected text") } }
    }
    expectError(400) { transport.stream(config(), models[2].id, messages, reasoningEffort = "high") { error("unexpected text") } }
    var seen = ""
    expectError {
        transport.stream(config("/cut"), models[0].id, messages) { seen += it }
    }
    check(seen == "Привет")
    pass("mapped HTTP errors, retains partial text on early EOF without claiming completion")

    for(path in listOf("/error-empty","/error-done","/error-eof","/blocked","/json-blocked")){
        var partial=""
        val start=requests
        val err=expectError { transport.stream(config(path),models[0].id,messages){partial+=it} }
        check(err.interruption==ApiInterruption.PROVIDER_TERMINATED)
        check(partial=="Привет"&&requests==start+1)
    }
    for(path in listOf("/bad-utf8","/trailing-json")){
        var partial=""
        val start=requests
        val err=expectError { transport.stream(config(path),models[0].id,messages){partial+=it} }
        check(!partial.contains("wrong")&&!partial.contains('\uFFFD')&&requests==start+1)
        check(err.interruption==null)
    }
    var lengthInfo:ApiResponseInfo?=null
    var limited=""
    transport.streamWithInfo(config("/length"),models[0].id,messages,null,null,ApiCall(),{lengthInfo=it}){limited+=it}
    check(limited=="Привет"&&lengthInfo?.outputTruncated==true)
    var stopEof=""
    transport.stream(config("/stop-eof"),models[0].id,messages){stopEof+=it}
    check(stopEof=="Привет")
    val tlsTransport=OpenAiTransport{throw javax.net.ssl.SSLException("private fixture")}
    val tlsError=expectError{tlsTransport.stream(config(),models[0].id,messages){error("unexpected text")}}
    check(SparkApiDiagnostics.classify(tlsError,null)==SparkApiDiagnostics.ErrorKind.TLS)
    check(!tlsError.message.orEmpty().contains("private fixture"))
    pass("explicit provider failures including empty error and false DONE, malformed UTF-8/JSON, normal stop EOF and length metadata; TLS classified, no retry")

    expectError(400) { transport.stream(config(), models[0].id, imageMessages) { error("unexpected text") } }
    var visionText = ""
    transport.stream(config(), models[1].id, imageMessages) { visionText += it }
    check(visionText == "Привет! 你好 🌙")
    pass("images delivered as OpenAI-style data URLs, unsupported fixture models reject images")

    val call = ApiCall()
    var chunks = 0
    val millis = measureTimeMillis {
        val result = runCatching {
            transport.stream(config("/slow"), models[0].id, messages, call = call) {
                chunks += 1
                call.cancel()
            }
        }
        check(result.exceptionOrNull() is CancellationException)
    }
    check(chunks == 1 && millis < 2000) { "Cancellation waited ${millis}ms; got $chunks chunks" }
    pass("cancellation during streaming, $millis ms and no extra delta")
    println("$checks API integration scenario groups passed.")
}
