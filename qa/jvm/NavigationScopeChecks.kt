package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private object NoNavigationResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
private const val ENDPOINT="https://nav-qa.invalid/v1"
private fun request(c:ChatThread,opt:ChatSettings,effort:String)=GenerationRequest(c,c.messages+ChatMessage("user",c.draft),c.title,true,
    opt,ApiConfig(ENDPOINT,"synthetic-not-live"),effort,true,"")
private fun await(l:CountDownLatch)=check(l.await(10,TimeUnit.SECONDS)){"navigation fixture latch timeout"}

fun main(){
    val home=Files.createTempDirectory("spark-nav-scope-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoNavigationResolver)
    val store=ChatStore(ctx)
    val pool=Executors.newFixedThreadPool(2)
    val enterA=CountDownLatch(1);val enterB=CountDownLatch(1);val finishA=CountDownLatch(1);val finishB=CountDownLatch(1)
    try{
        val a=store.newChat().copy(title="Chat A",draft="Question A").also(store::saveChat)
        val b=store.newChat().copy(title="Chat B",draft="Question B").also(store::saveChat)
        val c=store.newChat().copy(title="Chat C",draft="Draft C").also(store::saveChat)
        val old=ChatSettings(baseUrl=ENDPOINT,model="old-model",reasoning="high",systemPrompt="OLD_INSTRUCTION",contextTokens=8192)
        val changed=old.copy(model="next-model",reasoning="low",systemPrompt="NEXT_INSTRUCTION",contextTokens=12288)
        store.saveSettings(old)
        val ledger=GenerationLedger()
        val ja=WorkExecutionLease.whileChatAllowed{ledger.begin(request(a,store.settings(),"high"))}!!
        fun worker(j:GenerationLedger.Job,expected:ChatSettings,effort:String,enter:CountDownLatch,finish:CountDownLatch)=pool.submit<Unit>{
            check(ledger.claim(j.id)===j)
            GenerationRunner.run(ledger,j,GenerationBackend(
                save=store::saveChat,readImage={error("no image")},committed={},
                stream={req,remote,call,delta->
                    check(req.settings.model==expected.model&&req.settings.contextTokens==expected.contextTokens&&req.effort==effort)
                    check(remote.any{it.text.contains(expected.systemPrompt)})
                    check(remote.last().text==j.request.thread.draft)
                    delta(j.request.thread.title+" PARTIAL")
                    enter.countDown();await(finish);call.check();delta("_DONE");null
                },elapsedMillis={System.nanoTime()/1_000_000L}
            ))
        }
        val fa=worker(ja,old,"high",enterA,finishA)
        await(enterA)
        // Work may start while Chat A runs, but cannot take Arena/editor's
        // exclusive lease. A second Chat remains bounded and independent.
        val lease=Any()
        check(WorkExecutionLease.tryAcquireWork(lease){true})
        check(!WorkExecutionLease.tryAcquireWork(Any()){true})
        check(WorkExecutionLease.whileFree{error("Arena must not overlap Work")}==null)
        // User navigates to another chat and changes options for the NEXT request.
        // Store write is local; run A still owns exactly old immutable request.
        store.saveSettings(changed)
        check(store.settings().model=="next-model"&&ja.request.settings.model=="old-model")
        val bRevision=ledger.revision(b.id)
        check(ledger.saveIfCurrent(b.id,bRevision){store.saveChat(store.getChat(b.id)!!.copy(draft="Question B revised"))})
        val actualB=store.getChat(b.id)!!
        val jb=WorkExecutionLease.whileChatAllowed{ledger.begin(request(actualB,store.settings(),"low"))}!!
        val fb=worker(jb,changed,"low",enterB,finishB)
        await(enterB)
        check(ledger.activeCount()==2&&ledger.snapshot(a.id)!!.thread.id==a.id&&ledger.snapshot(b.id)!!.thread.id==b.id)
        check(ledger.snapshot(a.id)!!.text=="Chat A PARTIAL"&&ledger.snapshot(b.id)!!.text=="Chat B PARTIAL")
        check(!ledger.saveIfCurrent(a.id,ledger.revision(a.id)){error("would overwrite active A")})
        check(!ledger.mutateIfIdle(listOf(b.id)){error("would mutate active B")})
        val cr=ledger.revision(c.id)
        check(ledger.saveIfCurrent(c.id,cr){store.saveChat(store.getChat(c.id)!!.copy(draft="User can draft in C"))})
        check(WorkExecutionLease.whileChatAllowed{ledger.begin(request(c,store.settings(),"low"))}==null)
        // Editor remains exclusive even while normal chat + Work coexist.
        check(!WorkExecutionLease.tryAcquireEditor(lease){ledger.activeCount()==0})
        finishA.countDown();fa.get(15,TimeUnit.SECONDS)
        check(!ledger.isBusy(a.id)&&ledger.isBusy(b.id)&&store.getChat(c.id)!!.draft=="User can draft in C")
        check(!WorkExecutionLease.tryAcquireWork(Any()){true})
        finishB.countDown();fb.get(15,TimeUnit.SECONDS)
        check(ledger.activeCount()==0&&store.settings().model=="next-model")
        check(store.getChat(a.id)!!.messages.single{it.role=="assistant"}.text=="Chat A PARTIAL_DONE")
        check(store.getChat(b.id)!!.messages.single{it.role=="assistant"}.text=="Chat B PARTIAL_DONE")
        check(store.getChat(a.id)!!.messages.last().answerPassport!!.requestedModel=="old-model")
        check(store.getChat(b.id)!!.messages.last().answerPassport!!.requestedModel=="next-model")
        check(store.getChat(c.id)!!.draft=="User can draft in C")
        check(!WorkExecutionLease.tryAcquireEditor(Any()){true})
        WorkExecutionLease.releaseWork(lease)
        check(WorkExecutionLease.tryAcquireEditor(lease){ledger.activeCount()==0});WorkExecutionLease.releaseEditor(lease)
        println("PASS: A/B frozen model/effort/context, C draft retained; Work coexists with two chats, same-chat and third-chat cap, Arena/editor exclusive")
    }finally{
        finishA.countDown();finishB.countDown();pool.shutdownNow();pool.awaitTermination(2,TimeUnit.SECONDS);home.deleteRecursively()
    }
}
