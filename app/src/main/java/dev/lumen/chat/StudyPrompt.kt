package dev.lumen.chat

/** Teaching scenario metadata. The user selects a compact mode; its instruction
 * is frozen separately for an explicit model request. The draft stays untouched. */
internal enum class StudyMode(val label:String){
    EXPLAIN("Объяснить тему"),
    QUIZ("Проверить знания"),
    REVIEW("Разобрать ошибки")
}
internal object StudyPrompt {
    /** The fixed instruction only, not the old visible "Тема / вопрос" template. */
    fun instruction(mode:StudyMode):String=prefix(mode).substringBefore("\n\nТема /").trim()+
        if(mode==StudyMode.EXPLAIN)" Если пользователь просит тест или разбор ошибок, переключись на это в рамках учебного диалога: один вопрос за ход, разъясняй ошибки и не показывай ответы заранее." else ""
    private fun prefix(mode:StudyMode):String=when(mode){
        StudyMode.EXPLAIN->
            "Учебный режим — объяснение. Объясни простыми словами: сначала суть и ключевые понятия, затем наглядный пример. В конце задай один короткий вопрос на понимание. Не выдумывай факты; если не хватает исходных данных, уточни.\n\nТема / вопрос: "
        StudyMode.QUIZ->
            "Учебный режим — проверка знаний. Проведи мини-тест из 5 вопросов. Задавай ровно один вопрос за ход и дождись моего ответа; не показывай правильный ответ заранее. После каждого моего ответа оцени его, кратко объясни ошибки и задай следующий вопрос. После пятого вопроса подведи итог и предложи повторить слабые темы.\n\nТема / материал: "
        StudyMode.REVIEW->
            "Учебный режим — разбор ошибок. Разбери мои ответы или материал из текущего чата: укажи конкретную ошибку, правильный ответ и простой способ его запомнить. Задай один новый вопрос по слабому месту и дождись ответа. Если моих ответов пока нет, попроси прислать их; не придумай ошибки за меня.\n\nТема / мои ответы: "
    }
    fun prepare(mode:StudyMode,rawDraft:String):String{
        val existing=StudyMode.entries.map(::prefix).firstOrNull{rawDraft.startsWith(it)}
        val body=if(existing==null)rawDraft else rawDraft.removePrefix(existing)
        return prefix(mode)+body
    }
    /** Blank template is only a local draft, never a request. Attached materials
     * may independently supply the topic; the Activity determines that condition. */
    fun needsTopic(rawDraft:String):Boolean {
        // Send trims its draft, so detect the exact generated empty prefix with
        // or without outer whitespace, but never block an ordinary unrelated message.
        return StudyMode.entries.any{rawDraft.trim()==prefix(it).trim()}
    }
}
