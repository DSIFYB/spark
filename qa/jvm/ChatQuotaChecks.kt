package dev.lumen.chat

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

private const val PROMPT="Скажи привет PRIVATE_PROMPT_X58"
private const val BODY="PRIVATE_PROVIDER_BODY_X58"
private const val KEY="PRIVATE_TEST_KEY_X58"
private const val ENDPOINT="https://critic-fixture.invalid/v1"
private const val MODEL="deepseek-v4.1-flash-1214"

private class QuotaHttp(url:URL, private val status:Int, private val bodyText:String):HttpURLConnection(url) {
    val sent=ByteArrayOutputStream()
    override fun connect(){}
    override fun disconnect(){}
    override fun usingProxy()=false
    override fun getResponseCode()=status
    override fun getOutputStream()=sent
    override fun getContentType()="application/json"
    override fun getInputStream()=ByteArrayInputStream(bodyText.toByteArray())
    override fun getErrorStream()=ByteArrayInputStream(bodyText.toByteArray())
}
private fun chatCase(status:Int, body:String, expected:String, expectedError:String) {
    val calls=mutableListOf<QuotaHttp>()
    val transport=OpenAiTransport{url->QuotaHttp(url,status,body).also(calls::add)}
    val t=ChatThread(title="Тест",draft=PROMPT)
    val user=ChatMessage("user",PROMPT)
    val req=GenerationRequest(t,listOf(user),"Тест",true,
        ChatSettings(baseUrl=ENDPOINT,model=MODEL,contextTokens=8192,memoryEnabled=false),
        ApiConfig(ENDPOINT,KEY),"high",false,"",memoryEndpoint=ENDPOINT,modelDirectedTools=false)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val writes=mutableListOf<ChatThread>()
    var commits=0
    SparkApiDiagnostics.discard()
    check(SparkApiDiagnostics.start())
    try {
        GenerationRunner.run(ledger,job,GenerationBackend(
            save={writes.add(it)},readImage={error("unexpected image")},committed={commits++},
            stream={r,m,c,out->transport.stream(r.config,MODEL,m,r.effort,null,c,out)},
            elapsedMillis={0L},
            streamInfo={r,m,effort,c,info,out->transport.streamWithInfo(r.config,MODEL,m,effort,null,c,info,out)}))
        val end=checkNotNull(ledger.snapshot(t.id))
        check(calls.size==1&&commits==1&&!end.busy&&end.committed){"unexpected route/replay or lost commit"}
        check(end.failure==expected){"unexpected UI error: "+end.failure}
        check(end.thread.messages.map{it.id}==listOf(user.id)&&end.thread.draft.isEmpty())
        check(writes.last().messages.map{it.id}==listOf(user.id))
        check(!end.text.contains(BODY))
        val raw=checkNotNull(SparkApiDiagnostics.stopSnapshot())
        check(listOf(BODY,PROMPT,KEY,ENDPOINT).none{it in raw})
        val rows=JSONObject(raw).getJSONArray("records")
        check(rows.length()==1&&rows.getJSONObject(0).getString("error")==expectedError)
        println("PASS chat HTTP $status / $expectedError, one request, user commit preserved, no private logs")
    }finally{SparkApiDiagnostics.discard()}
}
private fun truncatedReasonNormalization(){
    val t=OpenAiTransport{url->QuotaHttp(url,200,"""{"choices":[{"message":{"content":"$BODY"},"finish_reason":" LENGTH "}]}""")}
    SparkApiDiagnostics.discard();check(SparkApiDiagnostics.start())
    try{
        var truncated=false
        t.streamWithInfo(ApiConfig(ENDPOINT,KEY),MODEL,listOf(RequestMessage("user",PROMPT)),"high",null,ApiCall(),{truncated=it.outputTruncated},{})
        check(truncated)
        val raw=checkNotNull(SparkApiDiagnostics.stopSnapshot())
        check(listOf(BODY,PROMPT,KEY,ENDPOINT).none{it in raw})
        val row=JSONObject(raw).getJSONArray("records").getJSONObject(0)
        check(row.getString("error")=="truncated"&&row.getString("outcome")=="error")
        println("PASS diagnostics normalizes finish reason consistently with transport metadata")
    }finally{SparkApiDiagnostics.discard()}
}
fun main(){
    val quota="Квота API исчерпана. Проверь баланс и лимит расходов."
    val rate="Достигнут лимит запросов API. Попробуй позже."
    chatCase(429,"""{"error":{"code":"insufficient_quota","message":"$BODY"}}""",quota,"http_quota")
    chatCase(429,"""{"error":{"type":"rate_limit_error","message":"$BODY"}}""",rate,"http_rate_limit")
    chatCase(429,"""{"error":{"message":"insufficient_quota $BODY"}}""",rate,"http_rate_limit")
    chatCase(402,"""{"error":{"message":"$BODY"}}""",quota,"http_quota")
    truncatedReasonNormalization()
}
