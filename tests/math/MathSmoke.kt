package dev.lumen.chat

import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

fun main(args: Array<String>) {
    fun checkNear(actual: Double, expected: Double) = check(abs(actual - expected) < 1e-8) { "$actual != $expected" }
    checkNear(CircleGeometry.area(6), 36*PI)
    checkNear(CircleGeometry.circumference(6), 12*PI)
    checkNear(CircleGeometry.chord(6, 0), 12.0)
    checkNear(CircleGeometry.chord(6, 50), 2*sqrt(27.0))
    checkNear(CircleGeometry.chord(6, -50), CircleGeometry.chord(6, 50))
    checkNear(CircleGeometry.offset(6, 120), 5.4)
    check(!MathMarkup.hasMath("""Цена $5 и $15"""))
    check(!MathMarkup.hasMath("В коде "+Char(96)+"\$x\$"+Char(96)))
    check(!MathMarkup.hasMath("\\[незакрытая"))
    check(!MathMarkup.hasMath("**обычный текст**"))
    val examples = listOf("""\[\int x^2\,dx=\frac{x^3}{3}+C\]""", """\[\int_0^1 x^2\,dx=\frac13\]""",
        """\(y=x^2\)""","""$\alpha+1$""","""$$\sqrt{9}=3$$""")
    examples.forEach { check(MathMarkup.hasMath(it)) { "not recognized: $it" } }
    val raw = "**Пример формул**\n\n" + examples.joinToString("\n") +
        "\nБезопасный текст: <script>window.__unexpectedRun=true</script>\n" +
        """\(\notAFormula{1}\)"""
    val assets = File("app/src/main/assets/math")
    val bundle = MathMarkup.bundle { File(assets, it).readBytes() }
    check(!bundle.css.contains("url(fonts/"))
    val output = MathMarkup.page(raw, true, 17f, true, bundle.css, bundle.js, bundle.sha, bundle.serif)
    check(output.contains("Безопасный текст: &lt;script&gt;"))
    check(output.contains("script-src 'sha256-"+bundle.sha+"'"))
    check(output.contains("connect-src 'none'"))
    File(args.single()).writeText(output)
    println("Math delimiter / code and geometry calculations PASS; render fixture saved.")
}
