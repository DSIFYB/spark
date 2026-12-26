package dev.lumen.chat

import java.nio.file.Files
import java.util.concurrent.CancellationException
import kotlin.system.measureNanoTime

/** Independent, bounded host tests of the exact app command dispatch and production JNI. */
fun main() {
    val tmp = Files.createTempDirectory("spark-critic-console").toFile()
    try {
        val scope = CodingWorkspace(tmp, newLocalId())
        val other = CodingWorkspace(tmp, newLocalId())
        other.write("private.js", "console.log('unavailable neighboring fixture');")
        fun run(command: String) = CodingTerminal.run(scope, command, quickJs = NativeQuickJs::run)
        fun script(path: String, text: String): CodingTerminal.Result {
            scope.write(path, text)
            return run("qjs $path")
        }
        val real = script("report.js", """
            const rows = [{label:'Утро 🌱', amount:5}, {label:'Вечер', amount:7}];
            const report = rows.map(({label,amount}) => ({label, cents: amount * 100}));
            console.log(JSON.stringify(report));
            console.error('проверка 🧪');
        """.trimIndent())
        check(real.exitCode == 0 && !real.truncated &&
            real.stdout.trim() == """[{"label":"Утро 🌱","cents":500},{"label":"Вечер","cents":700}]""" &&
            real.stderr.trim() == "проверка 🧪") { "native result: $real" }
        check(run("ls").stdout == "report.js\n")
        check(run("qjs private.js").let { it.exitCode != 0 && "unavailable neighboring fixture" !in it.stdout })
        check(run("qjs report.js extra").exitCode != 0)
        check(run("qjs ../report.js").exitCode != 0)
        check(CodingTerminal.run(scope, "js report.js").exitCode != 0)
        println("PASS Q1 exact terminal JS: actual arrays/destructuring/JSON/Unicode, stderr separate; no automatic change to original js; no cross-workspace read")

        val hosts = script("host-boundary.js", """
            console.log(JSON.stringify([typeof require,typeof process,typeof fetch,typeof XMLHttpRequest,typeof WebSocket,typeof Java,typeof android,typeof std,typeof os,typeof loadScript]));
        """.trimIndent())
        check(hosts.exitCode == 0 && hosts.stdout.trim() == List(10){"\"undefined\""}.joinToString(",", "[", "]")) { hosts }
        val failure = script("fails.js", "console.log('record before error'); throw new Error('test failure');")
        check(failure.exitCode != 0 && failure.stdout.trim() == "record before error" && "test failure" in failure.stderr)
        val badSyntax=script("syntax.js", "const invalid = ;")
        check(badSyntax.exitCode != 0 && badSyntax.stdout.isEmpty() && badSyntax.stderr.isNotBlank())
        println("PASS Q2 no bundled system/network APIs; truthful syntax and exception outcomes; partial stdout survives genuine runtime failure")

        var deadlineStatus=0
        val started=measureNanoTime { deadlineStatus=script("bounded-cpu.js", "while (true) { }").exitCode }
        check(deadlineStatus != 0 && started < 3_000_000_000L) { "deadline code=$deadlineStatus ms=${started/1e6}" }
        val heap = script("bounded-heap.js", "const retained=[]; for (let i=0;i<1000;i++) retained.push(new Uint8Array(100000)); console.log('unexpected full allocation');")
        check(heap.exitCode != 0 && "unexpected full allocation" !in heap.stdout && heap.stderr.isNotBlank()) { heap }
        val output=script("bounded-output.js", "for(let i=0;i<1000;i++) console.log('😀123456789012345678901234567890123456789012345678901234567890123456789');")
        check(output.truncated && output.stdout.isNotEmpty() && output.stdout.length<=CodingTerminal.MAX_OUTPUT_CHARS && !output.stdout.last().isHighSurrogate()) { "output code=${output.exitCode} len=${output.stdout.length} trunc=${output.truncated}" }
        val oversized=script("bounded-source.js", "// " + "я".repeat(13_000))
        check(oversized.exitCode != 0 && oversized.stdout.isEmpty() && oversized.stderr.isNotBlank())
        check(runCatching{CodingTerminal.run(scope,"qjs report.js",check={throw CancellationException("cancel fixture")},quickJs=NativeQuickJs::run)}.exceptionOrNull() is CancellationException)
        check(run("qjs report.js").let{it.stdout == real.stdout && it.stderr == real.stderr && it.exitCode==0})
        println("PASS Q3 real stop on CPU ceiling (${started/1_000_000} ms), bounded JS heap/source/Unicode output, propagated pre-cancel, next task healthy")
    } finally { tmp.deleteRecursively() }
}
