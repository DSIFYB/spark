package dev.lumen.chat

import java.nio.file.Files
import java.util.concurrent.CancellationException
import kotlin.system.measureNanoTime

fun main() {
    val base=Files.createTempDirectory("spark-work-220").toFile()
    try {
        val scope=CodingWorkspace(base,newLocalId())
        val other=CodingWorkspace(base,newLocalId())
        scope.write("src/a.js","alpha\nTarget here\r\n\nend\n")
        scope.write("src/b.js","target two\nother\n")
        scope.write("docs/other.txt","target outside src")
        other.write("src/private.js","target private")
        fun term(c:String)=CodingTerminal.run(scope,c)
        check(term("grep -r -n -i target src").let{it.exitCode==0&&it.stdout=="src/a.js:2:Target here\r\nsrc/b.js:1:target two\n"&&!it.truncated})
        check(term("grep -r -n target .").let{"docs/other.txt:1:target outside src" in it.stdout&&"private" !in it.stdout})
        check(term("grep -r needle src").exitCode==1)
        check(term("lines 2 3 src/a.js").stdout=="2:Target here\r\n3:\n4:end\n")
        check(term("lines 5 1 src/a.js").exitCode==1)
        scope.write("long.txt","x".repeat(9000)+"😀\n")
        check(term("lines 1 1 long.txt").let{it.exitCode==0&&it.truncated&&it.stdout.length<=CodingTerminal.MAX_OUTPUT_CHARS})
        for(c in listOf("lines 0 1 src/a.js","lines 1 201 src/a.js","grep -r target ../","grep -r target /","grep -r target .env","grep -r target . | pwd"))check(term(c).exitCode!=0)
        check(runCatching{CodingTerminal.run(scope,"grep -r target ."){throw CancellationException("x")}}.exceptionOrNull() is CancellationException)
        // Demonstrate the avoided work, not a phone-speed or provider claim.
        repeat(8){scope.write("perf/f$it.txt","a".repeat(100_000))}
        var oldChecks=0;var newChecks=0
        check(scope.list("perf"){oldChecks++}.map{it.path}==scope.listPaths("perf"){newChecks++})
        check(newChecks<oldChecks)
        println("PASS 1: actual scoped recursive grep + numbered lines, CRLF/empty/truncation/cancel, path-only inventory avoids content reads ($oldChecks -> $newChecks checkpoint calls)")
        scope.write("math.js","""
            let x = Math.sqrt(81);
            let area = Math.PI * 4;
            if (area > 12 && area < 13) { console.log(x, Math.abs(-3), Math.floor(2.9), Math.ceil(2.1)); }
            console.log(Math.max(1,9,3), Math.min(7,4,5), Math.sin(0), Math.cos(0), Math.exp(0), Math.log(1));
        """.trimIndent())
        check(term("js math.js").let{it.exitCode==0&&it.stdout=="9 3 2 3\n9 4 0 1 1 0\n"})
        for((i,script) in listOf("console.log(Math.random());","console.log(Math.constructor());","console.log(Math.PI());","console.log(Math.sqrt(1,2));","let Math = 2; console.log(Math.abs(1));","console.log(Math.min(1,2,3,4,5,6,7,8,9,10,11,12,13));").withIndex()){
            scope.write("bad$i.js",script)
            check(term("js bad$i.js").exitCode!=0){script}
        }
        check(CodingToolProtocol.parseResponse("SPARK_TOOL\n{\"tool\":\"terminal\",\"command\":\"grep -r -n target src\"}") is CodingToolProtocol.Call.Terminal || CodingToolProtocol.parse("{\"tool\":\"terminal\",\"command\":\"grep -r -n target src\"}") is CodingToolProtocol.Call.Terminal)
        println("PASS 2: bounded numeric JS methods and constants with exact output, invalid property/arity and shadowing rejected; existing terminal action parses")
    }finally{base.deleteRecursively()}
}
