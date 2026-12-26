package dev.lumen.chat

import org.json.JSONObject

/** Local diagnostics are not provider identity verification or prompt content. */
fun main(){
    val fixture=AnswerPassport(
        requestedModel="REQUESTED_MODEL_QA",reportedModel="REPORTED_MODEL_QA",providerHost="api.example.org",
        requestedReasoning="high",requestedTemperature=0.7,inputTokens=123,outputTokens=456,cachedTokens=40,
        durationMillis=1000,status="completed",researchMode="WEB",reportedFingerprint="FINGERPRINT_QA",
        reportedReasoning="medium",estimatedContextTokens=300,contextBudget=16384,startedAtMillis=123L,firstOutputMillis=200L
    )
    check(validatedAnswerPassport(fixture)==fixture)
    val unknown=validatedAnswerPassport(AnswerPassport(requestedModel="REQUESTED_MODEL_QA"))!!
    check(unknown.reportedModel==null&&unknown.inputTokens==null&&unknown.outputTokens==null&&unknown.cachedTokens==null&&unknown.status=="unknown")
    val conflit=validatedAnswerPassport(fixture.copy(reportedModelConflict=true))!!
    check(conflit.reportedModel==null&&conflit.reportedModelConflict&&conflit.requestedModel==fixture.requestedModel)
    println("PASS: requested vs reported model explicitly distinct, unavailable metrics remain null, conflict not presented as verified identity")

    val invalid=validatedAnswerPassport(fixture.copy(
        providerHost="https://alice:SECRET_QA@example.org/path?key=SECRET_QA",requestedTemperature=Double.NaN,
        inputTokens=-1,outputTokens=-7,cachedTokens=-1,durationMillis=-1L,firstOutputMillis=-1L,status="not-status",researchMode="untrusted",
        contextBudget=Int.MAX_VALUE,estimatedContextTokens=Int.MAX_VALUE,startedAtMillis=Long.MAX_VALUE,
        requestedReasoning="r".repeat(500),reportedFingerprint="x".repeat(500)+"\u0000\u202e"
    ))!!
    check(invalid.providerHost==null&&invalid.requestedTemperature==null&&invalid.inputTokens==null&&invalid.outputTokens==null&&invalid.cachedTokens==null)
    check(invalid.durationMillis==null&&invalid.firstOutputMillis==null&&invalid.status=="unknown"&&invalid.researchMode==null)
    check(invalid.contextBudget==null&&invalid.estimatedContextTokens==null&&invalid.startedAtMillis==null)
    check(invalid.requestedReasoning!!.length<=80&&invalid.reportedFingerprint!!.length<=160&&invalid.reportedFingerprint!!.none{Character.isISOControl(it)||Character.getType(it)==Character.FORMAT.toInt()})
    check(validatedAnswerPassport(fixture.copy(firstOutputMillis=1001L))!!.firstOutputMillis==null)
    check(validatedAnswerPassport(fixture.copy(requestedModel=" \n "))==null)
    for(host in listOf("user:password@api.example.org","api.example.org:443","api.example.org/path","api.example.org?token=SECRET_QA","api.example.org#SECRET_QA"))
        check(validatedAnswerPassport(fixture.copy(providerHost=host))!!.providerHost==null)
    for(dummy in listOf("Bearer QA_FIXTURE_NOT_LIVE", "sk-QA_FIXTURE_123456", "tvly-QA_FIXTURE_123456", "api_key=QA_FIXTURE_NOT_LIVE", "token:QA_FIXTURE_NOT_LIVE")) {
        val safe=validatedAnswerPassport(fixture.copy(reportedModel=dummy,reportedReasoning=dummy,reportedFingerprint=dummy,requestedReasoning=dummy))!!
        check(safe.reportedModel==null&&safe.reportedReasoning==null&&safe.reportedFingerprint==null&&safe.requestedReasoning==null)
        check(validatedAnswerPassport(fixture.copy(requestedModel=dummy))==null)
    }
    println("PASS: invalid host credentials/path/query/port, bad numbers/mode/status, credential-shaped labels and excessive strings rejected or bounded")

    // Exercise the real private JSON codec used by ChatStore without native Android/Keystore.
    val data=Class.forName("dev.lumen.chat.DataKt")
    val encode=data.getDeclaredMethod("json",ChatMessage::class.java).apply{isAccessible=true}
    val decode=data.getDeclaredMethod("message",JSONObject::class.java).apply{isAccessible=true}
    fun round(m:ChatMessage):ChatMessage=decode.invoke(null,JSONObject((encode.invoke(null,m) as JSONObject).toString())) as ChatMessage
    val msg=ChatMessage("assistant","Public answer",answerPassport=fixture)
    check(round(msg)==msg)
    check(round(msg.copy(answerPassport=unknown)).answerPassport==unknown)
    val legacy=encode.invoke(null,msg) as JSONObject;legacy.remove("answerPassport")
    check((decode.invoke(null,legacy) as ChatMessage).answerPassport==null)
    val user=ChatMessage("user","User text",answerPassport=fixture)
    val userJson=encode.invoke(null,user) as JSONObject;check(!userJson.has("answerPassport"))
    userJson.put("answerPassport",(encode.invoke(null,msg) as JSONObject).getJSONObject("answerPassport"))
    check((decode.invoke(null,userJson) as ChatMessage).answerPassport==null)
    val badMessage=encode.invoke(null,msg.copy(answerPassport=invalid)) as JSONObject
    check("SECRET_QA" !in badMessage.toString()&&"providerHost" !in badMessage.getJSONObject("answerPassport").keySet())
    val badNumbers=JSONObject((encode.invoke(null,msg) as JSONObject).toString())
    badNumbers.getJSONObject("answerPassport").put("inputTokens","123").put("outputTokens",2147483648L).put("requestedTemperature","1.0")
    val parsed=(decode.invoke(null,badNumbers) as ChatMessage).answerPassport!!
    check(parsed.inputTokens==null&&parsed.outputTokens==null&&parsed.requestedTemperature==null)
    println("PASS: assistant-only JSON roundtrip, legacy reads absent, malicious user metadata/fake numeric strings ignored, invalid host secret not retained")

    val latest=ChatMessage("user","Next question")
    val prepared=ContextBuilder.build(listOf(msg,latest),ChatSettings(contextTokens=1024))
    check(prepared.messages.all{it.answerPassport==null})
    val serialized=prepared.messages.joinToString("\n"){it.text}
    check("Public answer" in serialized&&"Next question" in serialized)
    check(listOf(fixture.requestedModel,fixture.reportedModel!!,fixture.providerHost!!,fixture.reportedFingerprint!!).none{it in serialized})
    println("PASS: answer passport stripped from future model context, ordinary conversation unchanged")
    println("4 answer passport local-storage scenario groups passed (JVM, no provider/API).")
}
