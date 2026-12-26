package dev.lumen.chat
import java.io.File
fun main(args:Array<String>){
    require(args.size==2)
    val source=File(args[0]).readText()
    val page=InlineWidgetMarkup.page(source,false)
    check(page.contains("sandbox=\"allow-scripts\""))
    check(!page.contains("allow-same-origin") && !page.contains("allow-forms"))
    check(page.contains("background:transparent"))
    check(page.contains("__lumenWidgetHeight"))
    check(!page.contains("В чате · без сети")&&!page.contains("Увеличить"))
    File(args[1]).writeText(page)
    println("PASS old exact circle in transparent numeric-height sandbox shell")
}
