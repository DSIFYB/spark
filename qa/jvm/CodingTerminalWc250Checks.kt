package dev.lumen.chat

import java.nio.file.Files
import java.util.concurrent.CancellationException

fun main() {
    val base=Files.createTempDirectory("spark-wc-250-").toFile()
    try {
        val w=CodingWorkspace(base,newLocalId())
        val other=CodingWorkspace(base,newLocalId())
        val first="Привет мир\nhello\nlast"
        val second="🌱 test\n"
        w.write("docs/one.txt",first)
        w.write("docs/second file.txt",second)
        w.write("-literal.txt","x")
        other.write("docs/other.txt","NEIGHBOR_PRIVATE")
        base.resolve("secret.txt").writeText("HOST_PRIVATE")
        fun run(cmd:String)=CodingTerminal.run(w,cmd)
        val a=first.toByteArray().size
        val b=second.toByteArray().size
        fun ok(cmd:String,expected:String) {
            val result=run(cmd)
            check(result.exitCode==0&&result.stdout==expected&&!result.truncated&&result.stderr.isEmpty()) { "$cmd: $result" }
        }
        ok("wc docs/one.txt","2 4 $a docs/one.txt\n")
        ok("wc -l docs/one.txt","2\n");ok("wc -w docs/one.txt","4\n");ok("wc -c docs/one.txt","$a\n")
        ok("wc -l -w docs/one.txt","2 4 docs/one.txt\n")
        ok("wc -wl docs/one.txt","2 4 docs/one.txt\n")
        ok("wc -clw docs/one.txt","2 4 $a docs/one.txt\n")
        ok("wc -l docs/one.txt -w","2 4 docs/one.txt\n")
        ok("wc -l -- -literal.txt","0\n")
        ok("wc -l -c docs/one.txt 'docs/second file.txt'","2 $a docs/one.txt\n1 $b docs/second file.txt\n3 ${a+b} total\n")
        ok("wc -w docs/one.txt 'docs/second file.txt'","4 docs/one.txt\n2 docs/second file.txt\n6 total\n")
        ok("wc docs/one.txt 'docs/second file.txt'","2 4 $a docs/one.txt\n1 2 $b docs/second file.txt\n3 6 ${a+b} total\n")
        for (command in listOf("wc", "wc -z docs/one.txt", "wc -l", "wc -", "wc -- -",
            "wc -l docs/one.txt ../secret.txt", "wc /secret.txt", "wc .env", "wc docs/one.txt docs/other.txt",
            "wc *.txt", "wc -l docs/one.txt | cat ../secret.txt",
            "wc docs/one.txt " + "docs/one.txt ".repeat(11))) {
            val answer=run(command.trimEnd())
            check(answer.exitCode!=0&&answer.stdout.isEmpty()&&"HOST_PRIVATE" !in answer.stderr&&"NEIGHBOR_PRIVATE" !in answer.stderr) { command }
        }
        check(runCatching{CodingTerminal.run(w,"wc -l docs/one.txt"){throw CancellationException("cancel")}}.exceptionOrNull() is CancellationException)
        check(w.readText("docs/one.txt")==first&&w.readText("docs/second file.txt")==second)
        println("PASS: wc conventional combined/separate counters and multi-file totals; legacy one-flag result, UTF-8 bytes/newlines, exact files, cancellation, all-or-none private path/shell/flag/argument refusals")
    }finally{base.deleteRecursively()}
}
