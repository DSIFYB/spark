package dev.lumen.chat

fun main(){
    val tick=96.toChar().toString()
    val two=tick.repeat(2)
    val three=tick.repeat(3)
    val reply="Готово. Файл создан.\r\n\r\n**Содержимое "+tick+"app.js"+tick+":**\r\n"+two+
        "js\r\nconsole.log(\"hello\");\r\n"+two+"\r\n\r\nЕсли нужно, могу изменить формат."
    val blocks=WorkAnswerMarkup.blocks(reply)
    check(blocks.size==3&&blocks[1] is WorkAnswerMarkup.Block.Code)
    val code=blocks[1] as WorkAnswerMarkup.Block.Code
    check(code.language=="js"&&code.source=="console.log(\"hello\");\r\n")
    val first=WorkAnswerMarkup.lines((blocks[0] as WorkAnswerMarkup.Block.Prose).raw)
    check(first.first().runs.joinToString(""){it.text}=="Готово. Файл создан.")
    check(first.first().runs.none{it.bold})
    val title=first.last().runs
    check(title.joinToString(""){it.text}=="Содержимое app.js:")
    check(title.all{it.bold}&&title.single{it.code}.text=="app.js")
    check(first.size==3&&first[1].runs.isEmpty())
    check(WorkAnswerMarkup.lines((blocks[2] as WorkAnswerMarkup.Block.Prose).raw).single().runs.none{it.bold})
    println("PASS Work screenshot: paired double fence and inline code inside bold title; exact CRLF code retained, body regular and blank lines bounded")

    val script="const raw = '***';\n| key | value |\n| --- | --- |\n| abc | def |\n"
    val complex="# План\n\n- **Шаг**: \\(x+1\\)\n\n"+three+"js\n"+script+three+"\n\n| A | B |\n|---|---|\n| 1 | 2 |\n\n\\[x^2 + 1\\]\n"
    val parts=WorkAnswerMarkup.blocks(complex)
    check((parts[1] as WorkAnswerMarkup.Block.Code).source==script)
    check(WorkAnswerMarkup.lines((parts[0] as WorkAnswerMarkup.Block.Prose).raw).first().heading==1)
    val list=WorkAnswerMarkup.lines((parts[0] as WorkAnswerMarkup.Block.Prose).raw).last().runs
    check(list.first().text=="• "&&list.any{it.bold&&it.text=="Шаг"}&&list.single{it.math}.text=="\\(x+1\\)")
    check(MarkdownTables.split((parts[2] as WorkAnswerMarkup.Block.Prose).raw).any{it is MarkdownTableSegment.Table&&it.table.rows==listOf(listOf("1","2"))})
    check(MathMarkup.parts((parts[2] as WorkAnswerMarkup.Block.Prose).raw).any{it.display&&it.tex=="x^2 + 1"})
    check(WorkAnswerMarkup.blocks(two+"js\nno closing").single() is WorkAnswerMarkup.Block.Prose)
    val ambiguous=WorkAnswerMarkup.blocks(two+"js\n"+three+"txt\n"+two+"\n"+three+"\n")
    check(ambiguous.size==2&&(ambiguous[1] as WorkAnswerMarkup.Block.Code).source==two+"\n")
    val unpaired=WorkAnswerMarkup.lines("literal **unclosed and "+tick+"unclosed").single().runs.joinToString(""){it.text}
    check(unpaired=="literal **unclosed and "+tick+"unclosed")
    val inline=WorkAnswerMarkup.lines("Use "+two+"a*b"+two+" and x_y.").single().runs
    check(inline.single{it.code}.text=="a*b"&&inline.none{it.bold||it.italic})
    val dollars='$'.toString().repeat(2)
    val protected=two+"a "+tick+dollars+"x"+dollars+tick+" **raw**"+two
    check(WorkAnswerMarkup.displayBlocks(protected).single()==WorkAnswerMarkup.DisplayBlock.Text(protected))
    val source=WorkAnswerMarkup.lines(protected).single().runs.single()
    check(source.code&&!source.math&&!source.bold&&source.text==protected.removeSurrounding(two))
    val display=WorkAnswerMarkup.displayBlocks(protected+"\n\n"+dollars+"y"+dollars)
    check(display.size==2&&display[1]==WorkAnswerMarkup.DisplayBlock.Formula(dollars+"y"+dollars))
    val links=WorkAnswerMarkup.lines("[Docs](https://example.org/a) [unsafe](javascript:alert)").single().runs.joinToString(""){it.text}
    check(links=="Docs (https://example.org/a) [unsafe](javascript:alert)")
    val long="a".repeat(160001)+"end"
    check(WorkAnswerMarkup.lines(long).single().runs.joinToString(""){it.text}==long)
    println("PASS Work boundaries: exact code pipes/stars, valid normal table and math survive, unmatched formatting remains literal, no preview clipping")
}
