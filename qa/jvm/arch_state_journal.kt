package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object ArchNoResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no SAF")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no SAF")
    override fun openInputStream(uri:Uri):InputStream?=error("no SAF")
}
private const val ENDPOINT="https://fixture.invalid/v1"
private const val KEY="test-long-secret-do-not-persist"
private fun fixture(home:File)=ChatStore(Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},ArchNoResolver))
private fun sidecar(home:File,id:String)=File(home,"nb/lumen_local_v1/generation_partial_v1/$id.json")
private fun request(thread:ChatThread)=GenerationRequest(thread,listOf(ChatMessage("user",thread.draft)),"Fixture",true,
    ChatSettings(baseUrl=ENDPOINT,model="fixture"),ApiConfig(ENDPOINT,KEY),null,false,"",
    projectScope=thread.projectId,memoryEndpoint=ENDPOINT)
private fun storeRequest(store:ChatStore,projectId:String?=null,temporary:Boolean=false):Pair<GenerationRequest,ChatThread>{
    store.saveSettings(ChatSettings(baseUrl=ENDPOINT,model="fixture"))
    val chat=(if(temporary)store.newTemporaryChat()else store.newChat(projectId)).copy(draft="A benign detailed question")
    store.saveChat(chat)
    val req=request(chat)
    val committed=chat.copy(messages=req.messages,draft="")
    store.saveChat(committed)
    return req to committed
}
fun main(args:Array<String>){
    if(args.firstOrNull()=="heap"){
        val home=File(args[1]);val store=fixture(home)
        check(store.listChats(null).single().title=="Inbox fixture")
        println("PASS scoped history under constrained heap")
        return
    }
    if(args.firstOrNull()=="heap-prepare"){
        val home=File(args[1]);val store=fixture(home)
        val project=store.newProject("Large excluded project")
        val dir=File(home,"nb/lumen_local_v1/chats").apply{mkdirs()}
        val text="x".repeat(4*1024*1024)
        repeat(30){
            val id=newLocalId()
            val row=org.json.JSONObject().put("title","Large $it")
                .put("projectId",project.id).put("updatedAt",it)
                .put("messages",org.json.JSONArray().put(org.json.JSONObject()
                    .put("id",newLocalId()).put("role","user").put("text",text)))
            File(dir,"$id.json").writeText(row.toString())
        }
        store.saveChat(store.newChat().copy(title="Inbox fixture"))
        println("Prepared 30 excluded records, 120 MiB payload")
        return
    }
    val home=Files.createTempDirectory("spark-arch-journal").toFile()
    val store=fixture(home)
    try{
        val thread=ChatThread()
        val writes=mutableListOf<String>()
        val fake=object:GenerationPartialSink{
            override fun save(thread:ChatThread,text:String,createdAt:Long):Boolean{writes.add(text);return true}
            override fun clear():Boolean=true
        }
        val buffer=GenerationPartialBuffer(fake,KEY)
        buffer.offer(thread,"hello",0,100)
        buffer.offer(thread,"hello "+ "x".repeat(999),100,100)
        buffer.offer(thread,"hello "+ "x".repeat(1000),2_000,100)
        buffer.offer(thread,"hello "+ "x".repeat(1001),3_000,100)
        buffer.offer(thread,"hello "+ "x".repeat(1002),7_000,100)
        check(writes.size==3&&writes[0]=="hello"&&writes[2].length>writes[1].length)
        val huge="x".repeat(PartialGenerationJournal.MAX_CHARS-1)+"🧬"+KEY
        val safe=PartialGenerationJournal.visiblePrefix(huge,KEY)
        check(safe.length==PartialGenerationJournal.MAX_CHARS-1&&!safe.last().isHighSurrogate())
        val key="a".repeat(8_191)+"b"
        val repeated="a".repeat(PartialGenerationJournal.MAX_CHARS)
        val start=System.nanoTime()
        check(PartialGenerationJournal.visiblePrefix(repeated,key).length<=PartialGenerationJournal.MAX_CHARS)
        val elapsed=(System.nanoTime()-start)/1_000_000L
        check(!PartialGenerationJournal.visiblePrefix("prefix "+KEY+" suffix "+KEY.take(8),KEY).contains(KEY.take(8)))
        check(PartialGenerationJournal.visiblePrefix(repeated,key+"x").isEmpty())
        buffer.clear();buffer.offer(thread,"new round",7_100,100)
        check(writes.last()=="new round")
        buffer.offer(thread.copy(temporary=true),"private",20_000,100)
        check(writes.last()=="new round")
        println("PASS coalescing, Unicode bound and linear key redaction (${elapsed}ms repetitive input)")

        // Actual runner, captured journal before final publication.
        for(mode in listOf("complete","cancel","failFinal")){
            val chat=store.newChat().copy(draft="A benign detailed question").also(store::saveChat)
            store.saveSettings(ChatSettings(baseUrl=ENDPOINT,model="fixture"))
            val req=request(chat);val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));ledger.claim(job.id)
            var saves=0;var calls=0
            val sink=ChatGenerationCheckpoint(store,req,job.assistantId)
            val backend=GenerationBackend(
                save={value->saves++;if(mode=="failFinal"&&saves==3)throw java.io.IOException("fixture final failure");store.saveChat(value)},
                readImage={error("no SAF")},committed={},
                stream={_,_,call,delta->
                    calls++
                    delta("Actual received fragment 🧬")
                    check(sidecar(home,chat.id).isFile)
                    if(mode=="cancel"){ledger.cancel(job.id);call.check()}
                    null
                },elapsedMillis={1_000L},partialSink=sink)
            GenerationRunner.run(ledger,job,backend)
            check(calls==1)
            if(mode=="failFinal"){
                check(sidecar(home,chat.id).isFile&&store.getChat(chat.id)?.messages?.size==1)
                check(fixture(home).recoverPartialGeneration(chat.id))
                check(!fixture(home).recoverPartialGeneration(chat.id))
                val recovered=checkNotNull(store.getChat(chat.id)).messages.last()
                check(recovered.id==job.assistantId&&recovered.text=="Actual received fragment 🧬"&&recovered.answerPassport?.status=="interrupted")
                check(recovered.generatedChatArtifacts().isEmpty()&&recovered.alarmReceipt==null&&recovered.timerReceipt==null)
                val outbound=ContextBuilder.build(checkNotNull(store.getChat(chat.id)).messages,ChatSettings(model="fixture"))
                check(outbound.messages.any{it.text.contains("ended after an interruption")})
            }else{
                check(!sidecar(home,chat.id).exists())
                check(store.getChat(chat.id)?.messages?.last()?.id==job.assistantId)
                check(!store.recoverPartialGeneration(chat.id))
                if(mode=="cancel")check(store.getChat(chat.id)?.messages?.last()?.answerPassport?.status=="stopped")
            }
        }
        println("PASS actual runner completion / cancellation / final-write failure; exactly-once local recover; explicit incomplete context")

        for(blockClear in listOf(false,true)){
            val chat=store.newChat().copy(draft="Вычисли 2+2").also(store::saveChat)
            val req=GenerationRequest(chat,listOf(ChatMessage("user",chat.draft)),"Fixture",true,
                ChatSettings(baseUrl=ENDPOINT,model="fixture"),ApiConfig(ENDPOINT,KEY),null,false,"",
                modelDirectedTools=true,supportsNativeTools=true)
            val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));ledger.claim(job.id)
            val inner=ChatGenerationCheckpoint(store,req,job.assistantId)
            val sink=object:GenerationPartialSink{
                override fun save(thread:ChatThread,text:String,createdAt:Long)=inner.save(thread,text,createdAt)
                override fun clear()=if(blockClear)false else inner.clear()
            }
            var calls=0;var calculators=0
            GenerationRunner.run(ledger,job,GenerationBackend(
                save=store::saveChat,readImage={error("no SAF")},committed={},
                stream={_,_,_,_->error("native fixture only")},elapsedMillis={1_000L},
                calculatorAvailable={true},
                modelCalculate={_,_->
                    check(!sidecar(home,chat.id).exists()){"Old provisional journal survived tool dispatch"}
                    calculators++;CalculatorOutcome.Value("4","1","4",true)
                },
                nativeStream={_,_,_,_,_,_,tools,delta->
                    if(++calls==1){
                        delta("Tentative previous round")
                        check(sidecar(home,chat.id).isFile)
                        tools(listOf(NativeToolCall("fixture-calc","calculator","""{"expressions":["2+2"]}""")));null
                    }else{
                        delta("New provider round")
                        val record=org.json.JSONObject(sidecar(home,chat.id).readText())
                        check(record.getString("text")=="New provider round")
                        throw ApiException("controlled disconnect")
                    }
                },partialSink=sink))
            check(calculators==if(blockClear)0 else 1)
            check(calls==if(blockClear)1 else 2)
            if(blockClear)check(ledger.snapshot()?.failure?.contains("Действие инструмента не начато")==true)
        }
        println("PASS confirmed retirement before native action, failed retirement blocks action, next-round journal contains only new visible data")

        val (request,turn)=storeRequest(store)
        val owner=newLocalId()
        val sink=ChatGenerationCheckpoint(store,request,owner)
        check(sink.save(turn,"Safe "+KEY+" and "+KEY.take(10),1_000L))
        val journal=sidecar(home,turn.id)
        check(!journal.readText().contains(KEY.take(10))&&!journal.readText().contains(ENDPOINT))
        store.saveSettings(ChatSettings(baseUrl="https://other.invalid/v1"))
        check(!store.recoverPartialGeneration(turn.id)&&journal.isFile)
        store.saveSettings(ChatSettings(baseUrl=ENDPOINT))
        check(store.recoverPartialGeneration(turn.id))
        check(store.getChat(turn.id)?.messages?.last()?.text?.contains(KEY.take(10))==false)
        println("PASS endpoint mismatch fails closed and local API key never reaches journal/recovered chat")

        val (editReq,editTurn)=storeRequest(store)
        val editSink=ChatGenerationCheckpoint(store,editReq,newLocalId())
        check(editSink.save(editTurn,"Old fragment",1000))
        val edited=checkNotNull(store.getChat(editTurn.id)).copy(draft="newer draft")
        store.saveChat(edited)
        check(!editSink.save(editTurn,"wrong follow-up",1000))
        check(!store.recoverPartialGeneration(editTurn.id))
        check(store.getChat(editTurn.id)?.draft=="newer draft")
        // User explicitly deletes this exact chat, even if its sidecar is malformed.
        sidecar(home,editTurn.id).writeText("{ broken")
        store.deleteChat(editTurn.id)
        check(!sidecar(home,editTurn.id).exists()&&store.getChat(editTurn.id)==null)
        val (tempReq,tempTurn)=storeRequest(store,temporary=true)
        check(!ChatGenerationCheckpoint(store,tempReq,newLocalId()).save(tempTurn,"Private ephemeral",1_000L))
        check(!sidecar(home,tempTurn.id).exists())
        println("PASS stale draft guard; explicit deletion cleans malformed journal; temporary journal forbidden")

        val project=store.newProject("Private project")
        val (projReq,projTurn)=storeRequest(store,project.id)
        val projOwner=newLocalId()
        check(ChatGenerationCheckpoint(store,projReq,projOwner).save(projTurn,"Private fragment",1_000))
        check(store.moveChatToProject(projTurn.id,null)!=null&&!store.recoverPartialGeneration(projTurn.id))
        val (finalReq,finalTurn)=storeRequest(store)
        val finalOwner=newLocalId()
        check(ChatGenerationCheckpoint(store,finalReq,finalOwner).save(finalTurn,"prefix",1_000))
        // Completed assistant was actually saved; process dies before cleanup.
        store.saveChat(finalTurn.copy(messages=finalTurn.messages+ChatMessage("assistant","final",id=finalOwner)))
        check(!store.recoverPartialGeneration(finalTurn.id)&&!sidecar(home,finalTurn.id).exists())
        check(store.getChat(finalTurn.id)?.messages?.last()?.text=="final")
        println("PASS private project move cannot transfer partial, final-commit-before-cleanup is idempotent")
    }finally{home.deleteRecursively()}
}
