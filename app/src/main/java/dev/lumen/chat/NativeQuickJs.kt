package dev.lumen.chat

/** Private worker interface. Production callers use QuickJsSandbox, which
 * never loads this JNI library into the main Android process. */
internal object NativeQuickJs {
    const val MAX_SOURCE_BYTES = 24 * 1024
    private val loaded by lazy {
        try {
            System.loadLibrary("spark_quickjs_jni")
            true
        } catch (_: LinkageError) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    @JvmStatic
    private external fun evalRaw(script: ByteArray): Array<ByteArray>?

    fun run(source: String): CodingTerminal.Result {
        val script = source.toByteArray(Charsets.UTF_8)
        if (script.size > MAX_SOURCE_BYTES) {
            return CodingTerminal.Result(stderr = "Script exceeds 24 KiB.\n", exitCode = 2)
        }
        if (!loaded) return unavailable()
        return try {
            val result = evalRaw(script) ?: return unavailable()
            if (result.size != 3 || result[0].size != 2 ||
                result[1].size.toLong() + result[2].size > CodingTerminal.MAX_OUTPUT_CHARS
            ) return unavailable()
            CodingTerminal.Result(
                stdout = result[1].toString(Charsets.UTF_8),
                stderr = result[2].toString(Charsets.UTF_8),
                exitCode = result[0][0].toInt() and 0xff,
                truncated = result[0][1].toInt() != 0
            )
        } catch (_: LinkageError) {
            unavailable()
        }
    }

    private fun unavailable() =
        CodingTerminal.Result(stderr = "QuickJS sandbox is unavailable. Try js for the local subset.\n", exitCode = 125)
}
