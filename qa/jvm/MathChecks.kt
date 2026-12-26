package dev.lumen.chat

import java.io.File

fun main(args: Array<String>) {
    val math = "Площадь круга: \\(S=\\pi r^2\\).\nТест:\n\\[\\frac{x}{y}=\\sqrt{2}\\]"
    check(MathMarkup.hasMath(math))
    check(MathMarkup.hasMath("Оценка " + '$' + "x^2" + '$'))
    check(!MathMarkup.hasMath("Цена " + '$' + "12 и " + '$' + "15 за день."))
    check(!MathMarkup.hasMath("```kotlin\nval text = \"\\(x^2\\)\"\n```"))
    check(!MathMarkup.hasMath("`\\(x^2\\)`"))
    check(!MathMarkup.hasMath("\\(" + "a".repeat(4097) + "\\)"))
    println("PASS: common formulas detected; currency, code and over-limit expression kept plain")

    // Actual examples transcribed from the user's Samsung screenshots.
    val real = """**Задача:** найти площадь фигуры под графиком \(y = x^2\) на отрезке от \(0\) до \(1\).

Эта площадь вычисляется определённым интегралом:
\[
S=\int_{0}^{1} x^2\,dx
\]

Первообразная для \(x^2\) — это \(\frac{x^3}{3}\), поэтому:
\[
S=\left[\frac{x^3}{3}\right]_{0}^{1}
=\frac{1^3}{3}-\frac{0^3}{3}
=\frac{1}{3}
\]

**Ответ:** площадь равна \(\boxed{\frac{1}{3}}\) квадратной единицы."""
    val formulas = MathMarkup.parts(real).filter{it.tex != null}
    check(formulas.size == 8) { "Expected eight formula blocks, got ${formulas.size}" }
    check(formulas.count{it.display} == 2)
    formulas.forEach{check(NativeMath.parse(it.tex!!) != null){"Native parser failed ${it.tex}"}}
    val ast = NativeMath.parse("\\boxed{\\frac{1}{3}}")
    check(ast is NativeMath.Expr.Framed && ast.body is NativeMath.Expr.Frac)
    val integral=NativeMath.parse("S=\\int_{0}^{1}x^2\\,dx") as NativeMath.Expr.Row
    check(integral.items.any{it is NativeMath.Expr.Scripts && it.sub!=null && it.sup!=null})
    check(NativeMath.parse("\\sqrt[3]{x^2}") is NativeMath.Expr.Root)
    check(NativeMath.parse("\\unknown{a}")==null)
    check(NativeMath.parse("{".repeat(128)+"x"+"}".repeat(128))==null)
    check(NativeMath.parse("\\frac{1}{") == null)
    println("PASS: native AST parses actual Samsung inline math, integral, bounded evaluation, fraction & boxed answer; malformed/unsupported return explicit fallback")

    val assets = File("../app/src/main/assets/math")
    val bundle = MathMarkup.bundle { File(assets, it).readBytes() }
    check(!bundle.css.contains("url(fonts/") && bundle.css.contains("data:font/woff2;base64,"))
    val page = MathMarkup.page(math + "\nСравнение: <условие> & \"текст\".", false, 18f, true,
        bundle.css, bundle.js, bundle.sha, bundle.serif)
    check(page.count { it == '<' } > 15)
    check(page.contains("data-display=\"1\"") && page.contains("data-display=\"0\""))
    check(page.contains("&lt;условие&gt; &amp; &quot;текст&quot;"))
    check(!page.contains("<условие>"))
    check(page.contains("default-src 'none'") && page.contains("connect-src 'none'"))
    check(page.contains("frame-src 'none'") && page.contains("script-src 'sha256-"))
    check(!page.contains("src=\"http") && !page.contains("<link rel=\"stylesheet\""))
    check(page.contains("font-src data:") && page.contains("data:font/woff;base64,"))
    File(args.single(), "qa-math.html").writeText(page, Charsets.UTF_8)
    val realPage = MathMarkup.page(real,false,18f,true,bundle.css,bundle.js,bundle.sha,bundle.serif)
    check(realPage.contains("<strong>Задача:</strong>") && realPage.contains("<strong>Ответ:</strong>"))
    check(realPage.count{it=='<' }>15)
    check(realPage.split("data-display=").size-1==8)
    File(args.single(), "qa-samsung-math.html").writeText(realPage,Charsets.UTF_8)
    val darkPage = MathMarkup.page(real,true,22f,false,bundle.css,bundle.js,bundle.sha,bundle.sans)
    check(darkPage.contains("color:#F1F1EF;")&&darkPage.contains("font-size:22.0px"))
    println("PASS: Samsung fixture full page, mixed bold headings and all eight math segments; light/dark and size")
    // 0.6 regression: Samsung overflow, Unicode minus, narrow split-screen and a long chain.
    val equation="""x^3−3ax^2+3x=0 \Longleftrightarrow x(x^2−3ax+3)=0"""
    val asciiEquation="""x^3-3ax^2+3x=0 \Longleftrightarrow x(x^2-3ax+3)=0"""
    check(NativeMath.parse(equation)!=null&&NativeMath.parse(asciiEquation)!=null)
    val chain=(0..23).joinToString("+"){ "a_{$it}x^{$it}" }+"=0"
    val groups=NativeMath.breakGroups(checkNotNull(NativeMath.parse(chain)))
    check(groups.size>=24)
    val grouped=NativeMath.breakGroups(checkNotNull(NativeMath.parse("x(a+b+c)=y+z")))
    check(grouped.size==3) // do not split inside parentheses
    check(NativeMath.breakGroups(checkNotNull(NativeMath.parse("|x+y|=0"))).size==1)

    val wideInline=(0..15).joinToString("+"){ "b_{$it}" }+"=1"
    val responsive="""**Решение**

Преобразуем уравнение:

\[
$equation
\]

---

Следовательно, короткая формула \(x=0\) остаётся в строке.

\[
$asciiEquation
\]

Пример длинной суммы:
\[
$chain
\]
Слишком длинная непрерывная формула \($wideInline\) и следующая строка.

Проверка:
\[\int_0^1 x^2\,dx=\frac13\]

---

**Ответ:** \(\boxed{\frac{1}{3}}\)."""
    val resp= MathMarkup.page(responsive,false,22f,true,bundle.css,bundle.js,bundle.sha,bundle.serif)
    check(resp.split("<hr class=\"reply-divider\"").size-1==2)
    check(resp.contains("math-fit-viewport")&&resp.contains("__lumenMathFitHeight"))
    check(!resp.contains("overflow-x:auto"))
    check(MathMarkup.tightenProse("\n\nТекст\n\n\n",true,true)=="Текст")
    check(MathMarkup.isDivider("---")&&!MathMarkup.isDivider("x---y"))
    File(args.single(),"qa-responsive-math.html").writeText(resp,Charsets.UTF_8)
    File(args.single(),"qa-responsive-math-dark.html").writeText(MathMarkup.page(responsive,true,26f,false,bundle.css,bundle.js,bundle.sha,bundle.sans),Charsets.UTF_8)
    println("PASS: native Unicode/ASCII equation and responsive KaTeX fixture; no scroll rule; divider + spacing normalization")
    println("PASS: HTML escaping, inline bundled and hash-authorized script, offline-only CSP")
}
