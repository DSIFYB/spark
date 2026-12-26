package dev.lumen.chat

fun main() {
    val endpoint="https://lachuga.shop/api/llm/v1"
    val id="deepseek-v4.1-flash-1017"
    val nominal=ReasoningProfiles.choices(endpoint,ModelInfo(id))
    check(nominal.map{it.id}==listOf("","none","low","high","max"))
    check(nominal.drop(1).all{it.source==ReasoningSource.PROFILE})
    val restricted=ReasoningProfiles.choices(endpoint,ModelInfo(id,reasoningEfforts=listOf("low"),reasoningEffortsDeclared=true))
    check(restricted.map{it.id}==listOf("","low")&&restricted.last().source==ReasoningSource.DECLARED)
    val noReasoning=ReasoningProfiles.choices(endpoint,ModelInfo(id,reasoningEffortsDeclared=true))
    check(noReasoning.map{it.id}==listOf(""))
    check(ReasoningProfiles.choices(endpoint,ModelInfo("deepseek-v4.1-flash-1214")).map{it.id}==listOf("","none","low","high","max"))
    val optIn=ReasoningProfiles.choices(endpoint,ModelInfo(id),experimental=true)
    check(optIn.single{it.id=="xhigh"}.source==ReasoningSource.EXPERIMENTAL)
    val unknown=ReasoningProfiles.choices(endpoint,ModelInfo("deepseek-v4.1-flash-unknown"))
    check(unknown.map{it.id}==listOf(""))
    println("PASS DeepSeek 1017 documented low/high/max profile, no fabricated xhigh, declared restriction and unknown model respected")
}
