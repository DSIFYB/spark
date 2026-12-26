package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/** Side-by-side deterministic request budgets, not a model latency benchmark. */
fun main() {
    val prompts=listOf(
        "Построй интерактивный график y=2x с x от 0 до 4",
        "Draw an SVG of a pelican riding a bicycle.",
        "Нарисуй статический SVG-график в чате: пять точек (0;0), (1;2), (2;4), (3;6), (4;8), прямую y=2x, оси x и y, деления и подписи. Используй viewBox, без анимации, без элементов управления, без внешних ресурсов и без демонстрации кода.",
        "Сделай компактный интерактив прямо в чате: окружность с радиусом, ползунок радиуса от 1 до 8 (начальное значение 3), обновляй длину окружности и площадь с двумя знаками после запятой. Подпиши значения, рисунок должен меняться вместе с ползунком. Самодостаточный HTML/SVG/JS, без внешних ресурсов, без вывода кода.",
        "Привет!"
    )
    val output=JSONArray()
    for((i,prompt) in prompts.withIndex()){
        val user=ChatMessage("user",prompt,id=newLocalId())
        val chat=ChatThread(title="fixture",draft=prompt)
        val cfg=ApiConfig(ModelProvider.LACHUGA.baseUrl,"fixture-not-live")
        val opt=ChatSettings(model="fixture",contextTokens=8192,memoryEnabled=false)
        val request=GenerationRequest(chat,listOf(user),chat.title,true,opt,cfg,"high",false,"",
            modelDirectedTools=false,imageSettings=SparkImageSettings(true,SparkImageModel.SUNBURST,true,"fixture"))
        val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(request))
        check(ledger.claim(job.id)===job)
        val wire=JSONArray()
        var bytes=0
        var tokenEstimate=0
        var chatCalls=0
        var imageCalls=0
        val widget="```lumen-widget\n<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 20 20\"><circle cx=\"10\" cy=\"10\" r=\"5\"/></svg>\n```"
        GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("no image")},
            localZone={ZoneId.of("UTC")},nowMillis={1760000000000L},elapsedMillis={100L},
            stream={_,_,_,_->error("unexpected")},
            streamInfo={_,m,effort,_,_,reply->
                check(effort=="high");chatCalls++
                for(item in m){
                    wire.put(JSONObject().put("role",item.role).put("text",item.text))
                    bytes+=item.text.toByteArray().size
                    tokenEstimate+=ContextBuilder.estimate(ChatMessage(item.role,item.text))
                }
                reply(if(i==4)"Привет!" else widget);null
            },generateImage={_,_,_->imageCalls++;error("unexpected image")}))
        val done=checkNotNull(ledger.snapshot(chat.id))
        check(done.failure==null&&done.thread.messages.last().role=="assistant")
        output.put(JSONObject().put("i",i).put("chat_calls",chatCalls).put("image_calls",imageCalls)
            .put("text_bytes",bytes).put("context_estimate",tokenEstimate).put("wire",wire))
    }
    println(output)
}
