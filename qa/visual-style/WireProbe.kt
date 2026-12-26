package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject

fun main(){
    val probes=listOf("Построй интерактивный график данных: A=12 B=5 C=9 D=16 с выбором столбца.",
        "Нарисуй окружность с центром O и радиусом 3 см.",
        "Покажи исходный HTML-код интерактива.", "Создай DOCX файл для научного отчёта.")
    val output=JSONArray()
    for(prompt in probes){
        val thread=ChatThread(title="Wire fixture",draft=prompt)
        val r=GenerationRequest(thread,listOf(ChatMessage("user",prompt)),thread.title,true,
            ChatSettings(baseUrl="https://fixture.invalid/v1",model="fixture-test",contextTokens=8192,memoryEnabled=false),
            ApiConfig("https://fixture.invalid/v1","fixture-not-live"),"high",false,"",modelDirectedTools=true)
        val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(r));check(ledger.claim(job.id)===job)
        var wire:List<RequestMessage>?=null
        GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("no image")},
            elapsedMillis={1L},nowMillis={1_800_000_000_000L},localZone={java.time.ZoneId.of("UTC")},
            stream={_,_,_,_->error("Use fixture")},
            streamInfo={_,m,_,_,_,cb->wire=m;cb("Fixture answer");null}))
        output.put(JSONArray(checkNotNull(wire).map{JSONObject().put("role",it.role).put("text",it.text)}))
    }
    print(output.toString())
}
