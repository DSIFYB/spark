package dev.lumen.chat

import com.sun.management.ThreadMXBean
import java.io.Closeable
import java.lang.management.ManagementFactory
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject

/** Production HttpURLConnection/OpenAiTransport against test-owned loopback only. */
private class FixtureSse(body: String) : Closeable {
    private val listener = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    private val failure = AtomicReference<Throwable?>()
    val requests = AtomicInteger()
    private val worker = Thread({
        runCatching {
            listener.accept().use { socket ->
                requests.incrementAndGet()
                socket.soTimeout = 8_000
                val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                check(input.readLine().startsWith("POST "))
                var length = 0
                while (true) {
                    val line = input.readLine() ?: error("Missing request headers")
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true))
                        length = line.substringAfter(':').trim().toInt()
                }
                check(length > 0)
                repeat(length) { check(input.read() >= 0) }
                val bytes = body.toByteArray(Charsets.UTF_8)
                val header = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n" +
                    "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                socket.getOutputStream().apply {
                    write(header.toByteArray(Charsets.US_ASCII))
                    write(bytes)
                    flush()
                }
            }
        }.onFailure { failure.set(it) }
    }, "spark-wire300-fixture").apply { isDaemon = true; start() }

    val transport = OpenAiTransport {
        URL("http://127.0.0.1:${listener.localPort}/fixture").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    }
    fun verify() {
        worker.join(8_000)
        check(!worker.isAlive)
        val problem = failure.get()
        check(problem == null) { "Fixture failed: ${problem?.message}" }
        check(requests.get() == 1)
    }
    override fun close() { listener.close(); worker.join(1000) }
}

private val config = ApiConfig("https://fixture.invalid/v1", "fixture-synthetic-key")
private val messages = listOf(RequestMessage("user", "One controlled stream."))
private const val finish = """{"choices":[{"delta":{},"finish_reason":"length"}],"usage":{"prompt_tokens":49}}"""
private const val finishUsage = """{"choices":[],"usage":{"completion_tokens":9,"prompt_tokens_details":{"cached_tokens":17}}}"""
private const val reasoning = """{"model":"fixture","system_fingerprint":"fixture-r1","choices":[{"index":0,"delta":{"reasoning_content":"not visible to caller"}}]}"""
private const val normal = """{"id":"fixture-n","object":"chat.completion.chunk","created":17,"model":"fixture","choices":[{"index":0,"delta":{"content":"Д🌱"},"finish_reason":null}]}"""
private const val escaped = """{"model":"fixture","choices":[{"delta":{"con\u0074ent":"字"}}],"\u0061\u0062":1,"a💡":2}"""
private const val dup = """{"model":"fixture","choices":[{"delta":{"content":"must not emit","con\u0074ent":"must not emit"}}]}"""
private fun row(payload: String) = "data: $payload\n\n"
private const val done = "data: [DONE]\n\n"

private fun normalStream() {
    val count = 3072
    val raw = buildString {
        append(row(reasoning))
        repeat(count) { append(row(if (it % 32 == 0) escaped else normal)) }
        append(row(finish)); append(row(finishUsage)); append(done)
    }
    check(SparkApiDiagnostics.start())
    try {
        FixtureSse(raw).use { server ->
            val text = StringBuilder()
            var last: ApiResponseInfo? = null
            var observed = 0
            val usage = server.transport.streamWithInfo(config, "fixture", messages, "high", null, ApiCall(), { last = it; observed++ }, { text.append(it) })
            check(text.toString() == buildString { repeat(count) { append(if (it % 32 == 0) "字" else "Д🌱") } })
            check(usage == ApiUsage(49, 9, 17) && usage == last?.usage)
            check(last?.reportedModel == "fixture" && last?.reportedFingerprint == "fixture-r1" && last?.reasoningObserved == true && last?.outputTruncated == true)
            check(observed == 4) // accepted, identity/reasoning, truncated + input, completion + cached usage
            val snapshot = JSONObject(checkNotNull(SparkApiDiagnostics.stopSnapshot()))
            val records = snapshot.getJSONArray("records")
            check(records.length() == 1)
            val entry = records.getJSONObject(0)
            val delivery = entry.getJSONObject("delivery")
            check(entry.getString("outcome") == "ok" && entry.getInt("http_status") == 200)
            check(delivery.getInt("provider_frames") == count + 3 && delivery.getInt("text_chunks") == count)
            check(delivery.getBoolean("reasoning_observed") && delivery.getString("finish_reason") == "length")
            check("not visible" !in snapshot.toString() && config.apiKey !in snapshot.toString())
            server.verify()
        }
        println("PASS 3,072 actual loopback SSE chunks: UTF-8, escaped keys, reasoning signal, usage, diagnostics, one POST")
    } finally { SparkApiDiagnostics.discard() }
}

private fun rejectsCanonicalDuplicates() {
    // All spellings resolve to the same UTF-16 key, including surrogate pairs;
    // empty keys and literal quotes are valid independently but not duplicated.
    listOf(
        """{"":1,"":2}""",
        """{"𐐷":1,"\uD801\uDC37":2}""",
        """{"a/b":1,"a\/b":2}""",
        """{"a\"":1,"a\u0022":2}""",
        """{"x":{"\u0061":1,"a":2}}"""
    ).forEach { check(ApiWireJson.objectOrNull(it) == null) { "Duplicate keys accepted" } }
    listOf(
        """{"":1}""",
        """{"𐐷":1,"\uD801\uDC38":2}""",
        """{"a/b":1,"a\/b ":2}""",
        """{"a\"":1,"a\u0023":2}""",
        """{"x":{"\u0061":1},"a":2}"""
    ).forEach { check(ApiWireJson.objectOrNull(it) != null) { "Valid distinct keys rejected" } }
    FixtureSse(row(normal) + row(dup) + row(finish) + done).use { server ->
        val text = StringBuilder()
        val failure = runCatching { server.transport.stream(config, "fixture", messages) { text.append(it) } }.exceptionOrNull()
        check(failure is ApiException && text.toString() == "Д🌱")
        server.verify()
    }
    println("PASS canonical duplicate gate: escaped/literal Unicode, slash, quotes and empty keys; preserved only earlier valid SSE text")
}

private fun measure() {
    val bean = ManagementFactory.getThreadMXBean() as? ThreadMXBean ?: return
    if (!bean.isThreadAllocatedMemorySupported) return
    if (!bean.isThreadAllocatedMemoryEnabled) bean.isThreadAllocatedMemoryEnabled = true
    val threadId = Thread.currentThread().id
    val payloads = arrayOf(normal, reasoning, finish, normal, normal, normal, normal, normal, normal, escaped)
    fun parse(n: Int): Long {
        var count = 0L
        repeat(n) { count += checkNotNull(ApiWireJson.objectOrNull(payloads[it % payloads.size])).length() }
        return count
    }
    check(parse(45_000) > 0)
    val measurements = List(3) {
        val n = 30_000
        val start = System.nanoTime()
        val allocatedBefore = bean.getThreadAllocatedBytes(threadId)
        val keyCount = parse(n)
        val allocated = (bean.getThreadAllocatedBytes(threadId) - allocatedBefore).toDouble() / n
        val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        check(keyCount == 132_000L)
        allocated to elapsed
    }
    println("METRIC median bytes/frame=${measurements.map { it.first }.sorted()[1]} " +
        "median iteration ms=${measurements.map { it.second }.sorted()[1]} (30,000 each, JVM local)")
    val frameCount = 12_000
    val wireFixture = row(reasoning) + row(normal).repeat(frameCount) + row(finish) + row(finishUsage) + done
    fun receive(): Double = FixtureSse(wireFixture).use { server ->
        var units = 0
        val before = bean.getThreadAllocatedBytes(threadId)
        val usage = server.transport.stream(config, "fixture", messages) { units += it.length }
        val allocated = (bean.getThreadAllocatedBytes(threadId) - before).toDouble() / frameCount
        check(units == frameCount * "Д🌱".length && usage == ApiUsage(49, 9, 17))
        server.verify()
        allocated
    }
    repeat(2) { receive() }
    val wireBytes = List(3) { receive() }.sorted()[1]
    println("METRIC loopback SSE median bytes/frame=$wireBytes ($frameCount each, caller JVM thread)")
}

fun main(args: Array<String>) {
    normalStream()
    rejectsCanonicalDuplicates()
    if (args.singleOrNull() == "--measure") measure()
}
