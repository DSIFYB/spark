package dev.lumen.chat

import java.io.BufferedReader
import java.io.Reader
import java.io.StringReader
import java.util.concurrent.CancellationException
import kotlin.system.measureNanoTime

// Baseline extraction in the runner uses the exact 2.1.3 ContextBuilder.
fun main(){
    val source=("Пример текста документа с цифрой 5 и символом 🌙.\n").repeat(1450)
    val digest=chatArtifactDigest(source)
    val artifact=ChatArtifactDescriptor("txt","test.txt",source,digest,source.toByteArray().size.toLong(),
        "11111111-2222-4333-8444-555555555555",digest)
    check(validatedChatArtifact(artifact)!=null)
    val old=List(180){i->
        if(i%2==0)ChatMessage("assistant","Готов документ $i",chatArtifact=artifact)
        else ChatMessage("user","Пожалуйста, создай ещё один файл.")
    }
    val history=old+listOf(ChatMessage("user","Сколько будет 7 × 8?"))
    val settings=ChatSettings(contextTokens=8192,memoryEnabled=true,systemPrompt="Test")
    for(budget in listOf(1024,8192,131072,1_000_000)){
        for(memoryEnabled in listOf(false,true)){
            val s=settings.copy(contextTokens=budget,memoryEnabled=memoryEnabled)
            val a=ContextBuilderBaseline.build(history,s,"Сохранённый факт")
            val b=ContextBuilder.build(history,s,"Сохранённый факт")
            check(a==b){"Different model context at budget $budget, memory $memoryEnabled"}
        }
    }
    fun baselineLine(reader:BufferedReader,limit:Int):String?{
        val out=StringBuilder()
        while(true) when(val c=reader.read()){
            -1->return if(out.isEmpty())null else out.toString()
            10->return out.toString()
            13->{reader.mark(1);if(reader.read()!=10)reader.reset();return out.toString()}
            else->{if(out.length>=limit)throw ApiException("oversize");out.append(c.toChar())}
        }
    }
    val wire=("data: {\"choices\":[{\"delta\":{\"content\":\"Привет 🌙\"}}]}\r\n\r\n").repeat(12000)+"a".repeat(8191)+"\r\n"+"b".repeat(4095)+"\r\rXYZ"
    fun oldLines(raw:String):List<String>{
        val r=BufferedReader(StringReader(raw))
        return generateSequence{baselineLine(r,200000)}.toList()
    }
    fun newLines(raw:String):List<String>{
        return BoundedSseLineReader(StringReader(raw),ApiCall(),200000).use{ r->generateSequence(r::readLine).toList() }
    }
    for(raw in listOf("", "\r", "\r\n\nX", "abc", "x".repeat(4095)+"\r\nlast",wire)) check(oldLines(raw)==newLines(raw))
    // The parser must deliver an actual CR without a speculative blocking read.
    val crOnly=object:Reader(){
        var read=false
        override fun read(cbuf:CharArray,off:Int,len:Int):Int{
            check(!read){"lookahead after CR"};read=true;cbuf[off]='\r';return 1
        }
        override fun close(){}
    }
    check(BoundedSseLineReader(crOnly,ApiCall()).readLine()=="")
    check(runCatching{BoundedSseLineReader(StringReader("123456"),ApiCall(),5).readLine()}.exceptionOrNull() is ApiException)
    check(BoundedSseLineReader(StringReader("12345"),ApiCall(),5).readLine()=="12345")
    val call=ApiCall();call.cancel()
    check(runCatching{BoundedSseLineReader(StringReader("x"),call).readLine()}.exceptionOrNull() is CancellationException)
    repeat(2){ContextBuilder.build(history,settings);ContextBuilderBaseline.build(history,settings);oldLines(wire);newLines(wire)}
    fun median(block:()->Unit)=List(7){measureNanoTime(block)}.sorted()[3]/1_000_000.0
    val before=median{ContextBuilderBaseline.build(history,settings)}
    val after=median{ContextBuilder.build(history,settings)}
    val oldSse=median{oldLines(wire)}
    val newSse=median{newLines(wire)}
    println("PASS exact PreparedContext equality: 4 budgets, memory on/off; actual line parser equality; CR no lookahead; size + cancellation guards.")
    println("Measured local fixture median: context "+before+" ms → "+after+" ms; SSE character parsing "+oldSse+" ms → "+newSse+" ms. Not network/model latency.")
}
