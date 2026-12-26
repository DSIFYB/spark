package dev.lumen.chat

private fun luminance(rgb:Int):Double {
    fun channel(shift:Int):Double {
        val x=((rgb ushr shift) and 255)/255.0
        return if(x<=0.04045)x/12.92 else Math.pow((x+0.055)/1.055,2.4)
    }
    return 0.2126*channel(16)+0.7152*channel(8)+0.0722*channel(0)
}

fun main(){
    for(dark in listOf(false,true)){
        val colors=SparkDesignTokens.palette(dark)
        fun checkPair(text:Int,fill:Int){
            val a=luminance(text)+0.05
            val b=luminance(fill)+0.05
            check(maxOf(a,b)/minOf(a,b)>=4.5)
        }
        checkPair(colors.ink,colors.user)
        checkPair(colors.ink,colors.selection)
        checkPair(colors.muted,colors.surface)
        checkPair(colors.muted,colors.soft)
        for(ext in listOf("docx","PDF","csV","xlsx","json","md","","verylong","\u202eexe")){
            val badge=FilePresentation.badge(ext,dark)
            checkPair(badge.ink,badge.fill)
            check(badge.text.length in 1..4)
        }
        check(FilePresentation.badge("dOcX",dark).text=="DOCX")
        check(FilePresentation.badge("unknown",dark).text=="FILE")
    }
    check(FilePresentation.size(-1,false).isEmpty())
    check(FilePresentation.size(0,true).isEmpty())
    check(FilePresentation.size(1023,true)=="1023\u00a0B")
    check(FilePresentation.size(1024,false)=="1\u00a0КБ")
    check(FilePresentation.size(1536,true)=="1.5\u00a0KB")
    check(FilePresentation.size(1572864,false)=="1,5\u00a0МБ")
    println("PASS file cards: badge whitelist, localized sizes, 4.5:1 contrast in light and dark")
}
