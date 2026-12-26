package dev.lumen.chat

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val KEY="fixture-only"
private fun request(text:String="покажи мне интерактивный круг с изменением радиуса", consume:Boolean=true, messages:List<ChatMessage>?=null):GenerationRequest {
    val initial=ChatThread(title="Новый чат",draft=text)
    return GenerationRequest(initial,messages?:listOf(ChatMessage("user",text)),"Тест",consume,ChatSettings(model="fixture",contextTokens=1024),ApiConfig("https://fixture.invalid/v1",KEY),"high",true,"", "MainActivity")
}

private fun backend(
    saved:MutableList<ChatThread>, stream:(GenerationRequest,List<RequestMessage>,ApiCall,(String)->Unit)->ApiUsage?,
    committed:(GenerationRequest)->Unit={}, save:(ChatThread)->Unit={saved.add(it)}
)=GenerationBackend(save,{ error("unexpected image") },committed,stream,{1234L},{5678L})

fun main() {
    var count=0
    fun test(name:String,body:()->Unit) {body();println("PASS $name");count++}
    test("per-chat owner, claim exactly once, stale notification stop ignored, epochs guard queued disk saves") {
        val ledger=GenerationLedger()
        val before=ledger.revision()
        var writes=0
        check(ledger.saveIfCurrent(before){writes++})
        val req=request()
        val j=ledger.begin(req)!!
        check(ledger.snapshot()?.busy==true && ledger.snapshot()?.committed==false)
        check(ledger.begin(req)==null && ledger.claim(j.id)===j && ledger.claim(j.id)==null)
        check(!ledger.saveIfCurrent(before){writes++} && !ledger.saveIfCurrent(ledger.revision()){writes++})
        ledger.cancel(j.id+1);check(!j.call.isCanceled)
        val terminal=ledger.launchFailed(j,"launch error")
        check(terminal && !ledger.snapshot()!!.busy && ledger.snapshot()!!.thread==req.thread)
        check(!ledger.saveIfCurrent(before){writes++} && !ledger.saveIfCurrent(before+1){writes++})
        check(ledger.saveIfCurrent(ledger.revision()){writes++} && writes==2)
        check(!ledger.launchFailed(j,"duplicate") && ledger.snapshot()!!.failure=="launch error")
        val j2=ledger.begin(request())!!
        ledger.cancel(j.id);check(!j2.call.isCanceled)
    }
    test("ownership and save are serialized even if a draft write has begun before start") {
        val ledger=GenerationLedger()
        val entered=CountDownLatch(1);val release=CountDownLatch(1);val began=CountDownLatch(1)
        val revision=ledger.revision()
        val writer=thread { check(ledger.saveIfCurrent(revision){entered.countDown();check(release.await(3,TimeUnit.SECONDS))}) }
        check(entered.await(2,TimeUnit.SECONDS))
        val starter=thread { check(ledger.begin(request())!=null);began.countDown() }
        check(!began.await(100,TimeUnit.MILLISECONDS));release.countDown()
        writer.join(2000);starter.join(2000);check(began.count==0L)
        check(!ledger.saveIfCurrent(revision){error("stale write")})
    }
    test("production runner prepares context+capability, durably commits user before stream, persists final once") {
        val ledger=GenerationLedger(); val req=request(); val job=ledger.begin(req)!!;check(ledger.claim(job.id)===job)
        val writes=mutableListOf<ChatThread>();var calls=0;var providerCommit=0
        val fixture="Круг:\n```html\n<input type=range>\n```"
        GenerationRunner.run(ledger,job,backend(writes,{ r,remote,call,delta ->
            calls++;check(r===req && call===job.call && writes.size==2 && providerCommit==1)
            check(writes[1].draft.isEmpty() && writes[1].messages==req.messages)
            check(remote.last().text.startsWith(req.messages.last().text) && "Lumen client capability" in remote.last().text)
            check(ledger.snapshot()!!.committed && ledger.snapshot()!!.busy && ledger.snapshot()!!.thread.messages==req.messages)
            delta(fixture.take(8));delta(fixture.drop(8));ApiUsage(10,12,4)
        },committed={ providerCommit++ }))
        val final=ledger.snapshot()!!
        check(calls==1 && writes.size==3 && !final.busy && final.committed && final.failure==null)
        check(final.thread==writes.last() && final.thread.messages.size==req.messages.size+1)
        check(final.thread.messages.last().text==fixture && final.thread.messages.last().id==job.assistantId)
        check(final.usage==ApiUsage(10,12,4) && final.contextNote.isNotBlank())
    }
    test("cancel while preparation retains original draft and never contacts network") {
        val ledger=GenerationLedger();val req=request();val job=ledger.begin(req)!!;ledger.claim(job.id);ledger.cancel()
        val writes=mutableListOf<ChatThread>()
        GenerationRunner.run(ledger,job,backend(writes,{_,_,_,_->error("unexpected API") }))
        val end=ledger.snapshot()!!;check(end.stopped && !end.committed && end.thread==req.thread && writes==listOf(req.thread))
    }
    test("cancel during streaming saves partial exactly once, handles immediate reopen") {
        val ledger=GenerationLedger();val req=request();val job=ledger.begin(req)!!;ledger.claim(job.id)
        val writes=mutableListOf<ChatThread>();var calls=0
        GenerationRunner.run(ledger,job,backend(writes,{_,_,call,delta ->calls++;delta("Часть");ledger.cancel();call.check();null }))
        val end=ledger.snapshot()!!;check(calls==1 && writes.size==3 && end.stopped && end.committed)
        check(end.thread.messages.last().text=="Часть" && end.thread.messages.last().id==job.assistantId && end.failure==null)
    }
    test("stream HTTP failure saves partial exactly once, no retry") {
        val ledger=GenerationLedger();val job=ledger.begin(request())!!;ledger.claim(job.id)
        val writes=mutableListOf<ChatThread>();var calls=0
        GenerationRunner.run(ledger,job,backend(writes,{ _,_,_,delta ->calls++;delta("Половина");throw ApiException("Сеть отключена") }))
        val end=ledger.snapshot()!!;check(calls==1 && writes.size==3 && end.failure=="Сеть отключена" && end.thread.messages.last().text=="Половина")
    }
    test("reject oversized prepare without losing draft, user commit error does not send API") {
        val ledger=GenerationLedger();val job=ledger.begin(request("a".repeat(5000)))!!;ledger.claim(job.id)
        val writes=mutableListOf<ChatThread>()
        GenerationRunner.run(ledger,job,backend(writes,{_,_,_,_->error("unexpected API") }))
        check(writes.size==1 && !ledger.snapshot()!!.committed && ledger.snapshot()!!.thread==job.request.thread)
        val second=ledger.begin(request())!!;ledger.claim(second.id)
        var count=0
        GenerationRunner.run(ledger,second,backend(writes,{_,_,_,_->error("unexpected API") },save={ if (++count==2) error("disk") else writes.add(it) }))
        check(!ledger.snapshot()!!.committed && ledger.snapshot()!!.failure!!.contains("не отправлен"))
    }
    test("bounded timeout stops without replay and final storage failure retains copyable transient text") {
        val ledger=GenerationLedger(); val job=ledger.begin(request())!!;ledger.claim(job.id)
        val writes=mutableListOf<ChatThread>()
        GenerationRunner.run(ledger,job,backend(writes,{_,_,call,delta -> delta("Текст до лимита");ledger.timeout(job.id);call.check();null }))
        check(ledger.snapshot()!!.stopped && ledger.snapshot()!!.failure!!.contains("30 минут") && writes.last().messages.last().text=="Текст до лимита")
        val j2=ledger.begin(request())!!;ledger.claim(j2.id)
        var tries=0
        GenerationRunner.run(ledger,j2,backend(writes,{_,_,_,delta -> delta("Ответ в памяти");null},save={ if (++tries==3) error("disk full") else writes.add(it) }))
        val end=ledger.snapshot()!!
        check(tries==3 && !end.busy && end.committed && end.failure!!.contains("Не удалось сохранить ответ"))
        check(end.text=="Ответ в памяти" && end.thread.messages.last().role=="user")
    }
    println("$count generation checks passed")
}
