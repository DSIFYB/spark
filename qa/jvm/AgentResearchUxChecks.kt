package dev.lumen.chat

/** Never leak raw provider/exception strings through Deep Research warnings. */
fun main(){
    val q="Исследуй клеточный цикл"
    val req=GenerationRequest(ChatThread(title="Тест",draft=q),listOf(ChatMessage("user",q)),"Тест",true,
        ChatSettings(model="fixture",webSearchProvider=WebSearchProvider.PARALLEL),ApiConfig("https://fixture.invalid/v1","fixture-private-key"),null,null,"",researchMode=ResearchMode.DEEP)
    val plan="""{"queries":["клеточный цикл этапы","регуляция клеточного цикла","клеточный цикл фазы"]}"""
    fun run(partial:Boolean,kind:WebSearchFailureKind,status:Int,terminal:Boolean):DeepResearchResult {
        var calls=0
        val statuses=mutableListOf<String>()
        val result=DeepResearch.run(req,ApiCall(),{_,_,_->
            calls++
            if(partial&&calls==1)listOf(WebSource("Fixture","https://example.org/cell-cycle","Cell-cycle evidence"))
            else throw WebSearchException("RAW PROVIDER BODY fixture-private-key",limit=terminal,unavailable=!terminal,kind=kind,provider=null,httpStatus=status)
        },{_,_,_,delta->delta(plan);null},emptyList()){_,stage->statuses+=stage}
        check(calls==if(terminal){if(partial)2 else 1}else{if(partial)3 else 2})
        check("RAW PROVIDER BODY" !in result.warning&&"fixture-private-key" !in result.warning)
        check("Parallel" in result.warning&&"HTTP $status" in result.warning)
        check(result.sources.isNotEmpty()==partial)
        check(statuses.none{"RAW PROVIDER BODY" in it||"fixture-private-key" in it})
        if(partial){
            check("ограничен уже найденными" in result.warning&&"не отправляется" !in result.warning)
            check(statuses.last().startsWith("Готово к ответу"))
        }else{
            check("не отправляется" in result.warning&&"ограничен уже найденными" !in result.warning)
            check(statuses.last()=="Поиск завершён без проверяемых источников")
        }
        return result
    }
    for(partial in listOf(false,true)){
        check("сервис недоступен" in run(partial,WebSearchFailureKind.UNAVAILABLE,503,false).warning)
        check("требуется авторизация" in run(partial,WebSearchFailureKind.AUTH_REQUIRED,401,true).warning)
    }
    val emptyStages=mutableListOf<String>()
    val empty=DeepResearch.run(req,ApiCall(),{_,_,_->emptyList()},
        {_,_,_,delta->delta(plan);null},emptyList()){_,stage->emptyStages+=stage}
    check(empty.sources.isEmpty()&&"Итоговый запрос модели не отправляется" in empty.warning)
    check(emptyStages.last()=="Поиск завершён без проверяемых источников")
    println("PASS Deep Research status: zero vs partial evidence, selected provider/status, auth terminal, technical bound, no raw error/key exposure")
}
