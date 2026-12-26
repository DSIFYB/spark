package dev.lumen.chat

/** Only actual user instruction text may authorize a Work search. The latest
 * explicit query wins; a subsequent prohibition cancels an older authorization.
 * No document contents, model plan, previous generated result or chat history. */
internal object WorkInternet {
    private val deliverableSuffix=Regex("""(?iu)(?:\s+(?:и|затем|после этого|and|then)\s+|\s*[;,.]\s*)(?:созда(?:й|йте|ть)|сдела(?:й|йте|ть)|подготов(?:ь|ьте|ить)|сформиру(?:й|йте|ровать)|оформ(?:и|ите|ить)|сохран(?:и|ите|ить)|напиш(?:и|ите)|create|make|prepare|generate|save|write)(?=\s)""")
    private val privateWording=Regex("""(?iu)(?<![\p{L}\p{M}\p{N}_])(?:мой\s+адрес|мой\s+телефон|мои\s+данные|мой\s+пароль|номер\s+(?:карты|телефона)|паспорт\p{L}*|снилс|инн|my\s+(?:address|phone|password|card))(?![\p{L}\p{M}\p{N}_])""")
    fun pageIntent(task:WorkTask,key:String=""):PublicPageReader.Intent? {
        if(WorkDocumentTools.retained(task))return null
        for(text in (listOf(task.prompt)+task.addenda.map{it.text}).asReversed()){
            if(PublicPageReader.prohibited(text))return null
            PublicPageReader.intent(text,key)?.let{return it}
        }
        return null
    }
    fun pageProhibited(task:WorkTask):Boolean{
        if(WorkDocumentTools.retained(task))return true
        for(text in (listOf(task.prompt)+task.addenda.map{it.text}).asReversed()){
            if(PublicPageReader.prohibited(text))return true
            if(PublicPageReader.intent(text)?.url!=null)return false
        }
        return false
    }
    fun intent(task:WorkTask):WorkWebQuery? {
        if(WorkDocumentTools.retained(task))return null
        val instructions=listOf(null to task.prompt)+task.addenda.map{it.id to it.text}
        for((sourceId,raw) in instructions.asReversed()){
            val full=ExplicitWebIntent.parse(raw)
            if(full?.failure!=null)return WorkWebQuery(null,full.failure)
            if(CalculatorIntent.toolsForbidden(raw))return null
            val split=deliverableSuffix.find(raw)?.range?.first
            val parsed=full?:split?.let{ExplicitWebIntent.parse(raw.substring(0,it).trim())}
            if(parsed!=null){
                parsed.failure?.let{return WorkWebQuery(null,it)}
                val extracted=parsed.query?.trim().orEmpty()
                val cut=deliverableSuffix.find(extracted)?.range?.first?:extracted.length
                val q=extracted.substring(0,cut).trim().trimEnd(',',';')
                if(q.isBlank())return WorkWebQuery(null,"Уточни публичный запрос для поиска.")
                if(privateWording.containsMatchIn(q)||safePublicSearchText(q)==null)return WorkWebQuery(null,"Поисковый запрос похож на личные данные. Уточни публичный запрос.")
                // This is the topic for the model planner only, not a wire query.
                return WorkWebQuery(q,authorization=workSearchAuthorization(task.id,sourceId,raw),sourceAddendumId=sourceId)
            }
        }
        // New Work lets the primary model decide whether current public facts
        // need lookup. This is only a local scope candidate, never a query;
        // no file/history data or private-looking request can authorize it.
        if(!task.teamMode||task.files.isNotEmpty())return null
        // Automatic lookup is conservative when earlier instructions contain
        // personal data or a document. Explicit public search stays available.
        if(instructions.any{(_,text)->privateWording.containsMatchIn(text)||safePublicSearchText(text)==null})return null
        val (sourceId,raw)=instructions.last()
        if(CalculatorIntent.toolsForbidden(raw)||privateWording.containsMatchIn(raw))return null
        val topic=safePublicSearchText(raw)?:return null
        return WorkWebQuery(topic,authorization=workSearchAuthorization(task.id,sourceId,raw),sourceAddendumId=sourceId,optional=true)
    }
}
