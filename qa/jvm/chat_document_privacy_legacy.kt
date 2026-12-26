package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import org.json.JSONObject

/** Reproduces old assertions using counters, without fake-backend assumptions
 * that every selected WEB toggle must call a public planner. */
private object LegacyResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=null
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
    override fun openInputStream(uri:Uri):InputStream?=null
}
private val one=WebSource("Fixture source","https://www.championat.com/news/a","Выдержка первого источника",1234)
private val mark=WebCitationEvidence.marker(one)
private const val currentData="PRIVATE_CURRENT_DOCUMENT_CANARY"
private const val unrelatedData="PRIVATE_UNRELATED_OLD_FILE_CANARY"
private fun file(name:String,data:String)=ChatAttachment(newLocalId(),name,"text/plain",data.length.toLong(),data)
private fun thread(history:List<ChatMessage>,text:String,attachments:List<ChatAttachment> = emptyList())=
    ChatThread(draft=text,draftAttachments=attachments,messages=history,title="Fixture")
private data class Probe(val snap:GenerationSnapshot,val plans:Int,val searches:Int,val rounds:Int,val writes:Int,val current:Boolean,val unrelated:Boolean,val rawTag:Boolean,val publicSources:Int)
private fun probe(ctx:Context,thread:ChatThread,mode:ResearchMode=ResearchMode.OFF,response:String="Локальный текст.",artifact:Boolean=true,modern:Boolean=true):Probe{
    val req=GenerationRequest(thread,thread.messages+ChatMessage("user",thread.draft,attachments=thread.draftAttachments),thread.title,true,
        ChatSettings(model="fixture",contextTokens=8192),ApiConfig("https://fixture.invalid/v1","fixture-not-a-key"),"high",true,"",
        researchMode=mode,modelDirectedTools=modern,supportsNativeTools=modern)
    val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    var plans=0;var searches=0;var rounds=0;var writes=0;var current=false;var unrelated=false;var rawTag=false
    fun final(wire:List<RequestMessage>,delta:(String)->Unit):ApiUsage?{
        rounds++;val text=wire.joinToString("\n"){it.text}
        current=current||currentData in text;unrelated=unrelated||unrelatedData in text
        delta(if(artifact)JSONObject().put("kind","file").put("name","facts.txt").put("content",response).toString() else response)
        return null
    }
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={},readImage={error("No image")},committed={},
        stream={_,wire,_,emit->final(wire,emit)},elapsedMillis={0L},
        planInfo={_,_,_,_,_,delta->plans++;delta("""{"queries":["клеточный цикл этапы"]}""");null},
        search={_,_,_->searches++;listOf(one)},
        streamInfo={_,wire,_,_,_,emit->final(wire,emit)},
        nativeStream={_,wire,_,_,_,_,_,emit->final(wire,emit)},
        createArtifact={draft->writes++;rawTag=rawTag||mark in draft.content;ChatArtifact.create(ctx,draft)},
        discardArtifact={a->ChatArtifact.discard(ctx,a)}
    ))
    val snap=checkNotNull(ledger.snapshot(thread.id))
    return Probe(snap,plans,searches,rounds,writes,current,unrelated,rawTag,snap.thread.messages.lastOrNull()?.webSources?.size?:0)
}
private fun printProbe(name:String,r:Probe){
    println("$name plans=${r.plans} searches=${r.searches} rounds=${r.rounds} writes=${r.writes} current_preview=${r.current} unrelated_preview=${r.unrelated} raw_source_tag=${r.rawTag} web_sources=${r.publicSources} failure=${r.snap.failure?:"none"}")
}
fun main(args:Array<String>){
    val temp=Files.createTempDirectory("spark-legacy-privacy").toFile()
    try{
        val ctx=Context(File(temp,"nb").apply{mkdirs()},File(temp,"cache").apply{mkdirs()},LegacyResolver)
        val current=ChatMessage("user","Сделай TXT из моего документа",attachments=listOf(file("notes.txt",currentData)))
        fun pending(mode:String)=listOf(current,ChatMessage("assistant","Уточни тему?",awaitingArtifactFormat="txt",
            answerPassport=AnswerPassport("fixture",researchMode=mode)))
        val oldPendingWeb=probe(ctx,thread(pending("web"),"Клеточный цикл"),response="Проверяемый факт $mark")
        printProbe("pending WEB",oldPendingWeb)
        val enforce="--assert-current" in args
        if(enforce)check(oldPendingWeb.plans==0&&oldPendingWeb.searches==0&&oldPendingWeb.rounds==0&&oldPendingWeb.writes==0&&
            !oldPendingWeb.rawTag&&!oldPendingWeb.current&&oldPendingWeb.snap.failure!=null)
        val oldPendingLocal=probe(ctx,thread(pending("off"),"Клеточный цикл"))
        printProbe("pending OFF",oldPendingLocal)
        if(enforce)check(oldPendingLocal.plans==0&&oldPendingLocal.searches==0&&oldPendingLocal.rounds==1&&oldPendingLocal.writes==1&&oldPendingLocal.current&&oldPendingLocal.snap.failure==null)
        val extra=listOf(ChatMessage("user","Другой файл",attachments=listOf(file("other.txt",unrelatedData))),ChatMessage("assistant","Отдельная задача"))
        val localTwo=probe(ctx,thread(extra+pending("off"),"Клеточный цикл"))
        printProbe("pending OFF plus unrelated older attachment",localTwo)
        val webTwo=probe(ctx,thread(extra+pending("web"),"Клеточный цикл"),response="Проверяемый факт $mark")
        printProbe("pending WEB plus unrelated older attachment",webTwo)
        if(enforce)check(webTwo.plans==0&&webTwo.searches==0&&webTwo.rounds==0&&webTwo.writes==0&&!webTwo.current&&!webTwo.unrelated&&!webTwo.rawTag)
        if(enforce){
            val deliberate=probe(ctx,thread(pending("web"),"Сделай TXT из файла о клеточном цикле"),response="Локальный результат.")
            printProbe("deliberate local after old WEB",deliberate)
            check(deliberate.plans==0&&deliberate.searches==0&&deliberate.rounds==1&&deliberate.writes==1&&deliberate.snap.failure==null)
            val numbered=probe(ctx,thread(pending("web"),"сделай 7 работу"),response="Локальная работа 7.",artifact=false)
            printProbe("numbered local after old WEB",numbered)
            check(numbered.plans==0&&numbered.searches==0&&numbered.rounds==1&&numbered.writes==0&&numbered.snap.failure==null)
        }
        for(mode in listOf(ResearchMode.WEB,ResearchMode.DEEP)){
            val local=probe(ctx,thread(emptyList(),"Исследуй клеточный цикл",listOf(file("current.txt",currentData))),mode,artifact=false,modern=false)
            printProbe("current doc + selected $mode",local)
            if(enforce)check(local.plans==0&&local.searches==0&&local.rounds==1&&local.publicSources==0&&local.snap.failure==null)
        }
        if(enforce)println("PASS private pending WEB fail-closed, deliberate local and numbered preserved, current file + selected WEB/DEEP stays local")
    }finally{temp.deleteRecursively()}
}
