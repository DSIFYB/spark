package dev.lumen.chat
fun main(){
    val d='$'
    val tick=96.toChar().toString()
    val inline=tick.repeat(2)+"a "+tick+d+"notMath"+d+tick+" "+d+"alsoCode"+d+tick.repeat(2)
    val raw="Before "+inline+" after \\\\(x+1\\\\).\r\n~~~~js\r\nconsole.log('"+d+"code"+d+"')\r\n~~~\r\n~~~~\r\nEnd "+d+"y"+d
    // Kotlin source double-escaping fixture below uses a direct dollar formula.
    val actual="Before "+inline+" after "+d+"x+1"+d+".\r\n~~~~js\r\nconsole.log('"+d+"code"+d+"')\r\n~~~\r\n~~~~\r\nEnd "+d+"y"+d
    val parts=MathMarkup.parts(actual)
    check(parts.joinToString(""){it.raw}==actual)
    check(parts.filter{it.tex!=null}.map{it.tex}==listOf("x+1","y"))
    check(parts.filter{it.code}.map{it.codeText}==listOf(inline.removeSurrounding(tick.repeat(2)),"console.log('"+d+"code"+d+"')\r\n~~~\r\n"))
    check(!MathMarkup.hasMath(inline))
    val four=tick.repeat(4)
    val fenced=four+"md\r\n"+tick.repeat(3)+"\r\n"+d+"a"+d+"\r\n"+four
    check(!MathMarkup.hasMath(fenced))
    check(MathMarkup.parts(fenced).single().codeText==tick.repeat(3)+"\r\n"+d+"a"+d+"\r\n")
    println("PASS 1 — exact wide inline and variable fenced code boundaries, untouched CRLF source, real surrounding math only")
    val table="Before\r\n"+fenced+"\r\n\r\n| A | B |\r\n|---|---|\r\n| "+tick+"x\\|y"+tick+" | "+d+"|z|"+d+" |\r\n\r\nAfter"
    val segments=MarkdownTables.split(table)
    val t=segments.filterIsInstance<MarkdownTableSegment.Table>().single().table
    check(t.rows.single()==listOf(tick+"x\\|y"+tick,d+"|z|"+d))
    check((segments.first() as MarkdownTableSegment.Text).text.contains(fenced))
    check((segments.last() as MarkdownTableSegment.Text).text.contains("After"))
    println("PASS 2 — mixed CRLF code and table, literal escaped code pipes and math pipes, surrounding prose preserved")
}
