package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object NoRevealNetwork:ContentResolver(){
    override fun getType(uri:Uri):String?=error("fixture: no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("fixture: no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("fixture: no external reads")
}

fun main(){
    val base=Files.createTempDirectory("spark-reveal-runner").toFile()
    try{
        val context=Context(File(base,"local").apply{mkdirs()},File(base,"cache").apply{mkdirs()},NoRevealNetwork)
        val store=ChatStore(context)
        val ledger=GenerationLedger()
        val config=ApiConfig("https://reveal-fixture.invalid/v1","fixture-no-real-key")
        val settings=ChatSettings(baseUrl=config.baseUrl,model="reveal-mock",contextTokens=8192)
        val neighbor=store.newChat().copy(draft="Черновик соседнего чата.")
        store.saveChat(neighbor)
        var time=10_000L
        fun generation(chunks:List<String>,cancel:Boolean,observe:(GenerationSnapshot)->Unit):GenerationSnapshot{
            val chat=store.newChat().copy(draft="Напиши текст на русском.")
            store.saveChat(chat)
            val sent=ChatMessage("user",chat.draft)
            val request=GenerationRequest(chat,listOf(sent),chat.title,true,settings,config,null,null,"")
            val job=checkNotNull(ledger.begin(request))
            check(ledger.claim(job.id)===job)
            val writes=ArrayList<ChatThread>()
            var calls=0
            GenerationRunner.run(ledger,job,GenerationBackend(
                save={v -> writes+=v; store.saveChat(v) },
                readImage={error("no attachments")},committed={},
                stream={_,messages,call,delta->
                    calls++
                    check(messages.last().text==sent.text)
                    for(frame in chunks){
                        time+=100L
                        delta(frame)
                        val snapshot=checkNotNull(ledger.snapshot(chat.id))
                        check(snapshot.busy&&snapshot.committed&&snapshot.thread.draft.isEmpty())
                        check(store.getChat(chat.id)?.messages?.lastOrNull()?.role=="user")
                        observe(snapshot)
                    }
                    if(cancel){ledger.cancel(chat.id,job.id);call.check()}
                    ApiUsage(9,8,0)
                },elapsedMillis={time}
            ))
            val terminal=checkNotNull(ledger.snapshot(chat.id))
            check(!terminal.busy&&terminal.stopped==cancel&&terminal.committed&&calls==1)
            val persisted=checkNotNull(ChatStore(context).getChat(chat.id))
            check(persisted.messages.map{it.role}==listOf("user","assistant"))
            check(persisted.messages.first().id==sent.id&&persisted.messages.last().id==job.assistantId)
            check(persisted.messages.last().text==chunks.joinToString("").trim()&&persisted.draft.isEmpty())
            check(persisted.messages.last().answerPassport?.status==if(cancel)"stopped" else "completed")
            check(writes.size==3&&writes.all{it.id==chat.id}&&writes.first().draft==sent.text&&writes.drop(1).none{it.draft.isNotEmpty()})
            check(store.getChat(neighbor.id)?.draft==neighbor.draft)
            return terminal
        }

        val paced=SmoothReplyReveal { _,at->at }
        val chunks=listOf("Начало настоящего", " потока. ", "Продолжение.")
        var index=0
        generation(chunks,false){snap->
            val text=StreamPresentation.parse(snap.text).text
            check(text==chunks.take(++index).joinToString(""))
            check(paced.project(text,time,ReplyRevealSpeed.NORMAL)==text.length)
        }
        check(index==chunks.size)
        println("PASS 7 — actual GenerationRunner publishes 3 accepted body snapshots from controlled transport; UI shows each immediately, true answer/draft persisted separately")

        val one="Текст целиком приходит с выбранного API. ".repeat(90).trim()
        val oneShot=SmoothReplyReveal { _,at->at }
        val final=generation(listOf(one),false){snap->check(snap.text==one)}
        // Imagine no repaint at all between the current Send and its persisted
        // terminal frame. No UI pacing has run yet, but storage is already done.
        check(final.thread.messages.last().text==one)
        check(oneShot.project(final.text,time,ReplyRevealSpeed.SLOW)<final.text.length)
        check(final.thread.messages.last().text==one)
        check(oneShot.project(final.text,time+SmoothReplyReveal.MAX_DELAY_MS,ReplyRevealSpeed.SLOW)==one.length)
        val cancel=generation(listOf(one),true){snap->check(snap.text==one)}
        check(cancel.stopped&&cancel.thread.messages.last().text==one)
        check(oneShot.project(cancel.text,time,null)==one.length&&!oneShot.hasPending)
        println("PASS 8 — one bulk payload is committed before any visual reveal; stop exposes only real partial text, no neighboring draft change")
    }finally{base.deleteRecursively()}
}
