package dev.lumen.chat
fun main(){
 val raw="Строение клетки:\n\n| Структура | Функция |\n|---|---|\n| Плазматическая мембрана | Защита и транспорт веществ |\n| Ядро | Хранит ДНК |\n\nКонец."
 val parts=MarkdownTables.split(raw)
 check(parts.size==3&&parts[0] is MarkdownTableSegment.Text&&parts[2] is MarkdownTableSegment.Text)
 val table=(parts[1] as MarkdownTableSegment.Table).table
 check(table.header==listOf("Структура","Функция"));check(table.rows==listOf(listOf("Плазматическая мембрана","Защита и транспорт веществ"),listOf("Ядро","Хранит ДНК")))
 val tricky="A | B | C\n:--- | :---: | ---:\nleft\\|right | `a|b` | ``c|d``\nshort | only\n\nAfter"
 val t=(MarkdownTables.split(tricky)[0] as MarkdownTableSegment.Table).table
 check(t.align==listOf(MarkdownTableAlign.LEFT,MarkdownTableAlign.CENTER,MarkdownTableAlign.RIGHT))
 check(t.rows[0]==listOf("left|right","`a|b`","``c|d``"));check(t.rows[1]==listOf("short","only",""))
 val fence="```markdown\n| A | B |\n|---|---|\n| x | y |\n```\n"
 check(MarkdownTables.split(fence)==listOf(MarkdownTableSegment.Text(fence)))
 check(MarkdownTables.preview(fence)==fence)
 val html="<html><script>let x = a|b;</script></html>"
 check(MarkdownTables.preview(html)==html)
 val p=MarkdownTables.preview(raw)
 check(p.contains("Таблица")&&p.contains("Плазматическая мембрана")&&!p.contains("|---|"))
 check(MarkdownTables.preview("| A | B |\n|--")=="Таблица…");check(MarkdownTables.preview("A | B\n--")=="Таблица…");check(MarkdownTables.preview("A | B\n")=="A | B\n")
 check(MarkdownTables.preview("Before\n| A")=="Before\nТаблица…")
 check(MarkdownTables.split("Not | a header\nordinary text")==listOf(MarkdownTableSegment.Text("Not | a header\nordinary text")))
 val many="| A | B |\n|---|---|\n"+(1..140).joinToString("\n"){"| $it | y |"}
 val big=(MarkdownTables.split(many).single() as MarkdownTableSegment.Table).table
 check(big.rows.size==100&&big.omittedRows==40)
 val huge="| A | B |\n|---|---|\n| "+"x".repeat(2200)+" | y |"
 val bounded=(MarkdownTables.split(huge).single() as MarkdownTableSegment.Table).table
 check(bounded.clippedCells&&bounded.rows[0][0].length<=2001)
 // In-cell TeX pipes are math, not column boundaries; even \| must remain a
 // TeX norm delimiter instead of being consumed as a GFM escaped pipe.
 val dollar='$'
 val formulaTable="| Выражение | Значение |\n|---|---|\n| \\(|x|\\) | Модуль |\n| $dollar|a|$dollar | Абсолютное значение |\n| \\(\\|x\\|\\) | Норма |\n| \\(P(A|B)\\) | Условная вероятность |"
 val formulas=(MarkdownTables.split(formulaTable).single() as MarkdownTableSegment.Table).table
 check(formulas.rows==listOf(
    listOf("\\(|x|\\)","Модуль"),
    listOf("$dollar|a|$dollar","Абсолютное значение"),
    listOf("\\(\\|x\\|\\)","Норма"),
    listOf("\\(P(A|B)\\)","Условная вероятность")
 )){formulas.rows.toString()}
 for(s in listOf("|x|","Модуль \\(|x|\\)","P(A | B)","$dollar|a|$dollar", "Выражение A | B"))
    check(MarkdownTables.preview(s)==s){"ordinary math/prose suppressed: $s"}
 val surplus=(MarkdownTables.split("| А | Б |\n|---|---|\n| 1 | 2 | 3 |").single() as MarkdownTableSegment.Table).table
 check(surplus.rows.single()==listOf("1","2 | 3"))
 val overflowRow=(1..20).joinToString(" | ",prefix="| ",postfix=" |")
 val overflow=MarkdownTables.split("| А | Б |\n|---|---|\n$overflowRow")
 check(overflow.last() is MarkdownTableSegment.Text&&(overflow.last() as MarkdownTableSegment.Text).text==overflowRow)
 // Measured-width policy retains readable grids and gives genuinely dense
 // comparison tables a real scroll-grid, not tiny compressed type.
 val four=MarkdownTable(List(4){"Данные"},List(4){MarkdownTableAlign.LEFT},listOf(List(4){"Текст"}))
 check(MarkdownTableLayoutPolicy.choose(table,345f,15f)==MarkdownTableLayout.GRID)
 check(MarkdownTableLayoutPolicy.choose(table,240f,24f)==MarkdownTableLayout.RECORDS)
 check(MarkdownTableLayoutPolicy.choose(four,320f,16f)==MarkdownTableLayout.RECORDS)
 check(MarkdownTableLayoutPolicy.choose(four,800f,16f)==MarkdownTableLayout.GRID)
 val dense=MarkdownTable(List(6){"Показатель"},List(6){MarkdownTableAlign.RIGHT},List(6){r->List(6){c->"${r+c}.5"}})
 check(MarkdownTableLayoutPolicy.choose(dense,320f,16f)==MarkdownTableLayout.SCROLL_GRID)
 check(MarkdownTableLayoutPolicy.choose(dense,1000f,16f)==MarkdownTableLayout.GRID)
 println("PASS math-pipe cells, no swallowed ordinary math preview, surplus/overflow data preserved, adaptive grid/records/dense-scroll modes")
 println("Markdown tables fixtures PASS: actual RU table, prose, alignment, escaped/code pipes, missing cells, fences/HTML, stream partial and limits")
}
