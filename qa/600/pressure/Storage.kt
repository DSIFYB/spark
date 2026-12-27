package dev.lumen.chat

import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch

fun main(args:Array<String>){
    val base=Files.createTempDirectory("monolith-pressure").toFile()
    try {
        val id=newLocalId()
        fun reopen()=CodingWorkspace(base,id)
        val w=reopen()
        val limit=CodingWorkspace.MAX_FILE_BYTES
        val data="Я".repeat(limit/2)
        val original=w.write("src/a.txt","original")
        if(args.single()=="short"){
            val failure=runCatching{w.write(original.path,data,original.sha256)}.exceptionOrNull()
            check(failure is CodingWorkspaceException && failure.code=="storage"){failure.toString()}
            check(base.walkTopDown().filter{it.isFile}.count()==1)
            check(reopen().readText(original.path)=="original")
            println("PASS 4096-byte file limit, partial write refused, no staging debris, original intact")
            return
        }
        check(runCatching{w.write("oversize.txt",data+"a")}.isFailure)
        val first=w.write(original.path,data,original.sha256)
        repeat(7){w.write("part$it.txt",data)}
        check(w.list().sumOf{it.sizeBytes}==2097152)
        val e=runCatching{w.write("excess.txt","a")}.exceptionOrNull()
        check(e is CodingWorkspaceException && e.code=="workspace_quota")
        check(reopen().readText(first.path)==data)
        println("PASS UTF-8 256 KiB and 2 MiB boundaries, rejected +1 byte, reopen")
        val pool=Executors.newFixedThreadPool(8)
        try {
            val start=CountDownLatch(1)
            val runs=(1..16).map{i->pool.submit<Boolean>{
                start.await()
                try{reopen().write(first.path,"winner$i",first.sha256);true}
                catch(e:CodingWorkspaceException){check(e.code=="version_conflict"){e.code};false}
            }}
            start.countDown()
            val wins=runs.map{it.get()}
            check(wins.count{it}==1 && reopen().readText(first.path)=="winner"+(wins.indexOf(true)+1))
            println("PASS 16 writers at full quota, exactly one revision accepted")
        } finally {pool.shutdownNow()}
        repeat(88){w.write("small$it.txt","x")}
        check(w.list().size==96)
        check((runCatching{w.write("extra.txt","a")}.exceptionOrNull() as CodingWorkspaceException).code=="workspace_quota")
        check(reopen().list().size==96)
        println("PASS 96-file quota, refused 97th file")
    } finally {base.deleteRecursively()}
}
