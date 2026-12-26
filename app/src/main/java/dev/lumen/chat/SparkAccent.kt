package dev.lumen.chat

import android.content.Context

/** Optional local chrome accents only. Default delegates each pre-existing
 * monochrome/link color to the caller; answer ink and canvas are unchanged. */
internal enum class SparkAccentStyle(
    val id:String,val label:String,
    private val lightInk:Int,private val darkInk:Int,
    private val lightFill:Int,private val darkFill:Int
){
    DEFAULT("default","По умолчанию",0,0,0,0),
    BLUE("blue","Синий",0xFF2E579A.toInt(),0xFFA9C6F9.toInt(),0xFFE6EFFC.toInt(),0xFF27354A.toInt()),
    SAGE("sage","Шалфей",0xFF386358.toInt(),0xFF9BC8BA.toInt(),0xFFE4F0EC.toInt(),0xFF263B34.toInt()),
    AMBER("amber","Янтарный",0xFF805317.toInt(),0xFFE6C28A.toInt(),0xFFFAECDC.toInt(),0xFF443522.toInt()),
    LAVENDER("lavender","Лавандовый",0xFF69518F.toInt(),0xFFD2BDEB.toInt(),0xFFEEE7F6.toInt(),0xFF38304A.toInt());

    fun color(dark:Boolean,fallback:Int):Int=if(this==DEFAULT)fallback else if(dark)darkInk else lightInk
    fun surface(dark:Boolean,fallback:Int):Int=if(this==DEFAULT)fallback else if(dark)darkFill else lightFill
    fun localizedLabel(context:Context)=SparkLocale.t(context,label,when(this){
        DEFAULT->"Default"
        BLUE->"Blue"
        SAGE->"Sage"
        AMBER->"Amber"
        LAVENDER->"Lavender"
    })

    companion object{
        fun stored(id:String?):SparkAccentStyle=entries.firstOrNull{it.id==id}?:DEFAULT
    }
}

/** Same read/write semantics used by SharedPreferences, with a pure adapter
 * so persistence, unknown values and failed writes can be verified on JVM. */
internal class AccentPreference(private val read:()->String?,private val write:(String)->Boolean){
    fun current():SparkAccentStyle=runCatching{SparkAccentStyle.stored(read())}.getOrDefault(SparkAccentStyle.DEFAULT)
    fun save(value:SparkAccentStyle):Boolean=runCatching{
        if(current()==value)true else write(value.id)
    }.getOrDefault(false)
}

internal object SparkAccent{
    private const val PREFS="spark_visual"
    private const val KEY="accent_style"
    private fun prefs(context:Context)=context.applicationContext.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
    private fun preference(context:Context)=AccentPreference(
        read={prefs(context).getString(KEY,null)},
        write={value->prefs(context).edit().putString(KEY,value).commit()}
    )
    fun current(context:Context):SparkAccentStyle=preference(context).current()
    // Called only by the explicit Settings Save. Preview never writes.
    fun save(context:Context,value:SparkAccentStyle):Boolean=preference(context).save(value)
    fun color(context:Context,dark:Boolean,fallback:Int):Int=current(context).color(dark,fallback)
    fun surface(context:Context,dark:Boolean,fallback:Int):Int=current(context).surface(dark,fallback)
    /** Existing modeSwitch accepts the actual palette ink, not a theme flag.
     * Main/Work supply opaque #191919 / #F2F2F1 respectively. */
    fun darkFromInk(ink:Int):Boolean=((ink ushr 16) and 255)>127
}
