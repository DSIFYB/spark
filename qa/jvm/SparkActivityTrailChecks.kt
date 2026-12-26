package dev.lumen.chat

import dev.lumen.chat.SparkActivityTrail.Kind
import dev.lumen.chat.SparkActivityTrail.Mark
fun main() {
    val now=System.currentTimeMillis()
    val raw=listOf(
        GenerationProgress("Отправляю API-контекст",now-1000),
        GenerationProgress("Обдумываю",now),
        GenerationProgress("Модель формулирует поисковые запросы",now+1000),
        GenerationProgress("Ищу источники в интернете",now+2000),
        GenerationProgress("Получено 2 источников",now+3000),
        GenerationProgress("Читаю публичную страницу",now+4000),
        GenerationProgress("Текст страницы получен",now+5000),
        GenerationProgress("Формирую ответ",now+6000),
        GenerationProgress("raw provider thought PRIVATE_SENTINEL",now+7000)
    )
    val steps=visibleGenerationProgress(raw).mapNotNull{SparkActivityTrail.generation(it.label)?.copy(at=it.at)}
    with(SparkActivityTrail){
        check(steps.map{it.kind}==listOf(Kind.THINK,Kind.SEARCH,Kind.SEARCH,Kind.SEARCH,Kind.READ,Kind.READ,Kind.WRITE))
        check(steps.map{it.mark}==listOf(Mark.OBSERVED,Mark.OBSERVED,Mark.OBSERVED,Mark.DONE,Mark.OBSERVED,Mark.DONE,Mark.OBSERVED))
        check(steps[4].en=="Reading a public page"&&steps[5].en=="Page text received")
        check(steps.none{"PRIVATE_SENTINEL" in it.ru||"API" in it.ru})
        check(generation("Калькулятор вернул ошибку")?.mark==Mark.FAILED)
        check(generation("Internet http://example.test/") == null)
        println("PASS 1 — actual Chat/Agent search, reader, model output chronology; unknown/private labels never enter the timeline")
        val active=activeStep(writing,steps)
        check(active.dropLast(1)==steps.dropLast(1)&&active.last().mark==Mark.ACTIVE&&active.last().at==steps.last().at)
        check(activeStep(steps[5],steps.take(6))==steps.take(6))
        val interrupted=activeStep(quiet,steps)
        check(interrupted.size==steps.size+1&&interrupted.dropLast(1)==steps&&interrupted.last().kind==Kind.WAIT)
        check(steps.none{it.mark==Mark.ACTIVE})
        check(!ChatMessagePresentation.showHistoryStages(listOf("Обдумываю","Формирую ответ")))
        println("PASS 2 — only the latest operation may be active; completed/failed receipts remain terminal, quiet streams are not new reasoning")
        val work=listOf(
            "Попытка обращения к модели: PRIVATE_SENTINEL",
            "Получен сигнал рассуждения",
            "Список файлов: начато.",
            "Список файлов: завершено.",
            "Выполняется: PRIVATE_SENTINEL",
            "Чтение публичной страницы: начато.",
            "Чтение публичной страницы: не выполнено.",
            "Запись файла: начато.",
            "Файл сохранён: private-name.docx · 438 байт.",
            "Локальный терминал: завершено.",
            "Ответ готов."
        ).mapNotNull(::workEvent)
        check(work.map{it.kind}==listOf(Kind.THINK,Kind.FILE,Kind.FILE,Kind.READ,Kind.READ,Kind.FILE,Kind.FILE,Kind.CODE,Kind.CHECK))
        check(work[4].mark==Mark.FAILED&&work[6].mark==Mark.DONE&&work[7].mark==Mark.DONE)
        check(work[2].ru=="Список файлов получен"&&work[8].ru=="Ответ готов")
        check(work.none{"PRIVATE_SENTINEL" in it.ru||"private-name" in it.ru})
        check(workEvent("Локальный терминал: вывод секретного кода") == null)
        check(workEvent("Выполнен локальный Rust-расчёт: 2.")?.mark==Mark.DONE)
        check(workLocalStage("Поиск источников")?.kind==Kind.SEARCH&&workLocalStage("Чтение выбранного документа")?.kind==Kind.READ)
        check(workLocalStage("Рабочая папка /private/path") == null)
        println("PASS 3 — Work shows only allowlisted event evidence; failed stage, store receipt, terminal, and generic app text stay distinct")
        val many=(0 until 40).map { SparkActivityTrail.writing.copy(ru="Шаг $it",at=now+it*1000L) }
        val tail=window(many)
        check(tail.steps==many.takeLast(12)&&tail.hidden==28&&tail.firstAt==now)
        val current=activeStep(quiet,many)
        check(window(current).steps.last().mark==Mark.ACTIVE)
        check(compact(listOf(writing,writing,reasoning,writing)).size==3)
        check(elapsed(65,false)=="1 мин 5 с"&&elapsed(65,true)=="1m 5s")
        println("PASS 4 — bounded disclosure, retained chronological origin, visible active step, bilingual elapsed")
    }
    var ticks=1000L
    val tracker=WorkLiveTracker{ticks}
    tracker.observe(WorkLiveModelActivity.REASONING)
    check(tracker.snapshot().phase==WorkLivePhase.STARTING&&tracker.snapshot().modelActivity==null)
    tracker.begin(WorkLivePhase.WAITING,"План")
    tracker.signal(false)
    check(tracker.snapshot().phase==WorkLivePhase.WAITING&&tracker.snapshot().modelActivity==null)
    ticks+=2400
    tracker.observe(WorkLiveModelActivity.REASONING)
    check(tracker.snapshot().phase==WorkLivePhase.RECEIVING&&tracker.snapshot().modelActivity==WorkLiveModelActivity.REASONING)
    tracker.observe(WorkLiveModelActivity.OUTPUT)
    tracker.observe(WorkLiveModelActivity.REASONING)
    check(tracker.snapshot().modelActivity==WorkLiveModelActivity.OUTPUT)
    ticks+=2400
    tracker.begin(WorkLivePhase.WAITING,"Проверка")
    check(tracker.snapshot().modelActivity==null&&tracker.snapshot().secondsSinceSignal==null&&tracker.snapshot().elapsedSeconds==4L)
    tracker.signal(true)
    check(tracker.snapshot().phase==WorkLivePhase.RECEIVING&&tracker.snapshot().modelActivity==null)
    tracker.begin(WorkLivePhase.LOCAL,"Запись файла")
    tracker.observe(WorkLiveModelActivity.OUTPUT)
    check(tracker.snapshot().phase==WorkLivePhase.LOCAL&&tracker.snapshot().modelActivity==null)
    println("PASS 5 — Work observes real reasoning/output only in the current request; headers, elapsed time, stale/local events cannot invent it")
}
