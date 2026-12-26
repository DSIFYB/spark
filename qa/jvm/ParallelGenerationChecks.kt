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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.ConcurrentHashMap

private const val ENDPOINT="https://parallel-fixture.invalid/v1"
private const val DUMMY="qa-only-not-a-real-key"
private object NoParallelResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}

private fun request(c:ChatThread=ChatThread(draft="draft fixture"),instructions:String="",memory:String="") =
    GenerationRequest(c,c.messages+ChatMessage("user",c.draft,attachments=c.draftAttachments),c.title,true,
        ChatSettings(baseUrl=ENDPOINT,model="parallel-fixture",contextTokens=8192,systemPrompt="GLOBAL_QA"),
        ApiConfig(ENDPOINT,DUMMY),"high",true,memory,projectScope=c.projectId,
        projectInstructions=instructions,memoryEndpoint=if(c.projectId==null)null else ENDPOINT)
private fun await(l:CountDownLatch)=check(l.await(10,TimeUnit.SECONDS)){"fixture latch timeout"}
private fun finish(ledger:GenerationLedger,job:GenerationLedger.Job,text:String="done")=
    ledger.finish(job,job.request.thread,text,"",null,false,null,false)
private fun end(ledger:GenerationLedger,id:String)=checkNotNull(ledger.snapshot(id)).also{check(!it.busy)}

fun main(){
    var groups=0
    fun test(label:String, action:()->Unit){action();groups++;println("PASS: $label")}
    test("two independently owned chat slots; duplicate same chat and third denied; exact claim; per-chat epochs and unrelated idle saves"){
        val ledger=GenerationLedger()
        val a=request();val b=request();val c=request()
        val ar0=ledger.revision(a.thread.id);val br0=ledger.revision(b.thread.id);val cr0=ledger.revision(c.thread.id)
        val ja=checkNotNull(ledger.begin(a))
        check(ledger.revision(a.thread.id)!=ar0)
        check(ledger.revision(b.thread.id)==br0 && ledger.revision(c.thread.id)==cr0)
        check(ledger.begin(a)==null&&!ledger.canStart(a.thread.id)&&ledger.canStart(b.thread.id))
        val jb=checkNotNull(ledger.begin(b))
        check(ledger.activeCount()==2&&ledger.activeSnapshots().map{it.chatId}.toSet()==setOf(a.thread.id,b.thread.id))
        check(!ledger.canStart(c.thread.id)&&ledger.begin(c)==null)
        check(ledger.claim(ja.id)===ja&&ledger.claim(jb.id)===jb&&ledger.claim(ja.id)==null&&ledger.claim(jb.id)==null)
        check(ledger.snapshot(a.thread.id)!!.id==ja.id&&ledger.snapshot(b.thread.id)!!.id==jb.id)
        check(!ledger.saveIfCurrent(a.thread.id,ledger.revision(a.thread.id)){error("active chat write")})
        check(ledger.saveIfCurrent(c.thread.id,cr0){})
        val br=ledger.revision(b.thread.id)
        check(finish(ledger,ja))
        check(ledger.activeCount()==1&&ledger.isBusy(b.thread.id)&&ledger.revision(b.thread.id)==br)
        check(ledger.revision(c.thread.id)==cr0&&ledger.saveIfCurrent(c.thread.id,cr0){})
        check(!ledger.saveIfCurrent(a.thread.id,ar0){error("stale pre-job save")})
        check(ledger.saveIfCurrent(a.thread.id,ledger.revision(a.thread.id)){})
        check(ledger.canStart(c.thread.id)&&ledger.begin(c)!=null)
        check(ledger.snapshots().map{it.chatId}.toSet()==setOf(a.thread.id,b.thread.id,c.thread.id))
    }
    test("contention admits exactly two unique jobs; at-most-once claim with duplicated delivery"){
        val ledger=GenerationLedger(); val pool=Executors.newFixedThreadPool(12)
        val start=CountDownLatch(1)
        try{
            val a=request(); val b=request(); val c=request()
            val submissions=List(12){i->pool.submit<GenerationLedger.Job?>{await(start);ledger.begin(listOf(a,b,c)[i%3])}}
            start.countDown()
            val admitted=submissions.mapNotNull{it.get(12,TimeUnit.SECONDS)}
            check(admitted.size==2&&admitted.map{it.request.thread.id}.distinct().size==2)
            val deliveries=(admitted+admitted+admitted).map{j->pool.submit<GenerationLedger.Job?>{ledger.claim(j.id)}}
            check(deliveries.mapNotNull{it.get(12,TimeUnit.SECONDS)}.map{it.id}.sorted()==admitted.map{it.id}.sorted())
            check(ledger.activeCount()==2)
        }finally{start.countDown();pool.shutdownNow()}
    }
    test("targeted stop, timeout and launch failure isolated; stale notification/publish/finish cannot affect replacement"){
        val ledger=GenerationLedger();val a=request();val b=request();val ja=ledger.begin(a)!!;val jb=ledger.begin(b)!!
        ledger.claim(ja.id);ledger.claim(jb.id)
        ledger.cancel(a.thread.id,jb.id);ledger.cancel(ja.id+99_000L)
        check(!ja.call.isCanceled&&!jb.call.isCanceled)
        ledger.cancel(a.thread.id,ja.id);check(ja.call.isCanceled&&!jb.call.isCanceled)
        check(finish(ledger,ja,"A partial"))
        val replacement=ledger.begin(a)!!
        check(ledger.claim(replacement.id)===replacement)
        ledger.cancel(ja.id);ledger.cancel(a.thread.id,ja.id);ledger.timeout(ja.id)
        ledger.publish(ja,ja.request.thread,"stale A","",true)
        check(!finish(ledger,ja,"stale terminal")&&!replacement.call.isCanceled&&!replacement.timedOut)
        check(ledger.snapshot(a.thread.id)!!.id==replacement.id&&ledger.snapshot(a.thread.id)!!.text!="stale A")
        ledger.timeout(jb.id);check(jb.call.isCanceled&&jb.timedOut&&!replacement.call.isCanceled)
        check(ledger.launchFailed(jb,"failed B"))
        check(ledger.activeCount()==1&&ledger.snapshot(b.thread.id)!!.failure=="failed B")
        check(ledger.isBusy(a.thread.id)&&!ledger.launchFailed(jb,"stale failure"))
        check(ledger.launchFailed(replacement,"failed A")&&ledger.activeCount()==0)
    }
    test("reservation watchdog releases only an unclaimed job; exact claim/expiry race has one winner and no replay"){
        val ledger=GenerationLedger(); val a=request();val b=request()
        val ja=ledger.begin(a)!!;val jb=ledger.begin(b)!!
        check(ledger.claim(ja.id)===ja)
        check(!ledger.expireUnclaimed(ja.id)&&!ja.call.isCanceled)
        check(ledger.expireUnclaimed(jb.id)&&ledger.claim(jb.id)==null)
        val terminal=end(ledger,b.thread.id)
        check(!terminal.committed&&terminal.failure!=null&&terminal.thread.draft==b.thread.draft)
        check(ledger.activeCount()==1&&ledger.isBusy(a.thread.id)&&ledger.canStart(b.thread.id))
        val retry=ledger.begin(b)!!
        check(!ledger.expireUnclaimed(jb.id)&&ledger.claim(retry.id)===retry)
        check(finish(ledger,ja)&&finish(ledger,retry))
        val pool=Executors.newFixedThreadPool(2)
        try{
            repeat(50){
                val j=ledger.begin(request())!!;val go=CountDownLatch(1)
                val claim=pool.submit<GenerationLedger.Job?>{await(go);ledger.claim(j.id)}
                val expire=pool.submit<Boolean>{await(go);ledger.expireUnclaimed(j.id)}
                go.countDown()
                val claimed=claim.get(5,TimeUnit.SECONDS)
                val expired=expire.get(5,TimeUnit.SECONDS)
                check((claimed!=null)!=expired)
                if(claimed!=null)check(finish(ledger,claimed))
                check(ledger.activeCount()==0&&ledger.claim(j.id)==null)
            }
        }finally{pool.shutdownNow()}
    }
    test("checked idle mutations permit unrelated actions, reject any active target and invalidate queued write on deletion"){
        val ledger=GenerationLedger();val a=request();val b=request();val c=request();val d=request()
        val ra=ledger.revision(a.thread.id);val rc=ledger.revision(c.thread.id);val rd=ledger.revision(d.thread.id)
        val ja=ledger.begin(a)!!;val jb=ledger.begin(b)!!
        check(!ledger.mutateIfIdle(listOf(a.thread.id,c.thread.id)){error("active project mutation")})
        check(!ledger.mutateIfCurrent(mapOf(a.thread.id to ra,c.thread.id to rc)){error("stale active project mutation")})
        var changed=0
        check(ledger.mutateIfIdle(listOf(c.thread.id)){changed++})
        check(ledger.mutateIfCurrent(mapOf(d.thread.id to rd)){changed++})
        check(changed==2)
        // Forget is invoked after a successful guarded delete. A previously queued save must not restore it.
        val beforeDelete=ledger.revision(c.thread.id)
        ledger.forgetChat(c.thread.id)
        check(!ledger.saveIfCurrent(c.thread.id,beforeDelete){error("deleted chat recreated")})
        check(ledger.snapshot(c.thread.id)==null&&ledger.activeCount()==2)
        check(finish(ledger,ja)&&finish(ledger,jb))
    }
    test("store CAS callback rejects stale move/delete before any write, preserves other chat and forbids resurrection"){
        val home=Files.createTempDirectory("spark-parallel-cas-").toFile()
        try{
            val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoParallelResolver)
            val s=ChatStore(ctx)
            val a=s.newChat().copy(draft="A draft",messages=listOf(ChatMessage("user","A")))
            val b=s.newChat().copy(draft="B draft")
            s.saveChat(a);s.saveChat(b)
            val project=s.newProject("Moved")
            val staleA=a.copy(messages=a.messages+ChatMessage("assistant","must not persist"))
            s.moveChatToProject(a.id,project.id)
            check(runCatching{s.saveChatChecked(staleA){actual->check(actual?.projectId==a.projectId)}}.isFailure)
            check(s.getChat(a.id)!!.projectId==project.id&&s.getChat(a.id)!!.messages==a.messages)
            s.deleteChat(a.id)
            check(runCatching{s.saveChatChecked(staleA){actual->check(actual!=null)}}.isFailure)
            check(s.getChat(a.id)==null&&s.getChat(b.id)!!.draft=="B draft")
        }finally{home.deleteRecursively()}
    }
    test("actual simultaneous GenerationRunner streams + ChatStore: two isolated projects, unrelated delete/draft, third blocked, target stop and independent terminal persistence"){
        val home=Files.createTempDirectory("spark-parallel-real-runner-").toFile()
        val pool=Executors.newFixedThreadPool(2)
        val entered=CountDownLatch(2);val proceedA=CountDownLatch(1);val proceedB=CountDownLatch(1)
        try{
            val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoParallelResolver)
            val store=ChatStore(ctx);store.saveSettings(ChatSettings(baseUrl=ENDPOINT,model="parallel-fixture"))
            val pa=store.newProject("A project",instructions="ALPHA_RULE")
            val pb=store.newProject("B project",instructions="BETA_RULE")
            store.saveMemoryFor(ENDPOINT,"ALPHA_MEMORY",pa.id);store.saveMemoryFor(ENDPOINT,"BETA_MEMORY",pb.id)
            fun make(projectId:String?,label:String)=store.newChat(projectId).copy(
                title="Chat $label",draft="${label}_REQUEST",messages=listOf(ChatMessage("user","${label}_HISTORY")),
                draftAttachments=listOf(ChatAttachment(newLocalId(),"${label}.txt","text/plain",8,text="${label}_FILE"))
            ).let{v->v.copy(pinnedMessageIds=listOf(v.messages.first().id)).also(store::saveChat)}
            val a=make(pa.id,"ALPHA");val b=make(pb.id,"BETA");val c=make(null,"THIRD");val old=make(null,"OLD")
            val ra=request(a,pa.instructions,store.memory(pa.id)); val rb=request(b,pb.instructions,store.memory(pb.id));val rc=request(c)
            val ledger=GenerationLedger();val ja=ledger.begin(ra)!!;val jb=ledger.begin(rb)!!
            val callCount=ConcurrentHashMap<String,AtomicInteger>();val writes=ConcurrentHashMap<String,AtomicInteger>()
            fun task(j:GenerationLedger.Job,own:String,other:String,release:CountDownLatch)=pool.submit<Unit>{
                check(ledger.claim(j.id)===j);check(ledger.claim(j.id)==null)
                val before=j.request.thread;val localStore=ChatStore(ctx)
                // Test actual ChatStore and production runner through injectable backend.
                // This fixture mimics compare-and-save but is not the Android Service closure itself.
                var expected=checkNotNull(localStore.getChat(before.id))
                GenerationRunner.run(ledger,j,GenerationBackend(
                    save={v->
                        check(v.id==before.id&&v.projectId==before.projectId)
                        localStore.saveChatChecked(v){current->
                            check(current!=null&&current.id==expected.id&&current.projectId==expected.projectId&&current.messages==expected.messages)
                        }
                        expected=checkNotNull(localStore.getChat(v.id))
                        writes.computeIfAbsent(v.id){AtomicInteger()}.incrementAndGet()
                    },
                    readImage={error("no image")},committed={},
                    stream={_,remote,call,delta->
                        callCount.computeIfAbsent(before.id){AtomicInteger()}.incrementAndGet()
                        val wire=remote.joinToString("\n"){it.text}
                        check(listOf("${own}_RULE","${own}_MEMORY","${own}_HISTORY","${own}_REQUEST","${own}_FILE").all{it in wire})
                        check(listOf(other,"THIRD","OLD",DUMMY).none{it in wire})
                        check(localStore.getChat(before.id)!!.messages.last().role=="user")
                        check(localStore.getChat(before.id)!!.draft.isEmpty())
                        delta("${own}_PARTIAL")
                        entered.countDown()
                        await(release);call.check()
                        delta("_DONE");ApiUsage(if(own=="ALPHA")10 else 20,4,0)
                    },elapsedMillis={System.nanoTime()/1_000_000L}
                ))
            }
            val fa=task(ja,"ALPHA","BETA",proceedA);val fb=task(jb,"BETA","ALPHA",proceedB)
            await(entered) // This proves real overlap: neither worker can finish before both enter.
            check(ledger.activeCount()==2&&ledger.snapshot(a.id)!!.text=="ALPHA_PARTIAL"&&ledger.snapshot(b.id)!!.text=="BETA_PARTIAL")
            check(ledger.snapshot(a.id)!!.committed&&ledger.snapshot(b.id)!!.committed)
            check(ledger.begin(rc)==null&&store.getChat(c.id)!!.draft=="THIRD_REQUEST")
            val cRev=ledger.revision(c.id)
            check(ledger.saveIfCurrent(c.id,cRev){store.saveChat(store.getChat(c.id)!!.copy(draft="THIRD_NEW_DRAFT"))})
            check(ledger.mutateIfIdle(listOf(old.id)){store.deleteChat(old.id)})
            ledger.forgetChat(old.id)
            check(store.getChat(old.id)==null&&store.getChat(c.id)!!.draft=="THIRD_NEW_DRAFT")
            check(!ledger.mutateIfIdle(listOf(a.id)){error("active delete permitted")})
            val freshProcess=GenerationLedger()
            check(freshProcess.claim(ja.id)==null&&freshProcess.claim(jb.id)==null&&freshProcess.activeCount()==0)
            val reopened=ChatStore(ctx)
            check(reopened.getChat(a.id)!!.messages.last().text=="ALPHA_REQUEST"&&reopened.getChat(b.id)!!.messages.last().text=="BETA_REQUEST")
            check(reopened.getChat(a.id)!!.messages.none{it.role=="assistant"}&&reopened.getChat(b.id)!!.messages.none{it.role=="assistant"})
            check(callCount.values.sumOf{it.get()}==2)
            ledger.cancel(a.id,ja.id);proceedA.countDown();fa.get(15,TimeUnit.SECONDS)
            val ae=end(ledger,a.id)
            check(ae.stopped&&ae.failure==null&&ae.committed&&ae.thread.messages.last().text=="ALPHA_PARTIAL")
            check(ledger.activeCount()==1&&ledger.canStart(c.id)&&ledger.isBusy(b.id)&&!jb.call.isCanceled)
            proceedB.countDown();fb.get(15,TimeUnit.SECONDS)
            val be=end(ledger,b.id)
            check(!be.stopped&&be.failure==null&&be.committed&&be.thread.messages.last().text=="BETA_PARTIAL_DONE")
            check(ledger.activeCount()==0&&callCount.values.sumOf{it.get()}==2&&writes.values.all{it.get()==3})
            val after=ChatStore(ctx)
            val aa=checkNotNull(after.getChat(a.id));val bb=checkNotNull(after.getChat(b.id))
            check(aa.messages.single{it.role=="assistant"}.id==ja.assistantId&&bb.messages.single{it.role=="assistant"}.id==jb.assistantId)
            check(aa.messages.last().answerPassport!!.status=="stopped"&&bb.messages.last().answerPassport!!.status=="completed")
            check(bb.messages.last().answerPassport!!.inputTokens==20&&aa.projectId==pa.id&&bb.projectId==pb.id)
            check(aa.pinnedMessageIds==a.pinnedMessageIds&&bb.pinnedMessageIds==b.pinnedMessageIds)
            check(after.getChat(c.id)!!.draft=="THIRD_NEW_DRAFT"&&after.getChat(old.id)==null)
            check(after.memory(pa.id)=="ALPHA_MEMORY"&&after.memory(pb.id)=="BETA_MEMORY")
        }finally{proceedA.countDown();proceedB.countDown();pool.shutdownNow();pool.awaitTermination(2,TimeUnit.SECONDS);home.deleteRecursively()}
    }
    println("$groups parallel generation scenario groups passed (production ledger/runner/store, mocked transport, JVM Android shims; no device/FGS execution)")
}
