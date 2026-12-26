package dev.lumen.chat

import android.content.Context
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CancellationException
import java.util.zip.CRC32

/** A typed, local-only receipt. Neither URLs nor prompt or image bytes go into history or model context. */
data class GeneratedChatImage(val id:String,val width:Int,val height:Int,val sizeBytes:Int,val sha256:String) {
    internal fun attachment()=ChatAttachment(id,"Spark-image.png","image/png",sizeBytes.toLong(),
        imagePath=id,width=width,height=height)
}
internal fun validatedGeneratedImage(value:GeneratedChatImage?):GeneratedChatImage? =
    value?.takeIf{validLocalId(it.id)&&SparkImagePng.validDimensions(it.width,it.height)&&
        it.sizeBytes in 45..SparkImagePng.MAX_BYTES&&it.sha256.length==64&&it.sha256.all{c->c in '0'..'9'||c in 'a'..'f'}}

internal enum class SparkImageModel(val id:String,val label:String){
    SUNBURST("gpt-image-2.5-sunburst","GPT Image 2.5 Sunburst");
    companion object{
        fun fromId(id:Any?)=entries.firstOrNull{it.id==id}
    }
}
internal data class SparkImageSettings(val enabled:Boolean=false,val model:SparkImageModel=SparkImageModel.SUNBURST,val hasKey:Boolean=false,val revision:String="")
internal class SparkImageConnection(val model:SparkImageModel,val apiKey:String){
    override fun toString()="SparkImageConnection(<redacted>)"
}

/** Explicit, latest-turn-only raster requests. Preserve SVGs, diagrams, plots,
 * widgets, and UI code on the existing renderer path. No inference from history,
 * tools, quoted examples, files, or model-rewritten descriptions. */
internal object SparkImageIntent {
    const val MAX_PROMPT_CHARS=1600
    private const val DRAW="""(?:нарис(?:уй(?:те)?|овать)|изобраз(?:и(?:те)?|ить)|draw|illustrate)"""
    private const val CREATE="""(?:создай(?:те)?|создать|сгенерируй(?:те)?|сгенерировать|сделай(?:те)?|сделать|generate|create|make)"""
    private const val IMAGE="""(?:изображени\p{L}*|картинк\p{L}*|иллюстраци\p{L}*|фото(?:графи\p{L}*)?|арт\p{L}*|image|picture|illustration|photo(?:graph)?|artwork)"""
    private const val POLITE="""(?:пожалуйста|please)"""
    private const val PREFIX="""(?:(?:пожалуйста\s*[,]?\s*|please\s+))?(?:(?:можешь|можете|can\s+you|could\s+you)\s+(?:(?:мне|пожалуйста)\s+)?)?"""
    private const val QUALIFIER="""(?:[ \t,]+(?:мне|me|a|an|the|new|одн[оуе]|нов\p{L}*|пожалуйста|please)){0,4}"""
    private val action=Regex("""(?iu)^$PREFIX(?:$DRAW|$CREATE$QUALIFIER[ \t,]+($IMAGE))(?![\p{L}\p{M}\p{N}_])[ \t,:—-]+""")
    private val bare=Regex("""(?iu)^$PREFIX(?:$DRAW(?:$QUALIFIER[ \t,]+$IMAGE)?|$CREATE$QUALIFIER[ \t,]+$IMAGE)(?:[ \t,]+$POLITE)?[ \t:,.!?…]*$""")
    private val visualPrefix=Regex("""(?iu)^(?:of\s+|(?:(?:a|an|the)\s+)?($IMAGE)\s+of\s+|($IMAGE)[ \t]*:[ \t]*)""")
    private val implicit=Regex("""(?iu)^(?:это|его|её|ещё|еще|то же|такое же|такой же|it|this|that|another one|the same one)[ \t.!?…]*$""")
    private val politePrefix=Regex("""(?iu)^$POLITE(?![\p{L}\p{M}\p{N}_])[ \t,]+""")
    private val nonRaster=Regex("""(?iu)(?<![\p{L}\p{M}\p{N}_])(?:svg|html|js|javascript|tikz|latex|markdown|интерактив\p{L}*|окружност\p{L}*|радиус\p{L}*|касательн\p{L}*|секуще\p{L}*|геометрическ\p{L}*|radius|tangent|secant|coordinate\s+plane|график\p{L}*|диаграмм\p{L}*|схем\p{L}*|черт[её]ж\p{L}*|таблиц\p{L}*|код|source\s+code|chart|plot|diagram|interactive|mermaid|blueprint)(?![\p{L}\p{M}\p{N}_])""")
    private val sensitive=Regex("""(?iu)(?:tc_live_|sk-)[\w-]+|(?<![\p{L}\p{M}\p{N}_])(?:api[ -]?(?:key|ключ\p{L}*)|ключ\p{L}*\s+api|секретн\p{L}*\s+ключ\p{L}*|парол(?:ь|я|ю|ем|е|и|ей|ям|ями|ях)|password|bearer)(?![\p{L}\p{M}\p{N}_])""")
    private val unsafe=Regex("""(?iu)(?:https?://|data:|file:|content:|\[\[SPARK_|\x60{3}|(?:по|на основе)\s+(?:прикрепл[её]нн|приложенн|загруженн|предыдущ|нашему\s+чат|истори|моим\s+файл|вложени)|(?:using|based\s+on|from)\s+(?:the\s+)?(?:attached|uploaded|previous\s+message|chat\s+history|my\s+files?))""")
    private val combined=Regex("""(?iu)(?:[;\n]|[.!]\s+|\s)(?:затем|потом|и\s+(?:напиши|объясни|посчитай|найди|создай|сгенерируй|нарисуй)|then|and\s+(?:write|explain|calculate|search|generate|create|draw))\s+""")
    private val deny=Regex("""(?iu)(?<![\p{L}\p{M}\p{N}_])(?:не\s+(?:генерируй|создавай|рисуй|используй)|(?:do\s+not|don['’]t)\s+(?:generate|create|draw|use)|without\s+(?:tools|image\s+generation)|без\s+инструмент\p{L}*|(?:как|how\s+to)\s+(?:сгенерировать|создать|нарисовать|generate|create|draw))(?![\p{L}\p{M}\p{N}_])""")

    private fun scoped(raw:String):Boolean=
        raw.length in 4..MAX_PROMPT_CHARS&&raw.none{(it.isISOControl()&&it !in "\r\n\t")||
            Character.getType(it)==Character.FORMAT.toInt()}&&
            !deny.containsMatchIn(raw)&&!sensitive.containsMatchIn(raw)&&!unsafe.containsMatchIn(raw)&&
        !nonRaster.containsMatchIn(raw)&&!combined.containsMatchIn(raw)

    /** An explicit raster command containing observed credential language is
     * rejected locally, not silently redirected to the chat provider. */
    fun sensitiveBrief(text:String):Boolean {
        val raw=text.trim()
        return raw.length in 4..MAX_PROMPT_CHARS&&action.containsMatchIn(raw)&&
            !nonRaster.containsMatchIn(raw)&&sensitive.containsMatchIn(raw)
    }
    private fun detail(raw:String,match:MatchResult)=raw.substring(match.range.last+1).trim().replaceFirst(politePrefix,"")
    fun needsBrief(text:String):Boolean {
        val raw=text.trim()
        if(raw.length !in 4..MAX_PROMPT_CHARS)return false
        if(bare.matches(raw))return scoped(raw)
        val match=action.find(raw)?:return false
        return implicit.matches(detail(raw,match).replaceFirst(visualPrefix,"").trim())&&scoped(raw)
    }
    /** A follow-up licenses a fresh descriptive generation, not an edit of PNG bytes.
     * Only an adjacent, typed receipt may supply context; the worker independently
     * confirms its durable owner and exact local bytes both before model and POST. */
    internal enum class FollowupIssue { DESCRIPTION, EXACT_EDIT, SECRET }
    internal data class Followup(val target:SparkImageTarget,val brief:String?,val issue:FollowupIssue?)
    private enum class FollowupKind { VARIANT, DESCRIPTION, EXACT_EDIT, SECRET }
    private const val COUNT="""(?:[1-9][0-9]?|одн[ауо]|одного|дв[ае]|двух|три|тр[её]х|четыре|четыр[её]х|пять|шесть|семь|восемь|девять|десять|one|two|three|four|five|six|seven|eight|nine|ten)"""
    private const val SUBJECT="""[\p{L}\p{M}][\p{L}\p{M} -]{0,62}"""
    private val quantityChange=Regex("""(?iu)^$PREFIX(?:(?:теперь[ ,]+)?(?:сделай(?:те)?[ ,]+(?:так[ ,]+)?(?:чтобы[ ,]+)?|пусть[ ,]+)(?:их|(?:этих|таких)\s+$SUBJECT)\s+(?:было|будет|стало)\s+$COUNT|(?:сделай(?:те)?|нарисуй(?:те)?)\s+(?:их\s+$COUNT|$COUNT\s+(?:этих|таких)(?:\s+$SUBJECT)?)|(?:добавь(?:те)?|убери(?:те)?)\s+(?:ещ[её]\s+$COUNT|$COUNT\s+(?:из них|таких(?:\s+$SUBJECT)?))|make\s+(?:there\s+be\s+)?$COUNT\s+(?:of them|like these))[ \t.!?…]*$""")
    private val visualChange=Regex("""(?iu)^$PREFIX(?:(?:сделай(?:те)?|измени(?:те)?|поменяй(?:те)?|замени(?:те)?)\s+(?:на\s+(?:картинке|изображении)\s+)?(?:фон|цвет|одежду|позу|освещение|стиль|композицию|выражение лица|(?:эту|ту)\s+картинку|(?:это|то)\s+изображение)(?![\p{L}\p{M}])\s+\S|(?:сделай(?:те)?[ ,]+(?:чтобы[ ,]+)?|пусть[ ,]+)(?:она|он|они)\s+(?:держ\p{L}*|сид\p{L}*|сто\p{L}*|смотр\p{L}*|был\p{L}*|нос\p{L}*)\b|(?:добавь(?:те)?|убери(?:те)?)\s+.{1,160}\s+(?:на|с|из)\s+(?:картинк\p{L}*|изображени\p{L}*)\b|(?:change|make)\s+(?:the\s+)?(?:background|color|lighting|style)\s+\S)""")
    private val pronounVisual=Regex("""(?iu)^$PREFIX(?:сделай(?:те)?|нарисуй(?:те)?)\s+(?:е[её]|его|их)\s+(?:в\s+.{1,60}(?:платье|футболке|костюме|одежде|шапке|очках|куртке)\b|(?:более\s+)?(?:светл\p{L}*|темн\p{L}*|ярк\p{L}*|светлее|темнее|ярче|реалист\p{L}*|мультяш\p{L}*|цветн\p{L}*|ч[её]рно-бел\p{L}*|крупнее|меньше|больше)\b)""")
    // Do not turn a second sentence, unrelated upload/share/search command,
    // or a generic nonvisual pronoun request into an extra image operation.
    private val mixedFollowup=Regex("""(?iu)(?:[.!?;]\s+\S|[\r\n]|\s+(?:и|and|затем|потом|then|после этого)\s+(?:отправь|пошли|покажи|пришли|выгрузи|скачай|опубликуй|переведи|расскажи|ответь|выполни|запусти|настрой|проверь|запиши|send|share|export|download|publish|translate|explain|run|execute|save)\b)""")
    private val repeatVariant=Regex("""(?iu)^$PREFIX(?:(?:(?:нарисуй(?:те)?|сделай(?:те)?|создай(?:те)?)\s+(?:ещ[её]\s+(?:одн[оау]|один)\s+)?|ещ[её]\s+(?:одн[оау]|один)\s+)(?:такую же|такой же|такое же|такой же вариант)|another one like this|another one like that|one more like this)[ \t.!?…]*$""")
    private val unclearFollowup=Regex("""(?iu)^$PREFIX(?:ещ[её]|переделай(?:те)?|измени(?:те)?(?:\s+(?:е[её]|его|это|эту картинку|это изображение))?|сделай(?:те)?\s+это|такую же|такой же|такое же|make\s+it\s+different|another one)[ \t.!?…]*$""")
    private val exactEdit=Regex("""(?iu)^$PREFIX(?:обрежь|кадрируй|поверни|отредактируй\s+(?:исходн\p{L}*|оригинал)|не\s+(?:меняй|изменяй)\s+(?:лицо|остальное|пиксели|ничего)|(?:сохрани|оставь)\s+(?:лицо|то же лицо|остальное|исходн\p{L}*\s+пиксели)|crop|rotate|edit\s+(?:the\s+)?original)(?![\p{L}\p{M}])""")
    private val exactConstraint=Regex("""(?iu)(?:точно\s+(?:тот же|та же|то же|такой же|такая же|такое же)|без\s+изменени\p{L}*|не\s+(?:меняй|изменяй)\s+(?:лицо|остальное|пиксели|ничего)|(?:сохрани|оставь)\s+(?:лицо|то же лицо|остальное|вс[её] остальное|исходн\p{L}*\s+пиксели)|лицо\s+не\s+(?:меняй|изменяй)|pixel[- ]perfect|keep\s+(?:the\s+)?(?:same face|everything else)\s+exactly)""")
    private val unrelatedChange=Regex("""(?iu)(?<![\p{L}\p{M}])(?:сайт\p{L}*|приложени\p{L}*|файл\p{L}*|документ\p{L}*|код|текст\p{L}*|таблиц\p{L}*|расч[её]т\p{L}*|расписани\p{L}*|конспект\p{L}*|перевод\p{L}*|презентаци\p{L}*|рассказ\p{L}*|истори\p{L}*|переписк\p{L}*|почт\p{L}*|памят\p{L}*|контакт\p{L}*|письм\p{L}*|сообщени\p{L}*|настройк\p{L}*|website|app|document|spreadsheet|code|story)(?![\p{L}\p{M}])""")
    private fun followupKind(raw:String):FollowupKind? {
        if(raw.length !in 2..MAX_PROMPT_CHARS||raw.none{it.isLetterOrDigit()}||
            raw.any{(it.isISOControl()&&it !in "\r\n\t")||Character.getType(it)==Character.FORMAT.toInt()})return null
        if(nonRaster.containsMatchIn(raw)||combined.containsMatchIn(raw)||mixedFollowup.containsMatchIn(raw.trimEnd(' ','.','!','?','…'))||
            unsafe.containsMatchIn(raw)||deny.containsMatchIn(raw)||unrelatedChange.containsMatchIn(raw))return null
        val result=when{
            exactEdit.containsMatchIn(raw)->FollowupKind.EXACT_EDIT
            quantityChange.matches(raw)||visualChange.containsMatchIn(raw)||pronounVisual.containsMatchIn(raw)||repeatVariant.matches(raw)->
                if(exactConstraint.containsMatchIn(raw))FollowupKind.EXACT_EDIT else FollowupKind.VARIANT
            unclearFollowup.matches(raw)->FollowupKind.DESCRIPTION
            else->return null
        }
        return if(sensitive.containsMatchIn(raw))FollowupKind.SECRET else result
    }

    /** Strict immediate image adjacency. Walk a short sequence of consecutive
     * successful user/assistant image turns only, never unrelated conversation,
     * notes, model prose, links, or attachments. Keep the latest changes last. */
    fun followup(owner:String,history:List<ChatMessage>,text:String):Followup? {
        val previous=history.lastOrNull()?.takeIf{it.role=="assistant"&&it.attachments.isEmpty()}?:return null
        val receipt=validatedGeneratedImage(previous.generatedImage)?:return null
        val raw=text.trim()
        val kind=followupKind(raw)?:return null
        val target=SparkImageTarget.of(owner,previous.id,receipt)?:return null
        if(kind==FollowupKind.SECRET)return Followup(target,null,FollowupIssue.SECRET)
        if(kind==FollowupKind.EXACT_EDIT)return Followup(target,null,FollowupIssue.EXACT_EDIT)
        if(kind==FollowupKind.DESCRIPTION)return Followup(target,null,FollowupIssue.DESCRIPTION)
        val changes=mutableListOf(raw)
        var end=history.lastIndex
        repeat(5){
            val answer=history.getOrNull(end)?.takeIf{it.role=="assistant"&&it.attachments.isEmpty()&&validatedGeneratedImage(it.generatedImage)!=null}
                ?:return Followup(target,null,FollowupIssue.DESCRIPTION)
            if(history.count{it.id==answer.id}!=1)return Followup(target,null,FollowupIssue.DESCRIPTION)
            val user=history.getOrNull(end-1)?.takeIf{it.role=="user"&&it.attachments.isEmpty()&&validLocalId(it.id)}
                ?:return Followup(target,null,FollowupIssue.DESCRIPTION)
            if(history.count{it.id==user.id}!=1)return Followup(target,null,FollowupIssue.DESCRIPTION)
            val old=user.text.trim()
            if(followupKind(old)==FollowupKind.VARIANT){
                changes.add(old);end-=2
            }else{
                val origin=brief(old)?:return Followup(target,null,FollowupIssue.DESCRIPTION)
                val russian=raw.any{it in 'А'..'я'||it=='ё'||it=='Ё'}
                val intro=if(russian)"Новый вариант по описанию: " else "New image variation from the description: "
                val update=if(russian)"\nУточнения пользователя (последние имеют приоритет):\n" else "\nUser changes (latest takes priority):\n"
                val composed=intro+origin+update+changes.asReversed().joinToString("\n")
                return if(composed.length<=MAX_PROMPT_CHARS)Followup(target,composed,null)
                    else Followup(target,null,FollowupIssue.DESCRIPTION)
            }
        }
        return Followup(target,null,FollowupIssue.DESCRIPTION)
    }

    fun brief(text:String):String? {
        val raw=text.trim()
        if(raw.length !in 5..MAX_PROMPT_CHARS)return null
        // Ordinary messages do not scan for the more expensive raster guards.
        val match=action.find(raw)?:return null
        if(bare.matches(raw)||!scoped(raw))return null
        val detail=detail(raw,match)
        val prefix=visualPrefix.find(detail)
        val plain=detail.replaceFirst(visualPrefix,"").trim()
        if(plain.length<2||plain.none{it.isLetterOrDigit()}||implicit.matches(plain))return null
        // Preserve the explicitly requested rendering medium, not an
        // app-authored aesthetic or model-provided additions.
        val medium=(match.groups[1]?.value?:prefix?.groups?.get(1)?.value?:prefix?.groups?.get(2)?.value).orEmpty().lowercase(java.util.Locale.ROOT)
        val label=when{
            medium.startsWith("photo")->"Photo: "
            medium.startsWith("фото")->"Фото: "
            medium=="illustration"->"Illustration: "
            medium.startsWith("иллюстраци")->"Иллюстрация: "
            medium=="artwork"->"Artwork: "
            else->""
        }
        return (label+plain).takeIf{it.length<=MAX_PROMPT_CHARS}
    }
}

/** The reference is authority only to reuse a bounded user description. It
 * grants no access to image bytes by a provider. Load locally for integrity
 * and recheck the committed turn; never return the bytes to the model. */
internal fun confirmImageFollowup(request:GenerationRequest,store:ChatStore,images:GeneratedImageStore,
                                  target:SparkImageTarget,call:ApiCall):Boolean {
    call.check()
    return try{
        if(!request.consumeDraft||request.thread.temporary||target.owner!=request.thread.id||
            request.thread.messages.lastOrNull()?.id!=target.messageId)return false
        val expected=target.receipt(request.thread)?:return false
        val stored=store.getChat(target.owner)?.takeIf{!it.temporary&&it.projectId==request.projectScope}
            ?:return false
        // The worker may already have durably appended this exact new user turn.
        if(!sameChatLineage(request.thread.messages,stored.messages)&&!sameChatLineage(request.messages,stored.messages))return false
        if(target.receipt(stored)!=expected)return false
        images.load(expected)
        call.check()
        true
    }catch(e:CancellationException){throw e}catch(_:Exception){false}
}

internal class SparkImageFailure(val safeMessage:String,val code:String,val status:Int?=null):IOException(safeMessage),DiagnosticToolFailure {
    override val diagnosticCode:String get()=when(code){
        "key_rejected"->"auth_required";"insufficient_quota"->"quota_limit";"invalid_image"->"invalid_response"
        "model_not_found"->"unavailable";"upstream_error","transport"->"provider_failure"
        "timeout","rate_limit"->code;else->"http_status"
    }
}

internal object TookenImageClient {
    const val BASE="https://tooken.club/v1"
    const val ENDPOINT="$BASE/images/generations"
    private const val DEADLINE=180_000L
    // JSON body contains one Base64-encoded PNG, not a remote image URL.
    private const val MAX_RESPONSE=(SparkImagePng.MAX_BYTES+2)/3*4+64*1024

    fun generate(connection:SparkImageConnection,brief:String,parent:ApiCall,
                 observeStatus:(Int)->Unit={},
                 open:(URL)->HttpURLConnection={it.openConnection() as HttpURLConnection}):ByteArray {
        require(brief.length in 2..SparkImageIntent.MAX_PROMPT_CHARS&&validKey(connection.apiKey)&&!brief.contains(connection.apiKey))
        val body=JSONObject().put("model",connection.model.id).put("prompt",brief).toString().toByteArray(Charsets.UTF_8)
        return parent.bounded(DEADLINE).use { scope ->
            val call=scope.call
            try {
                call.check()
                val http=open(URL(ENDPOINT))
                try{
                    call.attach(http)
                    http.instanceFollowRedirects=false
                    http.useCaches=false
                    http.requestMethod="POST"
                    http.connectTimeout=call.timeoutCap(12_000)
                    http.readTimeout=call.timeoutCap(DEADLINE.toInt())
                    http.doOutput=true
                    http.setFixedLengthStreamingMode(body.size)
                    http.setRequestProperty("Authorization","Bearer "+connection.apiKey)
                    http.setRequestProperty("Content-Type","application/json; charset=utf-8")
                    http.setRequestProperty("Accept","application/json")
                    http.outputStream.use{it.write(body)}
                    call.check()
                    val status=http.responseCode
                    observeStatus(status)
                    if(status!=200)throw error(status)
                    val mime=http.getHeaderField("Content-Type")?.substringBefore(';')?.trim()
                    if(!mime.equals("application/json",ignoreCase=true))invalidImage()
                    val declared=http.contentLengthLong
                    if(declared>MAX_RESPONSE)invalidImage()
                    val bytes=http.inputStream.use{input->
                        val out=ByteArrayOutputStream()
                        val buffer=ByteArray(8192)
                        while(true){
                            call.check()
                            val n=input.read(buffer)
                            if(n<0)break
                            if(n==0||n>MAX_RESPONSE-out.size())invalidImage()
                            out.write(buffer,0,n)
                        }
                        out.toByteArray()
                    }
                    if(declared>=0&&bytes.size.toLong()!=declared)invalidImage()
                    val root=ApiWireJson.objectOrNull(String(bytes,Charsets.UTF_8))?:invalidImage()
                    val data=root.optJSONArray("data")?.takeIf{it.length()==1}?:invalidImage()
                    val encoded=(data.optJSONObject(0)?.opt("b64_json") as? String)
                        ?.takeIf{it.length in 1..((SparkImagePng.MAX_BYTES+2)/3*4)}?:invalidImage()
                    val decoded=try{Base64.getDecoder().decode(encoded)}catch(_:IllegalArgumentException){invalidImage()}
                    SparkImagePng.inspect(decoded)?:invalidImage()
                    call.check()
                    decoded
                } finally {
                    call.detach(http);runCatching{http.disconnect()}
                }
            }catch(e:CancellationException){throw e}
            catch(e:SparkImageFailure){if(call.isExpired)throw timeout();call.check();throw e}
            catch(_:ApiDeadlineExceeded){throw timeout()}
            catch(e:Exception){
                if(call.isExpired||e is java.net.SocketTimeoutException)throw timeout()
                call.check()
                throw SparkImageFailure("Связь с генератором прервалась. Запрос не повторён; проверь историю расходов.","transport")
            }
        }
    }

    private fun error(code:Int)=when(code){
        401,403->SparkImageFailure("Tooken не принял ключ генератора. Проверь отдельный ключ изображений.","key_rejected",code)
        402->SparkImageFailure("Tooken отклонил запрос из-за баланса или лимита расходов.","insufficient_quota",code)
        404->SparkImageFailure("Модель изображений недоступна на Tooken.","model_not_found",code)
        429->SparkImageFailure("Tooken ограничил частоту генерации. Автоповтора нет.","rate_limit",code)
        408,504->SparkImageFailure("Tooken не успел вернуть изображение. Запрос не повторён; проверь историю расходов.","timeout",code)
        in 500..599->SparkImageFailure("Tooken не вернул изображение. Запрос не повторён; проверь историю расходов.","upstream_error",code)
        else->SparkImageFailure("Tooken отклонил запрос генерации (HTTP $code). Изображение не получено.","rejected",code)
    }
    private fun timeout()=SparkImageFailure("Tooken не успел вернуть изображение. Запрос не повторён; проверь историю расходов.","timeout")
    private fun invalidImage():Nothing=throw SparkImageFailure("Tooken не вернул корректный PNG. Запрос не повторён.","invalid_image")
    fun validKey(value:String):Boolean=value.length in 8..8192&&value.all{it in '!'..'~'}
}

/** PNG-only, with hard memory/size/dimension caps before Android decode. */
internal object SparkImagePng {
    const val MAX_BYTES=8*1024*1024
    private const val MAX_EDGE=2048
    private const val MAX_PIXELS=4_194_304L
    private val header=byteArrayOf(-119,80,78,71,13,10,26,10)

    fun validDimensions(w:Int,h:Int)=w in 1..MAX_EDGE&&h in 1..MAX_EDGE&&w.toLong()*h<=MAX_PIXELS
    fun inspect(bytes:ByteArray):Pair<Int,Int>?{
        if(bytes.size !in 45..MAX_BYTES||header.indices.any{bytes[it]!=header[it]})return null
        fun i32(at:Int)=((bytes[at].toInt() and 255) shl 24) or ((bytes[at+1].toInt() and 255) shl 16) or
            ((bytes[at+2].toInt() and 255) shl 8) or (bytes[at+3].toInt() and 255)
        var at=8
        var width=0
        var height=0
        var sawImage=false
        var chunks=0
        val crc=CRC32()
        while(at<=bytes.size-12&&++chunks<=4096){
            val length=i32(at)
            if(length<0||length>bytes.size-at-12)return null
            val type=i32(at+4)
            crc.reset();crc.update(bytes,at+4,length+4)
            if(crc.value.toInt()!=i32(at+8+length))return null
            when(type){
                0x49484452->{ // IHDR
                    if(at!=8||length!=13)return null
                    width=i32(at+8);height=i32(at+12)
                    if(!validDimensions(width,height))return null
                }
                0x49444154->{ if(width==0)return null; if(length>0)sawImage=true } // IDAT
                0x6163544c,0x6663544c,0x66644154->return null // APNG not supported
                0x49454e44->return (width to height).takeIf{sawImage&&length==0&&at+12==bytes.size}
                else->if(width==0)return null
            }
            at+=length+12
        }
        return null
    }
    fun sha256(bytes:ByteArray):String=MessageDigest.getInstance("SHA-256").digest(bytes).toLowerHex()
}

/** Store separately from uploaded attachments. A typed receipt is the sole
 * reference; the chat repository reclaims abandoned files after process restart. */
internal class GeneratedImageStore(
    private val root:File,
    private val decode:(ByteArray,Int,Int)->Boolean
){
    constructor(context:Context):this(File(context.noBackupFilesDir,"lumen_local_v1/generated_images_v1"),{bytes,w,h->
        val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
        if(options.outMimeType!="image/png"||options.outWidth!=w||options.outHeight!=h) false else {
            val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size)
            if(bitmap==null)false else try{bitmap.width==w&&bitmap.height==h}finally{bitmap.recycle()}
        }
    })
    fun save(bytes:ByteArray,call:ApiCall):GeneratedChatImage{
        call.check()
        val (w,h)=SparkImagePng.inspect(bytes)?:throw IOException("Некорректный PNG")
        if(!decode(bytes,w,h))throw IOException("Не удалось декодировать PNG")
        call.check()
        val receipt=GeneratedChatImage(newLocalId(),w,h,bytes.size,SparkImagePng.sha256(bytes))
        val file=File(root,receipt.id)
        if(!root.isDirectory&&!root.mkdirs()&&!root.isDirectory)throw IOException("Хранилище изображений недоступно")
        try{
            ConfirmedFileCommit.write(file,bytes)
            call.check()
            return receipt
        }catch(e:Exception){runCatching{ConfirmedFileCommit.deleteConfirmed(file)};throw e}
    }
    fun load(receipt:GeneratedChatImage):ByteArray{
        require(validatedGeneratedImage(receipt)!=null)
        val bytes=ConfirmedFileCommit.readBounded(File(root,receipt.id),SparkImagePng.MAX_BYTES)
        if(bytes.size!=receipt.sizeBytes||SparkImagePng.sha256(bytes)!=receipt.sha256||
            SparkImagePng.inspect(bytes)!=(receipt.width to receipt.height))throw IOException("Локальное изображение не подтверждено")
        return bytes
    }
    fun discard(receipt:GeneratedChatImage){
        if(validatedGeneratedImage(receipt)!=null)ConfirmedFileCommit.deleteConfirmed(File(root,receipt.id))
    }
}
