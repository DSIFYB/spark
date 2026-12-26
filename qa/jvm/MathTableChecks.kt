package dev.lumen.chat

import java.io.File

fun main(args:Array<String>){
    // Reconstructed from the user's real 0.8 Samsung screenshot; the original TeX
    // isn't available, so both a nested stack and a ragged-row variant are tested.
    val header="""\text{Тип промежутков} & \text{Число таких } A & M(A) \text{ для одного такого } A \\ \hline"""
    val rest="""(3,3,1,1)&18&52\\
(3,2,2,1)&36&48\\
(2,2,2,2)&3&48"""
    val stack="""\begin{array}{c|c|c}
$header
(5,1,1,1)&12&51\\
\substack{(4,4\text{ в типе ниже})\\(4,2,1,1)}&36&50\\
$rest
\end{array}"""
    val ragged=stack.replace("""\substack{(4,4\text{ в типе ниже})\\(4,2,1,1)}""","""(4,4\text{ в типе ниже})\\[-.2em]
(4,2,1,1)""")
    val nested=stack.replace("""\substack{(4,4\text{ в типе ниже})\\(4,2,1,1)}""","""\begin{array}{c}(4,4\text{ в типе ниже})\\(4,2,1,1)\end{array}""")
    val gathered=stack.replace("""\substack{(4,4\text{ в типе ниже})\\(4,2,1,1)}""","""\begin{gathered}(4,4\text{ в типе ниже})\\(4,2,1,1)\end{gathered}""")
    val table=checkNotNull(MathTable.parse(stack))
    check(table.rows.size==6&&table.align==listOf('c','c','c')&&table.rules==setOf(1,2))
    check(table.rows[2].cells.first().rows.size==2)
    check(table.rows[2].cells.first().rows[0].any{it.text&&it.value==" в типе ниже"})
    check(table.rows[2].cells.first().rows[1].single().value=="(4,2,1,1)")
    check(table.rows[2].cells[1].rows.single().single().value=="36")
    check(table.rows[2].cells[2].rows.single().single().value=="50")
    check(MathTable.parse(ragged)!!.rows.size==7)
    check(MathTable.parse(ragged)!!.rows[2].cells[1].rows.single().isEmpty())
    check(MathTable.parse(nested)==table&&MathTable.parse(gathered)==table)
    val noRule=stack.replace("""\hline""","")
    check(MathTable.parse(noRule)!=null)
    val matrix="""\begin{array}{c|c}a&b\\c&d\end{array}"""
    check(MathTable.parse(matrix)==null)
    check(MathTable.parse("""\begin{pmatrix}a&b\\c&d\end{pmatrix}""")==null)
    check(MathTable.parse(stack.replace("(5,1,1,1)&12&51", """\multicolumn{3}{c}{Hi}"""))==null)
    check(MathTable.parse(stack.replace("(5,1,1,1)&12&51", "(5,1,1,1)&12&51&84"))==null)
    check(MathTable.parse(stack.replace("51", "51%comment"))==null)
    check(MathTable.parse(stack.replace("51", """\frac{51}{2}"""))!=null)
    check(MathTable.parse(stack.replace("51", """\text{51 \& 52}"""))!!.rows[1].cells[2].rows[0][0].value=="51 & 52")
    // Exact presentation only; full nested/mixed math and code stay untouched.
    val boxed="""\boxed{\frac{1}{3}}"""
    check(MathTable.presentationTex(boxed)=="""\frac{1}{3}""")
    check(MathTable.presentationTex(""" \displaystyle \boxed{\frac{1}{3}}. """)=="""\displaystyle \frac{1}{3}.""")
    check(MathTable.presentationTex("""x+\boxed{y}""")=="""x+\boxed{y}""")
    check(MathTable.presentationTex("""\boxed{y}+z""")=="""\boxed{y}+z""")
    check(MathTable.presentationTex("""\boxed{a""")=="""\boxed{a""")
    check(MathTable.presentationTex("""\text{\boxed{a}}""")=="""\text{\boxed{a}}""")
    check(NativeMath.parse(boxed) is NativeMath.Expr.Framed)
    check(NativeMath.parse(MathTable.presentationTex(boxed)) is NativeMath.Expr.Frac)
    val assets=File("app/src/main/assets/math")
    val bundle=MathMarkup.bundle{File(assets,it).readBytes()}
    val fixture="""искомая сумма
\[M(A)=\sum_B m(R)\]
равна
\[M(A)=\sum_{e,p} a_{e,p}\left(3-e+\binom{e}{2}-p\right).\quad (3)\]
Применяя (2)–(3) к пяти строкам таблицы промежутков, получаем:
\[
$stack
\]
В таблице использовано обычное обозначение типа промежутков; строка с \((4,2,1,1)\) относится именно к нему.
**Ответ:** \($boxed\).
\[\boxed{42}\]
Матрица:
\[$matrix\]
Контроль рамки внутри математического выражения: \(x+\boxed{y}\).
Код: `\(\boxed{a}\)`."""
    val expectedCount=MathMarkup.parts(fixture).count{it.tex!=null}
    val argsDir=File(args.single()).apply{mkdirs()}
    for(size in listOf(17f,22f,28f,34f))for(dark in listOf(false,true)){
        val html=MathMarkup.page(fixture,dark,size,true,bundle.css,bundle.js,bundle.sha,bundle.serif)
        check(html.contains("<table class=\"math-table\" role=\"table\">"))
        check(html.contains("<span class=\"math-cell-text\"> в типе ниже</span>"))
        check(html.contains("data-raw=\"\\(\\boxed{\\frac{1}{3}}\\)\">\\frac{1}{3}</span>"))
        check(html.contains("data-raw=\"\\(x+\\boxed{y}\\)\">x+\\boxed{y}</span>"))
        check(MathMarkup.parts(fixture).count{it.tex!=null}==expectedCount)
        File(argsDir,"table-${size.toInt()}-${if(dark)"dark" else "light"}.html").writeText(html)
    }
    val raggedPage=MathMarkup.page(fixture.replace(stack,ragged),false,20f,true,bundle.css,bundle.js,bundle.sha,bundle.serif)
    File(argsDir,"table-ragged.html").writeText(raggedPage)
    val injection=fixture.replace("Тип промежутков","Тип <script>alert(1)</script>")
    val escaped=MathMarkup.page(injection,false,20f,true,bundle.css,bundle.js,bundle.sha,bundle.serif)
    check(escaped.contains("Тип &lt;script&gt;alert(1)&lt;/script&gt;")&&!escaped.contains("<script>alert(1)</script>"))
    println("PASS: Samsung screenshot table (four equivalent layouts), native presentation AST, exact data mapping, no matrix rewrite, top-level box only, raw preserved, escaped HTML")
}
