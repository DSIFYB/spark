package dev.lumen.chat

import java.nio.file.Files
import java.util.concurrent.CancellationException
import kotlin.system.measureNanoTime

fun main() {
    val directory = Files.createTempDirectory("spark-quickjs-qa").toFile()
    try {
        val scope = CodingWorkspace(directory, newLocalId())
        val another = CodingWorkspace(directory, newLocalId())
        another.write("neighbor.js", "console.log('other workspace')")
        fun run(cmd: String) = CodingTerminal.run(scope, cmd, NativeQuickJs::run)
        var scriptHash: String? = null
        fun js(source: String): CodingTerminal.Result {
            scriptHash = scope.write("src/demo.js", source, scriptHash).sha256
            return run("qjs src/demo.js")
        }
        check("qjs path.js" in run("help").stdout)
        check("qjs path.js" !in CodingTerminal.run(scope, "help").stdout)
        check(CodingTerminal.run(scope, "qjs src/demo.js").let { it.exitCode == 125 && "unavailable" in it.stderr })
        check(CodingTerminal.scriptPath("qjs src/demo.js") == "src/demo.js")

        val advanced = js("""
            const points = [{x: 2, y: 3}, {x: 4, y: 5}, {x: 1, y: 7}];
            const doubled = points.map(({x, y}) => (x + y) * 2);
            const median = doubled.toSorted((a, b) => a - b)[1];
            console.log(`Медиана ${'$'}{median} 📊`);
            console.log(JSON.stringify({exact: String(9007199254740993n + 2n), party: doubled}));
            console.error('warning');
        """.trimIndent())
        check(advanced.exitCode == 0 && !advanced.truncated &&
            advanced.stdout == "Медиана 16 📊\n{\"exact\":\"9007199254740995\",\"party\":[10,18,16]}\n" &&
            advanced.stderr == "warning\n") { advanced }
        scope.write("legacy.js", "let x=2; console.log(x+3);")
        check(run("js legacy.js").let { it.exitCode == 0 && it.stdout == "5\n" })
        println("PASS 1: Work qjs route; ES arrays/objects/functions, ES2023 toSorted, BigInt, Cyrillic/emoji, stdout/stderr, unchanged js fallback")

        scope.write("src/file with spaces.js", "console.log(7)")
        check(run("qjs \"src/file with spaces.js\"").stdout == "7\n")
        for (invalid in listOf(
            "qjs /etc/passwd", "qjs ../secret.js", "qjs neighbor.js", "qjs src/.secret.js",
            "qjs src/demo.js | ls", "qjs src/demo.js; pwd", "qjs src/demo.txt"
        )) {
            check(run(invalid).let { it.exitCode != 0 && it.stdout.isEmpty() }) { invalid }
        }
        check(js("//" + "я".repeat(12 * 1024)).let { it.exitCode == 2 && "24 KiB" in it.stderr }) { "UTF-8 size" }
        println("PASS 2: quoted workspace paths; distinct workspace denied; traversal, chaining, non-JS and oversized UTF-8 rejected")

        val caps = js("""
            const capabilities = ['std','os','fetch','XMLHttpRequest','WebSocket','require','process','Java',
              'android','Packages','readFile','Atomics','SharedArrayBuffer'];
            console.log(capabilities.every(x => typeof globalThis[x] === 'undefined'));
            import('os').then(() => console.log('unexpected')).catch(e => console.log(e.message));
        """.trimIndent())
        check(caps.exitCode == 0 && caps.stdout == "true\nmodule loading is disabled\n") { caps }
        check(js("globalThis.secret = 'kept?'").exitCode == 0)
        check(js("console.log(typeof secret);").stdout == "undefined\n")
        println("PASS 3: absent OS/network/Java capabilities; dynamic imports rejected; runtime globals isolated between commands")

        val full = js("console.log('x'.repeat(8189) + '😀'); console.error('остаток');")
        check(full.exitCode == 0 && full.truncated && '\uFFFD' !in full.stdout + full.stderr &&
            (full.stdout + full.stderr).toByteArray().size <= 8192) { "output budget" }
        val error = js("console.log('first'); throw new Error('x'.repeat(8177) + '😀' + 'я'.repeat(30));")
        check(error.exitCode == 1 && error.stdout == "first\n" && error.truncated && '�' !in error.stderr &&
            (error.stdout + error.stderr).toByteArray().size <= 8192) { "exception/output budget" }
        val syntax = js("let a = ;")
        check(syntax.exitCode == 1 && syntax.stderr.isNotBlank()) { syntax }
        println("PASS 4: honest errors and exit codes, stdout retained; one 8192-byte budget, safe Unicode truncation")

        var loop: CodingTerminal.Result? = null
        val loopMs = measureNanoTime { loop = js("console.log('before'); while (true) {}") } / 1e6
        check(loop!!.let { it.exitCode == 124 && it.stdout == "before\n" && "time limit" in it.stderr } && loopMs < 2_500) { loop }
        val heap = js("console.log('before'); const x = new Uint8Array(64 * 1024 * 1024); console.log(x.length);")
        check(heap.exitCode == 1 && heap.stdout == "before\n" && "memory" in heap.stderr.lowercase()) { heap }
        val stack = js("function recurse(){ return 1 + recurse(); }; recurse();")
        check(stack.exitCode == 1 && "stack" in stack.stderr.lowercase()) { stack }
        check(js("console.log(42);").stdout == "42\n")
        println("PASS 5: infinite loop interrupted in %.1f ms; heap/stack exhaustion bounded; next script runs".format(loopMs))

        val promise = js("Promise.resolve(20).then(x => console.log(x + 22));")
        check(promise.exitCode == 0 && promise.stdout == "42\n") { promise }
        val reject = js("Promise.reject(new Error('fail'));")
        check(reject.exitCode == 1 && "promise rejection" in reject.stderr) { reject }
        val queue = js("function again(){ Promise.resolve().then(again); }; again();")
        check(queue.exitCode == 124 && "Microtask" in queue.stderr) { queue }
        check(js("console.log('ok');").stdout == "ok\n")
        println("PASS 6: local Promise microtasks run, unhandled rejection is failure, runaway microtask limit recovered")

        var called = false
        val cancelled = runCatching {
            CodingTerminal.run(scope,"qjs src/demo.js", { called = true; NativeQuickJs.run(it) }) {
                throw CancellationException("before run")
            }
        }
        check(cancelled.exceptionOrNull() is CancellationException && !called)
        var cancelWhenDone = false
        val during = runCatching {
            CodingTerminal.run(scope,"qjs src/demo.js", { source ->
                NativeQuickJs.run(source).also { cancelWhenDone = true }
            }) { if (cancelWhenDone) throw CancellationException("after run") }
        }
        check(during.exceptionOrNull() is CancellationException)
        println("PASS 7: cancellation propagates before command and before receipt, not fabricated success")

        scope.write("bench.js", "let sum=0; for(let i=0;i<1000;i+=1){sum+=i;} console.log(sum);")
        repeat(5) { check(run("qjs bench.js").stdout == "499500\n") }
        val qjs = List(25) { measureNanoTime { check(run("qjs bench.js").stdout == "499500\n") } / 1e6 }.sorted()
        val legacy = List(25) { measureNanoTime { check(run("js bench.js").stdout == "499500\n") } / 1e6 }.sorted()
        println("PASS 8: actual Work workspace + JNI host benchmark, 25 trials each; QJS median %.2f ms p95 %.2f ms; JS subset median %.2f ms (not Android service/phone)".format(qjs[12], qjs[23], legacy[12]))
    } finally {
        directory.deleteRecursively()
    }
}
