package dev.lumen.chat

import android.content.Context

/** Fake durable preferences, executes exact app implementation; no actual Android upgrade claim. */
fun main(){
    val context=Context()
    val visual=context.getSharedPreferences("spark_visual",Context.MODE_PRIVATE)
    val local=mapOf("accent_style" to "sage","answer_font" to "book","answer_size" to "21")
    for((key,value) in local)check(visual.edit().putString(key,value).commit())
    val theme=context.getSharedPreferences("theme-test",Context.MODE_PRIVATE)
    check(theme.edit().putString("theme","system").commit())
    check(SparkVisualStyle.current(context)==SparkAppearance.CLASSIC)
    check(!context.contains("spark_visual","appearance_style"))
    check(SparkVisualStyle.save(context,SparkAppearance.SIGNAL))
    val restarted=context.restarted()
    check(SparkVisualStyle.isSignal(restarted))
    for(d in listOf(false,true))check(SparkVisualStyle.palette(restarted,d)==SparkDesignTokens.palette(d))
    check(local.all{(k,v)->restarted.getSharedPreferences("spark_visual",Context.MODE_PRIVATE).getString(k,null)==v})
    check(restarted.getSharedPreferences("theme-test",Context.MODE_PRIVATE).getString("theme",null)=="system")
    context.failWrites=true
    check(!SparkVisualStyle.save(context,SparkAppearance.CLASSIC)&&SparkVisualStyle.isSignal(context))
    context.failWrites=false
    check(SparkVisualStyle.save(context,SparkAppearance.CLASSIC))
    check(!SparkVisualStyle.isSignal(context.restarted()))
    check(visual.edit().putString("appearance_style","future_style").commit())
    check(!SparkVisualStyle.isSignal(context.restarted()))
    println("PASS independent existing appearance/book/font-size/accent/system persists; failed saves don't replace choice")
}
