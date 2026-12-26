package dev.lumen.chat

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI

fun main() {
    val port = System.getenv("LUMEN_FIXTURE_PORT").toInt()
    val key = "lumen-fixture-key"
    val messages = listOf(RequestMessage("user", "QA fixture only"))
    val lachuga = "https://lachuga.shop/api/llm/v1"
    val direct = ApiConfig(lachuga, key)
    var requests = 0
    var checks = 0
    fun pass(s: String) { checks++; println("PASS: $s") }
    val transport = OpenAiTransport { url ->
        check(url.protocol == "https")
        requests++
        val path = if (url.path.startsWith("/api/llm/v1/")) url.path
                   else if (url.path.endsWith("/chat/completions")) "/api/llm/v1/chat/completions"
                   else "/api/llm/v1/models"
        URI("http://127.0.0.1:$port$path").toURL().openConnection() as HttpURLConnection
    }
    fun invoke(model: String, effort: String? = null, temperature: Double? = null, config: ApiConfig = direct): JSONObject {
        var answer = ""
        transport.stream(config, model, messages, reasoningEffort = effort, temperature = temperature) { answer += it }
        return JSONObject(answer)
    }
    fun fail(status: Int?, body: () -> Unit) {
        val x = runCatching(body).exceptionOrNull()
        check(x is ApiException && x.statusCode == status) { "Unexpected exception: $x" }
    }
    val models = transport.listModels(direct).associateBy { it.id }
    val kimi = models.getValue("kimi-k3.2-flash")
    val profile = ReasoningProfiles.choices(lachuga, kimi)
    check(profile.map { it.id } == listOf("", "low", "medium", "high", "xhigh", "max"))
    check(profile.first().source == ReasoningSource.DEFAULT)
    check(profile.drop(1).all { it.source == ReasoningSource.PROFILE })
    check(profile.single { it.id == "max" }.label != "max")
    val unknown = ModelInfo("qa-unknown")
    check(ReasoningProfiles.choices(lachuga, unknown).map { it.id } == listOf(""))
    check(ReasoningProfiles.choices(lachuga, unknown, experimental = true)
        .single { it.id == "max" }.source == ReasoningSource.EXPERIMENTAL)
    pass("Kimi advisory profile and separately marked opt-in experimental levels")

    val empty = models.getValue("kimi-k3.2-flash-explicit-empty")
    check(!empty.reasoningEffortsDeclared && empty.reasoningEfforts.isEmpty())
    check(ReasoningProfiles.choices(lachuga, empty).single().id.isEmpty())
    val disabled = models.getValue("kimi-k3.1-pro")
    check(disabled.reasoningEffortsDeclared && disabled.reasoningEfforts.isEmpty())
    check(ReasoningProfiles.choices(lachuga, disabled).single().id.isEmpty())
    val gpt = models.getValue("gpt-6.2-sol")
    check(ReasoningProfiles.choices(lachuga, gpt).map { it.id } == listOf("", "high", "xhigh"))
    check(ReasoningProfiles.choices(lachuga, gpt).drop(1).all { it.source == ReasoningSource.DECLARED })
    check(models.getValue("deepseek-flash").reasoningEfforts == listOf("low", "high", "max"))
    pass("declared model metadata wins, empty metadata allows profile, explicit false prevents profile")

    for (effort in profile.drop(1)) {
        val response = invoke(kimi.id, effort.id, 0.3)
        check(response.getString("reasoning_effort") == effort.id)
        check(!response.has("temperature"))
    }
    val auto = invoke(kimi.id, null, 0.3)
    check(!auto.has("reasoning_effort") && !auto.has("temperature"))
    pass("wire Kimi effort exact for all five choices, Auto omitted, temperature omitted")

    val deep = invoke("deepseek-flash", "none", 0.4, ApiConfig("https://api.deepseek.com", key))
    check(deep.getString("reasoning_effort") == "none" && deep.getDouble("temperature") == 0.4)
    check(invoke("gpt-6.2-sol", "xhigh").getString("reasoning_effort") == "xhigh")
    check(invoke("qa-unknown", "max").getString("reasoning_effort") == "max")
    pass("wire details for DeepSeek none, reported GPT xhigh and explicit unknown-gateway experiment")

    val old = requests
    fail(400) { invoke(kimi.id, "ultra") }
    check(requests == old + 1)
    val noMore = requests
    fail(null) { invoke("gpt-6.2-sol", "not-an-effort") }
    fail(null) { invoke("claude-opus-5", "high", config = ApiConfig("https://api.anthropic.com/v1", key)) }
    fail(null) { invoke("gemini-4-neon", config = ApiConfig("https://generativelanguage.googleapis.com/v1", key)) }
    check(requests == noMore)
    pass("provider 400 not retried blindly, invalid and incompatible modes rejected before network")
    println("$checks reasoning model/JSON scenario groups passed against a local fixture.")
}
