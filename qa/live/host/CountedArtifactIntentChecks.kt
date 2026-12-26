package dev.lumen.chat

private val oldLivePrompt="Создай два настоящих файла DOCX и CSV. DOCX: краткий заголовок «Контрольный отчёт», отдельный абзац с точным кодом HOST_DOCX_VALUE_271 и таблица с числами 17 и 42. CSV: заголовок item,value, строки alpha,17 и beta,42. Не меняй контрольные значения."
private val baselineCompatible="Создай файлы DOCX и CSV на тему контрольных значений. DOCX: краткий заголовок «Контрольный отчёт», отдельный абзац с точной меткой HOST_DOCX_VALUE_271 и таблица с числами 17 и 42. CSV: заголовок item,value, строки alpha,17 и beta,42. Не меняй контрольные значения."
fun main(args:Array<String>){
    val batch=listOf(ArtifactFormat.DOCX,ArtifactFormat.CSV)
    check(ChatArtifactIntent.parse(baselineCompatible)?.formats==batch){"Baseline-compatible explicit file prompt failed"}
    if(args.singleOrNull()=="baseline"){
        check(ChatArtifactIntent.parse(oldLivePrompt)==null)
        println("BASELINE reproduced counted file routing failure; explicit QA alternative routes correctly")
        return
    }
    val yes=listOf(oldLivePrompt,"Создай два файла: DOCX и CSV.","Подготовь мне 2 отдельных файла DOCX и CSV.",
        "Create two actual files DOCX and CSV.","Prepare 2 real files: DOCX and CSV.",
        "Создай три готовых файла DOCX, CSV и MD.")
    for(q in yes) {
        val expected=if(q.contains("MD"))batch+ArtifactFormat.MD else batch
        check(ChatArtifactIntent.parse(q)?.formats==expected){"Counted output failed: $q"}
    }
    val no=listOf("Объясни, как создать два настоящих файла DOCX и CSV.","Создай два примера DOCX и CSV.",
        "Создай два настоящих файла DOCX или CSV.","Создай два настоящих файла DOCX и CSV без файлов.",
        "Расскажи о двух настоящих файлах DOCX и CSV.","Создай заметку «два настоящих файла DOCX и CSV».",
        "Создай два настоящих файла о форматах DOCX и CSV.",
        "Create two samples DOCX and CSV.")
    for(q in no)check(ChatArtifactIntent.parse(q)?.isBatch!=true){"False batch intent: $q"}
    check(!ChatArtifact.needsCurrentEvidence(oldLivePrompt))
    // New counted artifact intent is still an explicitly local document task.
    // Even an existing manual research selection must not leak its source.
    val local="Создай два настоящих файла DOCX и CSV из приложенного документа, только по содержимому файла."
    val private=ChatAttachment(newLocalId(),"input.docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document",18,"PRIVATE_LOCAL_MARK")
    val turn=listOf(ChatMessage("user",local,attachments=listOf(private)))
    check(ChatArtifactIntent.parse(local)?.formats==batch)
    val scope=DocumentTurnScope.resolve(turn,true,ResearchMode.WEB)
    check(scope.localOnly&&!scope.mixedPublicArtifact&&!scope.allowPublic(local))
    println("PASS counted file routes, explicit English/Russian, negative/ambiguous/quoted/no-file prompts, private document remains local")
}
