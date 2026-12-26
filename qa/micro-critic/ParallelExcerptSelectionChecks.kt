package dev.lumen.chat
fun main(){
    val select=ParallelExcerptSelection::select
    val menu="[overview](https://example.com/o) [help](https://example.com/h) [index](https://example.com/i) ".repeat(9)
    val fact="Optical calibration: the instrument measures wavelength using the reference frequency. The exact numerical reading is 73.2 MHz."
    val first="Optical calibration and reference frequency are described in the official report."
    val noisy=menu+" General navigation."
    fun pick(query:String,title:String,parts:List<String>,expected:String){
        val chosen=select(query,title,parts)
        check(chosen==expected)
        check(chosen.length<=600&&parts.any{it.contains(chosen)}){"Selection stitched unrelated passages"}
    }
    pick("optical calibration reference frequency exact numerical reading","Optical calibration",listOf(noisy,fact),fact)
    pick("optical calibration reference frequency","Optical calibration",listOf(first,fact),first)
    pick("точность калибровки частота","Точность калибровки",listOf("Навигация | меню | архив | вход | справочник | каталог | назад","Точность калибровки зависит от того, какая опорная частота прибора использована."),"Точность калибровки зависит от того, какая опорная частота прибора использована.")
    val dataTable="""| Calibration item | Reference frequency | Unit |
|---|---:|---|
| Optical calibration | 73.2 | MHz |
| Reported uncertainty | 0.1 | MHz |"""
    pick("optical calibration reference frequency reported uncertainty","Calibration report",listOf(noisy,dataTable),dataTable)
    val noTable=select("optical calibration frequency", "Calibration report",listOf(noisy,"| Fruit | Count |\n|--|--|\n| Apples | 6 |"))!!
    check(noTable in noisy)
    val merged=menu+"\n"+fact
    val late=select("optical calibration reference frequency exact numerical reading","Optical calibration",listOf(merged))!!
    check(fact in late&&late.length<=600&&late in merged)
    val unrelated="Completely unrelated text with five distinct words about a garden."
    val noEvidence=select("optical calibration frequency", "Optical calibration",listOf(noisy,unrelated))!!
    check(noEvidence in noisy&&fact !in noEvidence)
    val split=listOf("first evidence passage","second evidence passage")
    val kept=select("unrelated", "Page", split)!!
    check(kept in split)
    val emoji="🙂".repeat(900)+"\n"+fact
    val chosen=select("optical calibration frequency exact numerical", "", listOf(emoji))!!
    check(chosen.length<=600&&chosen in emoji&&!chosen.first().isLowSurrogate()&&!chosen.last().isHighSurrogate())
    println("PASS 9 exact-selection cases: late evidence, preserve relevant first, Russian, late within single excerpt, absent evidence, no stitching, UTF-16")
}
