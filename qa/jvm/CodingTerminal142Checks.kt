package dev.lumen.chat

import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CancellationException

fun main() {
    val base = Files.createTempDirectory("spark-terminal-142-").toFile()
    try {
        val workspace = CodingWorkspace(base, newLocalId())
        val other = CodingWorkspace(base, newLocalId())
        val doc = "Привет 🌱\n"
        workspace.write("docs/report.txt", doc)
        workspace.write("docs/report two.json", "{}")
        workspace.write("src/report.js", "console.log(100);")
        other.write("docs/report-private.txt", "NEIGHBOR_PRIVATE")
        base.resolve("secret.json").writeText("HOST_PRIVATE")
        fun run(command: String) = CodingTerminal.run(workspace, command)
        val hash = MessageDigest.getInstance("SHA-256").digest(doc.toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
        check(run("stat docs/report.txt").let { it.exitCode == 0 && it.stdout == "path: docs/report.txt\nbytes: ${doc.toByteArray().size}\nsha256: $hash\n" && !it.truncated })
        check(run("find report docs").let { it.exitCode == 0 && it.stdout == "docs/report two.json\ndocs/report.txt\n" })
        check(run("find report").stdout == "docs/report two.json\ndocs/report.txt\nsrc/report.js\n")
        check(run("find absent").let { it.exitCode == 1 && it.stdout.isEmpty() })
        check(run("help").stdout.let { "stat path" in it && "find literal [path]" in it && "json path" in it })
        check(run("js src/report.js").let { it.exitCode == 0 && it.stdout == "100\n" })
        for (command in listOf("stat ../secret.json", "stat /secret.json", "stat docs/report-private.txt", "find report ../", "find '*' /", "json ../secret.json", "json .env", "stat docs/report.txt; pwd", "find report | cat ../secret.json")) {
            check(run(command).let { it.exitCode != 0 && it.stdout.isEmpty() && "HOST_PRIVATE" !in it.stderr && "NEIGHBOR_PRIVATE" !in it.stderr }) { command }
        }
        println("PASS Work developer inventory: source run, verified file size and SHA-256, literal scoped search, no host/neighbor/shell access")

        val original = """{"unicode":"Привет 🌱","number":-1.25e+3,"array":[true,null,{"text":"\\u0041"}],"repeat":1,"repeat":2}"""
        val saved = workspace.write("config.json", original)
        val formatted = run("json config.json")
        val expected = """
            {
              "unicode": "Привет 🌱",
              "number": -1.25e+3,
              "array": [
                true,
                null,
                {
                  "text": "\\u0041"
                }
              ],
              "repeat": 1,
              "repeat": 2
            }
        """.trimIndent() + "\n"
        check(formatted.exitCode == 0 && !formatted.truncated && formatted.stdout == expected) { formatted }
        check(workspace.read("config.json").file.sha256 == saved.sha256 && workspace.readText("config.json") == original)
        val malformed = listOf("{a: 1}", "[1,]", "01", "1.", "1e", "true false", "{\"x\":1,}", "/*x*/{}", "\"\\q\"", "\"\\uXYZ0\"", "[".repeat(33) + "]".repeat(33), "[\"${"x".repeat(9000)}\",]")
        malformed.forEachIndexed { index, text ->
            val file = "invalid$index.json"
            workspace.write(file, text)
            check(run("json $file").let { it.exitCode == 1 && it.stdout.isEmpty() && it.stderr.contains("character") }) { text.take(50) }
        }
        workspace.write("large.json", "[\"${"x".repeat(9000)}\"]")
        check(run("json large.json").let { it.exitCode == 0 && it.truncated && it.stdout.length <= CodingTerminal.MAX_OUTPUT_CHARS })
        // Format prefix `[\n  "` is five characters. Clip before rather than
        // splitting the surrogate pair; later tokens must not fill that gap.
        workspace.write("unicode-limit.json", "[\"${"x".repeat(CodingTerminal.MAX_OUTPUT_CHARS - 6)}😀\",2]")
        check(run("json unicode-limit.json").let { it.exitCode == 0 && it.truncated && it.stdout.length == CodingTerminal.MAX_OUTPUT_CHARS - 1 && it.stdout.endsWith("x") })
        check(runCatching { CodingTerminal.run(workspace, "json large.json") { throw CancellationException("cancel") } }.exceptionOrNull() is CancellationException)
        println("PASS Work JSON: whole-input strict validation, exact formatting, no mutation, malformed and depth limits, truncation/cancellation")
    } finally { base.deleteRecursively() }
}
