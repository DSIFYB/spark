package dev.lumen.chat

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/** Tests production generation coordinator state/runner with no Android or external API. */
fun main() {
    val key = "dummy-background-fixture-key"
    val model = "background-fixture"
    fun request(text:String="fixture prompt", budget:Int=8192, supportsImages:Boolean?=null, attachments:List<ChatAttachment> = emptyList()):GenerationRequest {
        val prev = ChatMessage("user","first user")
        val historical = ChatMessage("assistant","first response")
        val user = ChatMessage("user",text,attachments=attachments)
        val thread = ChatThread(title="fixture chat", messages=listOf(prev,historical),draft=text,draftAttachments=attachments)
        val settings = ChatSettings(model=model,contextTokens=budget)
        return GenerationRequest(thread,thread.messages+user,"fixture chat",true,settings,ApiConfig("https://fixture.invalid/v1",key),null,supportsImages,"")
    }
    class Fixture(val req:GenerationRequest) {
        val ledger=GenerationLedger()
        var durable:ChatThread?=null
        val writes=mutableListOf<ChatThread>()
        val calls=AtomicInteger()
        val job=checkNotNull(ledger.begin(req))
        var elapsed=0L
        var now=1_000L
        init { check(ledger.claim(job.id)===job);check(ledger.claim(job.id)==null) }
        fun run(failWriteAt:Int?=null,stream:(GenerationRequest,List<RequestMessage>,ApiCall,(String)->Unit)->ApiUsage?){
            var saveCount=0
            GenerationRunner.run(ledger,job,GenerationBackend(
                save={ c -> saveCount++; if(saveCount==failWriteAt) throw java.io.IOException("synthetic disk error") else {durable=c;writes+=c} },
                readImage={ error("Unexpected image read") },
                committed={}, stream={r,remote,call,delta-> calls.incrementAndGet();stream(r,remote,call,delta) },
                elapsedMillis={elapsed.also{elapsed+=2_500}}, nowMillis={now++}
            ))
        }
        fun terminal():GenerationSnapshot=checkNotNull(ledger.snapshot()).also{ check(!it.busy); check(!ledger.running(job.id)) }
        fun assistants():List<ChatMessage> = checkNotNull(durable).messages.drop(req.thread.messages.size+1).filter{it.role=="assistant"}
    }
    var groups=0
    fun pass(s:String){groups++;println("PASS: $s")}

    val normal=Fixture(request())
    check(normal.ledger.begin(normal.req)==null)
    check(!normal.ledger.saveIfCurrent(0L){error("stale UI save during generation")})
    normal.run { r,remote,_,delta ->
        check(r.config.apiKey==key)
        check(!r.toString().contains(key));check(!r.toString().contains(r.messages.last().text))
        check(remote.last().text==r.messages.last().text)
        check(normal.durable!!.messages.last().role=="user")
        check(normal.durable!!.draft.isEmpty())
        delta("Привет ");check(normal.ledger.snapshot()!!.busy)
        check(normal.ledger.snapshot()!!.text=="Привет ")
        check(normal.ledger.snapshot()!!.thread.messages.last().role=="user") // no stream duplicate
        delta("你好 🌙")
        ApiUsage(20,8,7)
    }
    val final=normal.terminal()
    check(final.committed&&!final.stopped&&final.failure==null&&final.usage?.cachedTokens==7)
    check(normal.assistants().single().text=="Привет 你好 🌙")
    check(normal.assistants().single().id==normal.job.assistantId)
    check(final.thread==normal.durable)
    check(normal.calls.get()==1)
    check(!normal.ledger.saveIfCurrent(1L){error("stale UI save after generation")})
    check(normal.ledger.saveIfCurrent(final.revision){})
    check(!normal.ledger.finish(normal.job,normal.req.thread,"duplicate", "",null,false,null,true))
    pass("single-chat job owner, user turn committed before API; UTF-8 deltas persist once without Activity; stale UI write rejected, immutable terminal")

    val cancelBefore=Fixture(request())
    cancelBefore.ledger.cancel(cancelBefore.job.id)
    cancelBefore.run { _,_,_,_-> error("canceled job called API") }
    check(cancelBefore.terminal().stopped&&!cancelBefore.terminal().committed)
    check(cancelBefore.durable==cancelBefore.req.thread)
    check(cancelBefore.calls.get()==0)
    pass("cancel before preparation preserves exact draft, no paid API")

    val cancelStream=Fixture(request())
    cancelStream.run { _,_,call,delta ->
        delta("first partial")
        cancelStream.ledger.cancel(cancelStream.job.id)
        call.check()
        error("cancellation ignored")
    }
    check(cancelStream.terminal().stopped&&cancelStream.terminal().committed)
    check(cancelStream.assistants().single().text=="first partial")
    check(cancelStream.assistants().single().id==cancelStream.job.assistantId)
    pass("cancel while streaming retains one partial assistant, no duplicate Activity completion")

    val networkError=Fixture(request())
    networkError.run { _,_,_,delta -> delta("before error");throw ApiException("fixture",429) }
    check(networkError.terminal().failure?.contains("лимит")==true)
    check(networkError.assistants().single().text=="before error")
    val empty=Fixture(request())
    empty.run { _,_,_,_->null }
    check(empty.terminal().failure?.contains("пустой")==true&&empty.assistants().isEmpty())
    pass("provider failure partial and empty reply saved truthfully")

    val commitError=Fixture(request())
    commitError.run(failWriteAt=2){_,_,_,_->error("commit failure reached provider")}
    check(!commitError.terminal().committed&&commitError.terminal().failure?.contains("не отправлен",ignoreCase=true)==true)
    check(commitError.durable==commitError.req.thread&&commitError.calls.get()==0)
    pass("initial user commit failure never sends billable API, draft remains")

    val longContext=Fixture(request(text="длинный".repeat(3_000),budget=1024))
    longContext.run { _,_,_,_->error("oversized truncated prompt reached provider") }
    check(longContext.terminal().failure?.contains("не помещаются")==true)
    check(!longContext.terminal().committed&&longContext.calls.get()==0&&longContext.durable==longContext.req.thread)
    val image=ChatAttachment("fixture","image.png","image/png",68L,imagePath="fixture-private-file")
    val unsupported=Fixture(request(attachments=listOf(image),supportsImages=false))
    unsupported.run { _,_,_,_->error("unsupported image reached provider") }
    check(unsupported.terminal().failure?.contains("изображения")==true&&unsupported.calls.get()==0)
    pass("oversized latest request and unsupported vision stop before network")

    val race=GenerationLedger(); val pool=Executors.newFixedThreadPool(2)
    val entered=CountDownLatch(1);val release=CountDownLatch(1)
    try {
        val queued=pool.submit<Boolean>{race.saveIfCurrent(0){entered.countDown();check(release.await(3,TimeUnit.SECONDS))}}
        check(entered.await(2,TimeUnit.SECONDS))
        val begin=pool.submit<GenerationLedger.Job?>{race.begin(request())}
        try{begin.get(100,TimeUnit.MILLISECONDS);error("begin should wait for in-progress protected write")}catch(_:TimeoutException){}
        release.countDown();check(queued.get(2,TimeUnit.SECONDS))
        val running=checkNotNull(begin.get(2,TimeUnit.SECONDS))
        check(!race.saveIfCurrent(0){error("stale after transfer")})
        check(race.claim(running.id)===running)
        check(race.launchFailed(running,"fixture startForeground denied"))
        check(!race.running(running.id)&&!race.snapshot()!!.busy)
        check(race.saveIfCurrent(race.revision()){})
        check(race.begin(request())!=null)
    }finally{ release.countDown();pool.shutdownNow() }
    pass("synchronized ownership transfer closes check-then-stale-write race; rejected launch releases owner")

    val checkpoint=Fixture(request())
    var checkpointed=false
    checkpoint.run { _,_,_,delta ->
        delta("durability sample")
        // Observe what would survive process death BEFORE finishing the worker.
        checkpointed=checkpoint.assistants().singleOrNull()?.text=="durability sample"
        delta(" finished")
        null
    }
    check(checkpoint.assistants().single().text=="durability sample finished")
    if(checkpointed) pass("partial checkpoint already durable before completion and final uses same assistant id")
    else println("LIMITATION: no durable intermediate stream checkpoint; process death retains submitted user turn, not streamed text")
    println("$groups independent generation lifecycle scenario groups passed (pure runner; not actual Android Service lifecycle).")
}
