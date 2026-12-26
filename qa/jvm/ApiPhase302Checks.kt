package dev.lumen.chat

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Actual OpenAI-compatible serialization + diagnostic records through a bounded synthetic transport. */
private const val KEY="key-do-not-retain-phase-test"
private const val PRIVATE_ID="deepseek-private-id-phase-test"
private const val PRIVATE_URL="https://private-host.invalid/v1"
private const val PROMPT="prompt-do-not-retain-phase-test"
private const val RESPONSE="body-do-not-retain-phase-test"
private const val EXPRESSION="expression-do-not-retain-phase-test"
private class PhaseHttp(url:URL):HttpURLConnection(url){
    val bytes=ByteArrayOutputStream()
    override fun connect(){}
    override fun disconnect(){}
    override fun usingProxy()=false
    override fun getResponseCode()=HTTP_OK
    override fun getContentType()="application/json"
    override fun getOutputStream()=bytes
    override fun getInputStream()=ByteArrayInputStream("""{"choices":[{"message":{"content":"$RESPONSE"},"finish_reason":"stop"}]}""".toByteArray())
}
private fun phaseTransportCheck(){
    val diagnostics=SparkApiDiagnostics
    val byPhase=SparkApiDiagnostics.ModelPhase.entries
    val seen=ArrayList<PhaseHttp>()
    val api=OpenAiTransport{url->PhaseHttp(url).also{seen.add(it)}}
    fun send(effort:String?="max"){
        val response=StringBuilder()
        api.stream(ApiConfig(PRIVATE_URL,KEY),PRIVATE_ID,listOf(RequestMessage("user",PROMPT)),effort){response.append(it)}
        check(response.toString()==RESPONSE)
    }
    diagnostics.discard()
    diagnostics.withModelPhase(byPhase.first()){send()}
    check(diagnostics.stopSnapshot()==null)
    check(diagnostics.start())
    byPhase.forEach{phase->diagnostics.withModelPhase(phase){send()}}
    diagnostics.withModelPhase(SparkApiDiagnostics.ModelPhase.INITIAL_ANSWER){
        val failure=IllegalStateException(EXPRESSION)
        check(runCatching{diagnostics.withModelPhase(SparkApiDiagnostics.ModelPhase.FORMAT_REPAIR){throw failure}}.exceptionOrNull()===failure)
        send()
    }
    send(null)
    check(seen.size==8)
    check(seen.dropLast(1).all{JSONObject(it.bytes.toString(Charsets.UTF_8.name())).getString("reasoning_effort")=="max"})
    check(!JSONObject(seen.last().bytes.toString(Charsets.UTF_8.name())).has("reasoning_effort"))
    val raw=checkNotNull(diagnostics.stopSnapshot())
    check(listOf(KEY,PRIVATE_ID,PRIVATE_URL,"private-host.invalid",PROMPT,RESPONSE,EXPRESSION).none{it in raw})
    val rows=JSONObject(raw).getJSONArray("records")
    check(rows.length()==7)
    byPhase.forEachIndexed{i,phase->check(rows.getJSONObject(i).getString("model_phase")==phase.name.lowercase(java.util.Locale.ROOT))}
    check(rows.getJSONObject(5).getString("model_phase")=="initial_answer")
    check(!rows.getJSONObject(6).has("model_phase")&&!rows.getJSONObject(6).has("sent_reasoning_effort"))
    repeat(6){i->check(rows.getJSONObject(i).getString("sent_reasoning_effort")=="max"&&rows.getJSONObject(i).getLong("duration_ms")>=0)}
    println("PASS opt-in actual transport phases and wire Max, nested exception scope restoration, missing effort absent, no private text")
}

private fun localTimingCheck(){
    val d=SparkApiDiagnostics
    check(d.start())
    check(d.measureLocal("calculator",{it.isNotBlank()}){Thread.sleep(12);EXPRESSION}==EXPRESSION)
    check(d.measureLocal("calculator",{it:Int->it>0}){-1}==-1)
    check(d.measureLocal("document"){RESPONSE}==RESPONSE)
    check(d.beginLocalAction(PROMPT)==null)
    val raw=checkNotNull(d.stopSnapshot())
    check(listOf(EXPRESSION,RESPONSE,PROMPT).none{it in raw})
    val rows=JSONObject(raw).getJSONArray("records")
    check(rows.length()==3)
    check(rows.getJSONObject(0).getString("local_action")=="calculator"&&rows.getJSONObject(0).getString("outcome")=="ok"&&rows.getJSONObject(0).getLong("duration_ms")>=8)
    check(rows.getJSONObject(1).getString("local_action")=="calculator"&&rows.getJSONObject(1).getString("outcome")=="error")
    check(rows.getJSONObject(2).getString("local_action")=="document")
    println("PASS actual local action timings/outcomes with expression and document body redacted")
}

fun main(){phaseTransportCheck();localTimingCheck()}
