package dev.lumen.chat

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream

/** Synthetic actual-writer fixture. No user source content. */
internal object StructuredWord120Fixture {
    val source="""
# Интегралы и матрицы: учебные примеры
Краткий справочник по двум темам. Сначала разбираем свойства матриц, затем применяем формулу Ньютона–Лейбница.

## 1. Матрицы
Матрица — прямоугольная таблица чисел. **Определитель** квадратной матрицы второго порядка позволяет проверить её обратимость.

| Обозначение | Значение | Результат |
|---|---|---|
| A | Матрица 2 × 2 | det A = −2 |
| B | Единичная матрица | det B = 1 |
| x | 0 < x < 1 | x² < x & x > 0 |

### Пример вычисления
$$\begin{pmatrix}1&2\\3&4\end{pmatrix}$$
Определитель: 1 · 4 − 2 · 3 = −2, поэтому A обратима.

- Умножать строку на число можно почленно.
- При перестановке двух строк знак определителя меняется.

[PAGE_BREAK]
## 2. Определённый интеграл
Интеграл связывает изменение первообразной на концах отрезка с площадью под графиком.

### Решённая задача
Найдём первообразную функции x²: $\frac{x^3}{3}$.
$$\int_{0}^{1}x^2\,dx=\frac{1}{3}$$
Проверка: производная x³/3 равна x². Значение интеграла положительно.

1. Найти первообразную.
2. Подставить верхний и нижний пределы.
3. Вычесть значения.

### Самопроверка
\[x^2+\sqrt{2}\]
Проверь, при каком x выражение равно 2 + √2.

**Итог:** обе задачи требуют аккуратной проверки исходных условий, а не угадывания результата.
""".trim()
    val unsupported="""
Неподдерживаемая формула: $\unsupportedfixture{abc}$.
Обычная строка: 中文 <тег> & Кириллица 🌙.
""".trim()
}
fun main(args:Array<String>){
    val output=File(args.single())
    Files.createDirectories(output.toPath())
    fun write(name:String,source:String,work:Boolean){
        val file=File(output,name)
        check(!file.exists()){"Fixture target already exists: $name"}
        val start=System.nanoTime()
        file.outputStream().use{ArtifactEncoding.write(ArtifactFormat.DOCX,source,it,workDocument=work)}
        val elapsed=(System.nanoTime()-start)/1_000_000.0
        val entries=mutableListOf<String>()
        ZipInputStream(file.inputStream()).use{zip->while(true){
            val e=zip.nextEntry?:break;entries+=e.name;zip.readBytes()
        }}
        check(entries.size==entries.distinct().size&&file.length()>0)
        println("Actual local writer $name: ${file.length()} bytes, ${"%.2f".format(java.util.Locale.ROOT,elapsed)} ms (host JVM, not device/model)")
    }
    val scientific="""
# Экспериментальная работа

## Результаты

| № | Наблюдение | Концентрация, мг/л | Статус |
| --- | :--- | --- | :---: |
| A | В контрольной серии измерение проводилось при постоянной температуре без видимого осадка. | 0,731 | Да |
| B | Экспериментальная серия выдержана в течение двадцати минут; осадок отсутствовал. | 2,014 | Да |

## Вывод

Значения приведены с одинаковой точностью. Экспериментальные данные являются синтетическим примером.
    """.trimIndent().trim()
    val tab=DocumentStructure.parse(scientific).blocks.filterIsInstance<DocumentStructure.Block.Table>().single()
    val geom=DocumentStructure.tableGeometry(tab,9638)
    check(geom.widths.sum()==9638&&geom.widths[1]>geom.widths[0]&&geom.widths[1]>geom.widths[2])
    check(geom.body[2]==DocumentStructure.TableAlignment.RIGHT&&geom.header[3]==DocumentStructure.TableAlignment.CENTER)
    val previewGeom=DocumentStructure.tableGeometry(tab,280,96)
    check(previewGeom.widths.sum()==384&&previewGeom.widths.all{it>=96})
    val wide=(0..1).map{List(12){listOf(DocumentStructure.Span("x"))}}
    val pdfGeom=DocumentStructure.tableGeometry(DocumentStructure.Block.Table(wide),497)
    check(pdfGeom.widths.sum()==497&&pdfGeom.widths.minOrNull()!!>=20)
    check(DocumentStyleGuidance.PROMPT in ArtifactFormat.DOCX.guidance&&DocumentStyleGuidance.PROMPT in ArtifactFormat.PDF.guidance)
    check(DocumentStyleGuidance.PROMPT !in ArtifactFormat.JSON.guidance)
    write("clean-science.docx",scientific,false)
    verifyPreparedDocument(File(output,"clean-science.docx"),ArtifactFormat.DOCX,scientific)
    println("PASS clean scientific default guidance and actual writer: exact adaptive widths, numeric alignment, min mobile scroll width, 12-column PDF geometry, semantic readback")
    val source=StructuredWord120Fixture.source
    check(source.contains("\\begin"))
    check(WorkDocumentText.normalize(ArtifactFormat.DOCX,source)==source)
    write("structured-math.docx",source,true)
    write("structured-chat.docx",source.replace("\n[PAGE_BREAK]\n","\n"),false)
    write("unsupported-math.docx",StructuredWord120Fixture.unsupported,true)
    for(bad in listOf("[PAGE_BREAK]\nA","A\n[PAGE_BREAK]","A\n[PAGE_BREAK]\n[PAGE_BREAK]\nB","A\u0000B")){
        check(runCatching{ArtifactEncoding.write(ArtifactFormat.DOCX,bad,ByteArrayOutputStream(),true)}.isFailure)
    }
    println("PASS actual structured DOCX Work+ordinary, unsupported-math visible fallback, invalid blank sections and controls rejected")
}
