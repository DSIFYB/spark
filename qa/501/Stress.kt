package dev.lumen.chat

import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject

private val config=ApiConfig("https://fixture.invalid/v1","local-only")
private val messages=listOf(RequestMessage("user","тест"))
private const val response="""{"choices":[{"message":{"content":"ok"},"finish_reason":"stop"}]}"""
private class Fixture(val raw:String=response,val sse:Boolean=false,val keep:Boolean=false):HttpURLConnection(URL(config.baseUrl)){
    val captured=ByteArrayOutputStream()
    var bytes=0
    var reads=0
    var largest=0
    var duringWrite:()->Unit={}
    var beforeReply:()->Unit={}
    override fun connect(){}
    override fun usingProxy()=false
    override fun disconnect(){}
    override fun getOutputStream()=object:OutputStream(){
        override fun write(b:Int)=error("single byte")
        override fun write(b:ByteArray,off:Int,len:Int){
            bytes+=len
            largest=maxOf(largest,len)
            if(keep)captured.write(b,off,len)
            duringWrite()
        }
    }
    override fun getResponseCode():Int{
        check(bytes==fixedContentLength)
        beforeReply()
        return 200
    }
    override fun getContentType()=if(sse)"text/event-stream" else "application/json"
    override fun getInputStream():InputStream{reads++;return raw.byteInputStream()}
}

private fun upload(){
    val image=ApiImage("image/png",ByteArray(6*1024*1024){it.toByte()})
    val f=Fixture()
    var answer=""
    OpenAiTransport{f}.stream(config,"demo",listOf(RequestMessage("user","OK",listOf(image,image)))){answer+=it}
    check(answer=="ok"&&f.bytes>16*1024*1024)
    println("upload bytes=${f.bytes} largestWrite=${f.largest}")
}

private fun cancellation():Boolean{
    val call=ApiCall()
    var infoCount=0
    val f=Fixture()
    val result=runCatching{
        OpenAiTransport{f}.streamWorkWithInfo(config,"demo",messages,null,null,call,
            {if(!it)call.cancel()},{infoCount++},{error("late text")})
    }
    check(result.exceptionOrNull() is CancellationException)
    println("afterCancel metadata=$infoCount reads=${f.reads}")
    return infoCount==0&&f.reads==0
}

private fun concurrent(){
    val pool=Executors.newFixedThreadPool(2)
    try{
        repeat(40){
            val parent=ApiCall()
            val one=parent.child()
            val two=parent.child()
            val entered=CountDownLatch(2)
            val release=CountDownLatch(1)
            val sent=AtomicInteger()
            fun run(call:ApiCall)=pool.submit<String>{
                val f=Fixture().apply{beforeReply={entered.countDown();check(release.await(10,TimeUnit.SECONDS))}}
                var text=""
                try{
                    OpenAiTransport{sent.incrementAndGet();f}.stream(config,"demo",messages,call=call){text+=it}
                    text
                }catch(e:CancellationException){check(text.isEmpty());"stopped"}
            }
            val a=run(one)
            val b=run(two)
            check(entered.await(10,TimeUnit.SECONDS))
            if(it%2==0)parent.cancel() else one.cancel()
            release.countDown()
            check(a.get(10,TimeUnit.SECONDS)=="stopped")
            check(b.get(10,TimeUnit.SECONDS)==if(it%2==0)"stopped" else "ok")
            check(sent.get()==2)
            parent.releaseChild(one);parent.releaseChild(two)
        }
    }finally{pool.shutdownNow()}
    println("PASS 40 controlled cancellation races, 80 sends, no late text or replay")
}

fun main(args:Array<String>){
    if(args.single()=="upload"){upload();return}
    val fixed=cancellation()
    if(args.single()=="old"){check(!fixed);return}
    check(fixed)
    concurrent()
    val sizes=listOf(1,2,3,49151,49152,49153,98306)
    val images=sizes.map{n->ApiImage("image/jpeg",ByteArray(n){(it*31).toByte()})}
    val fixture=Fixture(keep=true)
    val prompt="Тест 😀 + кавычки \" и / и перенос\n"
    OpenAiTransport{fixture}.stream(config,"demo",listOf(RequestMessage("user",prompt,images))){}
    val parts=JSONObject(fixture.captured.toString("UTF-8")).getJSONArray("messages").getJSONObject(0).getJSONArray("content")
    check(parts.getJSONObject(0).getString("text")==prompt)
    for((i,image) in images.withIndex()){
        val url=parts.getJSONObject(i+1).getJSONObject("image_url").getString("url")
        check(url=="data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(image.bytes))
    }
    val call=ApiCall()
    val aborted=Fixture().apply{duringWrite={if(bytes>1000)call.cancel()}}
    val error=runCatching{
        OpenAiTransport{aborted}.stream(config,"demo",listOf(RequestMessage("user",prompt,images)),call=call){}
    }.exceptionOrNull()
    check(error is CancellationException && aborted.reads==0 && aborted.bytes<fixture.bytes)
    println("PASS exact multipart image data, Unicode, length and mid-upload stop")
    val dense="""{"data":["""+"0,".repeat(120000)+"0]}"
    check(ApiWireJson.objectOrNull(dense)==null)
    val delta="""data: {"choices":[{"delta":{"content":""""+"x".repeat(1024*1024)+""""}}]}"""+"\n\n"
    val big=Fixture(delta.repeat(5)+"data: [DONE]\n\n",true)
    var length=0
    val overflow=runCatching{OpenAiTransport{big}.stream(config,"demo",messages){length+=it.length}}.exceptionOrNull()
    check(overflow is ApiException && length==4*1024*1024){"Unexpected length $length"}
    println("PASS dense JSON and aggregate SSE overflow refused")
}
