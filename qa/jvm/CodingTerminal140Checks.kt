package dev.lumen.chat

import java.nio.file.Files
import java.util.concurrent.CancellationException

fun main(){
    val base=Files.createTempDirectory("spark-terminal-test-").toFile()
    try{
        val workspace=CodingWorkspace(base,newLocalId())
        val neighbor=CodingWorkspace(base,newLocalId())
        val text="one\nПривет мир\nthree\n"
        workspace.write("docs/report.txt",text)
        neighbor.write("docs/other.txt","NEIGHBOR_PRIVATE")
        base.resolve("secret.txt").writeText("HOST_PRIVATE")
        fun run(command:String)=CodingTerminal.run(workspace,command)
        check(run("pwd").stdout==".\n")
        check(run("ls docs").stdout=="docs/report.txt\n")
        check(run("cat ./docs/report.txt").stdout==text)
        check(run("head -n 2 docs/report.txt").stdout=="one\nПривет мир\n")
        check(run("tail -n 1 docs/report.txt").stdout=="three\n")
        check(run("wc docs/report.txt").stdout=="3 4 ${text.toByteArray().size} docs/report.txt\n")
        check(run("grep -n -i 'ПРИВЕТ МИР' docs/report.txt").stdout=="2:Привет мир\n")
        check(run("grep 'absent' docs/report.txt").let{it.exitCode==1&&it.stderr.isEmpty()})
        for(command in listOf("cat ../secret.txt","cat /secret.txt","cat .env","cat docs/other.txt","sh -c 'cat secret.txt'","cat docs/report.txt | cat ../secret.txt","cat docs/report.txt; echo test","cat \$(pwd)","ls\ncat secret.txt")){
            val r=run(command)
            check(r.exitCode!=0&&r.stdout.isEmpty()&&"HOST_PRIVATE" !in r.stderr&&"NEIGHBOR_PRIVATE" !in r.stderr){command}
        }
        workspace.write("large.txt","a".repeat(CodingTerminal.MAX_OUTPUT_CHARS-1)+"😀x")
        check(run("cat large.txt").let{it.truncated&&it.stdout.length==CodingTerminal.MAX_OUTPUT_CHARS-1&&it.exitCode==0})
        check(runCatching{CodingTerminal.run(workspace,"ls"){throw CancellationException("cancel")}}.exceptionOrNull() is CancellationException)
        println("PASS Work shell: exact UTF-8 output, literal filter/count, command and cross-scope/file-boundary refusals, bounded output and cancellation")
        workspace.write("main.js","""
            const base = 2;
            let sum = 0;
            for (let i = 1; i <= 4; i++) { sum += i * base; }
            if (sum === 20 && true) { console.log("sum", sum); } else { console.error("wrong"); }
            let remaining = 2;
            while (remaining > 0) { remaining--; }
            console.log(remaining, 7 / 2, null, !0);
        """.trimIndent())
        val actual=run("js main.js")
        check(actual.exitCode==0&&actual.stdout=="sum 20\n0 3.5 null true\n"&&actual.stderr.isEmpty()){actual}
        workspace.write("invalid.js","console.log('preceding'); Java.type('java.lang.Runtime');")
        val blocked=run("js invalid.js")
        check(blocked.exitCode!=0&&blocked.stdout.isEmpty())
        workspace.write("loop.js","while (true) { }")
        check(run("js loop.js").let{it.exitCode==124&&it.stderr.contains("execution limit")})
        workspace.write("loud.js","while (true) { console.log('0123456789012345678901234567890123456789012345678901234567890123456789'); }")
        check(run("js loud.js").let{it.exitCode==125&&it.truncated&&it.stdout.length<=CodingTerminal.MAX_OUTPUT_CHARS})
        workspace.write("scope.js","let x=10; { let x=x+1; } console.log(x);")
        check(run("js scope.js").let{it.exitCode==1&&"before initialization" in it.stderr&&it.stdout.isEmpty()})
        println("PASS bounded JavaScript: genuine loop/computation output, no JVM call surface, lexical scope, instruction and console caps")
    } finally { base.deleteRecursively() }
}
