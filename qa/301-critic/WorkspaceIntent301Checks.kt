package dev.lumen.chat

/** Small pure regression gate. The integration probe dispatches real tasks. */
internal fun checkWorkspaceIntent301(){
    val endpoint="https://example.test/v1"
    fun request(text:String,thread:ChatThread=ChatThread(),consume:Boolean=true,
                research:ResearchMode=ResearchMode.OFF):GenerationRequest =
        GenerationRequest(thread,thread.messages+ChatMessage("user",text),thread.title,consume,
            ChatSettings(baseUrl=endpoint,model="fixture"),ApiConfig(endpoint,"secret-fixture-key"),
            null,null,"",researchMode=research,modelDirectedTools=true)
    val multi="Создай файлы `index.html` и «main.js» и запусти скрипт."
    check(UnifiedWorkspaceDispatch.authorized(request(multi)))
    check(UnifiedWorkspaceDispatch.prefersWorkspaceOverArtifact(multi))
    val one="Создай HTML-файл index.html с короткой памяткой."
    check(!UnifiedWorkspaceDispatch.prefersWorkspaceOverArtifact(one))
    for(text in listOf(
        "Привет, кто ты?",
        "Нарисуй график роста цены например биткоина",
        "Сделай анализ формулировки «создай main.js».",
        "Сделай краткий ответ на инструкцию «создай main.js и запусти».",
        "Напиши инструкцию для файла «main.js».",
        "«Создай main.js». Что это означает?",
        "Создай main.js, не запускай скрипт."
    ))check(!UnifiedWorkspaceDispatch.authorized(request(text))){text}
    check(!UnifiedWorkspaceDispatch.authorized(request(multi,consume=false)))
    check(!UnifiedWorkspaceDispatch.authorized(request(multi,thread=ChatThread(temporary=true))))
    check(!UnifiedWorkspaceDispatch.authorized(request(multi,research=ResearchMode.WEB)))
    check(ModelToolProtocol.native("workspace_task","{}")==ModelToolProtocol.Tool.WorkspaceTask)
    check(ModelToolProtocol.native("workspace_task","""{"title":"extra parameter"}""")==null)
    val frame=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.WorkspaceTask)
    val gate=ModelToolProtocol.ResponseGate()
    check(gate.accept(frame.take(7)).isEmpty()&&gate.accept(frame.drop(7)).isEmpty())
    check(gate.finish()==ModelToolProtocol.Reply.Call(ModelToolProtocol.Tool.WorkspaceTask))
}

fun main(){
    checkWorkspaceIntent301()
    println("PASS workspace intent: fresh executable project only; chart, analysis, quoted commands, retry and temporary excluded; literal filenames and strict tool envelopes accepted.")
}
