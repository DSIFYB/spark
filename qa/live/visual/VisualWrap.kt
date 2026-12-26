package dev.lumen.chat
import java.io.File
import org.json.JSONObject
fun main(args:Array<String>){
    for(dir in args.map(::File)){
        for(source in dir.listFiles().orEmpty().filter{it.name.endsWith(".widget.txt")}){
            val code=source.readText()
            val id=source.name.substringBefore('.')
            val export=WidgetProtocol.exportFile(code)?:continue
            File(dir,id+".html").writeText(InlineWidgetMarkup.page(code,false))
            File(dir,id+".dark.html").writeText(InlineWidgetMarkup.page(code,true))
            File(dir,id+".export.json").writeText(JSONObject().put("extension",export.extension).put("bytes",export.content.toByteArray().size).toString())
        }
    }
}
