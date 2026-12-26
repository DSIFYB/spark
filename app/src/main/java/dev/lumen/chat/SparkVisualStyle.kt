package dev.lumen.chat

import android.content.Context

/** Appearance is independent of the light/dark theme and of model settings.
 * Both persisted choices use the new shell; Signal retains its instrument preference. Missing values keep Classic. */
internal enum class SparkAppearance(val id:String) {
    CLASSIC("classic"),
    SIGNAL("signal");

    fun title(context:Context):String=when(this){
        CLASSIC->SparkLocale.t(context,"Классический","Classic")
        SIGNAL->"Signal (Beta)"
    }
}

internal object SparkVisualStyle {
    private const val PREFS="spark_visual"
    private const val KEY="appearance_style"

    private fun prefs(context:Context)=context.applicationContext.getSharedPreferences(PREFS,Context.MODE_PRIVATE)

    fun current(context:Context):SparkAppearance=runCatching {
        val value=prefs(context).getString(KEY,null)
        SparkAppearance.entries.firstOrNull{it.id==value}?:SparkAppearance.CLASSIC
    }.getOrDefault(SparkAppearance.CLASSIC)

    fun isSignal(context:Context):Boolean=current(context)==SparkAppearance.SIGNAL

    /** Only the explicit choice in Appearance writes this preference. */
    fun save(context:Context,value:SparkAppearance):Boolean=runCatching {
        current(context)==value||prefs(context).edit().putString(KEY,value.id).commit()
    }.getOrDefault(false)

    fun palette(context:Context,dark:Boolean):SparkDesignTokens.Palette=
        SparkDesignTokens.palette(dark,isSignal(context))
}
