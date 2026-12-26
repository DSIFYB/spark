package dev.lumen.chat

import java.time.ZoneId

private val zone = ZoneId.of("Asia/Yekaterinburg")
private const val DATE = "1970-01-01T05:00+05:00"
private const val PRIVATE = "PRIVATE_FILE_MARKER_SYNTHETIC_71"
private const val SOURCE = "SYNTHETIC_PUBLIC_EVIDENCE_71"

@Suppress("UNCHECKED_CAST")
private fun checkWorkPlanner() {
    val plan = WorkRunner::class.java.declaredMethods.single { it.name=="planning" && it.parameterCount==7 }
    plan.isAccessible = true
    val task = WorkTask(title="Fixture", prompt="Подготовь обзор турнира CS2.")
    val clock = ModelToolProtocol.localClock(0,zone)
    fun system(search:WorkWebQuery?) =
        (plan.invoke(WorkRunner,task,false,search,null,null,clock,false) as List<RequestMessage>)
            .first { it.role=="system" }.text
    val restricted = system(null)
    val authorized = system(WorkWebQuery("турнир CS2",optional=true))
    check(listOf(restricted,authorized).all { DATE in it && zone.id in it && "Do not invent current facts." in it })
    check("Do not return search_query: the user has not authorized public search." in restricted)
    check("you MAY include a top-level" in authorized && "public_search_topic" in authorized)
    check(listOf(restricted,authorized).none { "search the public web automatically" in it })
    val privateClock=ModelToolProtocol.localClock(0,zone,publicWeb=false)
    check("No public web search for this turn." in privateClock && "Do not send private data or documents to public services." in privateClock)
    println("PASS Work: same phone time; only stage's exact search authorization; scoped private warning")
}

private fun checkExplicitResearch() {
    val privateFile = ChatAttachment(newLocalId(),"Блокнот.txt","text/plain",PRIVATE.length.toLong(),PRIVATE)
    val old = listOf(ChatMessage("user","Сохрани материал.",attachments=listOf(privateFile)),ChatMessage("assistant","Хорошо."))
    val question = "Какие сейчас турниры CS2?"
    val sent = old+ChatMessage("user",question)
    val thread = ChatThread(messages=old,draft=question)
    val settings = ChatSettings(model="fixture-synthetic",contextTokens=8192,systemPrompt="PRIVATE_CUSTOM_GUIDE_71")
    check(!DocumentTurnScope.resolve(sent,false,ResearchMode.OFF).allowPublic(question))
    for (mode in listOf(ResearchMode.WEB,ResearchMode.DEEP)) {
        val req=GenerationRequest(thread,sent,thread.title,true,settings,ApiConfig("https://fixture.invalid/v1","fixture-key"),
            "high",false,"",researchMode=mode,researchEfforts=listOf("high"),modelDirectedTools=true,supportsNativeTools=true)
        val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(req)); check(ledger.claim(job.id)===job)
        val planners=mutableListOf<List<RequestMessage>>()
        val syntheses=mutableListOf<List<RequestMessage>>()
        val searched=mutableListOf<String>()
        val searchPhrase="CS2 текущие турниры"
        val efforts=mutableListOf<String?>()
        GenerationRunner.run(ledger,job,GenerationBackend(
            save={}, committed={}, readImage={error("No image expected")},
            stream={_,_,_,_->error("Unexpected adapter")}, elapsedMillis={0L}, nowMillis={0L}, localZone={zone},
            planInfo={r,m,effort,_,_,delta->
                check(r.settings.model==settings.model); efforts+=effort; planners+=m
                delta("""{"queries":["$searchPhrase"]}"""); null
            },
            streamInfo={r,m,effort,_,_,delta->
                check(r.settings.model==settings.model); efforts+=effort; syntheses+=m
                delta("Ответ по проверочному источнику."); null
            },
            search={q,_,_->searched+=q; listOf(WebSource("Проверочный источник","https://example.org/cs2",SOURCE))}
        ))
        val final=checkNotNull(ledger.snapshot(thread.id))
        check(final.failure==null && final.committed && final.sourceCount==1) { "$mode failed: " + final.failure }
        val planner=planners.single().also { check(it.size==2 && it[1].text==question) }
        val planSys=planner.first().text
        check("You create a public web search plan" in planSys && "planning only; no web search" in planSys)
        check(DATE in planSys && zone.id in planSys && "Do not invent current facts." in planSys)
        check(listOf("search the public web automatically","No public web search for this turn",PRIVATE,"PRIVATE_CUSTOM_GUIDE_71")
            .none { disallowed -> planner.any { disallowed in it.text } })
        check(searched==listOf(searchPhrase) && efforts==listOf("high","high") && syntheses.single().any { SOURCE in it.text })
    }
    println("PASS explicit WEB/DEEP after a private attachment: isolated planner -> one app search -> real fixture evidence; selected effort preserved")
}

fun main() {
    checkWorkPlanner()
    checkExplicitResearch()
}
