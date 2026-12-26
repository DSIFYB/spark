package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private val a=WebSource("First evidence","https://one.example.org/facts","Alpha source",100)
private val b=WebSource("Second evidence","https://two.example.org/facts","Beta source",100)
private val unknown="[[src:ffffffffffffffff]]"
private fun labels(sources:List<WebSource>):Map<String,String> = WebCitationEvidence.bindings(sources).let{m->
    m.mapValues{WebCitationEvidence.label(it.value,m)}
}
private fun evidenceRows(text:String)=JSONArray(text.lineSequence().first{it.startsWith("[{\"title\":")||it.startsWith("[{")})

private fun explicitRoundAndStorage(){
    val temp=Files.createTempDirectory("spark-citation").toFile()
    try {
        val ctx=Context(temp,temp,object:ContentResolver(){
            override fun getType(uri:Uri):String?=null
            override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
            override fun openInputStream(uri:Uri):InputStream?=null
        })
        val store=ChatStore(ctx)
        val question="Исследуй клеточный цикл"
        val thread=ChatThread(title="Проверка",draft=question)
        val request=GenerationRequest(thread,listOf(ChatMessage("user",question)),"Проверка",true,
            ChatSettings(model="fixture",contextTokens=8192),ApiConfig("https://fixture.invalid/v1","fixture-not-a-key"),
            "high",false,"",researchMode=ResearchMode.WEB)
        val aMark=WebCitationEvidence.marker(a)
        val bMark=WebCitationEvidence.marker(b)
        val literal="[1], индекс [2], (\\(A[1] $bMark\\)), код `$bMark`, [цитата $bMark](https://one.example.org/info)."
        val protected="    $bMark\n\n| A | B |\n| --- | --- |\n| $bMark | C |\n\n"
        val prose="Факт $aMark. Второй факт $bMark. Неверный $unknown. $literal."
        val pending=" Незаконченный ${aMark.take(13)}"
        val ledger=GenerationLedger()
        val job=ledger.begin(request)!!;check(ledger.claim(job.id)===job)
        var calls=0
        GenerationRunner.run(ledger,job,GenerationBackend(
            save=store::saveChat,readImage={error("unexpected image")},committed={},
            stream={_,messages,_,delta->
                calls++
                val rows=evidenceRows(messages.last().text)
                check(rows.length()==2)
                listOf(a,b).forEachIndexed{i,source->
                    val row=rows.getJSONObject(i)
                    check(row.getString("url")==source.url&&row.getString("citation")==WebCitationEvidence.marker(source)&&!row.has("source"))
                }
                delta(protected+prose+pending)
                val snap=ledger.snapshot()!!
                check(snap.webCitations.values.map{it.url}==listOf(a.url,b.url))
                val stream=StreamPresentation.parse(snap.text,citationLabels=labels(snap.webCitations.values.toList()),
                    tableProjection=MarkdownTables::preview)
                check("‹two.example.org›" in stream.text&&"‹источник недоступен›" in stream.text&&"[[src:${aMark.substring(6,13)}" !in stream.text)
                throw ApiException("fixture disconnect")
            },
            elapsedMillis={0L},nowMillis={5678L},
            search={q,_,_->check(q=="клеточный цикл этапы");listOf(
                a.copy(url="http://bad.example.org/result"),a,a.copy(url=a.url+"?utm_source=dupe"),b
            )},
            planInfo={_,_,_,_,_,delta->delta("""{"queries":["клеточный цикл этапы"]}""");null}
        ))
        val final=ledger.snapshot()!!
        check(calls==1&&final.failure!=null)
        val saved=store.listChats().single().messages.last()
        check(saved.boundWebEvidence&&saved.webSources.map{it.url}==listOf(a.url,b.url))
        check(saved.text==protected+prose+pending)
        val exact=CitationPresentation.markdown(saved.text,labels(saved.webSources),false)
        check(exact.used==setOf(WebCitationEvidence.id(a),WebCitationEvidence.id(b)))
        check(protected in exact.text&&literal in exact.text&&"‹one.example.org›" in exact.text&&"‹two.example.org›" in exact.text&&"‹источник недоступен›" in exact.text)
        val file=File(temp,"lumen_local_v1/chats/${thread.id}.json")
        val stored=JSONObject(file.readText())
        val entry=stored.getJSONArray("messages").getJSONObject(stored.getJSONArray("messages").length()-1)
        val rows=entry.getJSONArray("webSources")
        entry.put("webSources",JSONArray().put(rows.getJSONObject(0).put("url","http://invalid.example.org")).put(rows.getJSONObject(1)))
        file.writeText(stored.toString())
        val reopened=ChatStore(ctx).listChats().single().messages.last()
        check(reopened.boundWebEvidence&&reopened.webSources.single().url==b.url)
        val visible=CitationPresentation.markdown(reopened.text,labels(reopened.webSources),false)
        check(visible.used==setOf(WebCitationEvidence.id(b)))
        check("Факт ‹источник недоступен›. Второй факт ‹two.example.org›." in visible.text)
        val extra=(1..30).map{i->WebSource("Reference $i","https://bulk.example.org/r$i/"+"q".repeat(220),
            "Обширный фрагмент источника ".repeat(120),100)}
        val budget=WebEvidence.prepare(listOf(ChatMessage("user",question)),request.settings.copy(contextTokens=1024),
            "",listOf(a,b)+extra,allowWidgets=false)
        check(budget.sources.size in 2 until 30)
        val fittedRows=evidenceRows(budget.context.messages.last().text)
        check(fittedRows.length()==budget.sources.size)
        budget.sources.forEachIndexed{i,source->
            val row=fittedRows.getJSONObject(i)
            check(row.getString("url")==source.url&&row.getString("citation")==WebCitationEvidence.marker(source))
        }
        check(fittedRows.getJSONObject(1).getString("citation")==bMark)
        val ordinary=WebEvidence.prepare(listOf(ChatMessage("user",question)),request.settings,"",listOf(a,b),inlineCitations=false)
        check(evidenceRows(ordinary.context.messages.last().text).getJSONObject(1).getInt("source")==2)
        val html="<html><body>$bMark</body></html>"
        check(CitationPresentation.markdown(html,labels(listOf(b)),false).text==html)
        println("PASS valid wire tags; dedup and reopen preserve exact URL; partial API failure; malformed/typed/code/table isolation")
    } finally { temp.deleteRecursively() }
}

private fun nativeMixedRoundIsUnbound(){
    val question="Исследуй клеточный цикл"
    val draft=ChatThread(title="Проверка",draft=question)
    val request=GenerationRequest(draft,listOf(ChatMessage("user",question)),"Проверка",true,
        ChatSettings(model="fixture",contextTokens=8192),ApiConfig("https://fixture.invalid/v1","fixture-not-a-key"),
        "high",false,"",modelDirectedTools=true,supportsNativeTools=true)
    val ledger=GenerationLedger()
    val job=ledger.begin(request)!!;check(ledger.claim(job.id)===job)
    val saved=mutableListOf<ChatThread>()
    val tag=WebCitationEvidence.marker(a)
    var calls=0
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={saved.add(it)},readImage={error("unexpected image")},committed={},
        stream={_,_,_,_->error("unexpected plain stream")},elapsedMillis={100L*calls},nowMillis={5678L},
        search={_,_,_->listOf(a,b)},
        nativeStream={_,messages,_,_,_,_,tool,delta->
            when(++calls){
                1->{check(messages.none{tag in it.text});delta("Текст до инструмента $tag. ")
                    tool(listOf(NativeToolCall("test_call","search","""{"queries":["клеточный цикл этапы"]}""")));null}
                2->{check(messages.any{tag in it.text});delta("Текст после инструмента $tag.")
                    check(ledger.snapshot()!!.webCitations.isEmpty())
                    throw ApiException("fixture disconnect after search")}
                else->error("unexpected extra API call")
            }
        }
    ))
    val end=ledger.snapshot()!!
    val answer=saved.last().messages.last()
    check(calls==2&&end.failure!=null&&"до инструмента" in answer.text&&"после инструмента" in answer.text)
    check(!answer.boundWebEvidence&&answer.webSources.isEmpty()&&end.webCitations.isEmpty())
    println("PASS mixed failed native rounds cannot turn pre-evidence marker into trusted source")
}

fun main(){
    explicitRoundAndStorage()
    nativeMixedRoundIsUnbound()
}
