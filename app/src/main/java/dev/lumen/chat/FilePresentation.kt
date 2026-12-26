package dev.lumen.chat

import java.util.Locale

/** Visual hints only. Access, MIME validation and export use the original record. */
internal object FilePresentation {
    data class Badge(val text:String,val ink:Int,val fill:Int)
    fun badge(extension:String,dark:Boolean):Badge {
        val ext=extension.uppercase(Locale.ROOT)
        fun tone(tag:String,day:Int,night:Int,lightFill:Int,darkFill:Int)=
            Badge(tag,if(dark)night else day,if(dark)darkFill else lightFill)
        return when(ext){
            "DOC","DOCX","ODT"->tone(ext,0xff264f9d.toInt(),0xffb5cfff.toInt(),0xffe6eeff.toInt(),0xff203657.toInt())
            "PDF"->tone(ext,0xff9b332d.toInt(),0xffffbab0.toInt(),0xffffeae6.toInt(),0xff4b2829.toInt())
            "CSV","XLS","XLSX","ODS"->tone(ext,0xff146350.toInt(),0xff99e4c9.toInt(),0xffddf4ec.toInt(),0xff173e36.toInt())
            else->{
                val p=SparkDesignTokens.palette(dark)
                Badge(if(ext in setOf("MD","TXT","HTML","JSON","PNG","JPG","JPEG","WEBP","RTF"))ext else "FILE",p.muted,p.soft)
            }
        }
    }

    fun size(bytes:Long,english:Boolean):String {
        if(bytes<=0)return ""
        val units=if(english)listOf("B","KB","MB","GB") else listOf("Б","КБ","МБ","ГБ")
        var value=bytes.toDouble()
        var i=0
        while(value>=1024 && i<units.lastIndex){value/=1024;i++}
        val number=String.format(if(english)Locale.US else Locale.forLanguageTag("ru"),
            if(i==0||value>=10||value%1.0==0.0)"%.0f" else "%.1f",value)
        return number+"\u00a0"+units[i]
    }
}
