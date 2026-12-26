package dev.lumen.chat

import android.app.Activity
import android.graphics.Typeface

/** Compatibility entry point for the shared native live preview. */
internal object AnswerSizePreview {
    // Shared neutral defaults; stored user choices always take precedence.
    const val DEFAULT_SP = 16
    const val DEFAULT_STYLE = "sans"
    const val MIN_SP = 16
    const val MAX_SP = 21

    fun show(activity:Activity,currentSize:Int,answerTypeface:Typeface,uiTypeface:Typeface,
             darkMode:Boolean,onSave:(Int)->Unit) {
        SparkSettingsControls.showAnswerSize(activity,currentSize,MIN_SP,MAX_SP,answerTypeface,uiTypeface,darkMode,onSave)
    }
}
