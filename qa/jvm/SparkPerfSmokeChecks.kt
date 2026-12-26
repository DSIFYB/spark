package dev.lumen.chat

import java.io.BufferedReader
import java.io.Reader
import java.io.StringReader
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CancellationException
import kotlin.system.measureNanoTime

// Uses only classes in the supplied, exact release app.jar (friend-path).
// All inputs are synthetic and local. No Android device or provider required.
private fun sha(fields:Sequence<String>):String {
    val digest=MessageDigest.getInstance("SHA-256")
    for(field in fields){
        val b=field.toByteArray(Charsets.UTF_8)
        // A length prefix prevents a collision via a boundary in adjacent fields.
        for(shift in listOf(24,16,8,0))digest.update((b.size ushr shift).toByte())
        digest.update(b)
    }
    return digest.digest().joinToString(""){String.format(Locale.ROOT,"%02x",it.toInt()and 255)}
}
private fun contextFingerprint(value:PreparedContext):String=sha(sequence{
    yield(value.estimatedTokens.toString());yield(value.droppedCount.toString())
    yield(value.summary);yield(value.latestTruncated.toString())
    for(message in value.messages){
        yield(message.role);yield(message.text);yield(message.id)
        yield(message.createdAt.toString());yield(message.attachments.toString())
    }
})
private fun timing(label:String,block:()->Unit){
    repeat(3){block()}
    val runs=List(7){measureNanoTime(block)/1_000_000.0}.sorted()
    fun ms(n:Int)=String.format(Locale.ROOT,"%.3f",runs[n])
    println("TIMING $label median_ms=${ms(3)} p25_ms=${ms(1)} p75_ms=${ms(5)}")
}
private fun readSse(raw:String):List<String> =
    BoundedSseLineReader(StringReader(raw),ApiCall(),200_000).use{ r->
        generateSequence(r::readLine).toList()
    }

fun main(){
    // Same retained-artifact workload as 2.2.0 perf verification; stable IDs
    // and timestamps let the two exact jars compare independent-process results.
    val artifactText=("Пример текста документа с цифрой 5 и символом 🌙.\n").repeat(1450)
    val digest=chatArtifactDigest(artifactText)
    val artifact=ChatArtifactDescriptor("txt","test.txt",artifactText,digest,artifactText.toByteArray().size.toLong(),
        "11111111-2222-4333-8444-555555555555",digest)
    check(validatedChatArtifact(artifact)!=null)
    val history=List(180){i->
        if(i%2==0)ChatMessage("assistant","Готов документ $i","qa-$i",i.toLong(),chatArtifact=artifact)
        else ChatMessage("user","Пожалуйста, создай ещё один файл.","qa-$i",i.toLong())
    }+ChatMessage("user","Сколько будет 7 × 8?","qa-final",181L)
    val memory="Сохранённый факт"
    val base=ChatSettings(contextTokens=8192,memoryEnabled=true,systemPrompt="Test")
    for(budget in listOf(1024,8192,131072,1_000_000))for(mem in listOf(false,true)){
        val label="context-$budget-memory-$mem"
        val settings=base.copy(contextTokens=budget,memoryEnabled=mem)
        fun build()=ContextBuilder.build(history,settings,memory)
        val prepared=build()
        check(prepared.estimatedTokens==prepared.messages.sumOf(ContextBuilder::estimate))
        check(prepared.estimatedTokens in 1..budget&&!prepared.latestTruncated)
        check(prepared.messages.last().id=="qa-final"&&prepared.messages.last().text==history.last().text)
        check(prepared.messages.none{it.hasGeneratedChatArtifacts()})
        check(prepared.messages.any{it.id=="memory"}==mem)
        check(prepared==build())
        println("FINGERPRINT $label ${contextFingerprint(prepared)} tokens=${prepared.estimatedTokens} dropped=${prepared.droppedCount} turns=${prepared.messages.size}")
        timing(label){check(build().estimatedTokens==prepared.estimatedTokens)}
    }

    val wire=("data: {\"choices\":[{\"delta\":{\"content\":\"Привет 🌙\"}}]}\r\n\r\n").repeat(12000)+
        "a".repeat(8191)+"\r\n"+"b".repeat(4095)+"\r\rXYZ"
    for(raw in listOf("","\r","\r\n\nX","abc","x".repeat(4095)+"\r\nlast",wire)){
        val reference=BufferedReader(StringReader(raw)).use{r->generateSequence(r::readLine).toList()}
        check(reference==readSse(raw))
    }
    val lines=readSse(wire)
    check(lines.count{it.startsWith("data: ")}==12000)
    println("FINGERPRINT sse-12000 ${sha(lines.asSequence())} lines=${lines.size}")
    timing("sse-12000"){check(readSse(wire).size==lines.size)}

    val crOnly=object:Reader(){
        var read=false
        override fun read(cbuf:CharArray,off:Int,len:Int):Int{
            check(!read){"SSE reader looked ahead to next chunk after CR"};read=true;cbuf[off]='\r';return 1
        }
        override fun close(){}
    }
    BoundedSseLineReader(crOnly,ApiCall()).use{check(it.readLine()=="")}
    check(runCatching{BoundedSseLineReader(StringReader("123456"),ApiCall(),5).use{it.readLine()}}.exceptionOrNull() is ApiException)
    check(BoundedSseLineReader(StringReader("12345"),ApiCall(),5).use{it.readLine()}=="12345")
    val preCanceled=ApiCall();preCanceled.cancel()
    check(runCatching{BoundedSseLineReader(StringReader("x"),preCanceled).use{it.readLine()}}.exceptionOrNull() is CancellationException)
    val buffered=ApiCall()
    BoundedSseLineReader(StringReader("line1\nline2\n"),buffered).use{
        check(it.readLine()=="line1");buffered.cancel()
        check(runCatching{it.readLine()}.exceptionOrNull() is CancellationException)
    }
    val cancelAtRefill=ApiCall()
    val canceledReader=object:Reader(){
        var read=false
        override fun read(cbuf:CharArray,off:Int,len:Int):Int{
            check(!read){"Unexpected second read after cancellation"}
            read=true;java.util.Arrays.fill(cbuf,off,off+len,'x');cancelAtRefill.cancel();return len
        }
        override fun close(){}
    }
    check(runCatching{BoundedSseLineReader(canceledReader,cancelAtRefill).use{it.readLine()}}.exceptionOrNull() is CancellationException)
    println("PASS SSE exact lines/CRLF/unicode/frame boundary/size; pre-cancel, buffered cancel and canceled refill")

    // Reproduce the UI's steady-generation condition: streaming revisions stay
    // fixed; first commit/terminal are the structural changes. This tests the
    // production ledger; actual View diff calls are separately source audited.
    val latest=history.last()
    val thread=ChatThread(id="qa-thread",messages=listOf(latest),updatedAt=0L)
    val req=GenerationRequest(thread,listOf(latest),"QA",false,base,
        ApiConfig("https://fixture.invalid/v1","fixture-not-a-secret"),null,false,"")
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val revision=ledger.revision(thread.id)
    var structural=0;var deltas=0
    var prev=checkNotNull(ledger.snapshot(thread.id))
    for(i in 0 until 600){
        ledger.publish(job,thread,"x".repeat(i+1),"",true)
        val next=checkNotNull(ledger.snapshot(thread.id))
        check(next.busy&&next.thread===thread&&next.revision==revision)
        if(prev.id!=next.id||prev.committed!=next.committed||prev.revision!=next.revision)structural++ else deltas++
        prev=next
    }
    check(structural==1&&deltas==599)
    val answer=ChatMessage("assistant",prev.text,"qa-answer",182L)
    check(ledger.finish(job,thread.copy(messages=thread.messages+answer),prev.text,"",null,false,null,true))
    val terminal=checkNotNull(ledger.snapshot(thread.id))
    check(!terminal.busy&&terminal.revision!=revision&&terminal.thread.messages.last()==answer)
    println("PASS ledger structural-commit=$structural transient-only=$deltas terminal-revision-changed")

    // Measure the real coalesced projection workload separately: markdown +
    // math + a small table, without claiming native layout/Spannable time.
    val paragraph="## Решение\n\n**Первый шаг.** Считаем 2 * 3, формула \\(x^2\\).\n\n"+
        "| Число | Значение |\n| --- | --- |\n| 1 | 2 |\n| 3 | 4 |\n\n"
    for(length in listOf(12_000,48_000,86_000)){
        val raw=paragraph.repeat(length/paragraph.length+1).take(length)
        fun project()=StreamPresentation.parse(raw,tableProjection=MarkdownTables::preview)
        val r=project()
        check(r.text.isNotBlank()&&r.spans.all{it.start in 0 until it.end&&it.end<=r.text.length})
        println("PROJECTION input=$length output=${r.text.length} spans=${r.spans.size}")
        timing("projection-$length"){check(project().text.isNotBlank())}
    }
    // Deep Research can bind up to 120 sources. These URLs are inert fixtures:
    // only URI parsing and existing label generation, no networking.
    val binds=WebCitationEvidence.bindings(List(120){i->WebSource(
        "Fixture article $i","https://example${i%12}.org/article-$i","Synthetic excerpt",1L)})
    check(binds.size==120)
    fun labels()=binds.mapValues{WebCitationEvidence.label(it.value,binds)}
    check(labels().size==120&&labels().values.none{it.isBlank()})
    timing("citation-label-map-120"){check(labels().size==120)}
}
