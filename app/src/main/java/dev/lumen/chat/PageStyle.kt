package dev.lumen.chat

/** Closed format, persisted in the source so edits, recovery and exports agree. */
internal data class PageStyle(
    val font:String="sans",val points:Int=11,val margin:Int=20,
    val spacing:Int=120,val numbered:Boolean=true,val hideFirst:Boolean=false,val footer:String="right"
){
    init {
        require(footer in listOf("left","center","right"))
        require(font in fonts && points in 10..16 && margin in margins && spacing in intervals)
    }
    val marginTwips get()=(margin*14400+127)/254
    fun header()="[SPARK_PAGE $font $points $margin $spacing ${if(numbered)1 else 0}${if(hideFirst||footer!="right")" $footer ${if(hideFirst)1 else 0}" else ""}]\n"
    companion object{
        val fonts=listOf("sans","serif","mono")
        val margins=listOf(15,20,25,30)
        val intervals=listOf(100,115,120,150,200)
        const val GUIDE=" For PDF page styling only, put [SPARK_PAGE serif 14 20 150 1] on line one. Fields: sans/serif/mono, integer body pt 10-16, uniform margin mm 15/20/25/30, spacing percent 100/115/120/150/200, page numbers 1/0. Optional suffix before ]: alignment left/center/right and hide-first 1/0, e.g. [SPARK_PAGE serif 14 20 150 1 center 1]. Omit for defaults."
        private val pattern=Regex("""^\[SPARK_PAGE (sans|serif|mono) (1[0-6]) (15|20|25|30) (100|115|120|150|200) ([01])(?: (left|center|right) ([01]))?]\r?\n""")
        fun split(raw:String):Pair<PageStyle?,String>{
            if(!raw.contains("[SPARK_PAGE"))return null to raw
            val match=pattern.find(raw)
            val rest=raw.substring(match?.value?.length?:0)
            require(rest.lineSequence().none{it.trimStart().startsWith("[SPARK_PAGE")}){"Некорректный формат страницы."}
            if(match==null)return null to raw
            val g=match.groupValues
            WorkDocumentText.sections(rest)
            return PageStyle(g[1],g[2].toInt(),g[3].toInt(),g[4].toInt(),g[5]=="1",g[7]=="1",g[6].ifEmpty{"right"}) to rest
        }
    }
}
