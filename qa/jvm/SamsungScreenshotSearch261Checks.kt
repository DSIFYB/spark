package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files

/** Reproduces the user's actual screenshot question using controlled source
 * receipts (public fact independently verified). No external model or search
 * provider is contacted by this fixture. Tests the production code, not accuracy
 * of an arbitrary model. */
fun main(){
    val temp=Files.createTempDirectory("spark-samsung-search").toFile()
    try{
        val ctx=Context(File(temp,"data").apply{mkdirs()},File(temp,"cache").apply{mkdirs()},object:ContentResolver(){
            override fun getType(uri:Uri):String?=null
            override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
            override fun openInputStream(uri:Uri):InputStream?=null
        })
        val store=ChatStore(ctx)
        val question="найти кто выиграл на инте в 2026 а доте"
        val previous=listOf(ChatMessage("user","Личные заметки для этой беседы"),ChatMessage("assistant","Понял"))
        val thread=ChatThread(draft=question,messages=previous)
        val user=ChatMessage("user",question)
        val req=GenerationRequest(thread,previous+user,thread.title,true,
            ChatSettings(model="fixture",contextTokens=8192),ApiConfig("https://fixture.invalid/v1","fixture-not-a-key"),
            "high",true,"",researchMode=ResearchMode.WEB,modelDirectedTools=true)
        val source1=WebSource("The International 2026 Grand Champions",
            "https://www.dota2.com/newsentry/680759856779493378",
            "Valve confirms Team Spirit as TI 2026 champion against Team Vision in Shanghai.",1800000000000L)
        val source2=WebSource("The International 2026: grand final bracket",
            "https://liquipedia.net/dota2/The_International/2026",
            "August 23 grand final: TEAM VISION 2:3 Team Spirit.",1800000000000L)
        val query="The International 2026 Dota 2 победитель"
        val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        var plans=0;var modelCalls=0;var searchCalls=0
        val raw="Team Spirit выиграла The International 2026. Счёт финала 3:2 против Team Vision. "+WebCitationEvidence.marker(source1)+" "+WebCitationEvidence.marker(source2)
        GenerationRunner.run(ledger,job,GenerationBackend(
            save=store::saveChat,readImage={error("No image expected")},committed={},
            stream={_,_,_,_->error("Unexpected legacy model call")},elapsedMillis={0L},
            planInfo={_,wire,_,_,_,delta->
                plans++
                check(wire.size==2&&wire.last().text==question)
                check(wire.none{it.text.contains("Личные заметки")})
                delta("{\"queries\":[\"$query\"]}");null
            },
            search={q,_,_->searchCalls++;check(q==query&&q!=question);listOf(source1,source2)},
            streamInfo={_,wire,_,_,_,delta->
                modelCalls++
                val text=wire.joinToString("\n"){it.text}
                check(WebCitationEvidence.marker(source1) in text&&WebCitationEvidence.marker(source2) in text)
                delta(raw);null
            }
        ))
        val snap=checkNotNull(ledger.snapshot(thread.id))
        check(snap.failure==null&&plans==1&&searchCalls==1&&modelCalls==1){"Failure ${snap.failure}; $plans/$searchCalls/$modelCalls"}
        val answer=checkNotNull(store.getChat(thread.id)).messages.last()
        check(answer.role=="assistant"&&answer.boundWebEvidence)
        check(answer.webSources.map{it.url}==listOf(source1.url,source2.url))
        val sources=WebCitationEvidence.bindings(answer.webSources)
        val labels=sources.mapValues{WebCitationEvidence.label(it.value,sources)}
        val projected=CitationPresentation.markdown(answer.text,labels,false)
        check(projected.links.size==2)
        check(projected.links.map{sources.getValue(it.id).url}==listOf(source1.url,source2.url))
        check(projected.links.all{projected.text.substring(it.start,it.end).length<=30})
        check("Grand Champions" !in projected.text&&"[[src:" !in projected.text)
        println("PASS actual Samsung question via one model-created WEB plan, one public search and one final answer; two exact real-source identities, compact labels and durable history.")
    }finally{temp.deleteRecursively()}
}
