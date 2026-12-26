package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLException

/** Optional fixed-code service failure metadata for safe diagnostic classification. */
internal interface DiagnosticToolFailure { val diagnosticCode:String }

/** Explicit opt-in local diagnostic capture.
 * Contains only allowlisted enums, HTTP metadata, token counters, monotonic
 * timings and session-local model aliases. Never retain a prompt, provider
 * body, exception message, URL, header, tool arguments, user file or credential.
 * Every ticket belongs to exactly one capture; stopping/discarding revokes it.
 */
internal object SparkApiDiagnostics {
    enum class Operation { MODELS, CHAT, WORK, NATIVE, LOCAL_ACTION }
    enum class ErrorKind { CANCELLED, VALIDATION, HTTP_AUTH, HTTP_QUOTA, UNSUPPORTED_REASONING, MALFORMED_TOOL, TRUNCATED, HTTP_RATE_LIMIT, HTTP_CLIENT, HTTP_SERVER, HTTP_OTHER,
        TLS, TIMEOUT, DEADLINE, DISCONNECTED, PROVIDER_TERMINATED, PROTOCOL, OTHER }
    enum class ToolPhase { AVAILABLE_TO_MODEL, INCLUDED_IN_REQUEST, RETURNED_BY_MODEL }
    enum class ModelPhase { INITIAL_ANSWER, SEARCH_PLANNING, TOOL_FOLLOW_UP, ARTIFACT_SYNTHESIS, FORMAT_REPAIR }
    // Transport is synchronous on the request worker. Keep only a fixed phase on that
    // thread while dispatching, never messages or identifiers; restore even on failure.
    private val currentModelPhase=ThreadLocal<ModelPhase>()
    fun <T> withModelPhase(phase:ModelPhase,block:()->T):T {
        val previous=currentModelPhase.get()
        currentModelPhase.set(phase)
        return try{block()}finally{
            if(previous==null)currentModelPhase.remove() else currentModelPhase.set(previous)
        }
    }
    private const val MAX_RECORDS=512
    private val lock=Any()
    private var sequence=0L
    private var active:Capture?=null
    private class Capture(val epoch:Long){
        val salt=ByteArray(32).also{java.security.SecureRandom().nextBytes(it)}
        val records=LinkedHashMap<Long,Record>()
        var nextId=0L
        var omitted=0L
        val started=System.nanoTime()
    }
    internal data class Ticket(val epoch:Long,val id:Long)
    private data class Record(val id:Long,val operation:Operation,val modelAlias:String?,val modelFamily:String?,val modelPhase:ModelPhase?,
        val startedNanos:Long,val offsetMs:Long,val localName:String?=null,var detailCode:String?=null,
        var status:Int?=null,var durationMs:Long?=null,
        var outcome:String="in_progress",var error:ErrorKind?=null,var usage:ApiUsage?=null,var sentReasoning:String?=null,
        var responseFormat:String?=null,var headerMs:Long?=null,var firstFrameMs:Long?=null,
        var firstTextMs:Long?=null,var lastTextMs:Long?=null,var providerFrames:Long=0,
        var textChunks:Long=0,var outputUnits:Long=0,var firstTextUnits:Int=0,var finishReason:String?=null,var reasoningSeen:Boolean=false,
        val toolPhases:MutableSet<Pair<ToolPhase,String>> = linkedSetOf())
    private fun elapsedMs(start:Long)=((System.nanoTime()-start)/1_000_000L).coerceAtLeast(0L)
    val isRecording:Boolean get()=synchronized(lock){active!=null}
    val count:Int get()=synchronized(lock){active?.records?.size ?: 0}
    /** Returns false if already recording. No disk, network or startup opt-in. */
    fun start():Boolean=runCatching{synchronized(lock){
        if(active!=null)false else{active=Capture(++sequence);true}
    }}.getOrDefault(false)
    /** Revokes all tickets first; stale callbacks cannot reach any next capture. */
    fun discard(){synchronized(lock){active=null}}
    fun clear()=discard()
    /** Stop and freeze; no ongoing logging and no automatic export. */
    fun stopSnapshot():String?=runCatching{
        val stopped=synchronized(lock){active.also{active=null}}?:return null
        JSONObject().put("schema","spark-api-diagnostics-v2").put("scope","process_memory_only")
            .put("duration_ms",elapsedMs(stopped.started)).put("omitted_records",stopped.omitted)
            .put("model_identity","session_local_salted_alias; no raw identifiers")
            .put("records",JSONArray().apply{
                stopped.records.values.forEach{r->
                    put(JSONObject().apply{
                        put("request_id",r.id);put("operation",r.operation.name.lowercase(java.util.Locale.ROOT))
                        r.modelPhase?.let{put("model_phase",it.name.lowercase(java.util.Locale.ROOT))}
                        r.sentReasoning?.let{put("sent_reasoning_effort",it)}
                        put("offset_ms",r.offsetMs);put("outcome",r.outcome)
                        r.status?.let{put("http_status",it)}
                        r.durationMs?.let{put("duration_ms",it)}
                        r.headerMs?.let{put("headers_ms",it)}
                        r.error?.let{
                            put("error",it.name.lowercase(java.util.Locale.ROOT))
                            put("failure_stage",when {
                                r.status!=null&&r.status!! !in 200..299->"http_status"
                                r.headerMs==null->"before_headers"
                                r.firstFrameMs==null->"before_parsed_frame"
                                r.firstTextMs==null->"before_text"
                                else->"during_delivery"
                            })
                        }
                        if(r.responseFormat!=null){
                            put("delivery",JSONObject().apply{
                                put("format",r.responseFormat);r.headerMs?.let{put("headers_ms",it)}
                                r.firstFrameMs?.let{put("first_provider_frame_ms",it)}
                                r.firstTextMs?.let{put("first_text_ms",it)};r.lastTextMs?.let{put("last_text_ms",it)}
                                put("provider_frames",r.providerFrames);put("text_chunks",r.textChunks);put("output_utf16_units",r.outputUnits)
                                put("reasoning_observed",r.reasoningSeen);r.finishReason?.let{put("finish_reason",it)}
                                val span=if(r.firstTextMs!=null&&r.lastTextMs!=null)r.lastTextMs!!-r.firstTextMs!! else 0L
                                if(r.textChunks>1 && span>0){
                                    put("text_delivery_span_ms",span)
                                    // Units of UTF-16 *received*, not tokens generated by the model.
                                    put("received_utf16_units_per_second",(r.outputUnits-r.firstTextUnits).coerceAtLeast(0L)*1000.0/span)
                                }
                                // Provider-reported completion tokens may include reasoning. This
                                // rate includes the full request, not the model's hidden decode time.
                                val duration=r.durationMs
                                val tokens=r.usage?.outputTokens
                                if(r.outcome=="ok"&&duration!=null&&duration>0&&tokens!=null)
                                    put("reported_completion_tokens_per_second_over_request",tokens*1000.0/duration)
                            })
                        }
                        r.localName?.let{put("local_action",it)}
                        r.detailCode?.let{put("detail_code",it)}
                        r.modelAlias?.let{put("model_alias",it)}
                        r.modelFamily?.let{put("model_family",it)}
                        r.usage?.let{u->put("usage",JSONObject().apply{
                            u.inputTokens?.let{put("input_tokens",it)}
                            u.outputTokens?.let{put("output_tokens",it)}
                            u.cachedTokens?.let{put("cached_tokens",it)}
                        })}
                        if(r.toolPhases.isNotEmpty())put("tools",JSONArray().apply{
                            r.toolPhases.forEach{(phase,name)->put(JSONObject()
                                .put("phase",phase.name.lowercase(java.util.Locale.ROOT)).put("name",name))}
                        })
                    })
                }
            }).toString(2)
    }.getOrNull()
    // Never echo arbitrary custom IDs. A fixed family is only coarse metadata;
    // a non-reversible capture-local alias distinguishes exact requested IDs.
    private fun family(model:String):String?{
        val value=model.take(512).lowercase(java.util.Locale.ROOT)
        return listOf("gpt","claude","gemini","deepseek","grok","kimi","qwen","minimax","glm","step","mistral","llama","nemotron")
            .firstOrNull{f->value.startsWith("$f-")||value.startsWith("$f/")||value==f}
    }
    private fun alias(c:Capture,model:String):String{
        val digest=java.security.MessageDigest.getInstance("SHA-256")
        digest.update(c.salt)
        val bytes=digest.digest(model.take(512).toByteArray(Charsets.UTF_8))
        return bytes.take(12).joinToString(""){b->(b.toInt() and 255).toString(16).padStart(2,'0')}
    }
    fun begin(operation:Operation,model:String?):Ticket?=if(operation==Operation.LOCAL_ACTION)null else open(operation,model,null)
    private fun open(operation:Operation,model:String?,localName:String?):Ticket?=runCatching{synchronized(lock){
        val c=active?:return null
        val id=++c.nextId
        if(c.records.size>=MAX_RECORDS){c.records.remove(c.records.keys.first());c.omitted++}
        val phase=if(operation==Operation.CHAT||operation==Operation.NATIVE)currentModelPhase.get() else null
        c.records[id]=Record(id,operation,model?.let{alias(c,it)},model?.let(::family),phase,
            System.nanoTime(),elapsedMs(c.started),localName)
        Ticket(c.epoch,id)
    }}.getOrNull()
    private inline fun mutate(ticket:Ticket?,action:(Record)->Unit){
        if(ticket==null)return
        runCatching{synchronized(lock){
            val c=active?:return@synchronized
            if(c.epoch==ticket.epoch)c.records[ticket.id]?.takeIf{it.durationMs==null}?.let(action)
        }}
    }
    fun status(ticket:Ticket?,value:Int){mutate(ticket){r->if(value in 100..599){r.status=value;r.headerMs=elapsedMs(r.startedNanos)}}}
    /** A validated value actually present on the outgoing wire, not provider compliance. */
    fun sentReasoning(ticket:Ticket?,value:String?){mutate(ticket){r->
        if(r.operation==Operation.CHAT||r.operation==Operation.NATIVE||r.operation==Operation.WORK)
            r.sentReasoning=ReasoningProfiles.normalize(value)
    }}
    fun responseFormat(ticket:Ticket?,json:Boolean){mutate(ticket){r->r.responseFormat=if(json)"json" else "event_stream"}}
    /** Record only counts and enumerated metadata; never retain response text or raw provider values. */
    fun frame(ticket:Ticket?,reason:String?,hasReasoning:Boolean){mutate(ticket){r->
        if(r.firstFrameMs==null)r.firstFrameMs=elapsedMs(r.startedNanos)
        r.providerFrames=(r.providerFrames+1).coerceAtMost(10_000_000L)
        r.reasoningSeen=r.reasoningSeen||hasReasoning
        val safe=reason?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf{it in setOf("stop","length","max_tokens","tool_calls","function_call","content_filter","error","cancelled","canceled")}
        if(!reason.isNullOrBlank())r.finishReason=safe?:"other"
    }}
    fun textChunk(ticket:Ticket?,units:Int){
        if(units<=0)return
        mutate(ticket){r->
            val now=elapsedMs(r.startedNanos)
            if(r.firstTextMs==null){r.firstTextMs=now;r.firstTextUnits=units}
            r.lastTextMs=now;r.textChunks=(r.textChunks+1).coerceAtMost(10_000_000L)
            r.outputUnits=(r.outputUnits+units.toLong()).coerceAtMost(1_000_000_000L)
        }
    }
    fun usage(ticket:Ticket?,value:ApiUsage?){
        if(value==null)return
        mutate(ticket){r->
            val old=r.usage
            r.usage=ApiUsage(value.inputTokens?.takeIf{it>=0}?:old?.inputTokens,
                value.outputTokens?.takeIf{it>=0}?:old?.outputTokens,value.cachedTokens?.takeIf{it>=0}?:old?.cachedTokens)
        }
    }
    fun tool(ticket:Ticket?,phase:ToolPhase,name:String){
        if(!NativeToolContract.knownName(name))return
        mutate(ticket){it.toolPhases.add(phase to name)}
    }
    fun finish(ticket:Ticket?,error:ErrorKind?=null){mutate(ticket){r->
        val failure=error ?: ErrorKind.TRUNCATED.takeIf { r.finishReason=="length" || r.finishReason=="max_tokens" }
        r.durationMs=elapsedMs(r.startedNanos);r.error=failure;r.outcome=when(failure){
            null->"ok";ErrorKind.CANCELLED->"cancelled";else->"error"
        }
    }}
    private val actionNames=setOf("alarm","timer","weather","search","calculator","route","agent_action",
        "memory","schedule","work_tool","document","delegate","terminal","read_page","file_read","file_write","file_list","file_patch","quickjs","document_inspect","document_read","document_search","chat_worker","generate_image")
    private val actionOutcomes=setOf("ok","error","cancelled","rejected","not_confirmed")
    private val detailCodes=setOf("model_no_confirmation","model_no_tool_call","permission_denied",
        "registration_failed","provider_failure","validation_failed","execution_failed","cancelled",
        "timeout","deadline","unavailable","not_supported","invalid_tool","completed","blocked_url","redirect_blocked","cross_site_redirect",
        "redirect_loop","redirect_limit","content_type","too_large","no_text","http_status","download","busy","protocol",
        "rate_limit","quota_limit","auth_required","access_denied","invalid_response","no_sources","invalid_query",
        "worker_setup_failed","worker_io_failed","worker_failed","image_memory")
    // Caller gives actual allowlisted outcome; all free-form strings are ignored.
    fun beginLocalAction(name:String):Ticket?=
        if(name in actionNames)open(Operation.LOCAL_ACTION,null,name)else null
    fun finishLocalAction(ticket:Ticket?,outcome:String,detailCode:String?=null){
        mutate(ticket){r->
            if(r.operation==Operation.LOCAL_ACTION){
                r.durationMs=elapsedMs(r.startedNanos)
                r.outcome=outcome.takeIf{it in actionOutcomes}?:"error"
                r.detailCode=detailCode?.takeIf{it in detailCodes}
            }
        }
    }
    /** Local tool measurement; preserve the outcome and exception semantics. No payload logs. */
    fun <T> measureLocal(name:String,isSuccess:(T)->Boolean={true},block:()->T):T {
        val ticket=beginLocalAction(name)?:return block()
        try {
            val result=block()
            val success=runCatching{isSuccess(result)}.getOrDefault(false)
            finishLocalAction(ticket,if(success)"ok" else "error",if(success)"completed" else "execution_failed")
            return result
        } catch(e:Exception) {
            val cancelled=e is CancellationException||Thread.currentThread().isInterrupted
            val detail=when {
                cancelled->"cancelled"
                e is DiagnosticToolFailure->e.diagnosticCode.takeIf{it in detailCodes}?:"execution_failed"
                e is ApiDeadlineExceeded->"deadline"
                e is SocketTimeoutException->"timeout"
                e is IOException->"unavailable"
                else->"execution_failed"
            }
            finishLocalAction(ticket,if(cancelled)"cancelled" else "error",detail)
            throw e
        }
    }
    fun classify(error:Throwable,status:Int?):ErrorKind=when{
        error is CancellationException->ErrorKind.CANCELLED
        error is ApiDeadlineExceeded->ErrorKind.DEADLINE
        error is ApiException && error.unsupportedReasoning->ErrorKind.UNSUPPORTED_REASONING
        error is ApiException && error.malformedTool->ErrorKind.MALFORMED_TOOL
        status==402 || error is ApiException && error.quotaExceeded->ErrorKind.HTTP_QUOTA
        status==408 || status==504->ErrorKind.TIMEOUT
        status in setOf(401,403)->ErrorKind.HTTP_AUTH
        status==429->ErrorKind.HTTP_RATE_LIMIT
        status!=null&&status in 400..499->ErrorKind.HTTP_CLIENT
        status!=null&&status in 500..599->ErrorKind.HTTP_SERVER
        status!=null&&status !in 200..299->ErrorKind.HTTP_OTHER
        error is SocketTimeoutException->ErrorKind.TIMEOUT
        error is SSLException||error is ApiException&&error.cause is SSLException->ErrorKind.TLS
        error is ApiException->when(error.interruption){
            ApiInterruption.IDLE_TIMEOUT->ErrorKind.TIMEOUT
            ApiInterruption.DISCONNECTED->ErrorKind.DISCONNECTED
            ApiInterruption.PROVIDER_TERMINATED->ErrorKind.PROVIDER_TERMINATED
            null->if(status==null)ErrorKind.VALIDATION else ErrorKind.PROTOCOL
        }
        error is IOException->ErrorKind.DISCONNECTED
        error is IllegalArgumentException->ErrorKind.VALIDATION
        else->ErrorKind.OTHER
    }
}
