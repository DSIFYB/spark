package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject

/** Only app-validated native call IDs and bounded arguments are echoed. */
data class NativeToolCall(val id: String, val name: String, val arguments: String)
internal data class NativeToolMode(val definitions: JSONArray, val allowCalls: Boolean = true)

/** Closed wire-level catalog. Tool arguments and user authorization are still
 * checked separately by the tool protocol and the runner. */
internal object NativeToolContract {
    private val catalog = setOf("weather", "search", "read_page", "calculator", "route", "agent_action", "document_inspect", "document_read", "document_search", "workspace_task", "generate_image")
    private val callId = Regex("[A-Za-z0-9_-]{1,128}")
    const val MAX_ARGUMENTS_CHARS = 24_576

    fun knownName(name: String): Boolean = name in catalog
    fun validId(id: String): Boolean = callId.matches(id)

    fun validCall(call: NativeToolCall): Boolean =
        validId(call.id) && knownName(call.name) && call.arguments.length in 2..MAX_ARGUMENTS_CHARS

    fun namesOf(definitions: JSONArray): Set<String> {
        fun invalid(): Nothing = throw ApiException("Некорректное описание доступных инструментов.")
        if (definitions.length() !in 1..catalog.size) invalid()
        return buildSet {
            for (i in 0 until definitions.length()) {
                val definition = definitions.optJSONObject(i) ?: invalid()
                if (definition.opt("type") != "function") invalid()
                val name = definition.optJSONObject("function")?.opt("name") as? String ?: invalid()
                if (!knownName(name) || !add(name)) invalid()
            }
        }
    }

    /** One complete native call; bound every fragmented field before append.
     * Require finish_reason=tool_calls before releasing executable arguments. */
    class Accumulator {
        private val id = StringBuilder()
        private val name = StringBuilder()
        private val arguments = StringBuilder()
        var seen = false
            private set
        var sawText = false
        var sawUnexpectedContent = false
        var reason: String? = null

        private fun append(target: StringBuilder, value: Any?, cap: Int) {
            if (value == null || value == JSONObject.NULL) return
            val v = value as? String ?: invalidNativeFrame("Некорректный вызов инструмента.")
            if (v.length > cap - target.length) invalidNativeFrame("Некорректный вызов инструмента.")
            target.append(v)
        }

        fun accept(rows: JSONArray, complete: Boolean = false) {
            if (rows.length() != 1) invalidNativeFrame("Модель запросила слишком много инструментов одновременно.")
            val row = rows.optJSONObject(0) ?: invalidNativeFrame("Некорректный вызов инструмента.")
            if ((!complete || row.has("index")) && row.opt("index") != 0)
                invalidNativeFrame("Некорректный индекс инструмента.")
            val type = row.opt("type")
            if (type != null && type != JSONObject.NULL && type != "function")
                invalidNativeFrame("Некорректный тип инструмента.")
            append(id, row.opt("id"), 128)
            if(!row.isNull("function") && row.optJSONObject("function")==null)invalidNativeFrame()
            row.optJSONObject("function")?.let {
                append(name, it.opt("name"), 48)
                append(arguments, it.opt("arguments"), MAX_ARGUMENTS_CHARS)
            }
            seen = true
        }

        fun finish(finishReason: String?): List<NativeToolCall> {
            val call = NativeToolCall(id.toString(), name.toString(), arguments.toString())
            if (!seen || finishReason != "tool_calls" || !validCall(call) || ApiWireJson.objectOrNull(call.arguments)==null)
                invalidNativeFrame("Модель не завершила вызов инструмента.")
            return listOf(call)
        }
    }
}
