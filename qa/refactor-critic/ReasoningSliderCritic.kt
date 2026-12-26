package dev.lumen.chat

import java.nio.file.Files
import org.json.JSONObject

/** Discrete level and persistence contract through actual compiled policy.
 * The native track's look/gestures remain a device acceptance item. */
fun main(){
    val endpoint="https://reasoning-slider.fixture.invalid/v1"
    val model=ModelInfo("declared-fixture",reasoningEfforts=listOf("high","low","ultra","MAX","high"))
    val supported=ReasoningProfiles.choices(endpoint,model)
    val ranked=QuickReasoningPolicy.ranked(supported)
    check(ranked.map{it.id}==listOf("low","high","max"))
    check(ranked.all{it.source==ReasoningSource.DECLARED})
    check(supported.map{it.id}.toSet()==setOf("","low","high","max","ultra"))
    check(QuickReasoningPolicy.at(ranked,-1)==null&&QuickReasoningPolicy.at(ranked,3)==null)
    for(i in ranked.indices)check(QuickReasoningPolicy.at(ranked,i)==ranked[i])
    check(QuickReasoningPolicy.current("default")==""&&QuickReasoningPolicy.current("unavailable-old")=="unavailable-old")
    val only=QuickReasoningPolicy.ranked(ReasoningProfiles.choices(endpoint,ModelInfo("one",reasoningEfforts=listOf("high"))))
    check(only.isEmpty()){"A one-value model must not get fake adjacent slider values"}
    val unknown=ReasoningProfiles.choices(endpoint,ModelInfo("unrecognized"))
    check(unknown.size==1&&unknown.single().id.isEmpty()&&QuickReasoningPolicy.ranked(unknown).isEmpty())
    val expanded=ReasoningProfiles.choices(endpoint,model,experimental=true)
    val experimental=expanded.single{it.id=="medium"}
    check(experimental.source==ReasoningSource.EXPERIMENTAL)
    check(QuickReasoningPolicy.requiresWarning(experimental,"low")&&!QuickReasoningPolicy.requiresWarning(ranked[1],"low"))
    check(QuickReasoningPolicy.columns(expanded.size,320,2f)==1&&SettingsLayout.TAP_DP>=48)
    val home=Files.createTempDirectory("spark-reasoning-slider-critic").toFile()
    try {
        val fixture=CriticStorageFixture(home)
        val store=fixture.store()
        val initial=ChatSettings(baseUrl=endpoint,model=model.id,reasoning="high",systemPrompt="unrelated intact")
        store.saveSettings(initial)
        val selected=checkNotNull(QuickReasoningPolicy.at(ranked,2))
        store.saveSettings(store.settings().copy(reasoning=selected.id))
        val reopened=fixture.store().settings()
        check(reopened==initial.copy(reasoning="max"))
        val payload=JSONObject()
        ReasoningProfiles.applyTo(payload,endpoint,reopened.reasoning)
        check(payload.getString("reasoning_effort")=="max")
        val auto=JSONObject()
        ReasoningProfiles.applyTo(auto,endpoint,"")
        check(!auto.has("reasoning_effort"))
    }finally{home.deleteRecursively()}
    println("PASS sparse offered reasoning levels only; Auto/Ultra separate, invalid positions and stale IDs safe, experimental provenance preserved, actual persisted selection and exact wire parameter")
}
