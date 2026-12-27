package dev.lumen.chat

/**
 * Spark polished design contract. Pure values usable by native views and JVM tests.
 * Optional user-selected chrome colours remain in SparkAccent; applying an
 * accent must not recolour regular answers, documents or the base surfaces.
 */
internal object SparkDesignTokens {
    data class Palette(
        val bg:Int, val surface:Int, val soft:Int, val line:Int,
        val ink:Int, val muted:Int, val accent:Int, val accentInk:Int
    ) {
        // accent/accentInk historically represent the primary action pair.
        // The red-orange functional signal below is a separate semantic role.
        val paper:Int get()=accentInk
        val mutedOnSoft:Int get()=muted
        val isDark:Boolean get()=bg==0xFF141517.toInt()
        val user:Int get()=if(isDark)0xFF322927.toInt() else 0xFFF5E9E2.toInt()
        val press:Int get()=if(isDark)0xFF2D3034.toInt() else 0xFFE0E2E5.toInt()
        val subtle:Int get()=if(isDark)0xFFA0A5AB.toInt() else 0xFF64686D.toInt()
        val selection:Int get()=if(isDark)0xFF493732.toInt() else 0xFFF5DBCD.toInt()
        val highlight:Int get()=if(isDark)0xFFFF765E.toInt() else 0xFFB7361E.toInt()
        val quietHighlight:Int get()=if(isDark)0xFF512D29.toInt() else 0xFFF6E5DF.toInt()
    }
    // Same exact Kimi-inspired neutral surfaces in both stored appearances.
    val dark = Palette(
        0xFF141517.toInt(),0xFF1E2022.toInt(),0xFF212326.toInt(),0xFF303236.toInt(),
        0xFFF3F4F6.toInt(),0xFFB3B7BD.toInt(),0xFFF1F2F3.toInt(),0xFF141517.toInt()
    )
    val light = Palette(
        0xFFF7F8F9.toInt(),0xFFFCFCFD.toInt(),0xFFECEEF0.toInt(),0xFFDFE1E4.toInt(),
        0xFF131416.toInt(),0xFF53575C.toInt(),0xFF18191B.toInt(),0xFFF9FAFB.toInt()
    )
    fun palette(darkMode:Boolean):Palette=if(darkMode)dark else light

    // Signal remains a functional/instrument preference, not a second geometry.
    val signalDark=dark
    val signalLight=light
    @Suppress("UNUSED_PARAMETER")
    fun palette(darkMode:Boolean,signal:Boolean):Palette=palette(darkMode)
    fun contrastInk(fill:Int):Int {
        fun channel(value:Int):Double { val x=value/255.0;return if(x<=0.04045)x/12.92 else Math.pow((x+0.055)/1.055,2.4) }
        val lum=0.2126*channel((fill ushr 16) and 255)+0.7152*channel((fill ushr 8) and 255)+0.0722*channel(fill and 255)
        return if(lum>0.179)0xFF141517.toInt() else 0xFFF9FAFB.toInt()
    }

    object Type {
        // Same OFL family and normal weight as Spark 1.1–1.2. Define
        // separate roles, not a blanket bold treatment across the screen.
        const val UI_FONT="fonts/golos.ttf"
        const val SANS_READING_FONT=UI_FONT
        const val MONO_FONT="fonts/ibm-plex-mono.ttf"
        const val READING_FONT="fonts/source-serif.ttf"
        const val REGULAR=460
        const val READING_WEIGHT=400
        const val MEDIUM=620
        const val CONTROL_WEIGHT=610
        const val PROGRESS_WEIGHT=640
        const val TITLE_WEIGHT=700
        const val ANSWER_HEADING_WEIGHT=700
        const val HEADING=760
        const val SIGNAL_HEADING=800
        const val BODY_SP=16f
        const val LABEL_SP=14f
        const val META_SP=13f
        const val SECTION_SP=20f
        const val TITLE_SP=26f
        const val ANSWER_LINE_MULTIPLIER=1.42f
        const val UI_LINE_MULTIPLIER=1.08f
        const val DOCK_SP=14f
        const val COMPOSER_SP=16f
        const val DOCK_SELECTED_WEIGHT=630
    }

    object Shape {
        const val MICRO_DP=4
        const val GAP_DP=8
        const val GROUP_DP=12
        const val CONTENT_DP=16
        const val SECTION_DP=24
        const val TAP_DP=48
        const val ICON_DP=24
        const val ICON_STROKE_DP=1.65f
        const val ROW_DP=52
        const val CONTROL_RADIUS_DP=16
        const val PANEL_RADIUS_DP=22
        const val HEADER_DP=56
        const val DOCK_DP=52
        const val DOCK_SELECTION_RADIUS_DP=18
        const val DOCK_ICON_DP=23
        const val COMPOSER_RADIUS_DP=27
        const val PRIMARY_DISC_DP=38
        const val COMPOSER_PAD_DP=3
    }

    object Motion {
        const val FAST_MS=140L
        const val STANDARD_MS=220L
        const val EMPHASIS_MS=320L
        fun duration(requestedMs:Long,reducedMotion:Boolean):Long=
            if(reducedMotion)0L else requestedMs.coerceAtLeast(0L)
    }
}
