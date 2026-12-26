package dev.lumen.chat

import org.json.JSONObject
import java.nio.file.Files
import java.util.concurrent.CancellationException

fun main() {
    val base = Files.createTempDirectory("spark-diff30").toFile()
    try {
        val scope = CodingWorkspace(base, newLocalId())
        val other = CodingWorkspace(base, newLocalId())
        val old = "keep-start\nold 😀\nkeep-middle\r\nold-end"
        val new = "keep-start\nnew 😃\nkeep-middle\r\nnew-end\n"
        val first = scope.write("src/old version.txt", old)
        val second = scope.write("src/new version.txt", new)
        scope.write("duplicate.txt", old)
        val command = """diff "src/old version.txt" "src/new version.txt""""
        val frame = CodingToolProtocol.MARKER + "\n" + JSONObject().put("tool", "terminal").put("command",command)
        val actual = CodingToolProtocol.parseResponse(frame) as? CodingToolProtocol.Call.Terminal
            ?: error("Model terminal frame did not parse")
        val response = CodingToolProtocol.executeTerminal(scope, actual.command)
        val data = JSONObject(response.modelData)
        val expected = "Files differ.\n--- src/old version.txt\n+++ src/new version.txt\n" +
            "@@ old line 2, new line 2 @@\n-old 😀\n+new 😃\n" +
            "@@ old line 4, new line 4 @@\n-old-end\n\\ No newline at end of file\n+new-end\n"
        check(response.ok && data.getInt("exitCode") == 0 && !data.getBoolean("truncated") &&
            data.getString("stdout") == expected && !data.has("executedScript") && data.getString("stderr").isEmpty()) { data }
        val identical = CodingTerminal.run(scope, """diff "src/old version.txt" duplicate.txt""")
        check(identical.exitCode == 0 && identical.stdout == "Files are identical (UTF-8 bytes).\n")
        scope.write("line-lf", "same\n")
        scope.write("line-crlf", "same\r\n")
        check(CodingTerminal.run(scope,"diff line-lf line-crlf").stdout.endsWith("-same\n+same\\r\n"))
        scope.write("control-a","start\u202eend")
        scope.write("control-b","startend")
        check(CodingTerminal.run(scope,"diff control-a control-b").stdout.let{"\\u202e" in it && '\u202e' !in it})
        check(scope.inspect(first.path)?.sha256 == first.sha256 && scope.inspect(second.path)?.sha256 == second.sha256)
        check("diff oldPath newPath" in CodingTerminal.run(scope,"help").stdout)
        check("exit 0 means compared, not equal" in CodingToolProtocol.instruction())
        println("PASS 1: actual Work tool frame, diff receipts distinguish changed/equal files, Unicode/newlines intact, no writes or fake script evidence")

        val bigA = ("a".repeat(7) + "😀").repeat(2048) + "\n"
        val bigB = ("b".repeat(7) + "😃").repeat(2048) + "\n"
        scope.write("big-a",bigA); scope.write("big-b",bigB)
        val bounded = CodingTerminal.run(scope,"diff big-a big-b")
        check(bounded.exitCode == 0 && bounded.truncated && bounded.stdout.length <= CodingTerminal.MAX_OUTPUT_CHARS &&
            !bounded.stdout.last().isHighSurrogate() && bounded.stdout.startsWith("Files differ.\n"))
        scope.write("many-a", "a\n".repeat(8193)); scope.write("many-b","b\n".repeat(8193))
        val many = CodingTerminal.run(scope,"diff many-a many-b")
        check(many.exitCode == 0 && many.truncated && "comparison limit" in many.stdout)
        scope.write("matrix-a", "a\n".repeat(600)); scope.write("matrix-b","b\n".repeat(600))
        val fallback = CodingTerminal.run(scope,"diff matrix-a matrix-b")
        check(fallback.exitCode == 0 && !fallback.truncated && "one replacement block" in fallback.stdout &&
            fallback.stdout.lines().count{it == "-a"} == 600 && fallback.stdout.lines().count{it == "+b"} == 600)
        other.write("private.txt","CROSS_WORKSPACE_TEST_MARKER")
        for (invalid in listOf(
            "diff big-a private.txt", "diff big-a ../private.txt", "diff big-a /private.txt", "diff big-a .env",
            "diff big-a secrets.txt", "diff big-a -", "diff big-a big-b | pwd", "diff big-a big-b big-a"
        )) {
            val result = CodingTerminal.run(scope,invalid)
            check(result.exitCode != 0 && result.stdout.isEmpty() && "CROSS_WORKSPACE_TEST_MARKER" !in result.stderr){invalid}
        }
        var checkpoints=0
        check(runCatching{CodingTerminal.run(scope,"diff matrix-a matrix-b"){
            if(++checkpoints==32)throw CancellationException("fixture stop")
        }}.exceptionOrNull() is CancellationException && checkpoints == 32)
        println("PASS 2: bounded output/line/DP fallback, cooperative cancellation and cross-workspace/unsafe path denial")
    } finally { base.deleteRecursively() }
}
