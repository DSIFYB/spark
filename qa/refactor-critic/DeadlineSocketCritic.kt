package dev.lumen.chat

import java.io.Closeable
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Real loopback socket, no Internet/credentials. Only the URL factory is
 * injected, the app's HttpURLConnection reader, SSE parser and deadline are real. */
private class TrickleServer(private val frames:Int, private val delay:Long):Closeable {
    private val listener=ServerSocket(0,2,InetAddress.getByName("127.0.0.1"))
    private val calls=AtomicInteger()
    @Volatile private var client:Socket?=null
    private val worker=Thread({
        try {
            listener.accept().use { socket ->
                client=socket;calls.incrementAndGet()
                socket.soTimeout=5000
                val input=socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                check(input.readLine().startsWith("POST "))
                var len=0
                while(true){
                    val line=input.readLine()?:error("Missing request headers")
                    if(line.isEmpty())break
                    if(line.startsWith("Content-Length:",true))len=line.substringAfter(':').trim().toInt()
                }
                repeat(len){check(input.read()>=0)}
                val out=socket.getOutputStream()
                fun emit(s:String){out.write(s.toByteArray(Charsets.UTF_8));out.flush()}
                emit("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n")
                repeat(frames){i->
                    emit("data: {\"choices\":[{\"delta\":{\"content\":\"piece-$i \"}}]}\n\n")
                    if(delay>0)Thread.sleep(delay)
                }
                emit("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
            }
        }catch(_:java.io.IOException){/* Deadline legitimately disconnects the stream. */}
        catch(_:InterruptedException){/* Test server shutdown. */}
    },"critic-loopback-sse").apply{isDaemon=true;start()}
    fun transport()=OpenAiTransport {
        URL("http://127.0.0.1:${listener.localPort}/fixture").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    }
    fun requests()=calls.get()
    override fun close(){
        runCatching{client?.close()};runCatching{listener.close()};worker.interrupt();worker.join(1000)
    }
}

fun main(args:Array<String>){
    val baseline=args.single()=="baseline"
    val config=ApiConfig("https://loopback-transport.fixture.invalid/v1","synthetic-only")
    val msg=listOf(RequestMessage("user","One controlled stream."))
    val parent=ApiCall()
    fun stream(server:TrickleServer,budget:Long,out:StringBuilder):Throwable?=runCatching {
        // START_BOUND
        server.transport().stream(config,"fixture",msg,null,null,parent /* CALL */,onDelta={d->out.append(d)})
        // END_BOUND
    }.exceptionOrNull()
    TrickleServer(35,60).use{server->
        val body=StringBuilder()
        val start=System.nanoTime()
        val failure=stream(server,700,body)
        val elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)
        check(server.requests()==1&&body.startsWith("piece-0 ")){"Fixture did not get real first data"}
        if(baseline){
            check(failure==null&&body.contains("piece-34 ")&&elapsed>=1_500){"Baseline control was not genuinely trickling"}
            println("BASELINE DEFECT REPRODUCED: real trickling socket outlived the 700ms intended cumulative budget and was accepted ($elapsed ms)")
        }else{
            check(failure?.javaClass?.simpleName=="ApiDeadlineExceeded"){"Unexpected terminal classification: ${failure?.javaClass?.simpleName}"}
            check(!body.contains("piece-34 ")&&elapsed<5_000){"Late complete response accepted"}
            println("PASS actual streaming socket cutoff: partial retained (${body.length} chars, $elapsed ms), deadline classified distinctly, one request")
        }
    }
    TrickleServer(1,0).use{server->
        val text=StringBuilder()
        check(stream(server,5000,text)==null&&text.toString()=="piece-0 "&&server.requests()==1)
        parent.check()
        println("PASS same parent subsequent controlled request remains usable")
    }
}
