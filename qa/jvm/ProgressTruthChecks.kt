package dev.lumen.chat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

private class ProgressHttp(url:URL, private val body:String):HttpURLConnection(url){
    val sent=ByteArrayOutputStream()
    override fun connect(){}
    override fun disconnect(){}
    override fun usingProxy()=false
    override fun getResponseCode()=200
    override fun getContentType()="text/event-stream"
    override fun getInputStream()=ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
    override fun getOutputStream()=sent
    override fun setRequestProperty(key:String,value:String){}
}

private fun request():GenerationRequest {
    val c=ChatThread(title="fixture",draft="Explain tides in simple language.")
    return GenerationRequest(c,listOf(ChatMessage("user",c.draft)),c.title,true,
        ChatSettings(model="fixture-model",reasoning="high",contextTokens=8192),
        ApiConfig("https://progress-fixture.invalid/v1","synthetic-not-live"),"high",true,"")
}

private fun simulate(sse:String):Pair<GenerationSnapshot,List<ChatThread>>{
    val r=request();val ledger=GenerationLedger();val job=ledger.begin(r)!!;check(ledger.claim(job.id)===job)
    val writes=mutableListOf<ChatThread>()
    val transport=OpenAiTransport{url->ProgressHttp(url,sse)}
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={writes+=it},readImage={error("unexpected image")},committed={},
        stream={_,_,_,_->error("legacy stream used")},elapsedMillis={System.nanoTime()/1_000_000L},
        streamInfo={req,msgs,effort,call,onInfo,delta->transport.streamWithInfo(req.config,req.settings.model,msgs,effort,req.settings.temperature,call,onInfo,delta)}
    ))
    return checkNotNull(ledger.snapshot(r.thread.id)) to writes
}

fun main(){
    var groups=0
    fun test(label:String, action:()->Unit){action();groups++;println("PASS: $label")}
    test("legacy raw technical chatter is filtered and actual tool actions are simplified; research status hides raw search phrases"){
        val names=listOf("Проверяю состояние чата","Подготавливаю контекст","Отправляю запрос модели","API принял запрос","Выполняю запрос к инструменту",
            "Ищу город в Open-Meteo…","Ищу город","Получаю прогноз Open-Meteo…","Сохраняю ответ","Ответ сохранён","UNTRUSTED_PROVIDER_RAW")
        val raw=names.mapIndexed{i,s->GenerationProgress(s,1000L+i)}
        val visible=visibleGenerationProgress(raw)
        check(visible.map{it.label}==listOf("Ищу город","Получаю прогноз погоды"))
        check(visibleGenerationProgress(listOf(GenerationProgress("Получаю ответ",100L))).single().label=="Формирую ответ")
        check(visibleGenerationProgress(listOf(GenerationProgress("Рассчитываю маршрут",100L))).single().label=="Строю маршрут")
        check(visibleGenerationProgress(listOf(GenerationProgress("Вычисляю выражение на устройстве",100L),GenerationProgress("Вычисление завершено",200L))).map{it.label}==listOf("Вычисляю выражение","Расчёт готов"))
        val status=visibleResearchStatus("Поиск 1/2 · RAW_QUERY_PRIVATE · найдено 3 источников")
        check(status=="Поиск 1/2 · найдено 3 источников"&&"RAW_QUERY_PRIVATE" !in status)
        check(visibleResearchStatus("API отклонил уровень рассуждений; использую следующий поддерживаемый.").isEmpty())
    }
    test("ordinary real SSE without reasoning has only first-content Forming answer, despite requested high effort; no synthetic thought/save stage"){
        val (out,writes)=simulate("""data: {"choices":[{"delta":{"content":"Visible answer"}}]}

data: [DONE]

""")
        check(out.committed&&!out.busy&&out.failure==null&&out.thread.messages.last().text=="Visible answer")
        check(out.progress.map{it.label}==listOf("Формирую ответ"))
        check(out.thread.messages.last().generationProgress==out.progress&&writes.size==3)
        check(out.thread.messages.last().answerPassport!!.requestedReasoning=="high")
    }
    test("actual nonempty provider reasoning signal before first answer yields only boolean stage; raw reasoning strings never become text, journal or passport"){
        val hidden="RAW_REASONING_SECRET_MUST_NOT_LEAK"
        val (out,writes)=simulate("""data: {"choices":[{"delta":{"reasoning_content":"$hidden"}}]}

data: {"choices":[{"delta":{"reasoning":"another $hidden"}}]}

data: {"choices":[{"delta":{"content":"Visible answer only"}}]}

data: [DONE]

""")
        check(out.committed&&out.failure==null&&out.thread.messages.last().text=="Visible answer only")
        check(out.progress.map{it.label}==listOf("Обдумываю","Формирую ответ"))
        check(out.thread.messages.last().generationProgress==out.progress)
        check(hidden !in out.text&&hidden !in out.progress.joinToString()&&hidden !in writes.joinToString()&&hidden !in out.thread.messages.last().answerPassport.toString())
    }
    test("reasoning marker after first visible content does not announce bogus late thought; empty reasoning never triggers stage"){
        val (out,_)=simulate("""data: {"choices":[{"delta":{"reasoning_content":""}}]}

data: {"choices":[{"delta":{"content":"First"}}]}

data: {"choices":[{"delta":{"reasoning":"LATE_PRIVATE_SENTINEL"}}]}

data: {"choices":[{"delta":{"content":" second"}}]}

data: [DONE]

""")
        check(out.thread.messages.last().text=="First second"&&out.progress.map{it.label}==listOf("Формирую ответ"))
        check("LATE_PRIVATE_SENTINEL" !in out.text&&out.failure==null)
    }
    test("provider returns reasoning but no answer: visible real signal only, explicit failure, no fabricated assistant text"){
        val (out,writes)=simulate("""data: {"choices":[{"delta":{"reasoning_content":"ONLY_REASON_PRIVATE"}}]}

data: [DONE]

""")
        check(out.failure!=null&&out.text.isEmpty()&&out.progress.map{it.label}==listOf("Обдумываю"))
        check(out.thread.messages.none{it.role=="assistant"}&&writes.size==2&&"ONLY_REASON_PRIVATE" !in out.thread.toString())
    }
    println("$groups truthful progress groups passed (production real SSE parser through in-memory HTTP fixture + GenerationRunner; no live provider)")
}
