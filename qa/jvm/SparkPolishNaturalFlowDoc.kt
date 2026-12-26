package dev.lumen.chat

import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/** Synthetic *content-volume* fixture, not model-written academic prose.
 * No PAGE_BREAK tokens: a separate renderer must demonstrate natural flow.
 * Tests the actual production Word serializer against long structured text. */
fun main(args:Array<String>){
    val out=File(args.single()).apply{mkdirs()}
    val subjects=listOf("Цель работы", "Ограничения", "Подготовка входных данных", "Проверка формата", "Вычисления", "Таблицы", "Работа с источниками", "Сохранение версий", "Обработка ошибок", "Контроль результата", "Повторная проверка", "Передача документа")
    val operations=listOf("проверить исходный текст", "описать выбранные критерии", "сопоставить результаты", "обозначить исключения", "зафиксировать неизменённые данные", "проверить промежуточный результат", "указать подтверждённое ограничение", "сохранить итоговую запись")
    val text=buildString {
        appendLine("# Длительный рабочий документ: синтетическая проверка структуры")
        appendLine()
        for((sectionIndex,subject) in subjects.withIndex()){
            appendLine("## ${sectionIndex+1}. $subject");appendLine()
            for((paragraphIndex,operation) in operations.withIndex()){
                appendLine("Этап ${sectionIndex+1}.${paragraphIndex+1}: $operation. В этом контрольном примере раздел посвящён теме «$subject». Для каждой записи сохраняются понятный заголовок, самостоятельный абзац и связь с предыдущим шагом. Перед завершением участник проверяет соответствие поставленным условиям, отмечает возможные ограничения и не подменяет подтверждённый результат предположением. Если данные изменились, новая версия сохраняется отдельно, а исходный текст остаётся доступен для проверки и сопоставления. Именно последовательное выполнение перечисленных операций позволяет выявить пропуск поля, ошибку разметки или потерю текста при переходе между страницами.")
                appendLine()
            }
            appendLine("| Критерий | Контрольное значение |")
            appendLine("| --- | --- |")
            appendLine("| Раздел | ${sectionIndex+1} |")
            appendLine("| Уникальный идентификатор | FLOW-${sectionIndex+1} |")
            appendLine()
            appendLine("1. Проверить запись.")
            appendLine("2. Сохранить результат.")
            appendLine()
        }
        append("## Завершение\n\nПоследний проверочный маркер FLOW-END-261.")
    }
    val words=Regex("""[\p{L}\p{M}\p{N}]+""").findAll(text).count()
    check(words>=5000&&text.length<=WorkDocumentText.limit(ArtifactFormat.DOCX)&&WorkDocumentText.PAGE_BREAK !in text)
    val doc=File(out,"natural-flow-261.docx")
    doc.outputStream().use{ArtifactEncoding.write(ArtifactFormat.DOCX,text,it,workDocument=true)}
    ZipFile(doc).use{zip->
        val entry=checkNotNull(zip.getEntry("word/document.xml"))
        val db=DocumentBuilderFactory.newInstance().apply{isNamespaceAware=true;setFeature("http://apache.org/xml/features/disallow-doctype-decl",true)}.newDocumentBuilder()
        val dom=zip.getInputStream(entry).use(db::parse)
        val ns="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        val xmlText=dom.documentElement.textContent
        for(n in 1..subjects.size)check("FLOW-$n" in xmlText)
        check("FLOW-END-261" in xmlText)
        check(dom.getElementsByTagNameNS(ns,"tbl").length==subjects.size)
        val breaks=dom.getElementsByTagNameNS(ns,"br")
        check((0 until breaks.length).none{(breaks.item(it) as org.w3c.dom.Element).getAttributeNS(ns,"type")=="page"})
    }
    println("PASS production DOCX natural-flow source: $words words, ${text.length} UTF-16 units, ${subjects.size} actual tables/sections, final marker retained, no explicit page break. Render externally to determine pagination.")
}
