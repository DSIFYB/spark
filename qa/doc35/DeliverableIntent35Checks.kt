package dev.lumen.chat

import org.json.JSONArray
import java.io.File

fun main(args:Array<String>){
    val cases=JSONArray(File(args.single()).readText())
    fun task(text:String)=WorkTask(title="fixture",prompt=text,baseUrl="https://fixture.invalid/v1",model="deepseek-v4.1-flash-1214",reasoning="high",helperAvailableEfforts=listOf("high"),autoOutputs=true,parallelHelper=true)
    fun work(s:String,expected:Set<ArtifactFormat>){
        val actual=WorkDeliverables.requested(task(s))
        check(actual.files==expected.isNotEmpty()&&actual.required==expected){"Work $s -> $actual expected $expected"}
    }
    fun both(s:String,vararg expected:ArtifactFormat){
        work(s,expected.toSet())
        val actual=ChatArtifactIntent.parse(s)?.formats.orEmpty()
        check(actual==expected.toList()){ "Chat $s -> $actual expected ${expected.toList()}" }
    }
    for(id in listOf("D05","D06","D07")){
        val row=(0 until cases.length()).map(cases::getJSONObject).single{it.getString("id")==id}
        val primary=row.getString("prompt")
        val helper=row.getString("paired_helper_assignment").trimEnd('.').replace(". ",", ")
        both(primary,ArtifactFormat.DOCX)
        work(primary+"\nПодключи одного помощника на high, задача: "+helper,setOf(ArtifactFormat.DOCX))
    }
    val conversion="Преобразуй приложенный CSV в один DOCX"
    fun plan(format:String?)="""{"steps":[{"tool":"compose","title":"Compose","instruction":"Prepare confirmed content"}${if(format!=null)", {\"tool\":\"save_artifact\",\"title\":\"Save\",\"name\":\"result.$format\",\"format\":\"$format\"}" else ""}]}"""
    check(WorkPlan.parse(plan("docx"),task(conversion)).any{it.outputTarget?.format==ArtifactFormat.DOCX})
    check(runCatching{WorkPlan.parse(plan("csv"),task(conversion))}.isFailure)
    check(runCatching{WorkPlan.parse(plan(null),task(conversion))}.isFailure)
    both("Конвертируй файл data.csv в два файла: DOCX и PDF",ArtifactFormat.DOCX,ArtifactFormat.PDF)
    both("Convert the attached report.docx to one PDF and a CSV",ArtifactFormat.PDF,ArtifactFormat.CSV)
    both("Convert attachment.docx into PDF file and Markdown file",ArtifactFormat.PDF,ArtifactFormat.MD)
    both("Преобразуй приложенную таблицу в формат PDF",ArtifactFormat.PDF)
    both("Преобразуй приложенную таблицу в один результат.docx",ArtifactFormat.DOCX)
    both("Преобразуй приложенный PDF в один CSV",ArtifactFormat.CSV)
    both("Преобразуй данные в CSV в DOCX",ArtifactFormat.DOCX)
    both("Convert this object to JSON file",ArtifactFormat.JSON)
    both("Create a completed academic report DOCX",ArtifactFormat.DOCX)
    both("Создай учебный отчёт DOCX и PDF",ArtifactFormat.DOCX,ArtifactFormat.PDF)
    for(s in listOf("Объясни, как преобразовать CSV в DOCX", "Не преобразуй CSV в DOCX", "Преобразуй CSV в DOCX без файла", "Convert CSV to PDF, no files", "Объясни цитату «Конвертируй CSV в PDF»", "Напиши отчёт о формате DOCX", "Convert data to word count", "Convert attached CSV to PDF or DOCX", "Преобразуй приложенный CSV в текст", "Как создать DOCX?", "Объясни пример «Создай DOCX»", "Прочитай приложенный DOCX и объясни содержание", "Convert this object to JSON", "Преобразуй число 42 в JSON", "Преврати текст в HTML", "Convert the quoted phrase «CSV» to JSON"))work(s,emptySet())
    for(s in listOf("Объясни, как преобразовать CSV в DOCX", "Не преобразуй CSV в DOCX", "Преобразуй CSV в DOCX без файла", "Convert CSV to PDF, no files", "Объясни цитату «Конвертируй CSV в PDF»", "Convert data to word count", "Convert attached CSV to PDF or DOCX", "Преобразуй приложенный CSV в текст", "Convert this object to JSON", "Преобразуй число 42 в JSON", "Преврати текст в HTML", "Convert the quoted phrase «CSV» to JSON"))check(ChatArtifactIntent.parse(s)==null){"Chat unsafe $s"}
    val p="Преобразуй приложенный CSV в DOCX"
    work(p+". Не создавай файл. Подключи одного помощника на high, задача: проверить данные",emptySet())
    work(p+". Подключи одного помощника на high, задача: проверить данные. Не создавай файл",emptySet())
    work(p+". Подключи одного помощника на high, задача: проверить данные, не создавай файл",setOf(ArtifactFormat.DOCX))
    work("Объясни содержимое CSV. Подключи одного помощника на high, задача: подготовь DOCX",emptySet())
    work("Подключи одного помощника на high, задача: подготовь DOCX",emptySet())
    work(p+". Например, подключи одного помощника на high, задача: не создавай файл",emptySet())
    work(p+". Объясни команду «Подключи одного помощника на high, задача: не создавай файл»",emptySet())
    work("Создай report.docx и report.pdf, а также заметку note.md",setOf(ArtifactFormat.DOCX,ArtifactFormat.PDF,ArtifactFormat.MD))
    println("PASS: frozen D05-D07 solo and paired; RU/EN exact destinations, report nouns, helper scope, negative and existing explicit multi-format intent")
}
