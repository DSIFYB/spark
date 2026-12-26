package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

private object NoFileIo:ContentResolver() {
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}

private val chapters=listOf(
    Triple("Постановка цели","Разделяйте критерии результата и примеры желаемого ответа. Для отчёта запишите аудиторию, горизонт решений и единицы измерения.",
        "Если нужен обзор, не требуйте прогноз без данных. Сначала опишите, какие вопросы должен закрыть итог."),
    Triple("Границы контекста","Передавайте только материалы, без которых нельзя решить задачу. Укажите даты и отдельно назовите документы, которые заменяют прежние версии.",
        "Когда два источника противоречат друг другу, приведите оба и попросите обозначить причину расхождения."),
    Triple("Примеры нужного ответа","Короткий пример задаёт формат лучше длинного списка пожеланий. Включите пример, где часть сведений намеренно отсутствует.",
        "Не используйте эталонный ответ как дополнительный источник фактов: пример объясняет структуру, но не содержание."),
    Triple("Неоднозначные требования","Попросите сформулировать допущения рядом с результатом. Явно укажите, какие различия меняют решение и требуют уточнения.",
        "Если единицы сравнения не определены, сначала согласуйте, относится показатель к человеку, процессу или всему отделу."),
    Triple("Работа с таблицами","У таблицы должны быть заголовки, понятные единицы и логический порядок строк. Данные разных периодов не объединяйте без метки.",
        "Не заменяйте отсутствующие значения нулями: пустая ячейка означает отсутствие данных, а ноль является измеренным значением."),
    Triple("Проверка расчётов","Определите правило округления заранее и пересчитайте промежуточный результат. Не смешивайте доли и процентные пункты.",
        "Например, при четырёх успешных переходах из пяти доля равна \\(\\frac{4}{5}\\), а не размеру прироста относительно прошлого месяца."),
    Triple("Актуальность источников","Для меняющихся фактов сохраняйте дату проверки и ссылку на документ, в котором найден показатель. Уточняйте версию найденного шаблона.",
        "Различайте дату публикации отчёта и дату описанного события: они могут относиться к разным периодам."),
    Triple("Негативные сценарии","Проверьте, как сформулированный запрос ведёт себя при пустых данных, противоречии дат и недостаточном числе примеров.",
        "Одного положительного ответа мало: тест должен показывать, что способ работы не скрывает недостаток входных сведений."),
    Triple("Редактура фрагмента","При правке выделяйте только нужный диапазон. Не изменяйте согласованные заголовки, подписи к таблицам и исходные цифры.",
        "После правки проверьте исходную версию и серию изменений: точное сравнение надёжнее визуального впечатления."),
    Triple("Оценка полезности","Проверяйте документ на задаче, для которой он написан: читатель должен уметь назвать решение и основания для него.",
        "Чёткое описание одного ограничения полезнее абстрактного перечня всех мыслимых исключений."),
    Triple("Передача результата","Дайте файлу имя, по которому можно понять предмет работы и статус версии. Структурированное оглавление упрощает навигацию.",
        "Перед отправкой откройте приложенный файл, проверьте последний раздел и повторно прочитайте изменённый фрагмент.")
)

private fun longSource() = buildString {
    appendLine("# Как проверять запросы к моделям")
    appendLine("Рабочий справочник: от постановки цели до выдачи проверяемого результата.")
    chapters.forEachIndexed { index, (title,rule,example) ->
        if(index>0)appendLine("\n[PAGE_BREAK]\n")
        appendLine("## ${index+1}. $title")
        appendLine(rule)
        appendLine()
        appendLine("### Как применить")
        appendLine(example)
        appendLine()
        appendLine("| Этап | Контроль |")
        appendLine("| --- | --- |")
        appendLine("| Проверка | **Проверка** |")
        appendLine("| Проверка | Сверить: $title |")
        appendLine()
        appendLine("1. Записать наблюдение с точной ссылкой на фрагмент.")
        appendLine("2. Сравнить вывод с ожидаемым результатом.")
        appendLine("Итог раздела: $title.")
    }
}.trim().replace("\n","\r\n")

private const val w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
private const val m="http://schemas.openxmlformats.org/officeDocument/2006/math"
private fun Element.nodes(ns:String,tag:String):List<Element>{
    val nodes=getElementsByTagNameNS(ns,tag)
    return List(nodes.length){nodes.item(it) as Element}
}
private fun xml(file:File)=ZipFile(file).use{zip->
    check(listOf("word/document.xml","word/styles.xml","word/footer1.xml","word/numbering.xml").all{zip.getEntry(it)!=null})
    zip.getInputStream(zip.getEntry("word/document.xml")).use{
        DocumentBuilderFactory.newInstance().apply{isNamespaceAware=true}
            .newDocumentBuilder().parse(it).documentElement
    }
}
private data class Projected(val value:String,val slices:List<DocumentStructure.SourceSlice>){
    fun select(raw:String,range:DocumentStructure.SourceRange,a:Int,b:Int)=DocumentAnchor.locate(raw,range,value,a,b,slices)
}
private fun renderLiteral(spans:List<DocumentStructure.Span>,prefix:String=""):Projected{
    val text=StringBuilder(prefix);val slices=mutableListOf<DocumentStructure.SourceSlice>()
    for(span in spans){
        for(slice in span.sourceSlices)slices.add(slice.copy(visibleStart=text.length+slice.visibleStart))
        text.append(if(span.math==null)span.text else DocumentStructure.mathText(span.math!!))
    }
    return Projected(text.toString(),slices)
}

private fun exactAnchors(){
    val raw="# Заголовок\r\n\r\n  11. Повтор 🌙 **Повтор** и `code` и \\* Повтор \\(x^2\\)\r\n"+
        "| X | Y |\r\n| --- | --- |\r\n| A \\| B | B |"
    val p=DocumentStructure.parse(raw,withSourceSlices=true)
    val lineIndex=p.blocks.indexOfFirst{it is DocumentStructure.Block.Paragraph&&it.listId>0}
    val line=p.blocks[lineIndex] as DocumentStructure.Block.Paragraph
    val vis=renderLiteral(line.spans,"11. ")
    val within=p.ranges[lineIndex]
    val first=raw.indexOf("Повтор")
    val second=raw.indexOf("Повтор",first+1)
    val a=vis.value.indexOf("Повтор");val b=vis.value.indexOf("Повтор",a+1)
    check(vis.select(raw,within,a,a+6)==DocumentStructure.SourceRange(first,first+6))
    check(vis.select(raw,within,b,b+6)==DocumentStructure.SourceRange(second,second+6))
    // A long block may be split into multiple laid-out portions. Only the
    // selected occurrence in the continuation portion is eligible.
    val tail=Projected(vis.value.substring(b),DocumentAnchor.slice(vis.slices,b,vis.value.length))
    check(tail.select(raw,within,0,6)==DocumentStructure.SourceRange(second,second+6))
    check(vis.select(raw,within,0,3)==null) // synthetic ordinal
    check(vis.select(raw,within,b-1,b+3)==null) // breaks across hidden bold delimiter
    val moon=vis.value.indexOf("🌙")
    check(vis.select(raw,within,moon,moon+2)?.let{raw.substring(it.start,it.end)}=="🌙")
    check(vis.select(raw,within,moon+1,moon+2)==null) // not half a surrogate pair
    val code=vis.value.indexOf("code")
    check(vis.select(raw,within,code,code+4)?.let{raw.substring(it.start,it.end)}=="code")
    val escaped=vis.value.indexOf('*')
    check(vis.select(raw,within,escaped,escaped+1)==null)
    val math=vis.value.indexOf("x^(2)")
    check(math>=0&&vis.select(raw,within,math,math+5)==null) // rendered only
    val table=p.blocks.last() as DocumentStructure.Block.Table
    val cell=renderLiteral(table.rows[1][0])
    check(cell.value=="A | B")
    check(cell.select(raw,p.ranges.last(),2,3)==null) // escape inside table
    val selected=checkNotNull(cell.select(raw,p.ranges.last(),4,5))
    check(selected.start==raw.lastIndexOf("| B |")-2&&raw.substring(selected.start,selected.end)=="B")
    check(cell.select(raw.replaceRange(selected.start,selected.end,"C"),p.ranges.last(),4,5)==null) // stale rendered content
    val other=renderLiteral(table.rows[1][1])
    check(other.select(raw,p.ranges.last(),0,1)?.start==raw.lastIndexOf("B")) 
}

fun main(args:Array<String>){
    exactAnchors()
    val out=File(args.single()).apply{mkdirs()}
    val home=Files.createTempDirectory("spark-doc-select-").toFile()
    try{
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoFileIo)
        val store=ArtifactStore(ctx);val versions=DocumentVersionStore(ctx)
        val raw=longSource();check(raw.length in 6000..20000)
        val origin=DocumentOrigin(DocumentOriginKind.WORK,"55bb4bcc-5235-4440-8d75-d22737811226","2df0397f-d8eb-4a05-8b2f-4fb99868926f")
        val src=EditableDocumentSource(origin,"Prompt-analysis.docx",ArtifactFormat.DOCX,raw,chatArtifactDigest(raw))
        val h1=versions.read(src)
        val parsed=DocumentStructure.parse(raw,withSourceSlices=true);check(parsed.blocks.count{it==DocumentStructure.Block.PageBreak}==10)
        val tables=parsed.blocks.indices.filter{parsed.blocks[it] is DocumentStructure.Block.Table}
        val table=parsed.blocks[tables[8]] as DocumentStructure.Block.Table
        val span=table.rows[1][1].single();check(span.bold&&span.text=="Проверка")
        val selected=checkNotNull(DocumentAnchor.locate(raw,parsed.ranges[tables[8]],span.text,0,span.text.length,span.sourceSlices))
        val selection=checkNotNull(DocumentEditPolicy.capture(src,h1,1,raw,1,selected.start,selected.end,false))
        val replacement="Сверка"
        val proposal=DocumentProposal(selection,replacement)
        check(DocumentEditPolicy.apply(src,h1,1,raw,2,proposal)==null)
        val edited=checkNotNull(DocumentEditPolicy.apply(src,h1,1,raw,1,proposal))
        check(edited==raw.substring(0,selected.start)+replacement+raw.substring(selected.end))
        val first=store.prepare(ArtifactFormat.DOCX,src.name,raw,true)
        val original=first.file.readBytes()
        val h2=checkNotNull(versions.append(src,h1,1,edited,DocumentEditKind.MANUAL,verifySource={true},now=1))
        check(h2.head==2&&versions.read(src)==h2&&h2.sourceAt(src,1)==raw&&h2.sourceAt(src,2)==edited)
        check(versions.append(src,h1,1,edited,DocumentEditKind.MANUAL,verifySource={true},now=2)==null)
        val second=store.prepare(ArtifactFormat.DOCX,versions.filename(src,2),h2.sourceAt(src,2)!!,true)
        check(original.contentEquals(first.file.readBytes()))
        val from=xml(first.file);val to=xml(second.file)
        val headings=from.nodes(w,"p").filter{it.nodes(w,"pStyle").firstOrNull()?.getAttributeNS(w,"val")=="Heading1"}
        check(headings.map{it.textContent}==chapters.mapIndexed{i,c->"${i+1}. ${c.first}"})
        check(from.nodes(w,"br").count{it.getAttributeNS(w,"type")=="page"}==10)
        check(from.nodes(w,"tblHeader").size==11&&from.nodes(w,"numPr").size==22&&from.nodes(m,"f").size==1)
        check(from.nodes(w,"t").count{it.textContent=="Проверка"}==33)
        val target=from.nodes(w,"tbl")[8].nodes(w,"tr")[1].nodes(w,"tc")[1].nodes(w,"t").single()
        check((target.parentNode as Element).nodes(w,"b").size==1)
        check(target.textContent=="Проверка")
        target.textContent=replacement
        from.normalize();to.normalize()
        check(from.isEqualNode(to)) // no XML change except one selected text node
        first.file.copyTo(File(out,"prompt-analysis-v1.docx"),overwrite=true)
        second.file.copyTo(File(out,"prompt-analysis-v2.docx"),overwrite=true)
        println("PASS exact visual coordinates: repeats, pagination, CRLF/Unicode, heading/list/code/table markup, escapes and math fail closed.")
        println("PASS verified Work DOCX: 11 meaningful sections with ten genuine Word page breaks, native headings/tables/lists/fraction; v1 intact; v2 changes exactly one bold XML text node. ${raw.length} source units.")
    }finally{home.deleteRecursively()}
}
