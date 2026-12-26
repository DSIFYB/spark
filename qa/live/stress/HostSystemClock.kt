package android.os
/** Host elapsed clock used by public route request gate, not application code. */
object SystemClock {
    @JvmStatic fun elapsedRealtime():Long=System.nanoTime()/1_000_000L
}
