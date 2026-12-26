package dev.lumen.chat

import android.content.Context
import java.util.Locale

/** Interface language only. Never pass user/model data to this selector,
 * nor use it to create a model system prompt. */
internal enum class SparkLanguage(val id:String){
    SYSTEM("system"),RUSSIAN("ru"),ENGLISH("en");
    companion object{
        fun stored(id:String?)=entries.firstOrNull{it.id==id}?:SYSTEM
    }
}
internal object SparkLocale{
    private const val PREFS="spark_language"
    private const val KEY="ui_language"
    @Volatile private var cached:SparkLanguage?=null
    private fun prefs(context:Context)=context.applicationContext.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
    fun current(context:Context):SparkLanguage=cached?:runCatching{
        SparkLanguage.stored(prefs(context).getString(KEY,null))
    }.getOrDefault(SparkLanguage.SYSTEM).also{cached=it}
    fun resolve(mode:SparkLanguage,language:String):Boolean=when(mode){
        SparkLanguage.RUSSIAN->false
        SparkLanguage.ENGLISH->true
        SparkLanguage.SYSTEM->!language.equals("ru",true)
    }
    fun isEnglish(context:Context)=resolve(current(context),
        context.resources.configuration.locales[0]?.language?:Locale.getDefault().language)
    fun t(context:Context,ru:String,en:String)=if(isEnglish(context))en else ru
    fun reasoningLabel(context:Context,id:String,fallback:String):String=if(!isEnglish(context))fallback else when(id){
        "","default"->"Auto"
        "none"->"No reasoning"
        "minimal"->"Minimal"
        "low"->"Low"
        "medium"->"Medium"
        "high"->"High"
        "xhigh"->"Extra high"
        "max"->"Maximum"
        "ultra"->"Ultra"
        else->fallback
    }
    fun title(context:Context,value:SparkLanguage)=when(value){
        SparkLanguage.SYSTEM->t(context,"Системный","System")
        SparkLanguage.RUSSIAN->"Русский"
        SparkLanguage.ENGLISH->"English"
    }
    fun save(context:Context,value:SparkLanguage):Boolean=runCatching{
        if(current(context)==value)true else prefs(context).edit().putString(KEY,value.id).commit().also{if(it)cached=value}
    }.getOrDefault(false)
}
