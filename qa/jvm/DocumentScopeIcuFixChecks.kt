package dev.lumen.chat

private fun u(text:String)=ChatMessage("user",text)

fun main(){
    val yes=listOf(
        "Compare all four attached documents.",
        "Прочитай все приложенные файлы.",
        "Проверь все\u00a0четыре файла.",
        "Compare all\u00a0٤\u2003documents.",
        "Compare all\u00854 files.",
        "Сопоставь данные и форматы записей во всех четырёх файлах.")
    val no=listOf(
        "Привет","Найди в каком из всех четырёх файлов есть запись.",
        "Не нужно читать все файлы. Проверь первый.","Сравни d1 и d3.",
        "Сравни названия всех четырёх файлов.","Проверь размер всех приложенных файлов.",
        "Сравни формат и расширение всех документов.","Проверь хеш всех загруженных документов.",
        "Составь обзор списка всех файлов.","Проверь количество всех файлов.",
        "Compare the names of all four files.","Переведи: прочитай все файлы.",
        "Что значит «прочитай все файлы»?","В отчёте сказано: сопоставь данные по всем файлам.",
        "Приведи пример: сравни все файлы.","Напиши перевод выражения «сравни все файлы».",
        "Compare overall files.","Compare совсемall files.","Compare _all files.","Compare \u203fall files.",
        "Compare \u200call files.","Compare \u0301all files.","Compare all files\u200d.",
        "Unreview all files.","Compare \uD801\uDC00all files.","Compare all files\uD801\uDC00.",
        "example² compare all files.","Compare all files. Which file?","Проверь\u0345 все документы.")
    yes.forEach{check(DocumentTurnScope.asksAllSelectedContent(it)){"Missed audit: $it"}}
    no.forEach{check(!DocumentTurnScope.asksAllSelectedContent(it)){"Escalated audit: $it"}}
    check(DocumentTurnScope.asksAllSelectedContent("Compare ²all files.")) // superscript is not a Unicode word char
    val unresolved=DocumentTurnScope.resolve(listOf(u("Привет")),readerAvailable=true)
    check(!unresolved.hasSelected&&!unresolved.canRead&&!unresolved.localOnly&&!unresolved.historicalFiles&&!unresolved.missingLocalSource)
    println("PASS JVM Unicode boundary/space/digit classifier, illustrative/negated/metadata rules and no local source for fresh greeting")

    // Real production runner with controlled transport, exactly one ordinary
    // request and a durable final reply; no external provider or Android UI.
    val input="Привет"
    val draft=ChatThread(title="fixture",draft=input)
    val settings=ChatSettings(model="fixture",contextTokens=8192,memoryEnabled=false)
    val config=ApiConfig("https://fixture.invalid/v1","synthetic-fixture-key")
    val req=GenerationRequest(draft,listOf(u(input)),draft.title,true,settings,config,null,false,"")
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val saved=mutableListOf<ChatThread>();var calls=0
    GenerationRunner.run(ledger,job,GenerationBackend(
        save=saved::add,readImage={error("unexpected image")},committed={},
        stream={_,remote,_,emit->
            calls++;check(calls==1&&remote.last().text==input)
            check(remote.none{it.text.contains("Current local document catalog")||it.text.contains("All selected readable originals requested.")})
            emit("Привет!");null
        },
        elapsedMillis={0L},localZone={java.time.ZoneId.of("UTC")}))
    val done=checkNotNull(ledger.snapshot(draft.id))
    check(!done.busy&&done.failure==null&&done.committed&&calls==1)
    check(done.thread.messages.map{it.text}==listOf(input,"Привет!")&&saved.last().messages==done.thread.messages)
    println("PASS actual GenerationRunner fresh «Привет» → one controlled model request, persisted user + assistant")
}
