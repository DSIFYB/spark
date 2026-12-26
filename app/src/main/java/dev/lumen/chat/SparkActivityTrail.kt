package dev.lumen.chat

/** Small presentation vocabulary for observed activity, never private reasoning,
 * provider payloads, workspace paths, queries, or arbitrary model step titles. */
internal object SparkActivityTrail {
    enum class Kind { WAIT, THINK, WRITE, SEARCH, READ, FILE, CODE, CHECK, CALCULATE, PLACE, CLOCK, TEAM, STOP, ERROR }
    enum class Mark { OBSERVED, DONE, FAILED, ACTIVE }

    data class Step(val kind:Kind,val ru:String,val en:String,val mark:Mark=Mark.OBSERVED,val at:Long?=null) {
        fun label(english:Boolean)=if(english)en else ru
    }

    private fun step(k:Kind,ru:String,en:String,mark:Mark=Mark.OBSERVED)=Step(k,ru,en,mark)
    val waiting=step(Kind.WAIT,"Жду ответа…","Waiting for a reply…")
    val preparing=step(Kind.WAIT,"Готовлю ответ…","Preparing an answer…")
    val quiet=step(Kind.WAIT,"Жду продолжения ответа…","Waiting for more of the reply…")
    val writing=step(Kind.WRITE,"Пишу ответ","Writing an answer")
    val reasoning=step(Kind.THINK,"Обдумываю","Thinking")
    private val searching=step(Kind.SEARCH,"Ищу источники в интернете","Searching the web")
    private val reading=step(Kind.READ,"Читаю публичную страницу","Reading a public page")
    private val read=step(Kind.READ,"Текст страницы получен","Page text received",Mark.DONE)
    private val planning=step(Kind.WRITE,"Готовлю план","Preparing a plan")
    private val searchPlan=step(Kind.SEARCH,"Формулирую поисковый запрос","Preparing a search query")
    private val review=step(Kind.CHECK,"Проверяю результат","Checking the result")
    private val writingFile=step(Kind.FILE,"Записываю файл","Writing a file")
    private val calculating=step(Kind.CALCULATE,"Вычисляю","Calculating")
    private val ready=step(Kind.CHECK,"Ответ готов","Answer ready",Mark.DONE)
    private val searchCount=Regex("""^(?:(?:Получено|Найдено) ([0-9]{1,3}) источников|Найдено источников: ([0-9]{1,3})\.)$""")
    private val searchRound=Regex("""^Интернет-поиск: шаг ([1-9][0-9]?)$""")
    private val planCount=Regex("""^План готов: ([1-9][0-9]?) поисковых запросов$""")
    private val teamEvent=Regex("""^Агент ([1-9][0-9]?) (начал поручение\.|завершил поручение\.|остановлен\.|не завершил поручение\. Результаты остальных сохраняются\.)$""")

    /** Accept only labels already emitted by the app-owned generation ledger. */
    fun generation(label:String):Step? {
        val s=label.trim().trimEnd('…')
        return when(s){
            "Готовлю ответ"->preparing
            "Обдумываю"->reasoning
            "Формирую ответ"->writing
            "Ищу источники в интернете"->searching
            "Читаю публичную страницу"->reading
            "Текст страницы получен"->read
            "Читаю локальный файл"->step(Kind.READ,s,"Reading a local file")
            "Текст файла получен"->step(Kind.READ,s,"File text received",Mark.DONE)
            "Текст не извлечён"->step(Kind.READ,s,"No text extracted",Mark.FAILED)
            "Ищу в локальном файле"->step(Kind.READ,s,"Searching a local file")
            "Поиск в файле завершён"->step(Kind.READ,s,"File search complete",Mark.DONE)
            "Проверяю локальный файл"->step(Kind.READ,s,"Inspecting a local file")
            "Сведения о файле получены"->step(Kind.READ,s,"File information received",Mark.DONE)
            "Составляю план исследования"->step(Kind.WRITE,s,"Preparing a research plan")
            "Формулирую поисковые запросы"->step(Kind.SEARCH,s,"Preparing search queries")
            "Ищу город","Ищу города"->step(Kind.PLACE,s,"Finding locations")
            "Получаю прогноз погоды"->step(Kind.PLACE,s,"Getting the weather forecast")
            "Строю маршрут"->step(Kind.PLACE,s,"Calculating a route")
            "Вычисляю выражение"->step(Kind.CALCULATE,s,"Calculating an expression")
            "Расчёт готов"->step(Kind.CALCULATE,s,"Calculation complete",Mark.DONE)
            "Округляю точную дробь до целого"->step(Kind.CALCULATE,s,"Rounding an exact fraction")
            "Отбрасываю дробную часть"->step(Kind.CALCULATE,s,"Taking the integer part")
            "Выполняю следующий шаг расчёта"->step(Kind.CALCULATE,s,"Calculating the next step")
            "Калькулятор вернул ошибку"->step(Kind.CALCULATE,s,"Calculation failed",Mark.FAILED)
            "Готовлю содержимое файла","Готовлю содержимое файлов"->step(Kind.WRITE,s,"Preparing file contents")
            "Исправляю формат документа"->step(Kind.WRITE,s,"Correcting document format")
            "Создаю изображение"->step(Kind.FILE,s,"Generating an image")
            "Изображение готово"->step(Kind.FILE,s,"Image ready",Mark.DONE)
            "Создаю файл"->step(Kind.FILE,s,"Creating a file")
            "Создаю файлы"->step(Kind.FILE,s,"Creating files")
            "Файл готов"->step(Kind.FILE,s,"File ready",Mark.DONE)
            "Готовлю выражение для расчёта"->step(Kind.CALCULATE,s,"Preparing an expression")
            "Сохраняю заметку"->step(Kind.FILE,s,"Saving a note")
            "Заметка сохранена"->step(Kind.FILE,s,"Note saved",Mark.DONE)
            "Читаю сохранённые заметки"->step(Kind.READ,s,"Reading saved notes")
            "Проверяю расписание"->step(Kind.CLOCK,s,"Checking the schedule")
            "Назначаю ежедневный прогноз"->step(Kind.CLOCK,s,"Scheduling a daily forecast")
            "Прогноз назначен"->step(Kind.CLOCK,s,"Forecast scheduled",Mark.DONE)
            "Отменяю ежедневный прогноз"->step(Kind.CLOCK,s,"Cancelling a forecast")
            "Прогноз отменён"->step(Kind.CLOCK,s,"Forecast cancelled",Mark.DONE)
            "Назначаю таймер"->step(Kind.CLOCK,s,"Setting a timer")
            "Таймер запущен"->step(Kind.CLOCK,s,"Timer started",Mark.DONE)
            "Проверяю таймеры"->step(Kind.CLOCK,s,"Checking timers")
            else -> searchCount.matchEntire(s)?.let {
                val n=it.groupValues.drop(1).first(String::isNotEmpty)
                step(Kind.SEARCH,"Найдено источников: $n","Sources found: $n",Mark.DONE)
            } ?: searchRound.matchEntire(s)?.let { step(Kind.SEARCH,s,"Web search: step ${it.groupValues[1]}") }
              ?: planCount.matchEntire(s)?.let { step(Kind.WRITE,s,"Plan ready: ${it.groupValues[1]} search queries",Mark.DONE) }
        }
    }

    private val workActions=mapOf(
        "Список файлов" to step(Kind.FILE,"Смотрю рабочую папку","Listing workspace files"),
        "Чтение файла" to step(Kind.READ,"Читаю файл","Reading a file"),
        "Запись файла" to writingFile,
        "Правка файла" to step(Kind.FILE,"Правлю файл","Editing a file"),
        "Локальный терминал" to step(Kind.CODE,"Выполняю команду","Running a command"),
        "Поиск в интернете" to searching,
        "Чтение публичной страницы" to reading
    )

    /** Normalized status rows only. Full Work log/receipts are an explicit
     * secondary affordance. Even filenames in receipts cannot affect this UI. */
    fun workEvent(raw:String):Step? {
        val event=when(raw){
            "Открыта рабочая папка этого чата."->step(Kind.FILE,"Рабочая папка открыта","Workspace opened",Mark.DONE)
            "Получен сигнал рассуждения"->reasoning
            "Готовлю план"->planning
            "Готовлю ответ"->writing
            "Готовлю файлы"->step(Kind.WRITE,"Готовлю содержимое файлов","Preparing file contents")
            "Формулирую поисковый запрос","Сформирован запрос для новой темы поиска."->searchPlan
            "Проверяю результат"->review
            "Ищу источники в интернете."->searching
            "Читаю публичную страницу."->reading
            "Текст публичной страницы получен."->read
            "Ответ готов.","Текстовый ответ готов."->ready
            "Первая часть сохранена локально; файл ещё не готов."->step(Kind.FILE,
                "Черновик первой части сохранён","First section draft saved",Mark.DONE)
            else->null
        }
        if(event!=null)return event
        searchCount.matchEntire(raw)?.let {
            val n=it.groupValues.drop(1).first(String::isNotEmpty)
            return step(Kind.SEARCH,"Найдено источников: $n","Sources found: $n",Mark.DONE)
        }
        // These are exact prefixes/suffixes of app-owned successful result
        // receipts. Only the fact of completion is shown, never the payload.
        if(raw.startsWith("Прочитан выбранный документ: "))return step(Kind.READ,"Документ прочитан","Document read",Mark.DONE)
        if(raw.startsWith("Файл сохранён: "))return step(Kind.FILE,"Файл сохранён","File saved",Mark.DONE)
        if(raw.startsWith("Выполнен локальный Rust-расчёт: "))return step(Kind.CALCULATE,"Расчёт выполнен","Calculation complete",Mark.DONE)
        teamEvent.matchEntire(raw)?.let{
            val number=it.groupValues[1]
            return when(it.groupValues[2]){
                "начал поручение."->step(Kind.TEAM,"Агент $number начал поручение","Agent $number started")
                "завершил поручение."->step(Kind.TEAM,"Агент $number завершил поручение","Agent $number finished",Mark.DONE)
                else->step(Kind.TEAM,"Агент $number не завершил поручение","Agent $number did not finish",Mark.FAILED)
            }
        }
        val name=raw.substringBefore(": ")
        val operation=workActions[name]?:return null
        return when(raw.substringAfter(": ","")){
            "начато."->operation
            "завершено."->operation.copy(ru=when(name){
                "Список файлов"->"Список файлов получен"
                "Чтение файла"->"Файл прочитан"
                "Запись файла"->"Файл записан"
                "Правка файла"->"Файл изменён"
                "Локальный терминал"->"Команда завершена"
                "Поиск в интернете"->"Поиск завершён"
                else->"Страница прочитана"
            },en=workDoneLabel(name),mark=Mark.DONE)
            "не выполнено."->operation.copy(ru="$name: не выполнено",en=workDoneLabel(name,failed=true),mark=Mark.FAILED)
            else->null
        }
    }

    private fun workDoneLabel(name:String,failed:Boolean=false):String {
        val title=when(name){
            "Список файлов"->"File listing"
            "Чтение файла"->"File read"
            "Запись файла"->"File write"
            "Правка файла"->"File edit"
            "Локальный терминал"->"Command"
            "Поиск в интернете"->"Web search"
            else->"Page read"
        }
        return title+if(failed)" failed" else " finished"
    }

    fun workLocalStage(stage:String):Step?=workActions[stage]?:when(stage){
        "Подготовка"->preparing
        "Поиск источников"->searching
        "Чтение выбранного документа"->step(Kind.READ,"Читаю документ","Reading a document")
        "Сохранение файла"->step(Kind.FILE,"Сохраняю файл","Saving a file")
        "Рабочая папка"->step(Kind.FILE,"Открываю рабочую папку","Opening the workspace")
        "Терминал"->workActions["Локальный терминал"]
        "Вычисление"->calculating
        "Проверка результата"->review
        "Подготовка результата","Подготовка текста","Подготовка файлов"->step(Kind.WRITE,"Готовлю результат","Preparing the result")
        "Дополнительный агент","Работа команды"->step(Kind.TEAM,"Агенты выполняют поручения","Agents working")
        else->null
    }

    /** Only an actual running operation is animated. Do not mark the last
     * persisted success as active merely because the overall job is busy. */
    fun activeStep(current:Step,history:List<Step>):List<Step> {
        val live=current.copy(at=null)
        val last=history.lastOrNull()
        if(current.mark==Mark.DONE||current.mark==Mark.FAILED)return history
        val active=live.copy(mark=Mark.ACTIVE)
        return if(last?.ru==live.ru&&last.mark==Mark.OBSERVED)history.dropLast(1)+active.copy(at=last.at)
        else history+active
    }

    const val VISIBLE_LIMIT=12
    data class Window(val steps:List<Step>,val hidden:Int,val firstAt:Long?)
    fun window(steps:List<Step>):Window=
        Window(steps.takeLast(VISIBLE_LIMIT),(steps.size-VISIBLE_LIMIT).coerceAtLeast(0),steps.firstOrNull{it.at!=null}?.at)

    fun elapsed(seconds:Long,english:Boolean):String {
        val sec=seconds.coerceAtLeast(0)
        return if(sec<60)if(english)"${sec}s" else "$sec с"
        else if(english)"${sec/60}m ${sec%60}s" else "${sec/60} мин ${sec%60} с"
    }

    /** Compact per-turn history, only an adjacent repeated label is merged. */
    fun compact(steps:List<Step>):List<Step> {
        val result=ArrayList<Step>(steps.size)
        steps.forEach { if(result.lastOrNull()?.let { p->p.ru==it.ru&&p.mark==it.mark }!=true)result.add(it) }
        return result
    }
}
