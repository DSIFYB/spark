package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject

fun main(){
    val probes=listOf(
        "Нарисуй график в чате: пять точек (0;0), (1;2), (2;4), (3;6), (4;8), прямую y=2x, оси x и y, деления и подписи. Без демонстрации кода.",
        "Сделай интерактивную столбчатую диаграмму прямо в чате: A=20, B=40, C=60. Переключатель меняет абсолютные значения на проценты от суммы. Сохрани пропорциональные столбцы и подписи. Без демонстрации кода.",
        "Нарисуй статический SVG-график в чате: пять точек (0;0), (1;2), (2;4), (3;6), (4;8), прямую y=2x, оси x и y, деления и подписи. Используй viewBox, без анимации, без элементов управления, без внешних ресурсов и без демонстрации кода.",
        "Сделай компактный интерактив прямо в чате: окружность с радиусом, ползунок радиуса от 1 до 8 (начальное значение 3), обновляй длину окружности и площадь с двумя знаками после запятой. Подпиши значения, рисунок должен меняться вместе с ползунком. Самодостаточный HTML/SVG/JS, без внешних ресурсов, без вывода кода.",
        "Сделай интерактивный график прямо в чате: три столбца A=20, B=40, C=60. Кнопка или переключатель позволяет менять абсолютные значения на проценты от суммы (16,67%, 33,33%, 50%). При переключении обновляй подписи, оставляй столбцы пропорциональными. Самодостаточный адаптивный HTML/SVG/JS, без внешних ресурсов, без вывода кода.",
        "Покажи исходный HTML-код интерактивного графика.",
        "Создай DOCX файл для научного отчёта графика функции.",
        "Кратко объясни фотосинтез."
    )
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
