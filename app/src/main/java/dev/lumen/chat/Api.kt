package dev.lumen.chat

import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import javax.net.ssl.SSLException

data class ApiConfig(val baseUrl: String, val apiKey: String) {
    override fun toString() = "ApiConfig(baseUrl=<configured>, apiKey=<redacted>)"
}

data class ModelInfo(
    val id: String,
    val name: String = id,
    val reasoningEfforts: List<String> = emptyList(),
    val supportsImages: Boolean? = null,
    val contextWindow: Int? = null,
    val reasoningEffortsDeclared: Boolean = reasoningEfforts.isNotEmpty(),
    val supportsTools:Boolean?=null,
    val outputLimit:Int?=null
)

data class ApiImage(val mimeType: String, val bytes: ByteArray)

data class RequestMessage(val role: String, val text: String, val images: List<ApiImage> = emptyList(),
    val nativeCalls:List<NativeToolCall> = emptyList(),val toolCallId:String?=null) {
    override fun toString() = "RequestMessage(role=$role, content=<redacted>, images=" + images.size + ")"
}

data class ApiUsage(val inputTokens: Int?, val outputTokens: Int?, val cachedTokens: Int?)

/** Usage frames are partial observations of cumulative counts, not increments. */
private fun ApiUsage?.mergeReported(new: ApiUsage?): ApiUsage? = when {
    new == null -> this
    this == null -> new
    else -> {
        val input = new.inputTokens ?: inputTokens
        val output = new.outputTokens ?: outputTokens
        val cached = new.cachedTokens ?: cachedTokens
        if (input == inputTokens && output == outputTokens && cached == cachedTokens) this
        else ApiUsage(input, output, cached)
    }
}

/** Only fields genuinely transmitted or returned on the current accepted request. Never infer provider model/effective reasoning. */
internal data class ApiResponseInfo(
    val sentReasoning:String?=null,
    val sentTemperature:Double?=null,
    val reportedModel:String?=null,
    val reportedFingerprint:String?=null,
    val reportedReasoning:String?=null,
    val modelConflict:Boolean=false,
    val usage:ApiUsage?=null,
    // Observed a real, nonempty reasoning delta; raw thought text is never published.
    val reasoningObserved:Boolean=false,
    // Providers may terminate an otherwise successful HTTP/SSE response because
    // of their output-token limit. Structured Work must not save a partial file.
    val outputTruncated:Boolean=false
)

private class ApiInfoAccumulator(payload:JSONObject,private val key:String,private val publish:(ApiResponseInfo)->Unit) {
    private var info=ApiResponseInfo(
        sentReasoning=payload.opt("reasoning_effort") as? String,
        sentTemperature=(payload.opt("temperature") as? Number)?.toDouble()
    )
    private fun safe(value:Any?,max:Int):String? {
        val text=(value as? String)?.trim() ?: return null
        return text.takeIf{it.isNotEmpty()&&it.length<=max&&it.none{c->c.isISOControl()}&&
            (key.isBlank()||!it.contains(key))}
    }
    fun accepted(){runCatching{publish(info)}}
    fun receive(response:JSONObject,reportedUsage:ApiUsage?) {
        val model=safe(response.opt("model"),512)
        val conflict=info.modelConflict||(model!=null&&info.reportedModel!=null&&model!=info.reportedModel)
        val fingerprint=safe(response.opt("system_fingerprint"),256)
        val reasoning=ReasoningProfiles.normalize(safe(response.opt("reasoning_effort"),32)
            ?:safe(response.optJSONObject("reasoning")?.opt("effort"),32))
        val merged = info.usage.mergeReported(reportedUsage)
        // DeepSeek/OpenRouter-compatible streaming fields can indicate that the
        // provider is returning reasoning before its answer. Never copy or expose
        // their strings, reasoning_details, or other latent text to UI/storage.
        val choice=response.optJSONArray("choices")?.optJSONObject(0)
        val delta=choice?.optJSONObject("delta")
        val reasoningObserved=info.reasoningObserved||
            (delta?.opt("reasoning_content") as? String)?.isNotBlank()==true||
            (delta?.opt("reasoning") as? String)?.isNotBlank()==true
        val finish=(choice?.opt("finish_reason") as? String)?.trim()?.lowercase(java.util.Locale.ROOT)
        val outputTruncated=info.outputTruncated||finish=="length"||finish=="max_tokens"
        val reportedModel=if(conflict)null else model?:info.reportedModel
        val reportedFingerprint=fingerprint?:info.reportedFingerprint
        val reportedReasoning=reasoning?:info.reportedReasoning
        // Most deltas only contain text. Don't construct a metadata snapshot
        // when there is no new observation to publish.
        if(reportedModel==info.reportedModel&&reportedFingerprint==info.reportedFingerprint&&
            reportedReasoning==info.reportedReasoning&&conflict==info.modelConflict&&
            merged===info.usage&&reasoningObserved==info.reasoningObserved&&outputTruncated==info.outputTruncated)return
        val next=info.copy(
            reportedModel=reportedModel,
            reportedFingerprint=reportedFingerprint,
            reportedReasoning=reportedReasoning,
            modelConflict=conflict,usage=merged,reasoningObserved=reasoningObserved,outputTruncated=outputTruncated
        )
        info=next;runCatching{publish(info)}
    }
}

enum class ApiInterruption { IDLE_TIMEOUT, DISCONNECTED, PROVIDER_TERMINATED }
class ApiException(message: String, val statusCode: Int? = null, val unsupportedReasoning:Boolean=false,
    val interruption:ApiInterruption?=null, val quotaExceeded:Boolean=false,
    val malformedTool:Boolean=false) : IOException(message)

internal fun invalidNativeFrame(message:String="Некорректный вызов инструмента. Действие не выполнено."):Nothing =
    throw ApiException(message,malformedTool=true)

private fun nativeRows(part:JSONObject?):JSONArray? {
    if(part==null)return null
    if(!part.isNull("function_call"))invalidNativeFrame()
    if(part.isNull("tool_calls"))return null
    return part.optJSONArray("tool_calls") ?: invalidNativeFrame()
}

private fun verifyToolFinish(reason:String?,seen:Boolean){
    if(reason=="function_call" || reason=="tool_calls" && !seen)invalidNativeFrame()
}

/** The ordinary text projection deliberately ignores unknown parts. That is
 * not evidence of an empty native tool envelope. Keep that projection for
 * ordinary answers, but never release a call from an ambiguous envelope. */
private fun hasUnexpectedNativeContent(part:JSONObject?):Boolean {
    if(part==null)return false
    if(!blankNativeRefusal(part.opt("refusal"))||!part.isNull("audio"))return true
    return when(val content=part.opt("content")){
        null,JSONObject.NULL,is String->false
        is JSONArray->(0 until content.length()).any{!plainNativeTextPart(content.optJSONObject(it))}
        else->true
    }
}
private fun blankNativeRefusal(value:Any?):Boolean =
    value==null||value==JSONObject.NULL||value is String&&value.isBlank()

private fun plainNativeTextPart(part:JSONObject?):Boolean {
    if(part==null||providerTextPart(part)==null)return false
    return part.keys().asSequence().all { key ->
        when(key){
            "type","text"->true
            "refusal"->blankNativeRefusal(part.opt(key))
            "audio"->part.isNull(key)
            // Known metadata placeholders, never arbitrary sibling payloads.
            "annotations","logprobs"->part.isNull(key)||(part.opt(key) as? JSONArray)?.length()==0
            else->false
        }
    }
}
private fun rejectMixedNativeContent():Nothing =
    invalidNativeFrame("Модель смешала вызов инструмента с отказом или другим содержимым. Действие не выполнено.")

/** Blocking API. Run on a worker thread; onDelta also runs on that worker. */
object ApiClient {
    private val transport = OpenAiTransport { url -> url.openConnection() as HttpURLConnection }

    fun listModels(config: ApiConfig, call: ApiCall = ApiCall()): List<ModelInfo> =
        transport.listModels(config, call)

    fun stream(
        config: ApiConfig,
        model: String,
        messages: List<RequestMessage>,
        reasoningEffort: String? = null,
        temperature: Double? = null,
        call: ApiCall = ApiCall(),
        onDelta: (String) -> Unit
    ): ApiUsage? = transport.stream(config, model, messages, reasoningEffort, temperature, call, onDelta)

    internal fun streamWithInfo(
        config:ApiConfig, model:String, messages:List<RequestMessage>, reasoningEffort:String?,
        temperature:Double?, call:ApiCall, onInfo:(ApiResponseInfo)->Unit, onDelta:(String)->Unit
    ):ApiUsage? = transport.streamWithInfo(config,model,messages,reasoningEffort,temperature,call,onInfo,onDelta)
    internal fun streamWorkWithInfo(config:ApiConfig,model:String,messages:List<RequestMessage>,reasoningEffort:String?,
        temperature:Double?,call:ApiCall,onProviderEvent:(Boolean)->Unit,onInfo:(ApiResponseInfo)->Unit,onDelta:(String)->Unit):ApiUsage?=
        transport.streamWorkWithInfo(config,model,messages,reasoningEffort,temperature,call,onProviderEvent,onInfo,onDelta)
    internal fun streamNative(config:ApiConfig,model:String,messages:List<RequestMessage>,reasoningEffort:String?,
        temperature:Double?,call:ApiCall,mode:NativeToolMode,onInfo:(ApiResponseInfo)->Unit,
        onCalls:(List<NativeToolCall>)->Unit,onDelta:(String)->Unit):ApiUsage?=
        transport.streamNative(config,model,messages,reasoningEffort,temperature,call,mode,onInfo,onCalls,onDelta)
}

/** One-shot fixed-length request. Keep binary snapshots, never a giant Base64 JSON string.
 * The private random marker is checked for exact multiplicity before opening HTTP. */
private class UploadBody(json:String, marker:String, private val images:MutableList<ByteArray>){
    private val parts=ArrayList<ByteArray>()
    val size:Int
    init {
        var start=0
        for(image in images){
            val pos=json.indexOf(marker,start)
            require(pos>=start)
            parts.add(json.substring(start,pos).toByteArray())
            start=pos+marker.length
        }
        require(images.isEmpty()||json.indexOf(marker,start)<0)
        parts.add(json.substring(start).toByteArray())
        val total=parts.sumOf{it.size.toLong()}+images.sumOf{4L*((it.size+2)/3)}
        require(total<=Int.MAX_VALUE)
        size=total.toInt()
    }
    fun writeTo(out:java.io.OutputStream,call:ApiCall){
        // 48 KiB is divisible by 3. Only the last chunk of each image is padded.
        val step=48*1024
        try{
            for(i in parts.indices){
                val part=parts[i]
                for(at in part.indices step step){
                    call.check()
                    out.write(part,at,minOf(step,part.size-at))
                }
                if(i==images.size)break
                val image=images[i]
                for(at in image.indices step step){
                    call.check()
                    out.write(Base64.getEncoder().encode(image.copyOfRange(at,minOf(at+step,image.size))))
                }
            }
            call.check()
        }finally{
            parts.clear()
            images.clear()
        }
    }
}

internal class OpenAiTransport(private val openHttp: (URL) -> HttpURLConnection) {
    fun listModels(config: ApiConfig, call: ApiCall = ApiCall()): List<ModelInfo> =
        request(config, "models", call, operation=SparkApiDiagnostics.Operation.MODELS) { connection, _ ->
            val json = readJson(consumeJson(connection.inputStream, call))
            val models = json.optJSONArray("data") ?: json.optJSONArray("models")
                ?: throw ApiException("Ответ /models не содержит списка моделей.")
            val seen = LinkedHashSet<String>()
            val tooken=ModelProvider.forEndpoint(config.baseUrl)==ModelProvider.TOOKEN
            buildList {
                for (i in 0 until models.length()) {
                    call.check()
                    val obj = models.optJSONObject(i)
                    val id = (obj?.string("id") ?: models.opt(i) as? String)?.trim().orEmpty()
                    if (id.isEmpty() || id.length > 512 || !seen.add(id)) continue
                    val caps = obj?.optJSONObject("capabilities")
                    val reasoning = obj?.optJSONObject("reasoning") ?: caps?.optJSONObject("reasoning")
                    val effortArrays = listOfNotNull(
                        obj?.optJSONArray("reasoning_efforts"),
                        obj?.optJSONArray("supported_reasoning_efforts"),
                        caps?.optJSONArray("reasoning_efforts"),
                        reasoning?.optJSONArray("supported_efforts"),
                        reasoning?.optJSONArray("efforts"),
                        obj?.optJSONObject("effort")?.optJSONArray("supported_levels")
                    )
                    val reasoningDisabled = obj?.boolean("supports_reasoning") == false
                        || caps?.boolean("supports_reasoning") == false || caps?.boolean("reasoning") == false || tooken&&reasoning?.boolean("supported")==false
                    val variants=if(tooken)obj?.optJSONArray("variants") else null
                    val variantEfforts=buildList{
                        if(variants!=null)for(j in 0 until variants.length()){
                            val variant=variants.optJSONObject(j)?:continue
                            val mapping=variant.optJSONObject("body")?:continue
                            val effort=ReasoningProfiles.normalize(mapping.string("reasoning_effort"))
                            if(mapping.length()==1&&effort!=null&&variant.string("id")==effort)add(effort)
                        }
                    }
                    val efforts = if (reasoningDisabled) emptyList() else (reasoningEfforts(effortArrays)+variantEfforts).distinct()
                    val effortsDeclared = efforts.isNotEmpty() || reasoningDisabled || tooken&&(effortArrays.isNotEmpty()||variants!=null)
                    val modalities = obj?.optJSONArray("input_modalities")
                        ?: caps?.optJSONArray("input_modalities") ?: (if(tooken)caps?.optJSONArray("input") else null)
                        ?: obj?.optJSONObject("modalities")?.optJSONArray("input")
                    val vision = obj?.boolean("supports_images") ?: caps?.boolean("supports_images")
                        ?: caps?.boolean("vision") ?: modalities?.let { values ->
                            (0 until values.length()).any {
                                (values.opt(it) as? String)?.lowercase() in setOf("image", "images", "vision")
                            }
                        }
                    val contextWindow = obj?.count("context_window") ?: obj?.count("context_length")
                        ?: caps?.count("context_window") ?: (if(tooken)obj?.optJSONObject("limit")?.count("context") else null)
                    add(TookenCatalog.enrich(config.baseUrl,ModelInfo(
                        id,
                        obj?.string("display_name")?.ifBlank { null }
                            ?: obj?.string("name")?.ifBlank { null } ?: id,
                        efforts,
                        vision,
                        contextWindow?.takeIf { it > 0 },
                        effortsDeclared,
                        obj?.boolean("supports_tools") ?: obj?.boolean("supports_tool_calling")
                            ?: caps?.boolean("supports_tools") ?: caps?.boolean("tool_calling")
                            ?: caps?.boolean("function_calling") ?: (if(tooken)caps?.boolean("tools") else null),
                        (if(tooken)obj?.count("output_limit") ?: obj?.optJSONObject("limit")?.count("output") else null)?.takeIf{it>0}
                    )))
                }
            }
        }

    fun stream(
        config: ApiConfig,
        model: String,
        messages: List<RequestMessage>,
        reasoningEffort: String? = null,
        temperature: Double? = null,
        call: ApiCall = ApiCall(),
        onDelta: (String) -> Unit
    ): ApiUsage? = streamWithInfo(config,model,messages,reasoningEffort,temperature,call,{},onDelta)

    internal fun streamWithInfo(
        config:ApiConfig,model:String,messages:List<RequestMessage>,reasoningEffort:String?,
        temperature:Double?,call:ApiCall,onInfo:(ApiResponseInfo)->Unit,onDelta:(String)->Unit
    ):ApiUsage?=streamInternal(config,model,messages,reasoningEffort,temperature,call,null,onInfo,{},onDelta)
    internal fun streamWorkWithInfo(config:ApiConfig,model:String,messages:List<RequestMessage>,reasoningEffort:String?,
        temperature:Double?,call:ApiCall,onProviderEvent:(Boolean)->Unit,onInfo:(ApiResponseInfo)->Unit,onDelta:(String)->Unit):ApiUsage?=
        streamInternal(config,model,messages,reasoningEffort,temperature,call,null,onInfo,{},onDelta,
            postReadTimeout=9*60_000,onProviderEvent=onProviderEvent,operation=SparkApiDiagnostics.Operation.WORK)
    internal fun streamNative(config:ApiConfig,model:String,messages:List<RequestMessage>,reasoningEffort:String?,
        temperature:Double?,call:ApiCall,mode:NativeToolMode,onInfo:(ApiResponseInfo)->Unit,
        onCalls:(List<NativeToolCall>)->Unit,onDelta:(String)->Unit):ApiUsage?=
        streamInternal(config,model,messages,reasoningEffort,temperature,call,mode,onInfo,onCalls,onDelta)
    private fun streamInternal(
        config:ApiConfig,model:String,messages:List<RequestMessage>,reasoningEffort:String?,
        temperature:Double?,call:ApiCall,mode:NativeToolMode?,onInfo:(ApiResponseInfo)->Unit,
        onCalls:(List<NativeToolCall>)->Unit,onDelta:(String)->Unit,
        postReadTimeout:Int=reasoningIdleTimeout(reasoningEffort),onProviderEvent:(Boolean)->Unit={},
        operation:SparkApiDiagnostics.Operation=if(mode==null)SparkApiDiagnostics.Operation.CHAT else SparkApiDiagnostics.Operation.NATIVE
    ):ApiUsage? {
        call.check()
        if (model.isBlank() || model.length > 512) throw ApiException("Выбери модель перед отправкой.")
        if (messages.isEmpty()) throw ApiException("В запросе нет сообщений.")
        if (temperature != null && (!temperature.isFinite() || temperature !in 0.0..2.0)) {
            throw ApiException("Температура должна быть от 0 до 2.")
        }
        val payload = JSONObject().put("model", model).put("stream", true)
        val advertisedTools = mode?.let { NativeToolContract.namesOf(it.definitions) }.orEmpty()
        if(mode!=null){
            payload.put("tools",mode.definitions).put("tool_choice",if(mode.allowCalls)"auto" else "none")
        }
        ReasoningProfiles.applyTo(payload, config.baseUrl, reasoningEffort)
        if (temperature != null && ReasoningProfiles.supportsTemperature(config.baseUrl, model, reasoningEffort)) {
            payload.put("temperature", temperature)
        }
        val arr = JSONArray()
        val images=ArrayList<ByteArray>()
        val marker=if(messages.any{it.images.isNotEmpty()})java.util.UUID.randomUUID().toString() else ""
        var bytes = 0L
        for (msg in messages) {
            call.check()
            if (msg.role !in validRoles && !(mode!=null&&msg.role=="tool")) throw ApiException("Неизвестная роль сообщения.")
            if(mode==null&&(msg.nativeCalls.isNotEmpty()||msg.toolCallId!=null))throw ApiException("Вызовы инструментов не разрешены.")
            if(msg.role=="tool"&&(msg.nativeCalls.isNotEmpty()||msg.images.isNotEmpty()||!NativeToolContract.validId(msg.toolCallId.orEmpty())))throw ApiException("Некорректный результат инструмента.")
            if(msg.role!="tool"&&msg.toolCallId!=null||msg.nativeCalls.isNotEmpty()&&(msg.role!="assistant"||msg.nativeCalls.size!=1))throw ApiException("Некорректный вызов инструмента.")
            val content = if (msg.images.isEmpty()) msg.text else {
                if (msg.role != "user") throw ApiException("Изображения можно добавлять только к запросу пользователя.")
                val parts = JSONArray()
                if (msg.text.isNotEmpty()) parts.put(JSONObject().put("type", "text").put("text", msg.text))
                for (image in msg.images) {
                    call.check()
                    val mime = image.mimeType.lowercase()
                    if (mime !in supportedImages || image.bytes.isEmpty()) {
                        throw ApiException("Поддерживаются изображения JPEG, PNG, GIF и WebP.")
                    }
                    bytes += image.bytes.size
                    if (image.bytes.size > maxImageBytes || bytes > maxTotalImageBytes) {
                        throw ApiException("Изображения слишком большие для одного запроса.")
                    }
                    images.add(image.bytes.copyOf())
                    parts.put(JSONObject().put("type", "image_url").put("image_url",
                        JSONObject().put("url", "data:$mime;base64,$marker")))
                }
                parts
            }
            val encoded=JSONObject().put("role",msg.role).put("content",content)
            if(msg.role=="tool")encoded.put("tool_call_id",msg.toolCallId)
            if(msg.nativeCalls.isNotEmpty()){
                val c=msg.nativeCalls.single()
                if(!NativeToolContract.validCall(c)||c.name !in advertisedTools)
                    throw ApiException("Некорректный вызов инструмента.")
                encoded.put("content",if(msg.text.isEmpty())JSONObject.NULL else msg.text)
                encoded.put("tool_calls",JSONArray().put(JSONObject().put("id",c.id).put("type","function")
                    .put("function",JSONObject().put("name",c.name).put("arguments",c.arguments))))
            }
            arr.put(encoded)
        }
        payload.put("messages", arr)
        call.check()
        val serialized = UploadBody(payload.toString(),marker,images)
        payload.remove("messages")
        call.check()
        val info=ApiInfoAccumulator(payload,config.apiKey.trim(),onInfo)
        return request(config, "chat/completions", call, serialized,postReadTimeout,operation,model,
            inspectReasoningRejection=payload.has("reasoning_effort"),
            onBegin={ticket->
                SparkApiDiagnostics.sentReasoning(ticket,payload.opt("reasoning_effort") as? String)
                // The encoded native calls passed the existing validators above.
                messages.forEach{msg->msg.nativeCalls.forEach{c->
                    SparkApiDiagnostics.tool(ticket,SparkApiDiagnostics.ToolPhase.INCLUDED_IN_REQUEST,c.name)
                }}
                advertisedTools.forEach { name ->
                    SparkApiDiagnostics.tool(ticket,SparkApiDiagnostics.ToolPhase.AVAILABLE_TO_MODEL,name)
                }
            }) { connection,ticket ->
            fun publishCalls(calls:List<NativeToolCall>){
                call.check()
                if(calls.any{it.name !in advertisedTools})
                    invalidNativeFrame("API запросил инструмент, который не был доступен в этом запросе.")
                calls.forEach{SparkApiDiagnostics.tool(ticket,SparkApiDiagnostics.ToolPhase.RETURNED_BY_MODEL,it.name)}
                call.check();onCalls(calls);call.check()
            }
            // HTTP success confirms that this exact serialized request was accepted.
            runCatching{onProviderEvent(false)}
            call.check()
            info.accepted()
            call.check()
            val jsonDelivery=connection.contentType.orEmpty().contains("json", ignoreCase = true)
            SparkApiDiagnostics.responseFormat(ticket,jsonDelivery)
            fun observeMetadata(obj:JSONObject){
                if(ticket==null)return
                val choice=obj.optJSONArray("choices")?.optJSONObject(0)
                val delta=choice?.optJSONObject("delta")
                val message=choice?.optJSONObject("message")
                val reasoning=(delta?.opt("reasoning_content") as? String)?.isNotBlank()==true||
                    (delta?.opt("reasoning") as? String)?.isNotBlank()==true||
                    (message?.opt("reasoning_content") as? String)?.isNotBlank()==true
                SparkApiDiagnostics.frame(ticket,choice?.opt("finish_reason") as? String,reasoning)
            }
            fun observedText(text:String){call.check();SparkApiDiagnostics.textChunk(ticket,text.length);onDelta(text);call.check()}
            connection.inputStream.use { input ->
                if (jsonDelivery) {
                    // A minority of compatible providers respond with one normal JSON completion.
                    val response = readJson(consumeJson(input, call))
                    observeMetadata(response)
                    runCatching{onProviderEvent(true)};call.check()
                    if (response.has("error") && !response.isNull("error")) {
                        throw ApiException("API вернул ошибку генерации.",interruption=ApiInterruption.PROVIDER_TERMINATED)
                    }
                    val reportedUsage=usage(response)
                    SparkApiDiagnostics.usage(ticket,reportedUsage)
                    info.receive(response,reportedUsage)
                    val choice = response.optJSONArray("choices")?.optJSONObject(0)
                    val finishReason=providerFinishReason(choice)
                    val message=choice?.optJSONObject("message")
                    val text=contentText(message?.opt("content"))
                    val calls=nativeRows(message)
                    verifyToolFinish(finishReason,calls!=null&&calls.length()>0)
                    if(calls!=null&&calls.length()>0){
                        checkProviderFinish(finishReason)
                        if(hasUnexpectedNativeContent(message))rejectMixedNativeContent()
                        if(mode==null||!mode.allowCalls||text.isNotBlank()||text.length>4096)invalidNativeFrame("API вернул неподдерживаемый вызов инструмента.")
                        val accumulator=NativeToolContract.Accumulator()
                        accumulator.accept(calls,complete=true)
                        publishCalls(accumulator.finish(finishReason))
                    }else{
                        if(text.isEmpty()){
                            checkProviderFinish(finishReason)
                            throw ApiException("Модель не вернула текст ответа.")
                        }
                        call.check();observedText(text)
                    }
                    checkProviderFinish(finishReason)
                    reportedUsage
                } else {
                    val accumulator=if(mode!=null)NativeToolContract.Accumulator()else null
                    val usage=parseStream(input,call,::observedText,{obj,reportedUsage->
                        observeMetadata(obj)
                        runCatching{onProviderEvent(true)};call.check()
                        SparkApiDiagnostics.usage(ticket,reportedUsage)
                        info.receive(obj,reportedUsage)
                    },accumulator)
                    if(accumulator?.seen==true){
                        if(accumulator.sawUnexpectedContent)rejectMixedNativeContent()
                        if(mode?.allowCalls!=true||accumulator.sawText)invalidNativeFrame("API вернул неподдерживаемый вызов инструмента.")
                        publishCalls(accumulator.finish(accumulator.reason))
                    }
                    usage
                }
            }
        }
    }

    private fun <T> request(
        config:ApiConfig,route:String,call:ApiCall,body:UploadBody?=null,postReadTimeout:Int=180_000,
        operation:SparkApiDiagnostics.Operation,model:String?=null,
        inspectReasoningRejection:Boolean=false,onBegin:(SparkApiDiagnostics.Ticket)->Unit={},
        read:(HttpURLConnection,SparkApiDiagnostics.Ticket?)->T
    ):T {
        val ticket=SparkApiDiagnostics.begin(operation,model)
        if(ticket!=null)runCatching{onBegin(ticket)}
        var status:Int?=null
        try{
            val result=performRequest(config,route,call,body,postReadTimeout,ticket,inspectReasoningRejection){connection->
                // Response code has already been checked and recorded exactly once.
                status=200
                read(connection,ticket)
            }
            SparkApiDiagnostics.finish(ticket)
            return result
        }catch(error:Throwable){
            // Preserve transport semantics. Never read or serialize the message/body.
            val kind=SparkApiDiagnostics.classify(error,(error as? ApiException)?.statusCode?:status)
            SparkApiDiagnostics.finish(ticket,kind)
            throw error
        }
    }

    private fun <T> performRequest(
        config: ApiConfig,
        route: String,
        call: ApiCall,
        body: UploadBody?,
        postReadTimeout:Int,
        ticket:SparkApiDiagnostics.Ticket?,
        inspectReasoningRejection:Boolean,
        read: (HttpURLConnection) -> T
    ): T {
        call.check()
        val key = config.apiKey.trim()
        if (key.isEmpty() || key.any { it <= ' ' || it.code == 127 }) {
            throw ApiException("Введи действующий API-ключ без пробелов.")
        }
        val url = safeEndpoint(config.baseUrl, route)
        var connection: HttpURLConnection? = null
        try {
            val http = openHttp(url)
            connection = http
            call.attach(http)
            http.instanceFollowRedirects = false
            http.connectTimeout = call.timeoutCap(12_000)
            http.readTimeout = call.timeoutCap(if (body == null) 18_000 else postReadTimeout)
            http.useCaches = false
            http.requestMethod = if (body == null) "GET" else "POST"
            http.setRequestProperty("Authorization", "Bearer $key")
            http.setRequestProperty("Accept", if (body == null) "application/json" else "text/event-stream, application/json")
            if (body != null) {
                http.doOutput = true
                http.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                http.setFixedLengthStreamingMode(body.size)
                call.check()
                http.outputStream.use { body.writeTo(it,call) }
                call.check()
            }
            val status = http.responseCode
            call.check()
            SparkApiDiagnostics.status(ticket,status)
            if (status !in 200..299) {
                val detail=if(status==429 || inspectReasoningRejection && status in setOf(400,422))
                    boundedError(http,call) else null
                val unsupported=inspectReasoningRejection && status in setOf(400,422) &&
                    detail?.opt("param")=="reasoning_effort" &&
                    detail.opt("code") in setOf("unsupported_value","unsupported_parameter","invalid_value")
                val quota=status==402 || status==429 && listOf("code","type").any {
                    detail?.opt(it) in setOf("insufficient_quota","quota_exceeded","billing_hard_limit_reached")
                }
                val explanation=when {
                    quota -> "Квота API исчерпана. Проверь баланс и лимит расходов."
                    unsupported -> "API отклонил выбранный уровень рассуждений. Проверь настройки модели."
                    else -> statusMessage(status)
                }
                throw ApiException(explanation,status,unsupported,quotaExceeded=quota)
            }
            val result = read(http)
            call.check()
            return result
        } catch (e: ApiException) {
            call.check()
            throw e
        } catch (e: SocketTimeoutException) {
            call.check()
            throw ApiException("API не прислал данные за допустимое время ожидания. Запрос автоматически не повторён.",interruption=ApiInterruption.IDLE_TIMEOUT)
        } catch (e: SSLException) {
            call.check()
            throw ApiException("Не удалось установить защищённое соединение с API.").apply{initCause(e)}
        } catch (e: CharacterCodingException) {
            call.check()
            throw ApiException("API вернул повреждённый текст UTF-8.")
        } catch (e: IOException) {
            call.check()
            throw ApiException("Соединение с API прервалось. Проверь сеть и адрес.",interruption=ApiInterruption.DISCONNECTED)
        } finally {
            if (connection != null) {
                call.detach(connection)
                runCatching { connection.disconnect() }
            }
        }
    }

    private fun parseStream(input: InputStream, call: ApiCall, onDelta: (String) -> Unit, onMetadata:(JSONObject,ApiUsage?)->Unit,
        native:NativeToolContract.Accumulator?=null): ApiUsage? {
        val reader = BoundedSseLineReader(strictUtf8Reader(input),call)
        val data = StringBuilder()
        var lastUsage: ApiUsage? = null
        var sawText = false
        var terminalReason: String? = null
        var done = false
        var eventType = ""
        var firstLine = true
        var wireChars=0L
        var outputChars=0
        // Native compatible SSE can emit an empty formatting delta before a call.
        // Hold only bounded leading whitespace; never accept actual mixed prose.
        val pendingNativeWhitespace=StringBuilder()
        var nativeWhitespaceChars=0

        fun dispatch() {
            if(eventType=="error")throw ApiException("API прервал генерацию с ошибкой.",interruption=ApiInterruption.PROVIDER_TERMINATED)
            if (data.isEmpty()) {
                eventType = ""
                return
            }
            val payload = data.toString()
            data.setLength(0)
            eventType = ""
            call.check()
            if (payload.trim() == "[DONE]") {
                done = true
                return
            }
            if (payload.isBlank()) return
            val obj = readJson(payload)
            if (obj.has("error") && !obj.isNull("error")) throw ApiException("API прервал генерацию с ошибкой.",interruption=ApiInterruption.PROVIDER_TERMINATED)
            val choice = obj.optJSONArray("choices")?.optJSONObject(0)
            val rawDelta=choice?.opt("delta")
            val delta=rawDelta as? JSONObject
            val nativeRows=nativeRows(delta)
            val hasRows=nativeRows!=null&&nativeRows.length()>0
            // Refusal/opaque parts and malformed deltas can arrive separately
            // from the call, even after its finish. Ordinary text is unchanged.
            if(native!=null&&!native.sawUnexpectedContent&&
                (rawDelta!=null&&rawDelta!=JSONObject.NULL&&delta==null||hasUnexpectedNativeContent(delta)))
                native.sawUnexpectedContent=true
            val text=contentText(delta?.opt("content"))
            if(text.length>maxJsonChars-outputChars)throw ApiException("Ответ API слишком большой.")
            outputChars+=text.length
            val finishReason=providerFinishReason(choice)
            if(terminalReason!=null){
                // A compatible gateway may append usage/metadata, but may
                // not resume visible output or change an accepted finish.
                checkProviderFinish(finishReason)
                if(native?.sawUnexpectedContent==true&&(native.seen||hasRows))rejectMixedNativeContent()
                if(text.isNotEmpty()||hasRows||
                    finishReason!=null&&finishReason!=terminalReason)
                    throw ApiException("API продолжил отправлять ответ после его завершения.")
            }
            val reportedUsage=usage(obj)
            lastUsage=lastUsage.mergeReported(reportedUsage)
            onMetadata(obj,reportedUsage)
            if(hasRows){
                if(native==null)invalidNativeFrame("API вернул вызов инструмента без разрешения.")
                native.accept(checkNotNull(nativeRows))
                pendingNativeWhitespace.setLength(0)
            }
            if(text.isNotEmpty()){
                call.check()
                if(native!=null&&!native.sawText&&text.isBlank()&&text.length<=4096-nativeWhitespaceChars){
                    nativeWhitespaceChars+=text.length
                    if(!native.seen)pendingNativeWhitespace.append(text)
                }else{
                    if(native?.seen==true)invalidNativeFrame("API вернул неподдерживаемый вызов инструмента.")
                    native?.sawText=true
                    sawText = true
                    if(pendingNativeWhitespace.isNotEmpty()){
                        onDelta(pendingNativeWhitespace.toString());pendingNativeWhitespace.setLength(0)
                    }
                    onDelta(text)
                }
            }
            checkProviderFinish(finishReason)
            if (finishReason!=null){
                terminalReason=finishReason;native?.reason=finishReason
            }
        }

        // Consume lines using a bounded buffer, including CR-only and CRLF streams.
        reader.use {
            while (!done) {
                call.check()
                val raw = reader.readLine() ?: break
                wireChars+=raw.length+1L
                if(wireChars>64L*1024*1024)throw ApiException("Поток API слишком большой.")
                val line = if (firstLine) raw.removePrefix("\uFEFF") else raw
                firstLine = false
                val colon = line.indexOf(':')
                val field = if (colon < 0) line else line.substring(0, colon)
                val value = if (colon < 0) "" else line.substring(colon + 1).removePrefix(" ")
                when {
                    line.isEmpty() -> dispatch()
                    field == "event" -> eventType = value
                    field == "data" -> {
                        if (data.length + value.length + 1 > maxEventChars) {
                            throw ApiException("Событие потока превышает допустимый размер.")
                        }
                        if (data.isNotEmpty()) data.append('\n')
                        data.append(value)
                    }
                }
            }
            // Some compatibility gateways omit just the final blank line.
            if (!done && (data.isNotEmpty()||eventType=="error")) dispatch()
        }
        if (!done && terminalReason==null) throw ApiException("Поток оборвался до завершения ответа.",interruption=ApiInterruption.DISCONNECTED)
        verifyToolFinish(terminalReason,native?.seen==true)
        if(native?.seen!=true&&pendingNativeWhitespace.isNotEmpty()){
            call.check();sawText=true;onDelta(pendingNativeWhitespace.toString())
        }
        if (!sawText&&native?.seen!=true) throw ApiException("Модель не вернула текст ответа.")
        return lastUsage
    }

    private fun usage(obj: JSONObject): ApiUsage? {
        val u = obj.optJSONObject("usage") ?: return null
        val input = u.count("prompt_tokens") ?: u.count("input_tokens")
        val output = u.count("completion_tokens") ?: u.count("output_tokens")
        val cached = u.optJSONObject("prompt_tokens_details")?.count("cached_tokens")
            ?: u.optJSONObject("input_tokens_details")?.count("cached_tokens")
            ?: u.count("cache_read_input_tokens") ?: u.count("cached_tokens")
        return if (input == null && output == null && cached == null) null else ApiUsage(input, output, cached)
    }
}

private const val maxJsonChars = 4 * 1024 * 1024
private const val maxEventChars = 2 * 1024 * 1024
private const val maxImageBytes = 6 * 1024 * 1024
private const val maxTotalImageBytes = 12 * 1024 * 1024
private val supportedImages = setOf("image/jpeg", "image/png", "image/gif", "image/webp")
private val validRoles = setOf("system", "developer", "user", "assistant")

private fun safeEndpoint(raw: String, route: String): URL {
    val parsed = try { URI(raw.trim().trimEnd('/')) } catch (_: Exception) { null }
    if (parsed == null || !parsed.scheme.equals("https", ignoreCase = true) || parsed.host.isNullOrBlank()
        || parsed.rawUserInfo != null || parsed.rawQuery != null || parsed.rawFragment != null
        || parsed.port > 65535 || parsed.port == 0) {
        throw ApiException("Укажи базовый адрес HTTPS без логина, параметров или фрагмента.")
    }
    return try { URI(parsed.toASCIIString() + "/" + route).toURL() } catch (_: Exception) {
        throw ApiException("Базовый адрес API некорректен.")
    }
}

/** No automatic replay. For explicit expensive reasoning the old three-minute
 * read-idle budget could close an active model before its first emitted delta.
 * Fast/default requests retain the existing failure responsiveness. Work keeps
 * its explicit budget and the service still enforces the total task deadline. */
private fun reasoningIdleTimeout(effort:String?):Int=
    if(ReasoningProfiles.normalize(effort) in setOf("high","xhigh","max","ultra"))9*60_000 else 180_000

private fun providerFinishReason(choice:JSONObject?):String? {
    val raw=choice?.opt("finish_reason")
    if(raw==null||raw==JSONObject.NULL)return null
    if(raw !is String)throw ApiException("API вернул неверный статус завершения ответа.")
    return raw.trim().takeIf(String::isNotEmpty)?.lowercase(java.util.Locale.ROOT)
}

/** Never treat an explicit abnormal terminal reason as a successful answer/tool.
 * Keep permissive normal compatibility (stop, length/max_tokens, [DONE], unknown
 * gateway reason), with existing truncation metadata for structured output. */
private fun checkProviderFinish(reason:String?) {
    when(reason?.trim()?.lowercase(java.util.Locale.ROOT)){
        "content_filter"->throw ApiException("Провайдер прервал ответ фильтром содержимого.",interruption=ApiInterruption.PROVIDER_TERMINATED)
        "error","failed","cancelled","canceled","aborted","timeout"->
            throw ApiException("Провайдер не завершил генерацию.",interruption=ApiInterruption.PROVIDER_TERMINATED)
    }
}

private fun strictUtf8Reader(input:InputStream)=InputStreamReader(input,Charsets.UTF_8.newDecoder()
    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT))

private fun readJson(raw: String): JSONObject = ApiWireJson.objectOrNull(raw,allowLeadingBom=true)
    ?: throw ApiException("API вернул данные не в ожидаемом формате.")

private fun consumeJson(input: InputStream, call: ApiCall): String {
    val output = StringBuilder()
    strictUtf8Reader(input).use { r ->
        val buffer = CharArray(4096)
        while (true) {
            call.check()
            val n = r.read(buffer)
            if (n < 0) break
            if (output.length + n > maxJsonChars) throw ApiException("Ответ API слишком большой.")
            output.append(buffer, 0, n)
        }
    }
    return output.toString()
}

/** Bound a line before allocating its content. A reusable chunk removes per-character
 * Reader calls and delivers a CR-terminated event without waiting for a following byte.
 * Skip the optional LF of CRLF on the next read, even across chunks. */
internal class BoundedSseLineReader(
    private val reader:java.io.Reader,private val call:ApiCall,
    private val limit:Int=maxEventChars
):java.io.Closeable {
    private val buffer=CharArray(4096)
    private var start=0
    private var end=0
    private var skipLf=false

    private fun refill():Boolean {
        while(start>=end) {
            call.check()
            val n=reader.read(buffer,0,buffer.size)
            if(n<0)return false
            start=0;end=n
        }
        return true
    }
    fun readLine():String? {
        call.check()
        if(skipLf) {
            skipLf=false
            if(refill()&&buffer[start]=='\n')start++
        }
        var accumulated:StringBuilder?=null
        while(refill()){
            val from=start
            while(start<end&&buffer[start]!='\r'&&buffer[start]!='\n')start++
            val count=start-from
            if(count>limit-(accumulated?.length?:0))throw ApiException("Строка потока слишком большая.")
            if(start<end){
                skipLf=buffer[start++]=='\r'
                return if(accumulated==null)String(buffer,from,count)
                else accumulated.append(buffer,from,count).toString()
            }
            if(accumulated==null)accumulated=StringBuilder(minOf(limit,maxOf(count,64)))
            accumulated.append(buffer,from,count)
        }
        return accumulated?.toString()?.takeIf{it.isNotEmpty()}
    }
    override fun close()=reader.close()
}

/** Read only a bounded structured error. No raw error body is surfaced, logged or used as instructions.
 * Inspecting optional detail must not consume the normal model timeout. A
 * child watchdog disconnects a stalled error response without expiring the
 * parent: retain its known HTTP status unless the parent itself was stopped. */
private fun boundedError(http:HttpURLConnection,call:ApiCall):JSONObject? = try {
    call.bounded(1_500).use { scope ->
        val probe=scope.call
        probe.attach(http)
        try {
            http.readTimeout=probe.timeoutCap(1_500)
            val out=java.io.ByteArrayOutputStream()
            val error=http.errorStream
            if(error==null)null else {
                var oversized=false
                error.use{input->
                    val buffer=ByteArray(2048)
                    while(true){
                        probe.check();val n=input.read(buffer);probe.check();if(n<0)break
                        if(out.size()+n>16*1024){oversized=true;break};out.write(buffer,0,n)
                    }
                }
                probe.check()
                if(oversized)null else ApiWireJson.objectOrNull(out.toString("UTF-8"),allowLeadingBom=true)?.optJSONObject("error")
            }
        }finally{probe.detach(http)}
    }
}catch(_:Exception){call.check();null}

private fun statusMessage(status: Int) = when (status) {
    in 300..399 -> "API перенаправил запрос. Укажи конечный HTTPS-адрес."
    400, 422 -> "API отклонил параметры. Проверь модель и её настройки."
    401 -> "API-ключ не принят. Проверь ключ в настройках."
    402 -> "API сообщает об ограничении оплаты. Проверь баланс ключа."
    403 -> "У ключа нет доступа к API или выбранной модели."
    404 -> "Адрес API или выбранная модель не найдены."
    408 -> "API не ответил вовремя."
    413 -> "Запрос слишком большой. Сократи контекст или вложения."
    429 -> "Достигнут лимит запросов или токенов. Повтори позже."
    in 500..599 -> "Сервис API временно недоступен."
    else -> "API отклонил запрос (HTTP $status)."
}

private fun JSONObject.string(key: String) = opt(key) as? String
private fun JSONObject.boolean(key: String) = opt(key) as? Boolean
private fun JSONObject.count(key: String): Int? {
    val n = (opt(key) as? Number)?.toDouble() ?: return null
    return n.takeIf { it in 0.0..Int.MAX_VALUE.toDouble() && it % 1.0 == 0.0 }?.toInt()
}

private fun reasoningEfforts(arrays: List<JSONArray>): List<String> =
    buildSet {
        for (arr in arrays) {
            for (i in 0 until arr.length()) {
                ReasoningProfiles.normalize(arr.opt(i) as? String)?.let(::add)
            }
        }
    }.toList()

private fun providerTextPart(segment:JSONObject?):String? =
    when(segment?.string("type")){
        "text","output_text"->segment.string("text")
        else->null
    }

private fun contentText(content: Any?): String = when (content) {
    is String -> content
    is JSONArray -> buildString {
        for (i in 0 until content.length()) providerTextPart(content.optJSONObject(i))?.let(::append)
    }
    else -> ""
}

