package dev.lumen.chat

import org.json.JSONObject
import java.net.URI

enum class ReasoningSource { DEFAULT, DECLARED, PROFILE, EXPERIMENTAL }

data class ReasoningChoice(val id: String, val label: String, val source: ReasoningSource)

/**
 * The selector never assumes a proxy forwards optional fields merely because upstream documents
 * them. PROFILE is advisory. Only DECLARED was advertised by this endpoint's /models response.
 */
object ReasoningProfiles {
    private val regular = listOf("low", "medium", "high", "xhigh")
    private val kimiFlash = regular + "max"
    private val deepSeek = listOf("none", "low", "high", "max")
    private val openAiModels = setOf(
        "gpt-6.3-astra", "gpt-6.2-astra", "gpt-6.2-sol", "gpt-6.1-sol",
        "gpt-6.1-terra", "gpt-6-astra", "gpt-6-sol", "gpt-6-luna", "gpt-5.6-luna"
    )
    private val kimiProModels = setOf("kimi-k3", "kimi-k3.1-pro", "kimi-k3.1-pro-highspeed")
    private val fixedKimiModels = kimiProModels + "kimi-k3.2-flash"
    private val grokExtended = setOf("grok-4.6", "grok-4.6-latest", "grok-4.7", "grok-4.7-latest")
    private val grokStandard = setOf("grok-4.5", "grok-4.5-latest")
    private val miniMaxModels = setOf("minimax-m4", "minimax-m4-highspeed", "minimax-m3.1-flash")
    private val glmModels = setOf("glm-5.3-flash", "glm-5.3", "glm-5.4")
    private val deepSeekModels = setOf(
        "deepseek-flash", "deepseek-v4-pro", "deepseek-v4.1-flash-1214", "deepseek-v4.1-flash-1017",
        "deepseek-v4-flash-0731", "deepseek-v4-flash", "deepseek-v4-pro-0813"
    )
    private val gemini4Advanced = setOf("gemini-4-neon", "gemini-4-hydrogen", "gemini-helium")
    private val geminiFlash = setOf("gemini-3.1-flash-lite", "gemini-3.1-flash-lite-preview", "gemini-3-flash", "gemini-3-flash-preview")
    private val experimentalValues = listOf("low", "medium", "high", "xhigh", "max", "none", "minimal", "ultra")
    private val values = experimentalValues.toSet()

    fun label(value: String): String = when (value) {
        "", "default" -> "По умолчанию"
        "none" -> "Без рассуждений"
        "minimal" -> "Минимум"
        "low" -> "Низкий"
        "medium" -> "Средний"
        "high" -> "Высокий"
        "xhigh" -> "Очень высокий"
        "max" -> "Максимум"
        "ultra" -> "Ультра"
        else -> value
    }

    /**
     * experimental=true is opt-in. Extra values remain marked EXPERIMENTAL; they are not retried
     * silently or reported as supported by a provider. Native Claude's compatibility layer is
     * excluded because Anthropic explicitly says it ignores reasoning_effort.
     */
    fun choices(baseUrl: String, model: ModelInfo, experimental: Boolean = false): List<ReasoningChoice> {
        val endpoint = endpoint(baseUrl)
        val modelId = modelId(model.id)
        return buildList {
            add(ReasoningChoice("", label(""), ReasoningSource.DEFAULT))
            if (modelId.isEmpty() || endpoint == Endpoint.CLAUDE || endpoint == Endpoint.GEMINI_NATIVE) return@buildList
            val stated = model.reasoningEfforts.mapNotNull(::normalize).distinct()
            val profile = profile(endpoint, modelId)
            if (model.reasoningEffortsDeclared || stated.isNotEmpty()) {
                for (id in stated) add(ReasoningChoice(id, label(id), ReasoningSource.DECLARED))
                if (endpoint == Endpoint.DEEPSEEK && modelId in deepSeekModels && stated.isNotEmpty() && "none" !in stated) {
                    add(ReasoningChoice("none", label("none"), ReasoningSource.PROFILE))
                }
            } else {
                for (id in profile) add(ReasoningChoice(id, label(id), ReasoningSource.PROFILE))
            }
            if (experimental) {
                val present = mapTo(mutableSetOf()) { it.id }
                for (id in experimentalValues) if (present.add(id)) {
                    add(ReasoningChoice(id, label(id), ReasoningSource.EXPERIMENTAL))
                }
            }
        }
    }

    /** False when the model/endpoint combination is documented to reject or ignore temperature. */
    fun supportsTemperature(baseUrl: String, model: String, selectedEffort: String? = null): Boolean {
        val endpoint = endpoint(baseUrl)
        val id = modelId(model)
        val effort = normalize(selectedEffort)
        if ((endpoint == Endpoint.MOONSHOT || endpoint == Endpoint.LACHUGA) && id in fixedKimiModels) return false
        if ((endpoint == Endpoint.MINIMAX || endpoint == Endpoint.LACHUGA) && id in miniMaxModels) return false
        if (endpoint == Endpoint.OPENAI && id in openAiModels && effort != "none") return false
        if (endpoint == Endpoint.DEEPSEEK && id in deepSeekModels && effort != "none") return false
        if (endpoint == Endpoint.CLAUDE && (id.startsWith("claude-opus-4-7") || id.startsWith("claude-opus-4-8")
                || id.startsWith("claude-opus-5") || id.startsWith("claude-sonnet-5") || id.startsWith("claude-fable-5"))) return false
        return true
    }

    internal fun normalize(value: String?): String? = value?.trim()?.lowercase()?.takeIf { it in values }

    /**
     * OpenAI-style requests only. No untested native extension keys are sent to arbitrary gateways.
     * The app displays provenance and obtains the selected value; this function maps the wire body.
     */
    internal fun applyTo(payload: JSONObject, baseUrl: String, requested: String?) {
        val endpoint = endpoint(baseUrl)
        if (endpoint == Endpoint.GEMINI_NATIVE) {
            throw ApiException("Для Gemini укажи совместимый адрес https://generativelanguage.googleapis.com/v1beta/openai.")
        }
        val raw = requested?.trim().orEmpty()
        if (raw.isEmpty() || raw.equals("default", ignoreCase = true)) return
        val effort = normalize(raw) ?: throw ApiException("Неизвестный уровень рассуждений.")
        if (endpoint == Endpoint.CLAUDE) {
            throw ApiException("Совместимый API Claude игнорирует уровень рассуждений. Выбери «По умолчанию».")
        }
        payload.put("reasoning_effort", effort)
    }

    private fun profile(endpoint: Endpoint, id: String): List<String> = when {
        endpoint in setOf(Endpoint.MOONSHOT, Endpoint.LACHUGA) && id == "kimi-k3.2-flash" -> kimiFlash
        endpoint in setOf(Endpoint.MOONSHOT, Endpoint.LACHUGA) && id in kimiProModels -> listOf("low", "high", "max")
        endpoint in setOf(Endpoint.OPENAI, Endpoint.LACHUGA) && id in openAiModels -> regular
        endpoint in setOf(Endpoint.DEEPSEEK, Endpoint.LACHUGA) && id in deepSeekModels -> deepSeek
        endpoint in setOf(Endpoint.GROK, Endpoint.LACHUGA) && id in grokStandard -> regular.dropLast(1)
        endpoint in setOf(Endpoint.GROK, Endpoint.LACHUGA) && id in grokExtended -> regular
        endpoint in setOf(Endpoint.MINIMAX, Endpoint.LACHUGA) && id in miniMaxModels -> kimiFlash
        endpoint in setOf(Endpoint.ZAI, Endpoint.LACHUGA) && id in glmModels -> listOf("low", "high", "max")
        endpoint in setOf(Endpoint.QWEN, Endpoint.LACHUGA) && id == "qwen4-max" -> listOf("low", "high", "xhigh")
        endpoint in setOf(Endpoint.STEPFUN, Endpoint.LACHUGA) && id == "step-5" -> kimiFlash
        endpoint in setOf(Endpoint.GEMINI_COMPAT, Endpoint.LACHUGA) -> when {
            id == "gemini-helium" -> listOf("minimal") + regular
            id in gemini4Advanced -> regular
            id == "gemini-4-carbon" -> regular.dropLast(1)
            id in geminiFlash -> listOf("minimal", "low", "medium", "high")
            id in setOf("gemini-2.5-flash", "gemini-2.5-flash-lite") -> listOf("none", "low", "medium", "high")
            else -> emptyList()
        }
        else -> emptyList()
    }

    private fun modelId(value: String): String = value.trim().lowercase()
        .substringAfterLast('/').replace(Regex("""-\d{4}-\d{2}-\d{2}$"""), "")

    private enum class Endpoint {
        LACHUGA, OPENAI, MOONSHOT, DEEPSEEK, CLAUDE, GEMINI_COMPAT, GEMINI_NATIVE,
        GROK, MINIMAX, ZAI, QWEN, STEPFUN, OTHER
    }

    private fun endpoint(baseUrl: String): Endpoint {
        val u = runCatching { URI(baseUrl.trim().trimEnd('/')) }.getOrNull() ?: return Endpoint.OTHER
        if (!u.scheme.equals("https", true) || u.port !in setOf(-1, 443) || u.rawUserInfo != null
            || u.rawQuery != null || u.rawFragment != null) return Endpoint.OTHER
        val path = u.rawPath.orEmpty()
        return when (u.host?.lowercase()) {
            "lachuga.shop" -> if (path == "/api/llm/v1") Endpoint.LACHUGA else Endpoint.OTHER
            "api.openai.com" -> if (path == "/v1") Endpoint.OPENAI else Endpoint.OTHER
            "api.moonshot.ai", "api.moonshot.cn" -> if (path == "/v1") Endpoint.MOONSHOT else Endpoint.OTHER
            "api.deepseek.com" -> if (path.isEmpty() || path == "/v1") Endpoint.DEEPSEEK else Endpoint.OTHER
            "api.grok.com", "api.x.ai" -> if (path == "/v1") Endpoint.GROK else Endpoint.OTHER
            "api.minimax.io", "api-us.minimax.io" -> if (path == "/v1") Endpoint.MINIMAX else Endpoint.OTHER
            "api.z.ai" -> if (path == "/api/paas/v4" || path == "/api/coding/paas/v4") Endpoint.ZAI else Endpoint.OTHER
            "dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com" ->
                if (path == "/compatible-mode/v1") Endpoint.QWEN else Endpoint.OTHER
            "api.stepfun.ai", "api.stepfun.com" -> if (path == "/v1") Endpoint.STEPFUN else Endpoint.OTHER
            "api.anthropic.com" -> Endpoint.CLAUDE
            "generativelanguage.googleapis.com" ->
                if (path == "/v1beta/openai") Endpoint.GEMINI_COMPAT else Endpoint.GEMINI_NATIVE
            else -> Endpoint.OTHER
        }
    }
}

