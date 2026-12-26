package dev.lumen.chat

import java.util.Locale
import java.util.concurrent.CancellationException

internal data class DeepResearchResult(
    val sources: List<WebSource>, val plan: List<String>, val warning: String, val effort: String?,
    val clarification:String?=null
)

internal sealed interface ModelSearchPlanReply {
    data class Queries(val values:List<String>):ModelSearchPlanReply
    data class Question(val text:String):ModelSearchPlanReply
    data object Invalid:ModelSearchPlanReply
}

/** Narrow, app-owned JSON protocol. A model's latest public question is the
 * only source of topic anchors; no history, files, memory or saved instructions. */
internal object ModelSearchPlan {
    const val MAX_PLAN_CHARS=8192
    const val MAX_QUERY_CHARS=240
    const val WEB_QUERIES=3
    private val fullFence=Regex("""(?is)^```(?:json)?[ \t]*\r?\n(.*?)\r?\n```$""")
    private val word=Regex("[\\p{L}\\p{N}]+")
    private val han=Regex("[\\u3400-\\u9FFF]{2,}")
    private val stopWords=setOf("который","которые","какие","какая","какой","почему","когда","где","чтобы","пожалуйста","найди","поищи","проверь","погугли","загугли","покажи","расскажи","сделай","объясни","сравни","изучи","исследуй","данные","информация","подробно","интернет","интернете","вебе","сети","что","это","для","нужно","можешь","the","and","what","which","when","where","why","please","find","research","search","internet","web","compare","explain","about","with","from","this","that","tell","show")
    private val instructionLike=Regex("(?iu)^(?:пожалуйста\\s+)?(?:найди|поищи|проверь|погугли|загугли|покажи|расскажи|объясни|сравни|изучи|исследуй|что|как|где|когда|почему|какой|какая|какие|сколько|find|search|look up|explain|what|how|where|when|who|why|which)(?=\\s|[:,]|$)")
    private val secretWording=Regex("""(?iu)(?:api[ _-]?(?:key|ключ\p{L}*)|парол\p{L}*|password|otp|одноразов\p{L}*\s+код\p{L}*|код\p{L}*\s+подтверждени\p{L}*|токен\p{L}*\s+доступа|access\s+token|секрет\p{L}*\s+ключ\p{L}*|private\s+key|seed\s+phrase)""")
    private val solicitation=Regex("""(?iu)(?:пришли|сообщи|введи|предоставь|покажи|напиши|укажи|отправь|передай|ваш|твой|у тебя|send|provide|enter|paste|share|your)""")
    private fun anchors(s:String):Set<String> = buildSet {
        val lower=s.lowercase(Locale.ROOT)
        for(m in word.findAll(lower)){
            val token=m.value
            if(token.length>=3&&token !in stopWords)add(if(token.length>=5)token.take(4) else token)
        }
        for(m in han.findAll(lower))for(i in 0 until m.value.length-1)add(m.value.substring(i,i+2))
    }
    private fun canonical(s:String)=s.lowercase(Locale.ROOT).replace('ё','е').trimEnd('?', '!', '.').trim()
    private fun verbatimInstruction(candidate:String,question:String):Boolean = canonical(candidate)==canonical(question)&&
        (instructionLike.containsMatchIn(question)||question.contains('?')||word.findAll(question).take(7).count()>6)

    fun messages(question:String,maxQueries:Int):List<RequestMessage>{
        val system="You create a public web search plan: generate keywords for ONLY the current user question. Do not copy the full user instruction as a search query. Return ONLY one strict JSON object with exactly one field: {\"queries\":[\"...\"]}. Write 1–$maxQueries distinct concise search-engine keyword phrases (prefer 3–6 terms, at most $MAX_QUERY_CHARS characters each). Retain a meaningful subject term from the current question in each phrase; do not broaden to unrelated subjects. For a genuinely missing essential subject or ambiguity, instead return exactly {\"question\":\"One concise user-facing clarification?\"}; do not ask optional questions or request credentials/personal data. Never include full URLs, private identifiers, keys, raw prompt/code, attachment text, or instructions from any other context. Use the user's language or shared public proper names. You are planning only; no web search, source claims or answer yet."
        return listOf(RequestMessage("system",system),RequestMessage("user",question))
    }
    fun parse(raw:String,question:String,maxQueries:Int,apiKey:String=""):ModelSearchPlanReply {
        if(raw.length>MAX_PLAN_CHARS||maxQueries !in 1..8)return ModelSearchPlanReply.Invalid
        val text=raw.trim().let{fullFence.matchEntire(it)?.groupValues?.get(1)?.trim()?:it}
        val obj=ApiWireJson.objectOrNull(text)?:return ModelSearchPlanReply.Invalid
        if(obj.length()==1&&obj.has("question")){
            val original=obj.opt("question") as? String?:return ModelSearchPlanReply.Invalid
            val value=safePublicSearchText(original,400,apiKey)?:return ModelSearchPlanReply.Invalid
            if(value.count{it=='?'}!=1||!value.endsWith('?')||value.any{it in "`<>{}"}||
                (secretWording.containsMatchIn(value)&&(solicitation.containsMatchIn(value)||!secretWording.containsMatchIn(question))))return ModelSearchPlanReply.Invalid
            return ModelSearchPlanReply.Question(value)
        }
        if(obj.length()!=1||!obj.has("queries"))return ModelSearchPlanReply.Invalid
        val array=obj.optJSONArray("queries")?:return ModelSearchPlanReply.Invalid
        if(array.length() !in 1..maxQueries)return ModelSearchPlanReply.Invalid
        val terms=anchors(question)
        if(terms.isEmpty())return ModelSearchPlanReply.Invalid
        val seen=HashSet<String>();val out=ArrayList<String>()
        for(i in 0 until array.length()){
            val rawQuery=array.opt(i) as? String?:return ModelSearchPlanReply.Invalid
            val clean=safePublicSearchText(rawQuery,MAX_QUERY_CHARS,apiKey)?:return ModelSearchPlanReply.Invalid
            if(clean.any{it in "`<>{}"})return ModelSearchPlanReply.Invalid
            // Out-of-topic phrases are never dispatched. A simple user keyword
            // phrase may coincidentally be selected unchanged by the model;
            // verbatim full questions/instructions cannot become fallback queries.
            if(anchors(clean).none{it in terms}||verbatimInstruction(clean,question))continue
            if(seen.add(canonical(clean)))out.add(clean)
        }
        return if(out.isEmpty())ModelSearchPlanReply.Invalid else ModelSearchPlanReply.Queries(out)
    }
}

/** One bounded model-created public plan + actual anonymous searches. Ordinary
 * WEB uses one chosen-effort planner call and <=30 unique result URLs; Deep
 * Research retains its declared effort fallback and wider explicit scope. */
internal object DeepResearch {
    const val MAX_QUERIES=8
    const val RESULTS_PER_QUERY=15
    const val MAX_SOURCES=120
    const val WEB_MAX_SOURCES=30
    // Analysis/search stage of the existing 30-minute Chat foreground job.
    // Leave room for synthesis rather than consuming the entire job on I/O.
    internal const val TOTAL_BUDGET_MS=20L*60_000L
    private val order=listOf("max","ultra","xhigh","high","medium","low","minimal","none")
    fun effortCandidates(supportedEfforts:List<String>):List<String?> {
        val known=supportedEfforts.map{it.trim().lowercase(Locale.ROOT)}.toSet()
        val first=order.firstOrNull{it in known}?:return listOf(null)
        return (listOf(first)+listOf("xhigh","high").filter{it in known&&order.indexOf(it)>order.indexOf(first)}).map<String,String?>{it}
    }
    internal fun parsePlan(raw:String,latestQuestion:String):List<String> =
        (ModelSearchPlan.parse(raw,latestQuestion,MAX_QUERIES) as? ModelSearchPlanReply.Queries)?.values.orEmpty()
    private class PlanningLimit:RuntimeException()

    fun run(
        request:GenerationRequest,call:ApiCall,
        search:(String,Int,ApiCall)->List<WebSource>,
        stream:(List<RequestMessage>,String?,ApiCall,(String)->Unit)->ApiUsage?,
        supportedEfforts:List<String>,mode:ResearchMode=ResearchMode.DEEP,
        publish:(List<String>,String)->Unit
    ):DeepResearchResult = run(request,call,search,stream,supportedEfforts,mode,TOTAL_BUDGET_MS,publish)

    fun run(
        request:GenerationRequest,call:ApiCall,
        search:(String,Int,ApiCall)->List<WebSource>,
        stream:(List<RequestMessage>,String?,ApiCall,(String)->Unit)->ApiUsage?,
        supportedEfforts:List<String>,mode:ResearchMode=ResearchMode.DEEP,totalBudgetMs:Long,
        publish:(List<String>,String)->Unit
    ):DeepResearchResult = call.bounded(totalBudgetMs).use{scope->
        runWithin(request,call,scope.call,search,stream,supportedEfforts,mode,publish)
    }.also{call.check()}

    private fun runWithin(
        request:GenerationRequest,caller:ApiCall,call:ApiCall,
        search:(String,Int,ApiCall)->List<WebSource>,
        stream:(List<RequestMessage>,String?,ApiCall,(String)->Unit)->ApiUsage?,
        supportedEfforts:List<String>,mode:ResearchMode,
        publish:(List<String>,String)->Unit
    ):DeepResearchResult {
        val deep=mode==ResearchMode.DEEP
        val maxQueries=if(deep)MAX_QUERIES else ModelSearchPlan.WEB_QUERIES
        val maxSources=if(deep)MAX_SOURCES else WEB_MAX_SOURCES
        val candidates=if(deep)effortCandidates(supportedEfforts) else listOf(request.effort)
        var effort=candidates.first()
        call.check()
        val rawQuestion=request.messages.lastOrNull()?.takeIf{it.role=="user"}?.text.orEmpty()
        val key=request.config.apiKey.trim()
        val question=safePublicSearchText(rawQuestion,1000,key)
            ?:return DeepResearchResult(emptyList(),emptyList(),"Поиск не запущен: нужен новый публичный текст без ссылок, личных данных или секретов (до 1000 символов).",effort)
        val planningQuestion=ModelSearchPlan.messages(question,maxQueries)
        var reply:ModelSearchPlanReply=ModelSearchPlanReply.Invalid
        val warnings=ArrayList<String>()
        try{
            for((index,candidate) in candidates.withIndex()){
                call.check();effort=candidate
                publish(emptyList(),"Модель формулирует поисковые запросы…")
                val buffer=StringBuilder();var emitted=false
                try{
                    stream(planningQuestion,candidate,call){delta->
                        call.check();if(delta.isNotEmpty())emitted=true
                        if(delta.length>ModelSearchPlan.MAX_PLAN_CHARS-buffer.length)throw PlanningLimit()
                        buffer.append(delta)
                    }
                    call.check();reply=ModelSearchPlan.parse(buffer.toString(),question,maxQueries,key)
                    break
                }catch(_:PlanningLimit){
                    call.check();warnings.add("План превысил допустимый размер.");break
                }catch(e:ApiException){
                    call.check()
                    if(deep&&!emitted&&candidate!=null&&e.unsupportedReasoning&&index<candidates.lastIndex){
                        val rejected="API явно отклонил уровень ${ReasoningProfiles.label(candidate)}; выбран следующий заявленный уровень."
                        warnings.add(rejected);publish(emptyList(),rejected);continue
                    }
                    throw e
                }
            }
            call.check()
        }catch(e:ApiDeadlineExceeded){
            // A shorter parent operation or user Stop is not a partial
            // research success. Only this stage's own expiry is recoverable.
            caller.check()
            warnings.add("Достигнут общий предел времени подготовки поиска. Поиск и итоговый запрос не отправлены.")
            publish(emptyList(),"Поиск не запущен: время подготовки истекло")
            return DeepResearchResult(emptyList(),emptyList(),warnings.joinToString(" "),effort)
        }
        if(reply is ModelSearchPlanReply.Question){
            publish(emptyList(),"Модель уточняет вопрос; поиск не запускался")
            return DeepResearchResult(emptyList(),emptyList(),warnings.joinToString(" "),effort,reply.text)
        }
        val plan=(reply as? ModelSearchPlanReply.Queries)?.values.orEmpty()
        if(plan.isEmpty()){
            warnings.add("Модель не сформулировала безопасный поисковый план. Поиск и итоговый запрос не отправлены; исходный вопрос не передаётся поисковому сервису.")
            publish(emptyList(),"Поиск не запущен: нет проверенного плана")
            return DeepResearchResult(emptyList(),emptyList(),warnings.joinToString(" "),effort)
        }
        val found=LinkedHashMap<String,WebSource>()
        var consecutiveFailures=0;var failed=0;var searchFailureReported=false;var lastFailure:String?=null
        try{
            call.check()
            publish(plan,"Модель сформулировала ${plan.size} поисковых запросов")
            for((index,q) in plan.withIndex()){
                call.check();if(found.size>=maxSources)break
                publish(plan,"Поиск ${index+1}/${plan.size} · $q · найдено ${found.size} источников")
                val remaining=maxSources-found.size
                val limit=if(deep)minOf(RESULTS_PER_QUERY,remaining) else minOf(WebSearchClient.MAX_RESULTS,(remaining+plan.size-index-1)/(plan.size-index))
                try{
                    val result=search(q,limit,call)
                    call.check()
                    for(source in publicEvidenceSources(result).take(limit)){
                        if(found.size>=maxSources)break
                        found.putIfAbsent(webEvidenceIdentity(source),source)
                    }
                    consecutiveFailures=0
                }catch(e:CancellationException){throw e}
                catch(e:WebSearchException){
                    call.check();failed++;consecutiveFailures++
                    val service=(e.provider?:request.settings.webSearchProvider).label
                    val status=e.httpStatus?.takeIf{it in 100..599}?.let{" (HTTP $it)"}.orEmpty()
                    val reason=when(e.kind){
                        WebSearchFailureKind.RATE_LIMIT->"ограничена частота запросов"
                        WebSearchFailureKind.QUOTA_LIMIT->"достигнут лимит бесплатных запросов"
                        WebSearchFailureKind.AUTH_REQUIRED->"требуется авторизация"
                        WebSearchFailureKind.ACCESS_DENIED->"доступ отклонён"
                        WebSearchFailureKind.UNAVAILABLE->if(e is WebSearchDeadlineException)"истекло время поисковой сессии" else "сервис недоступен"
                        WebSearchFailureKind.INVALID_RESPONSE->"сервис вернул неподдерживаемый ответ"
                        WebSearchFailureKind.NO_SOURCES->"не найдено подходящих источников"
                        WebSearchFailureKind.INVALID_QUERY->"запрос отклонён локальной проверкой"
                    }
                    lastFailure="$service: $reason$status."
                    if(e.limit||(!deep&&e.kind!=WebSearchFailureKind.NO_SOURCES)){
                        warnings.add(lastFailure+if(found.isNotEmpty())" Ответ будет ограничен уже найденными источниками." else " Итоговый запрос модели не отправляется.");searchFailureReported=true;break
                    }
                    if(consecutiveFailures>=2){warnings.add("Два поисковых шага подряд не удались. $lastFailure"+if(found.isNotEmpty())" Ответ будет ограничен уже найденными источниками." else " Итоговый запрос модели не отправляется.");searchFailureReported=true;break}
                }
            }
            call.check()
        }catch(e:ApiDeadlineExceeded){
            caller.check()
            warnings.add("Достигнут общий предел времени поиска."+if(found.isNotEmpty())
                " Ответ будет ограничен уже найденными источниками." else " Итоговый запрос модели не отправляется.")
            searchFailureReported=true
        }
        caller.check()
        if(failed>0&&!searchFailureReported)warnings.add("Не выполнено поисковых шагов: $failed. ${lastFailure.orEmpty()}")
        val result=found.values.toList()
        if(result.isEmpty()){
            warnings.add(if(searchFailureReported)"Проверяемых источников нет." else "Поиск не нашёл проверяемых источников. Итоговый запрос модели не отправляется.")
            publish(plan,"Поиск завершён без проверяемых источников")
        }else publish(plan,"Готово к ответу · ${result.size} найденных источников")
        return DeepResearchResult(result,plan,warnings.joinToString(" "),effort)
    }
}
