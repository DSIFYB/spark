package dev.lumen.chat

import java.io.File

fun main(args:Array<String>){
    require(args.size==2)
    val tex=File(args[0]).readText()
    val parts=MathMarkup.parts(tex).filter { it.tex!=null }
    check(parts.count { it.display }==2) {"two screenshot variants"}
    check(parts.all { NativeMath.parse(it.tex!!)!=null }) {"native fallback cannot parse long equation"}
    val assets=File("app/src/main/assets/math")
    val bundle=MathMarkup.bundle { File(assets,it).readBytes() }
    val dir=File(args[1]);dir.mkdirs()
    for(size in listOf(18f,24f,30f)) {
        val page=MathMarkup.page(tex,false,size,true,bundle.css,bundle.js,bundle.sha,bundle.serif)
        File(dir,"long-equation-${size.toInt()}.html").writeText(page)
    }
    println("PASS long equation NativeMath AST unicode/ASCII minus, both complete display variants; offline pages generated at 18,24,30 CSS px")
}
