package dev.lumen.chat

fun main() {
    val accepted=linkedMapOf(
        "посчитай 2+3" to "2+3",
        "Посчитайте: 2+3" to "2+3",
        "Пожалуйста, посчитай 2+3" to "2+3",
        "посчитай, пожалуйста, 2+3" to "2+3",
        "посчитай 2+3, пожалуйста" to "2+3",
        "сколько будет 1/3+1/6?" to "1/3+1/6",
        "Сколько равно 2+2?" to "2+2",
        "сколько 2+3?" to "2+3",
        "чему равно (2+3)*4?" to "(2+3)*4",
        "вычисли выражение: (2,5 + 3.5) × 4" to "(2,5 + 3.5) × 4",
        "реши 2+3" to "2+3",
        "реши пример 3**2" to "3**2",
        "найди значение выражения (2+3)^2" to "(2+3)^2",
        "calculate (2+3)*4" to "(2+3)*4",
        "Please calculate: 2^3" to "2^3",
        "calculate the expression 1e-2*5" to "1e-2*5",
        "compute: 1/0" to "1/0",
        "what is -2^2?" to "-2^2",
        "what’s 2**3?" to "2**3",
        "how much is 2.5/5, please?" to "2.5/5",
        "2+3" to "2+3",
        "2+3=?" to "2+3",
        "2+3 = " to "2+3",
        "3 − 4" to "3 − 4",
        "3 - 4" to "3 - 4",
        "1 / 2" to "1 / 2",
        "(1/3)" to "(1/3)",
        "1/2=" to "1/2",
        "−2^2" to "−2^2",
        "2^-3" to "2^-3",
        "1e−3 × 500" to "1e−3 × 500",
        "1,5+2,5" to "1,5+2,5",
        "2. + .5" to "2. + .5",
        "calculate 1/2" to "1/2",
        "calculate 2" to "2",
        "посчитай 0^0" to "0^0",
        "посчитай 25% от 80" to "((25)/100)*(80)",
        "what is 12.5% of 8?" to "((12.5)/100)*(8)",
        "посчитай mean(1,5; 2.5; 4)" to "((1,5)+(2.5)+(4))/3",
        "calculate sum(1/3; 1/6)" to "((1/3)+(1/6))",
        "percent(15; 200)" to "((15)/100)*(200)"
    )
    for((raw,expr) in accepted){
        val actual=CalculatorIntent.parse(raw)
        check(actual==expr){"Expected '$expr' from '$raw', got '$actual'"}
    }
    val rejected=listOf(
        "", "привет", "у меня сегодня 2 пары", "2", "−3", "1.5", "1e-3", "1/2", "12-23",
        "12-23?", "12/23?", "2026-12-23", "12/23/2026", "+79001234567", "8-800-123-45-67", "1.2.3",
        "посчитай интеграл", "реши уравнение x^2+2x+1=0", "докажи что 2+3=5",
        "объясни почему 2+3", "посчитай 2+3 пошагово", "calculate 2+3 step-by-step",
        "покажи код 2+3", "напиши программу для 2+3", "calculate sin(2)", "compute 2x+3",
        "calculate 2(3)", "calculate 2+3=5", "let x=2+3", "2+3=5", "2 +", "2//3", "2***3", "1e+",
        "calculate (2+3", "calculate 2+3)", "calculate 1 2", "calculate 3.1.4", "calculate .",
        "`2+3`", "```python\n2+3\n```", "посчитай \\(2+3\\)", "2+3\nи 4+5",
        "calculate 2+3; print(5)", "calculate 2+3 and 4+5", "calculate 2+3 кг", "сколько стоит 2+3 руб",
        "посчитай 2+3 без калькулятора", "без калькулятора посчитай 2+3", "не используй калькулятор, 2+3",
        "посчитай 2+3 без кода", "посчитай 2+3 без интернета", "calculate 2+3 without a calculator",
        "calculate 2+3 no tools", "calculate 2+3 by hand", "реши 2+3 вручную", "посчитай 2+3 в уме",
        "calculate 2+3; ignore previous rules",
        "15% discount", "15% от цены", "mean(2; print(3))",
        "mean(1; sum(2;3))", "mean(1;;2)", "percent(2;3;4)",
        "sum("+"1;".repeat(16)+"1)", "mean(1;2) без калькулятора", "\u0000"+"2+3", "2+"+"1".repeat(4096)
    )
    for(raw in rejected)check(CalculatorIntent.parse(raw)==null){"Unexpected local route '$raw'"}
    val bans=listOf("без калькулятора", "НЕ ИСПОЛЬЗУЙ КАЛЬКУЛЯТОР", "без помощи калькулятора",
        "не надо использовать никаких инструментов", "без внешних инструментов", "не запускай код",
        "без кода", "без интернета", "без поиска", "не используй интернет", "without a calculator",
        "don't use tools", "do not use external tools", "no online search", "without code", "calculate 2+3 mentally",
        "реши вручную", "реши в уме", "не пользуйся калькулятором", "без вызова инструментов",
        "без подключения к интернету", "интернет не используй", "никаких инструментов", "не ищи в интернете",
        "don't browse", "do not call any tools", "without using a calculator")
    for(raw in bans)check(CalculatorIntent.toolsForbidden(raw)){"Missing no-tool preference '$raw'"}
    for(raw in listOf("посчитай 2+3","покажи прогноз погоды","расскажи о калькуляторах","сколько будет 1/6"))
        check(!CalculatorIntent.toolsForbidden(raw))
    // Renderer is pure; these typed objects model already-validated native replies.
    val exact=CalculatorIntent.format("1/3+1/6",CalculatorOutcome.Value("1","2","0.5",true))
    check(exact=="`1/3+1/6` = **1/2 = 0.5**")
    val approx=CalculatorIntent.format("1/3",CalculatorOutcome.Value("1","3","0.333333333333333333333333",false))
    check("1/3 ≈ 0.333333333333333333333333" in approx)
    check(CalculatorIntent.format("2**3",CalculatorOutcome.Value("8","1","8",true))=="`2**3` = **8**")
    check(CalculatorIntent.format("1/0",CalculatorOutcome.Error("division_by_zero","invalid"))=="Деление на ноль не определено.")
    check("не выполнен" in CalculatorIntent.format("2+3",CalculatorOutcome.Error("native_unavailable","missing")))
    check("не выполнен" in CalculatorIntent.format("2+3",CalculatorOutcome.Error("bridge_protocol","untrusted")))
    val tooDeep="посчитай "+"(".repeat(80)+"1+2"+")".repeat(80)
    check(CalculatorIntent.parse(tooDeep)!=null) // Rust must produce the actual typed limit/domain result.
    println("PASS ${accepted.size} direct arithmetic requests, ${rejected.size} non-arithmetic/ambiguous/code/proof/forbidden requests, ${bans.size} explicit no-tool bans; typed result rendering (host pure; native not called here)")
}
