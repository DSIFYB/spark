package dev.lumen.chat

import java.util.regex.PatternSyntaxException

private fun user(s:String)=listOf(ChatMessage("user",s))
fun main(args:Array<String>){
    if(args.singleOrNull()=="ordinary"){
        for(text in listOf("Привет","Как дела?","Расскажи о бактериях.","123+456","Hello","Explain the weather")){
            val m=user(text)
            check(!OptionalNativeChart.mayRequest(m)&&!OptionalNativeChart.requested(m))
            check(OptionalNativeChart.preparedOrNull(m)==null)
            check(ChatCapabilities.prepare(m)==m&&!ChatCapabilities.shouldPresentWidget(m))
            check(StreamPresentation.parse("Ответ модели",chartExpected=false).text=="Ответ модели")
        }
        check(OptionalNativeChart.isFence("spark-chart"))
        println("PASS ordinary Chat send preparation, stream projection and marker check without chart initialization")
        return
    }
    var called=false
    check(OptionalNativeChart.onRequest(user("Привет")){called=true; error("must not initialize chart")}==null&&!called)
    val chart=user("Построй график по точкам (0, 0), (1, 2)")
    check(OptionalNativeChart.mayRequest(chart)&&OptionalNativeChart.requested(chart))
    check(OptionalNativeChart.preparedOrNull(chart)!!.single().text.contains("Spark native chart"))
    check(ChatCapabilities.prepare(chart).single().text.contains("Spark native chart"))
    for(text in listOf("Show a line chart for points 1 and 2","Draw a bar graph of 1 and 2","Plot points 1 and 2","Построй столбчатую диаграмму для 1 и 2"))
        check(OptionalNativeChart.mayRequest(user(text))){"Missing gate: $text"}
    val linkage=NoClassDefFoundError("optional chart")
    val init=ExceptionInInitializerError()
    val regex=PatternSyntaxException("synthetic optional chart regex","(",0)
    for(failure in listOf(linkage,init,regex))check(OptionalNativeChart.onRequest(chart){throw failure}==null)
    val fatal=AssertionError("not optional")
    check(runCatching{OptionalNativeChart.onRequest(chart){throw fatal}}.exceptionOrNull()===fatal)
    val general=IllegalStateException("not optional")
    check(runCatching{OptionalNativeChart.onRequest(chart){throw general}}.exceptionOrNull()===general)
    println("PASS chart gate keeps explicit chart path, optional linkage/pattern fail closed; unrelated fatal/invariant errors propagate")
}
