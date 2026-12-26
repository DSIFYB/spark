package android.util

/** JVM-only adapter for fixture integration; not included in Android builds. */
object Base64 {
    const val NO_WRAP = 2

    @JvmStatic
    fun encodeToString(data: ByteArray, flags: Int): String {
        check(flags == NO_WRAP)
        return java.util.Base64.getEncoder().encodeToString(data)
    }
}
