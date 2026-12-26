package dev.lumen.chat

/** Only an actual Chat/Work mode transition animates. Background updates,
 * restoration, already-selected modes and reduced-motion paths are immediate. */
internal object SparkModeMotion {
    const val DURATION_MS=220L
    fun duration(direction:Int,motionAllowed:Boolean,outgoingAttached:Boolean):Long=
        if(direction in setOf(-1,1)&&motionAllowed&&outgoingAttached)DURATION_MS else 0L
}
