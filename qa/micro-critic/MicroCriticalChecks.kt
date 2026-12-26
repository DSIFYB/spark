package dev.lumen.chat

/** Independent deterministic probes; compiles only the test against exact application JAR. */
fun main() {
    val a = SparkActivityTrail
    fun g(raw: String) = a.generation(raw)
    fun w(raw: String) = a.workEvent(raw)
    fun expectGeneration(raw: String, kind: SparkActivityTrail.Kind, mark: SparkActivityTrail.Mark) {
        val step = checkNotNull(g(raw)) { "Missing generation presentation for $raw" }
        check(step.kind == kind && step.mark == mark && step.ru.isNotBlank() && step.en.isNotBlank()) { "Wrong state: $step" }
    }
    val now = 1760000000000L
    val raw = listOf(
        GenerationProgress("Private model thinking: TASK_SECRET", now),
        GenerationProgress("POST https://example.com/v1/chat/completions", now + 1),
        GenerationProgress("Модель формулирует поисковые запросы", now + 2),
        GenerationProgress("Ищу источники в интернете", now + 3),
        GenerationProgress("Ищу источники в интернете", now + 4),
        GenerationProgress("Читаю публичную страницу", now + 5),
        GenerationProgress("Текст страницы получен", now + 6),
        GenerationProgress("Формирую ответ", now + 7)
    )
    val approved = visibleGenerationProgress(raw)
    check(approved.map { it.label } == listOf("Формулирую поисковые запросы", "Ищу источники в интернете", "Читаю публичную страницу", "Текст страницы получен", "Формирую ответ"))
    check(approved.map { it.at } == listOf(now + 2, now + 3, now + 5, now + 6, now + 7))
    expectGeneration("Обдумываю", SparkActivityTrail.Kind.THINK, SparkActivityTrail.Mark.OBSERVED)
    expectGeneration("Ищу источники в интернете", SparkActivityTrail.Kind.SEARCH, SparkActivityTrail.Mark.OBSERVED)
    expectGeneration("Читаю публичную страницу", SparkActivityTrail.Kind.READ, SparkActivityTrail.Mark.OBSERVED)
    expectGeneration("Текст страницы получен", SparkActivityTrail.Kind.READ, SparkActivityTrail.Mark.DONE)
    expectGeneration("Создаю файл", SparkActivityTrail.Kind.FILE, SparkActivityTrail.Mark.OBSERVED)
    expectGeneration("Калькулятор вернул ошибку", SparkActivityTrail.Kind.CALCULATE, SparkActivityTrail.Mark.FAILED)
    check(g("Обдумываю: user secret") == null && g("Файл готов (не подтверждено)") == null)
    val started = checkNotNull(w("Локальный терминал: начато."))
    val failed = checkNotNull(w("Локальный терминал: не выполнено."))
    val saved = checkNotNull(w("Файл сохранён: private-name.docx · 123 байт."))
    check(started.kind == SparkActivityTrail.Kind.CODE && started.mark == SparkActivityTrail.Mark.OBSERVED)
    check(failed.kind == SparkActivityTrail.Kind.CODE && failed.mark == SparkActivityTrail.Mark.FAILED)
    check(saved.kind == SparkActivityTrail.Kind.FILE && saved.mark == SparkActivityTrail.Mark.DONE && "private-name" !in saved.toString())
    check(w("Локальный терминал: выполнено по словам модели.") == null && w("Отклонённая команда без выполнения") == null)
    check(a.activeStep(failed, listOf(started, failed)) == listOf(started, failed))
    val active = a.activeStep(started, listOf(saved, started.copy(at=now)))
    check(active.size == 2 && active[0] == saved && active[1].at == now && active[1].mark == SparkActivityTrail.Mark.ACTIVE)
    val repeated = a.compact(listOf(started, started, failed, started, started))
    check(repeated == listOf(started, failed, started))
    val bounded = a.window(List(39) { saved.copy(at=now+it) })
    check(bounded.steps.size == SparkActivityTrail.VISIBLE_LIMIT && bounded.hidden == 39-SparkActivityTrail.VISIBLE_LIMIT && bounded.firstAt == now && bounded.steps.last().at == now+38)
    var monotonic=6_000L
    val tracker=WorkLiveTracker { monotonic }
    tracker.begin(WorkLivePhase.WAITING,"Подготовка результата")
    monotonic+=2000L; tracker.signal(false)
    check(tracker.snapshot().let{it.phase==WorkLivePhase.WAITING&&it.modelActivity==null&&it.secondsSinceSignal==null})
    tracker.observe(WorkLiveModelActivity.REASONING)
    check(tracker.snapshot().let{it.phase==WorkLivePhase.RECEIVING&&it.modelActivity==WorkLiveModelActivity.REASONING&&it.secondsSinceSignal==0L})
    monotonic+=1200L;tracker.observe(WorkLiveModelActivity.OUTPUT);tracker.observe(WorkLiveModelActivity.REASONING)
    check(tracker.snapshot().modelActivity==WorkLiveModelActivity.OUTPUT)
    tracker.begin(WorkLivePhase.LOCAL,"Чтение файла");tracker.observe(WorkLiveModelActivity.REASONING)
    check(tracker.snapshot().let{it.phase==WorkLivePhase.LOCAL&&it.modelActivity==null&&it.secondsSinceSignal==null})
    tracker.begin(WorkLivePhase.WAITING,"Новый запрос")
    check(tracker.snapshot().modelActivity==null)
    println("PASS chronology/typed labels: actual read/search/write/failed command; no model copy, filename payload or invented success; compact active row and bounded history")

    val t=SparkDesignTokens.Type
    check(t.UI_FONT == "fonts/golos.ttf" && t.SANS_READING_FONT == t.UI_FONT)
    check(t.REGULAR == 460 && t.CONTROL_WEIGHT in 560..700 && t.PROGRESS_WEIGHT in 590..730)
    check(t.TITLE_WEIGHT in 650..790 && t.HEADING in t.TITLE_WEIGHT..820 && t.ANSWER_HEADING_WEIGHT in 650..790)
    check(t.READING_FONT == "fonts/source-serif.ttf" && t.MONO_FONT == "fonts/ibm-plex-mono.ttf")
    check(t.BODY_SP == 16f && t.COMPOSER_SP == 15f && t.DOCK_SP <= 13f)
    val s=SparkDesignTokens.Shape
    check(s.TAP_DP >= 48 && s.DOCK_DP in 48..54 && s.HEADER_DP in 52..60)
    check(s.CONTROL_RADIUS_DP in 12..17 && s.PANEL_RADIUS_DP in 16..22 && s.COMPOSER_RADIUS_DP in 24..29)
    check(SparkDesignTokens.Motion.duration(140, reducedMotion=true) == 0L)
    check(SparkDesignTokens.Motion.duration(140, reducedMotion=false) == 140L)
    println("PASS type and layout tokens: prior Golos 460, distinct weights, Book/mono intact, compact radius changes, 48dp touch and motion gate")

    val timer = SparkTimerCardPresentation
    check(timer.timeText(3600001L)=="1:00:01" && timer.timeText(3599001L)=="1:00:00" && timer.timeText(59999L)=="01:00")
    check(timer.timeText(-1L)=="00:00" && timer.timeText(1L)=="00:01")
    check(timer.fraction(4_000L,10_000L) == .4f && timer.fraction(-100L,10_000L)==0f && timer.fraction(99_000L,10_000L)==1f)
    for(mask in 0..15) check(timer.eligible(mask and 1 != 0,mask and 2 != 0,mask and 4 != 0,mask and 8 != 0)==(mask==15))
    check(timer.nextDelay(10_050,10_000)==950L && timer.nextDelay(11_001,10_000)==0L)
    check(timer.dial(false,1_000L,11_000L,2_000L,true)==null)
    check(timer.dial(true,1_000L,11_000L,999L,true)==null)
    check(timer.dial(true,1_000L,11_000L,11_000L,true)==null)
    val sweeping=checkNotNull(timer.dial(true,1_000L,11_000L,2_500L,true))
    val static=checkNotNull(timer.dial(true,1_000L,11_000L,2_500L,false))
    check(sweeping.secondsAngle==9f&&static.secondsAngle==6f&&sweeping.fractionLeft==.85f)
    check(timer.nextSweepDelay(true,true,sweeping,10_980L,11_000L)==20L)
    check(timer.nextSweepDelay(false,true,sweeping,2_500L,11_000L)==null)
    check(timer.nextSweepDelay(true,false,sweeping,2_500L,11_000L)==null)
    check(timer.nextReadDelay(11_000L,10_800L,11_000L)==0L)
    check(timer.nextReadDelay(11_000L,11_000L,11_000L)==1000L)
    println("PASS timer presentation: verified receipt only, true monotonic dial, reduced motion and deadline; clamped seconds and no tight poll loop")
    val table=MarkdownTable(listOf("Дата","Замеры, м"),listOf(MarkdownTableAlign.LEFT,MarkdownTableAlign.RIGHT),listOf(
        listOf("2026-12-01","−3,5"),listOf("2026-12-02","5.0"),listOf("2026-12-04","0.75")
    ))
    val plot=checkNotNull(SparkDateSeries.from(table))
    check(plot.points.size==3 && plot.firstDate=="2026-12-01" && plot.lastDate=="2026-12-04")
    check(plot.points[0]==SparkDateSeries.Point(0f,0f) && plot.points[1].x in .3333f..0.334f && plot.points[1].y==1f && plot.points[2]==SparkDateSeries.Point(1f,.5f))
    listOf(table.copy(rows=table.rows.reversed()),table.copy(rows=table.rows.dropLast(1)+listOf(listOf("2026-12-04","1,234"))),
           table.copy(rows=table.rows.dropLast(1)+listOf(listOf("2026-12-04","NaN"))),table.copy(omittedRows=1),table.copy(clippedCells=true),
           table.copy(header=listOf("Дата","")),table.copy(header=listOf("Название","Значение"))).forEach{check(SparkDateSeries.from(it)==null)}
    check(SparkDateSeries.plotFits(320f,16f) && !SparkDateSeries.plotFits(240f,24f) && !SparkDateSeries.plotFits(Float.NaN,16f))
    println("PASS date plot: numbers and actual date spacing retained; no inferred point for mixed, incomplete, duplicate, ambiguous or narrow table")
    smoothRevealCritical()
}
