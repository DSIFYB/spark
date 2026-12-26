package dev.lumen.chat

import android.content.Context
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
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

internal enum class SparkImageModel(val id:String,val label:String,val supportsEdit:Boolean=false){
    SUNBURST("gpt-image-2.5-sunburst","GPT Image 2.5 Sunburst",true);
    companion object{
        fun fromId(id:Any?)=entries.firstOrNull{it.id==id}
    }
}
internal data class SparkImageSettings(val enabled:Boolean=false,val model:SparkImageModel=SparkImageModel.SUNBURST,val hasKey:Boolean=false,val revision:String="")
internal class SparkImageConnection(val model:SparkImageModel,val apiKey:String){
    override fun toString()="SparkImageConnection(<redacted>)"
}

/** Fresh raster commands and explicitly scoped edits are distinct operations.
 * SVG/diagrams/widgets/code keep their existing routes. No arbitrary history,
 * files, tools, quoted examples or model-written instructions authorize an edit. */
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
    /** A current explicit edit permits one source PNG, not future vision access. */
    internal enum class FollowupIssue { DESCRIPTION, EXACT_EDIT, SECRET, MIXED }
    internal data class Followup(val target:SparkImageTarget?,val brief:String?,val issue:FollowupIssue?)
    private enum class FollowupKind { VARIANT, DESCRIPTION, EXACT_EDIT, SECRET, MIXED }
    private const val MAX_IMAGE_PAIRS=6
    private const val COUNT="""(?:[1-9][0-9]?|одн[ауо]|одного|дв[ае]|двух|три|тр[её]х|четыре|четыр[её]х|пять|шесть|семь|восемь|девять|десять|one|two|three|four|five|six|seven|eight|nine|ten)"""
    private const val SUBJECT="""[\p{L}\p{M}][\p{L}\p{M} -]{0,62}"""
    private val quantityChange=Regex("""(?iu)^$PREFIX(?:(?:теперь[ ,]+)?(?:сделай(?:те)?[ ,]+(?:так[ ,]+)?(?:чтобы[ ,]+)?|пусть[ ,]+)(?:их|(?:этих|таких)\s+$SUBJECT)\s+(?:было|будет|стало)\s+$COUNT|(?:сделай(?:те)?|нарисуй(?:те)?)\s+(?:их\s+$COUNT|$COUNT\s+(?:этих|таких)(?:\s+$SUBJECT)?)|(?:добавь(?:те)?|убери(?:те)?)\s+(?:ещ[её]\s+$COUNT|$COUNT\s+(?:из них|таких(?:\s+$SUBJECT)?))|make\s+(?:there\s+be\s+)?$COUNT\s+(?:of them|like these))[ \t.!?…]*$""")
    private val visualChange=Regex("""(?iu)^$PREFIX(?:(?:сделай(?:те)?|измени(?:те)?|поменяй(?:те)?|замени(?:те)?)\s+(?:на\s+(?:картинке|изображении)\s+)?(?:фон|цвет|одежду|позу|освещение|стиль|композицию|выражение лица|(?:эту|ту)\s+картинку|(?:это|то)\s+изображение)(?![\p{L}\p{M}])\s+\S|(?:сделай(?:те)?[ ,]+(?:чтобы[ ,]+)?|пусть[ ,]+)(?:она|он|они)\s+(?:держ\p{L}*|сид\p{L}*|сто\p{L}*|смотр\p{L}*|нос\p{L}*)\b|(?:добавь(?:те)?|убери(?:те)?)\s+.{1,160}\s+(?:на|с|из)\s+(?:картинк\p{L}*|изображени\p{L}*)\b|(?:change|make)\s+(?:the\s+)?(?:background|color|lighting|style)\s+\S)""")
    // A natural Russian polite request uses an infinitive, not the imperative
    // expected by visualChange. Recognize it only with a visible target and a
    // concrete change. Keep the actual user text intact for every scope check
    // and the image prompt (no general modal/imperative rewrite).
    private const val EDIT_MODAL="""(?:(?:пожалуйста[ \t,]+)?(?:(?:можешь|можете|можно|(?:не[ \t]+)?мог(?:ла|ли)?[ \t]+бы)[ \t,]+)?(?:мне[ \t,]+)?(?:пожалуйста[ \t,]+)?(?:теперь[ \t,]+)?)"""
    private const val CURRENT_IMAGE_PREFIX="""(?:на[ \t]+(?:(?:этой|той|предыдущей|исходной|последней)[ \t]+(?:картинке|иллюстрации|фотографии)|(?:этом|том|предыдущем|исходном|последнем)[ \t]+изображении|картинке|изображении|фото)[ \t]+)?"""
    private const val VISIBLE_PART="""(?:фон|одежду|позу|освещение|стиль|композицию|выражение лица|юбку|платье|рубашку|футболку|куртку|брюки|джинсы|шорты|шляпу|шапку|кепку|костюм|пальто|перчатки|обувь|ботинки|очки|платок)"""
    private val politeAttribute=Regex("""(?iu)^$EDIT_MODAL(?:поменять|заменить|изменить|сделать|поменяй(?:те)?|замени(?:те)?|измени(?:те)?|сделай(?:те)?)[ \t]+$CURRENT_IMAGE_PREFIX(цвет|$VISIBLE_PART)(?![\p{L}\p{M}\p{N}_])""")
    private val politeReplacement=Regex("""(?iu)(?:^|[ \t]+)(?:на|в)[ \t]+([\p{L}\p{M}\p{N}][^;\r\n]{0,160})$""")
    private val politeAppearance=Regex("""(?iu)(?:^|[ \t]+)((?:(?:чуть|немного|более|намного)[ \t]+)?(?:бел|ч[её]рн|сер|красн|зел[её]н|син|голуб|ж[её]лт|оранжев|розов|фиолетов|лилов|бордов|бирюзов|коричнев|бежев|золотист|серебрист|прозрачн|пастельн|светл|темн|т[её]мн|ярк|мягк|контрастн|т[её]пл|холодн|реалист|мультяш|акварельн|ч[её]рно-бел|зимн|летн|крупн|меньш|больш)[\p{L}\p{M}-]*(?:,[ \t]*[^;\r\n]{1,120})?)$""")
    private val colorObject=Regex("""(?iu)^(?!(?:с|со|в|во|на|для|у|без|по)(?![\p{L}\p{M}]))[\p{L}\p{M}-]{1,32}(?:[ \t]+[\p{L}\p{M}-]{1,32}){0,6}$""")
    private val unclearAppearance=Regex("""(?iu)^(?:друг\p{L}*|ин\p{L}*|нов\p{L}*|необычн\p{L}*|люб\p{L}*|как-нибудь|по-другому|что-нибудь|какой-нибудь|что-то|какой-то|на твой вкус|как хочешь)[ \t,.!?…]*$""")
    private val imageLocativeOnly=Regex("""(?iu)^(?:(?:этой|той|предыдущей|исходной|последней|этом|том|предыдущем|исходном|последнем)[ \t]+)?(?:картинке|изображении|иллюстрации|фотографии|фото)(?:[ \t,]+пожалуйста)?[ \t,.!?…]*$""")
    private val nonImageAttribute=Regex("""(?iu)(?<![\p{L}\p{M}])(?:кнопк\p{L}*|ссылк\p{L}*|шрифт\p{L}*|курсор\p{L}*|темы|тем[ау]|статус\p{L}*|настроек|настройк\p{L}*|меню)(?![\p{L}\p{M}])""")
    private fun politeVisualKind(raw:String):FollowupKind? {
        val match=politeAttribute.find(raw)?:return null
        val tail=raw.substring(match.range.last+1).trim().trimEnd(' ','.','!','?','…')
        val color=match.groupValues[1].equals("цвет",true)
        val replacement=politeReplacement.find(tail)?:politeAppearance.find(tail)
        if(replacement==null)return if(raw.startsWith("сделай",true)||raw.startsWith("измени",true)||raw.startsWith("поменяй",true)||raw.startsWith("замени",true))null else FollowupKind.DESCRIPTION
        val subject=tail.substring(0,replacement.range.first).trim()
        // A bare 'change the color to X' lacks the object; 'color of the roof
        // to green', 'make the jacket blue', and 'change the background to X'
        // are concrete. Avoid a UI-setting request in an adjacent image chat.
        if(color&&!colorObject.matches(subject))return FollowupKind.DESCRIPTION
        if(nonImageAttribute.containsMatchIn(subject)&&!explicitImageReference.containsMatchIn(raw))return null
        val value=replacement.groupValues[1].trim()
        if(unclearAppearance.matches(value)||imageLocativeOnly.matches(value)||languageOnly.matches("на $value")||temporalOnly.matches("на $value"))return FollowupKind.DESCRIPTION
        return FollowupKind.VARIANT
    }
    private val pronounVisual=Regex("""(?iu)^$PREFIX(?:сделай(?:те)?|нарисуй(?:те)?)\s+(?:е[её]|его|их)\s+(?:в\s+.{1,60}(?:плать\p{L}*|футболк\p{L}*|костюм\p{L}*|одежд\p{L}*|шапк\p{L}*|очк\p{L}*|куртк\p{L}*|шляп\p{L}*|юбк\p{L}*|пижам\p{L}*|брюк\p{L}*)\b|(?:более\s+)?(?:светл\p{L}*|темн\p{L}*|ярк\p{L}*|светлее|темнее|ярче|реалист\p{L}*|мультяш\p{L}*|цветн\p{L}*|ч[её]рно-бел\p{L}*|крупнее|меньше|больше)\b)""")
    // Do not turn a second sentence, unrelated upload/share/search command,
    // or a generic nonvisual pronoun request into an extra image operation.
    private val mixedFollowup=Regex("""(?iu)(?:[.!?;]\s+\S|[\r\n]|\s+(?:и|and|затем|потом|then|после этого)\s+(?:отправь|пошли|покажи|пришли|выгрузи|скачай|опубликуй|переведи|расскажи|ответь|выполни|запусти|настрой|проверь|запиши|send|share|export|download|publish|translate|explain|run|execute|save)\b)""")
    private val repeatVariant=Regex("""(?iu)^$PREFIX(?:(?:(?:нарисуй(?:те)?|сделай(?:те)?|создай(?:те)?)\s+(?:ещ[её]\s+(?:одн[оау]|один)\s+)?|ещ[её]\s+(?:одн[оау]|один)\s+)(?:такую же|такой же|такое же|такой же вариант)|another one like this|another one like that|one more like this)[ \t.!?…]*$""")
    private val unclearFollowup=Regex("""(?iu)^$PREFIX(?:ещ[её]|переделай(?:те)?|измени(?:те)?(?:\s+(?:е[её]|его|это|эту картинку|это изображение))?|сделай(?:те)?\s+это|такую же|такой же|такое же|make\s+it\s+different|another one)[ \t.!?…]*$""")
    // A natural request to keep the scene/face while changing clothes is
    // generative editing. Pixel-exact geometry/preservation is not promised.
    private val exactEdit=Regex("""(?iu)^$PREFIX(?:обрежь|кадрируй|поверни|crop|rotate)(?![\p{L}\p{M}])""")
    private val exactConstraint=Regex("""(?iu)(?:пиксел\p{L}*\s+в\s+пиксел\p{L}*|побитно|без\s+изменения\s+пиксел\p{L}*|pixel[- ]perfect|identical\s+pixels)""")
    private val preserveClause=Regex("""(?iu)^$PREFIX(?:оставь(?:те)?|сохрани(?:те)?|keep|leave)\s+(?:(?:вс[её]|остальн\p{L}*|сцену|композицию|лицо|лица|персонаж\p{L}*|ракурс|everything(?:\s+else)?|the\s+scene)\s+)?(?:так\s*же|как\s+(?:есть|было|на\s+(?:этой|той|предыдущей|исходной)\s+(?:картинке|иллюстрации|фотографии)|на\s+(?:этом|том|предыдущем|исходном)\s+изображении)|без\s+изменени\p{L}*|неизменн\p{L}*|the\s+same|unchanged)(?:\s+[\p{L}\p{M} -]{1,50})?(?:\s*,\s*(?:(?:но|только|кроме|but|except)\s+)?|\s+(?:но|только|кроме|but|except)\s+)(.+)$""")
    private val explicitImageReference=Regex("""(?iu)(?:на\s+(?:этой|той|предыдущей|исходной|последней)\s+(?:картинке|иллюстрации|фотографии)|на\s+(?:этом|том|предыдущем|исходном|последнем)\s+изображении)""")
    private val explicitObjectChange=Regex("""(?iu)^$PREFIX(?:добавь(?:те)?|убери(?:те)?|замени(?:те)?|add|remove|replace)\s+[^;\r\n]{2,160}[.!?…]*$""")
    private val preserveOnly=Regex("""(?iu)^$PREFIX(?:(?:оставь(?:те)?|сохрани(?:те)?)\s+(?:вс[её]|остальн\p{L}*|лицо|лица|сцену|композицию|так\s*же|как есть)(?:\s+(?:так\s*же|как есть|без\s+изменени\p{L}*))?|не\s+(?:меняй|изменяй)\s+(?:лицо|остальное|ничего)(?:[, ]+кроме\s+\p{L}+)?)[ \t.!?…]*$""")
    private val contextWord=Regex("""(?iu)^(?:а\s+)?(?:теперь|потом|но|только|now|instead)\s+""")
    private val relativeDraw=Regex("""(?iu)^(?:оставь|сохрани|так\s*же|то\s+же|тех\s+же|ту\s+же|того\s+же|этих|их|е[её]|его|переделай|измени|отредактируй|keep|same|them)(?![\p{L}\p{M}])""")
    private val relativeSame=Regex("""(?iu)^(?:тех\s+же|ту\s+же|того\s+же|этих)\s+.{1,80}\s+(?:в|без|с|на)\s+\S""")
    private val clothing=Regex("""(?iu)^(?:(?:пусть|чтобы)\s+(?:(?:она|он|они)\s+)?(?:(?:был\p{L}*|буд\p{L}*)\s+)?|(?:она|он|они)\s+(?:буд\p{L}*|был\p{L}*)\s+)?(?:в|без)\s+(?:[\p{L}\p{M}-]+\s+){0,5}(?:шляп\p{L}*|юбк\p{L}*|плать\p{L}*|пижам\p{L}*|костюм\p{L}*|брюк\p{L}*|джинс\p{L}*|шорт\p{L}*|футболк\p{L}*|рубашк\p{L}*|куртк\p{L}*|пальто|перчат\p{L}*|одежд\p{L}*|очк\p{L}*|шапк\p{L}*|кепк\p{L}*|платк\p{L}*|обув\p{L}*|ботин\p{L}*|акварел\p{L}*|мультяшн\p{L}*|реалистичн\p{L}*|стил\p{L}*)(?![\p{L}\p{M}])""")
    // An explicitly relative phrase may introduce arbitrary visual subjects,
    // adjectives or clothing, not a closed list of nouns. The imperative/visual
    // referent is the authorization; unrelated/mixed/sensitive guards still apply.
    private val relativeClause=Regex("""(?iu)^(?:(?:пусть|чтобы)\s+(?:(?:она|он|они|оно)\s+)?(?:буд\p{L}*|был\p{L}*|стал\p{L}*|держ\p{L}*|нос\p{L}*|сид\p{L}*|смотр\p{L}*)\s+\S|(?:в|на|без)\s+[\p{L}\p{M}][^;\r\n]{1,160}|(?:сделай(?:те)?|замени(?:те)?|поменяй(?:те)?|добавь(?:те)?|убери(?:те)?|make|change|replace|add|remove)\s+[^;\r\n]{2,160})""")
    private val genericChangeStart=Regex("""(?iu)^(?:сделай|замени|поменяй|добавь|убери|make|change|replace|add|remove)(?![\p{L}\p{M}])""")
    // Relative language/deadline-only turns are ordinary text/tasks, not
    // permission to send a PNG. A draw/preserve prefix with these still asks
    // for a local clarification rather than silently paying for new generation.
    private val languageOnly=Regex("""(?iu)^(?:(?:а\s+)?(?:теперь|тогда|сейчас|now|instead)\s+)?(?:на\s+(?:английск|русск|китайск|испанск|французск|немецк|японск|корейск|итальянск|арабск|турецк|португальск|украинск|казахск|польск|хинди)[\p{L}\p{M}]*(?:\s+языке)?|на\s+[\p{L}\p{M}-]{2,30}\s+языке|in\s+(?:english|russian|chinese|spanish|french|german|japanese|korean|italian|arabic|turkish))[ \t.!?…]*$""")
    private val temporalOnly=Regex("""(?iu)^(?:(?:а\s+)?(?:теперь|тогда|сейчас|потом|now|instead)\s+)?(?:на|в|к|до|through|on|at)\s+(?:завтра|сегодня|послезавтра|понедельник|вторник|среду|четверг|пятницу|субботу|воскресенье|\d{1,2}:\d{2}|tomorrow|today|monday|tuesday|wednesday|thursday|friday|saturday|sunday)[ \t.!?…]*$""")
    private val deadlineOnly=Regex("""(?iu)(?:готов|сделан|закончен|выполнен)\p{L}*\s+(?:к\s+|до\s+|через\s+|(?:завтра|сегодня)(?![\p{L}\p{M}])|в\s+(?:понедельник|вторник|среду|четверг|пятницу|субботу|воскресенье)(?![\p{L}\p{M}]))""")
    private val nonVisualAction=Regex("""(?iu)(?<![\p{L}\p{M}])(?:оплати|купи|закажи|позвони|забронируй|перешли|отправь|публикуй|скачай|переведи|напиши|объясни|посчитай|найди|расскажи|ответь|выполни|запусти|сохрани\s+в|purchase|buy|pay|send|call|book|download|publish|translate|explain|calculate|search|execute)(?![\p{L}\p{M}])""")
    private val namedVisual=Regex("""(?iu)^(?:(?:пусть|чтобы)\s+)?(?:фон|освещение|цвет|одежда|поза|композиция|стиль|выражение лица)\s+(?:(?:был\p{L}*|буд\p{L}*|стан\p{L}*)\s+)?\S""")
    private val imageEdit=Regex("""(?iu)^$PREFIX(?:отредактируй(?:те)?|измени(?:те)?|переделай(?:те)?|edit|change)\s+(?:(?:эту|ту|это|то|исходн\p{L}*|предыдущ\p{L}*|the|this|previous|original)\s+)?$IMAGE(?![\p{L}\p{M}])(?:[\s,:—-]+(.+))?$""")
    private val politeImageEdit=Regex("""(?iu)^$EDIT_MODAL(?:отредактировать|изменить|переделать)[ \t]+(?:(?:эту|ту|это|то|исходн\p{L}*|предыдущ\p{L}*|последн\p{L}*)[ \t]+)?$IMAGE(?![\p{L}\p{M}])(?:[\s,:—-]+(.+))?$""")
    // Generic object infinitives require an explicit image referent. Within
    // 'edit this image ...', the image itself supplies the referent.
    private val politeObjectInImage=Regex("""(?iu)^$EDIT_MODAL(?:добавить|убрать|удалить|заменить)[ \t]+[^;\r\n]{2,160}[.!?…]*$""")
    private val politeObjectReference=Regex("""(?iu)^$EDIT_MODAL(?:добавить|убрать|удалить|заменить)[ \t]+(?:.{1,140}[ \t]+(?:на|с|из)[ \t]+(?:(?:этой|той|предыдущей|исходной|последней|этом|том|предыдущем|исходном|последнем)[ \t]+)?(?:картинк\p{L}*|изображени\p{L}*|иллюстраци\p{L}*|фото\p{L}*)(?![\p{L}\p{M}])|(?:на|с|из)[ \t]+(?:(?:этой|той|предыдущей|исходной|последней|этом|том|предыдущем|исходном|последнем)[ \t]+)?(?:картинк\p{L}*|изображени\p{L}*|иллюстраци\p{L}*|фото\p{L}*)[ \t]+\S)""")
    private val mixedInfinitive=Regex("""(?iu)(?<![\p{L}\p{M}])(?:оплатить|купить|заказать|позвонить|забронировать|переслать|отправить|послать|прислать|выгрузить|загрузить|выслать|разместить|выложить|поделиться|скачать|опубликовать|перевести|написать|объяснить|посчитать|найти|поискать|рассказать|ответить|выполнить|запустить|настроить|проверить|записать|сохранить[ \t]+(?:в|на)|без[ \t]+(?:генератор\p{L}*|генераци\p{L}*|нейросет\p{L}*|ии|api))(?![\p{L}\p{M}])|(?:\s+(?:и|затем|потом|после этого)[ \t]+(?:создать|сгенерировать|нарисовать|изобразить|показать)(?![\p{L}\p{M}]))""")
    private const val IMAGE_REF_NOUN="""(?:картин(?:к|ок)\p{L}*|изображени\p{L}*|иллюстраци\p{L}*|фото\p{L}*|pictures?|images?|photos?)"""
    private val otherImageReference=Regex("""(?iu)(?<![\p{L}\p{M}\p{N}_])(?:(?:перв\p{L}*|втор\p{L}*|треть\p{L}*|четв[её]рт\p{L}*|предпоследн\p{L}*|ранн\p{L}*|стар\p{L}*|обеих|обоих|обе|оба|всех|все|двух|две|два|тр[её]х|три|first|second|third|both|all|older|earlier|[0-9]{1,3}(?:-?(?:я|ю|й|ой|ом|ую))?)[ \t]+$IMAGE_REF_NOUN|$IMAGE_REF_NOUN[ \t]*(?:№|#|номер[ \t]+|number[ \t]+)[ \t]*[0-9]{1,3})(?![\p{L}\p{M}\p{N}_])""")
    private val countUnclear=Regex("""(?iu)^${PREFIX}ещ[её]\s+$COUNT(?:\s+таких)?[ \t.!?…]*$""")
    private val unrelatedChange=Regex("""(?iu)(?<![\p{L}\p{M}])(?:сайт\p{L}*|приложени\p{L}*|файл\p{L}*|документ\p{L}*|код|текст\p{L}*|таблиц\p{L}*|расч[её]т\p{L}*|расписани\p{L}*|конспект\p{L}*|перевод\p{L}*|презентаци\p{L}*|рассказ\p{L}*|истори\p{L}*|переписк\p{L}*|почт\p{L}*|памят\p{L}*|контакт\p{L}*|письм\p{L}*|сообщени\p{L}*|настройк\p{L}*|чат\p{L}*|интерфейс\p{L}*|расписани\p{L}*|задач\p{L}*|напоминани\p{L}*|календар\p{L}*|будильник\p{L}*|таймер\p{L}*|событи\p{L}*|заметк\p{L}*|домашн\p{L}*|упражнени\p{L}*|заказ\p{L}*|рубл\p{L}*|доллар\p{L}*|стоимост\p{L}*|цена|pdf|docx|apk|website|app|document|spreadsheet|code|story|chat|interface|settings)(?![\p{L}\p{M}])""")
    private fun visualClause(raw:String):Boolean {
        val phrase=raw.trim()
        return quantityChange.matches(phrase)||visualChange.containsMatchIn(phrase)||pronounVisual.containsMatchIn(phrase)||
            clothing.containsMatchIn(phrase)||namedVisual.containsMatchIn(phrase)||relativeSame.containsMatchIn(phrase)||politeVisualKind(phrase)==FollowupKind.VARIANT
    }
    private fun coreKind(raw:String):FollowupKind? {
        if(exactEdit.containsMatchIn(raw))return FollowupKind.EXACT_EDIT
        preserveClause.find(raw)?.let{match->
            return if(visualClause(match.groupValues[1])||relativeClause.containsMatchIn(match.groupValues[1].trim())||
                explicitObjectChange.matches(match.groupValues[1].trim()))FollowupKind.VARIANT else FollowupKind.DESCRIPTION
        }
        (imageEdit.find(raw)?:politeImageEdit.find(raw))?.let{match->
            return if(visualClause(match.groupValues[1])||relativeClause.containsMatchIn(match.groupValues[1].trim())||
                explicitObjectChange.matches(match.groupValues[1].trim())||politeObjectInImage.matches(match.groupValues[1].trim()))FollowupKind.VARIANT else FollowupKind.DESCRIPTION
        }
        if(politeObjectReference.containsMatchIn(raw))return FollowupKind.VARIANT
        contextWord.find(raw)?.let{match->
            val change=raw.substring(match.range.last+1)
            if(visualClause(change)||relativeClause.containsMatchIn(change)&&
                !genericChangeStart.containsMatchIn(change)&&
                !nonVisualAction.containsMatchIn(change))return FollowupKind.VARIANT
        }
        if(quantityChange.matches(raw)||visualChange.containsMatchIn(raw)||pronounVisual.containsMatchIn(raw)||
            repeatVariant.matches(raw)||relativeSame.containsMatchIn(raw)||clothing.containsMatchIn(raw)||
            raw.startsWith("пусть",ignoreCase=true)&&relativeClause.containsMatchIn(raw))return FollowupKind.VARIANT
        if(preserveOnly.matches(raw)||unclearFollowup.matches(raw)||countUnclear.matches(raw))return FollowupKind.DESCRIPTION
        return politeVisualKind(raw)
    }
    /** Recognize explicit draw-with-context independently of the fresh-image
     * parser; a missing reference must never silently become new generation. */
    private fun contextualDraw(raw:String):FollowupKind? {
        val match=action.find(raw)?:return null
        coreKind(raw)?.let{return it}
        val body=detail(raw,match)
        coreKind(body)?.let{kind->
            if(relativeDraw.containsMatchIn(body)||contextWord.containsMatchIn(body)||countUnclear.matches(body)||repeatVariant.matches(body))return kind
        }
        return if(relativeDraw.containsMatchIn(body))FollowupKind.DESCRIPTION else null
    }
    private fun followupKind(raw:String):FollowupKind? {
        if(raw.length !in 2..MAX_PROMPT_CHARS||raw.none{it.isLetterOrDigit()})return null
        val result=coreKind(raw)?:contextualDraw(raw)?:return null
        if(languageOnly.matches(raw)||temporalOnly.matches(raw)||deadlineOnly.containsMatchIn(raw))
            return if(contextualDraw(raw)!=null||imageEdit.containsMatchIn(raw)||politeImageEdit.containsMatchIn(raw)||preserveClause.containsMatchIn(raw))FollowupKind.DESCRIPTION else null
        if(sensitive.containsMatchIn(raw))return FollowupKind.SECRET
        if(raw.any{it.isISOControl()||Character.getType(it)==Character.FORMAT.toInt()}||
            nonRaster.containsMatchIn(raw)||combined.containsMatchIn(raw)||mixedFollowup.containsMatchIn(raw.trimEnd(' ','.','!','?','…'))||
            unsafe.containsMatchIn(raw)||deny.containsMatchIn(raw)||nonVisualAction.containsMatchIn(raw)||mixedInfinitive.containsMatchIn(raw))return FollowupKind.MIXED
        if(unrelatedChange.containsMatchIn(raw))return if(contextualDraw(raw)!=null||imageEdit.containsMatchIn(raw)||politeImageEdit.containsMatchIn(raw)||preserveClause.containsMatchIn(raw))FollowupKind.MIXED else null
        if(exactConstraint.containsMatchIn(raw))return FollowupKind.EXACT_EDIT
        if(otherImageReference.containsMatchIn(raw))return FollowupKind.DESCRIPTION
        return result
    }
    /** A visible Image switch supplies positive authorization, so arbitrary
     * visual descriptions need no trigger grammar. Only negative constraints
     * on secrets, external/file actions, unsafe refs and exact pixel edits. */
    private val explicitExternal=Regex("""(?iu)(?:^|[,.!?;\r\n][ \t]*|\s+(?:и|and|then|затем|потом|после этого)[ \t]+)(?:(?:можешь|можете|можно|пожалуйста|can you|could you|please)[ \t,]+)?(?:перешли|отправь|пошли|переслать|отправить|послать|выгрузи|выгрузить|загрузить|загрузи|скачай|скачать|опубликуй|опубликовать|публикуй|поделиться|поделись|выложить|выложи|сохранить[ \t]+(?:в|на)|сохрани[ \t]+(?:в|на)|оплати|оплатить|купи|купить|закажи|заказать|позвони|позвонить|забронируй|забронировать|найди|найти|поискать|поищи|выполни|выполнить|запусти|запустить|настрой|настроить|upload|send|share|publish|download|email|purchase|buy|pay|book[ \t]+(?:a|the|an)|search|execute)(?![\p{L}\p{M}])""")
    private val explicitFile=Regex("""(?iu)(?<![\p{L}\p{M}])(?:(?:из|по|на[ \t]+основе|на[ \t]+основании|согласно|используй|использовать|используя|прочитай|открой|прочитать|открыть|проверь|проверить|from|using|based[ \t]+on|according[ \t]+to|read|open)[ \t]+(?:прикрепл[её]нн\p{L}*[ \t]+|приложенн\p{L}*[ \t]+|мо\p{L}*[ \t]+|эт\p{L}*[ \t]+|данн\p{L}*[ \t]+|the[ \t]+|my[ \t]+|this[ \t]+|that[ \t]+|attached[ \t]+)?(?:файл\p{L}*|документ\p{L}*|вложени\p{L}*|attachments?|documents?|files?|pdf|docx|xlsx|csv|txt)|(?:создай|создать|сделай|сделать|напиши|написать|подготовь|подготовить|собери|собрать|build|create|make|write|generate)[ \t]+(?:(?:a|an|the)[ \t]+)?(?:код|code|файл\p{L}*|документ\p{L}*|docx|pdf|apk|html|javascript|svg))(?![\p{L}\p{M}])""")
    private val explicitMixedTask=Regex("""(?iu)(?:[;][ \t]*|\s+(?:и|and|then|затем|потом|после этого)[ \t]+)(?:переведи|перевести|расскажи|рассказать|объясни|объяснить|посчитай|посчитать|ответь|ответить|проверь|проверить|translate|explain|calculate|answer|verify)(?![\p{L}\p{M}])""")
    private val selectedImageMention=Regex("""(?iu)(?:по|на основе)[ \t]+(?:(?:предыдущего|исходного|этого|последнего)[ \t]+изображения|(?:предыдущей|исходной|этой|последней)[ \t]+(?:картинки|фотографии|иллюстрации))""")
    private fun explicitUnsafe(raw:String,edit:Boolean)=unsafe.containsMatchIn(if(edit)raw.replace(selectedImageMention,"изображение")else raw)
    private val explicitNoImage=Regex("""(?iu)(?<![\p{L}\p{M}])без[ \t]+(?:генератор\p{L}*|генераци\p{L}*|нейросет\p{L}*|ии|api)(?![\p{L}\p{M}])""")
    private val explicitPixelEdit=Regex("""(?iu)^(?:$EDIT_MODAL(?:обрежь|обрезать|кадрируй|кадрировать)|$PREFIX(?:crop|rotate[ \t]+(?:the[ \t]+)?(?:png|image)[ \t]+[0-9]))(?![\p{L}\p{M}])|(?:повер(?:ни|нуть)|rotate)[^.!?;]{0,80}(?:[0-9]+[ \t]*(?:°|градус\p{L}*|degrees?))""")
    internal fun explicitProblem(raw:String,edit:Boolean):String?=when{
        raw.length !in 2..MAX_PROMPT_CHARS||raw.none{it.isLetterOrDigit()}->"Введи текст описания изображения (до $MAX_PROMPT_CHARS символов). Запрос не отправлен."
        sensitive.containsMatchIn(raw)->"Удали из описания ключ или пароль. Изображение не отправлено."
        raw.any{(it.isISOControl()&&it !in "\r\n\t")||Character.getType(it)==Character.FORMAT.toInt()}||explicitUnsafe(raw,edit)||
            deny.containsMatchIn(raw)||explicitExternal.containsMatchIn(raw)||explicitFile.containsMatchIn(raw)||explicitMixedTask.containsMatchIn(raw)||explicitNoImage.containsMatchIn(raw)||
            otherImageReference.containsMatchIn(raw)->"Image принимает описание одного изображения без файлов, внешних действий, ссылок или других источников. Запрос не отправлен."
        edit&&(explicitPixelEdit.containsMatchIn(raw)||exactConstraint.containsMatchIn(raw))->"Генератор не обещает точное сохранение пикселей или кадрирование. Изображение не изменено."
        !edit&&explicitImageReference.containsMatchIn(raw)->"Для изменения предыдущего PNG выбери «Правка последней». Новое изображение не использует прежний PNG."
        else->null
    }

    private fun plainAnswer(answer:ChatMessage):Boolean = answer.generatedImage==null&&!answer.imageReceiptUnavailable&&answer.chatArtifact==null&&
        answer.chatArtifactBatch.isEmpty()&&answer.timerReceipt==null&&answer.alarmReceipt==null&&
        answer.weatherCard==null&&!answer.awaitingWeatherCity&&answer.weatherSchedulePending==null&&
        answer.routeCard==null&&answer.calculatorValue==null&&answer.webSources.isEmpty()&&!answer.boundWebEvidence&&
        answer.researchPlan.isBlank()&&answer.awaitingArtifactFormat==null&&answer.awaitingArtifactFormats.isEmpty()&&
        answer.generationProgress.none{it.label=="Изображение готово"}

    /** Walk only verified adjacent user/assistant pairs. A plain response to an
     * explicitly classified edit may represent an old routing failure; never use
     * its prose, skip an unrelated turn, or treat a receipt-less answer as PNG.
     * The nearest actual receipt is the source. Earlier pairs add only bounded
     * user descriptions; the original visual details also reside in that PNG. */
    fun followup(owner:String,history:List<ChatMessage>,text:String):Followup? {
        val raw=text.trim()
        val kind=followupKind(raw)?:return null
        val explicit=contextualDraw(raw)!=null||imageEdit.containsMatchIn(raw)||politeImageEdit.containsMatchIn(raw)||explicitImageReference.containsMatchIn(raw)
        // Unlike an immediately adjacent image, crossing a receipt-less reply
        // requires a strong current deictic reference, not a generic color/pose.
        val strongReference=explicit||preserveClause.containsMatchIn(raw)||relativeSame.containsMatchIn(raw)
        var target:SparkImageTarget?=null
        var sawImage=false
        fun unresolved(issue:FollowupIssue=FollowupIssue.DESCRIPTION):Followup? =
            if(target!=null||sawImage||explicit)Followup(target,null,if(kind==FollowupKind.SECRET)FollowupIssue.SECRET else issue) else null
        val changes=mutableListOf(raw)
        var origin:String?=null
        var end=history.lastIndex
        for(step in 0 until MAX_IMAGE_PAIRS){
            val answer=history.getOrNull(end)?.takeIf{it.role=="assistant"&&it.attachments.isEmpty()&&validLocalId(it.id)}?:break
            sawImage=sawImage||answer.generatedImage!=null
            val user=history.getOrNull(end-1)?.takeIf{it.role=="user"&&it.attachments.isEmpty()&&validLocalId(it.id)}?:break
            if(history.count{it.id==answer.id}!=1||history.count{it.id==user.id}!=1)return unresolved()
            val old=user.text.trim()
            val oldKind=followupKind(old)
            if(answer.generatedImage!=null){
                val receipt=validatedGeneratedImage(answer.generatedImage)?:return unresolved()
                if(target==null)target=SparkImageTarget.of(owner,answer.id,receipt)?:return unresolved()
                if(oldKind!=FollowupKind.VARIANT){
                    origin=if(oldKind==null)brief(old) else null
                    if(origin==null)return unresolved()
                    break
                }
            }else if(oldKind!=FollowupKind.VARIANT||!plainAnswer(answer)){
                // No permission to cross a different conversation or a lost image receipt.
                if(target==null)return unresolved()
                break
            }else if(target==null&&!strongReference&&!(kind==FollowupKind.VARIANT&&old==raw)){
                return Followup(null,null,if(kind==FollowupKind.SECRET)FollowupIssue.SECRET else FollowupIssue.DESCRIPTION)
            }
            // A new explicit repeat of the *same* failed visual request can
            // cross that adjacent plain answer; it must not reapply the same
            // pending change twice or authorize another older edit. The worker
            // still requires consumeDraft and an exact verified source PNG.
            if(target==null&&old!=raw)changes.add(old)
            end-=2
        }
        val source=target?:return unresolved()
        val issue=when(kind){
            FollowupKind.SECRET->FollowupIssue.SECRET
            FollowupKind.EXACT_EDIT->FollowupIssue.EXACT_EDIT
            FollowupKind.DESCRIPTION->FollowupIssue.DESCRIPTION
            FollowupKind.MIXED->FollowupIssue.MIXED
            else->null
        }
        if(issue!=null)return Followup(source,null,issue)
        val russian=raw.any{it in 'А'..'я'||it=='ё'||it=='Ё'}
        val intro=if(russian)"Измени предоставленный PNG. Сохрани его сцену, количество объектов, внешность и ракурс, кроме явно запрошенных изменений. Сам PNG важнее прежних описаний; не повторяй уже выполненные правки." else
            "Edit the supplied PNG. Preserve its scene, subject count, appearance and framing except for explicitly requested changes. The PNG takes precedence over old descriptions; do not reapply completed edits."
        val initial=origin?.let{if(russian)"\nИсходное описание (только контекст): $it" else "\nOriginal description (context only): $it"}.orEmpty()
        val update=if(russian)"\nЗапрошенные после этого PNG правки (последние имеют приоритет):\n" else "\nChanges requested after this PNG (latest takes priority):\n"
        val composed=intro+initial+update+changes.asReversed().joinToString("\n")
        return if(composed.length<=MAX_PROMPT_CHARS)Followup(source,composed,null) else Followup(source,null,FollowupIssue.DESCRIPTION)
    }

    fun forTurn(chat:ChatThread,messages:List<ChatMessage>):Followup? {
        val current=messages.lastOrNull()?.takeIf{it.role=="user"&&it.attachments.isEmpty()}?:return null
        if(chat.temporary)return null
        return followup(chat.id,messages.subList(0,messages.lastIndex),current.text)
    }

    fun brief(text:String):String? {
        val raw=text.trim()
        if(raw.length !in 5..MAX_PROMPT_CHARS)return null
        // Ordinary messages do not scan for the more expensive raster guards.
        val match=action.find(raw)?:return null
        if(bare.matches(raw)||!scoped(raw)||contextualDraw(raw)!=null)return null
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

/** At the service boundary rederive the exact edit from both the frozen
 * request and the committed chat, then read one local PNG. These bytes are
 * returned only to the same configured image endpoint, never the chat model. */
/** NEW deliberately never reads any PNG, but a paid call still requires the
 * exact selected user turn to be durably present in its owner scope. */
internal fun confirmExplicitImageGeneration(request:GenerationRequest,store:ChatStore,brief:String,call:ApiCall):Boolean {
    call.check()
    return try{
        val explicit=request.explicitImageTurn?:return false
        if(explicit.route!=ImageRoute.New||!request.consumeDraft||request.thread.temporary||request.thread.projectId!=request.projectScope)return false
        val current=request.messages.lastOrNull()?.takeIf{it.role=="user"&&it.explicitImageRequest&&it.text==request.thread.draft.trim()}?:return false
        if(request.messages.dropLast(1)!=request.thread.messages)return false
        val plan=ExplicitImageMode.resolve(request.thread,current,explicit).plan?:return false
        if(plan.target!=null||plan.brief!=brief)return false
        val stored=store.getChat(request.thread.id)?.takeIf{!it.temporary&&it.projectId==request.projectScope}?:return false
        if(!sameChatLineage(request.messages,stored.messages))return false
        if(ExplicitImageMode.resolve(stored.copy(messages=stored.messages.dropLast(1)),current,explicit).plan!=plan)return false
        call.check();true
    }catch(e:CancellationException){throw e}catch(_:Exception){false}
}

internal fun loadImageReference(request:GenerationRequest,store:ChatStore,images:GeneratedImageStore,
                               target:SparkImageTarget,brief:String,call:ApiCall):ByteArray? {
    call.check()
    return try{
        if(!request.consumeDraft||request.thread.temporary||target.owner!=request.thread.id||request.projectScope!=request.thread.projectId)return null
        val current=request.messages.lastOrNull()?.takeIf{it.role=="user"&&it.attachments.isEmpty()&&it.text==request.thread.draft.trim()}?:return null
        if(request.messages.dropLast(1)!=request.thread.messages)return null
        val explicit=request.explicitImageTurn
        val frozen=if(explicit==null)SparkImageIntent.followup(request.thread.id,request.thread.messages,current.text) else null
        val explicitPlan=explicit?.let{ExplicitImageMode.resolve(request.thread,current,it).plan}
        if(explicit==null){if(frozen?.target!=target||frozen.brief!=brief||frozen.issue!=null)return null}
        else if(explicitPlan?.target!=target||explicitPlan.brief!=brief)return null
        val expected=target.receipt(request.thread)?:return null
        fun exactStored():Boolean {
            val stored=store.getChat(target.owner)?.takeIf{!it.temporary&&it.projectId==request.projectScope}?:return false
            if(!sameChatLineage(request.messages,stored.messages)||target.receipt(stored)!=expected)return false
            return if(explicit==null)SparkImageIntent.followup(stored.id,stored.messages.dropLast(1),current.text)==frozen
                else ExplicitImageMode.resolve(stored.copy(messages=stored.messages.dropLast(1)),current,explicit).plan==explicitPlan
        }
        if(!exactStored())return null
        val bytes=images.load(expected)
        call.check()
        if(!exactStored())return null
        bytes
    }catch(e:CancellationException){throw e}catch(_:Exception){null}
}

internal class SparkImageFailure(val safeMessage:String,val code:String,val status:Int?=null):IOException(safeMessage),DiagnosticToolFailure {
    override val diagnosticCode:String get()=when(code){
        "key_rejected"->"auth_required";"insufficient_quota"->"quota_limit";"invalid_image"->"invalid_response"
        "model_not_found"->"unavailable";"upstream_error","transport"->"provider_failure"
        "timeout","rate_limit","image_memory"->code;else->"http_status"
    }
}

internal object TookenImageClient {
    const val BASE="https://tooken.club/v1"
    const val ENDPOINT="$BASE/images/generations"
    const val EDIT_ENDPOINT="$BASE/images/edits"
    private const val DEADLINE=180_000L

    fun generate(connection:SparkImageConnection,brief:String,parent:ApiCall,
                 observeStatus:(Int)->Unit={},
                 open:(URL)->HttpURLConnection={it.openConnection() as HttpURLConnection}):ByteArray {
        require(brief.length in 2..SparkImageIntent.MAX_PROMPT_CHARS&&validKey(connection.apiKey)&&!brief.contains(connection.apiKey))
        val body=JSONObject().put("model",connection.model.id).put("prompt",brief).toString().toByteArray(Charsets.UTF_8)
        return post(connection,ENDPOINT,"application/json; charset=utf-8",body.size.toLong(),parent,observeStatus,open){out,call->
            call.check();out.write(body)
        }
    }

    /** Documented Tooken edit contract. One verified generated PNG; no mask,
     * URL, provider history, retry, or fallback to stateless generation. */
    fun edit(connection:SparkImageConnection,brief:String,source:ByteArray,parent:ApiCall,
             observeStatus:(Int)->Unit={},open:(URL)->HttpURLConnection={it.openConnection() as HttpURLConnection}):ByteArray {
        parent.check()
        require(connection.model.supportsEdit&&brief.length in 2..SparkImageIntent.MAX_PROMPT_CHARS&&
            validKey(connection.apiKey)&&!brief.contains(connection.apiKey)&&SparkImagePng.inspect(source)!=null)
        // Random boundary plus collision check on the actual binary and UTF-8
        // fields. This is purely local; no connection opens before body validation.
        val fields=listOf("model" to connection.model.id,"prompt" to brief,"n" to "1","size" to "auto","output_format" to "png")
        fun contains(haystack:ByteArray,needle:ByteArray):Boolean {
            for(i in 0..haystack.size-needle.size){
                if(i%8192==0)parent.check()
                if(haystack[i]==needle[0]&&needle.indices.all{haystack[i+it]==needle[it]})return true
            }
            return false
        }
        val boundary=generateSequence{"Spark-"+java.util.UUID.randomUUID().toString()}.take(4).firstOrNull{candidate->
            val bytes=candidate.toByteArray(Charsets.US_ASCII)
            !contains(source,bytes)&&fields.none{contains(it.second.toByteArray(Charsets.UTF_8),bytes)}
        }?:throw SparkImageFailure("Не удалось подготовить безопасную multipart-границу. Запрос не отправлен.","rejected")
        val head=buildString{
            for((name,value) in fields){
                append("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
            }
            append("--$boundary\r\nContent-Disposition: form-data; name=\"image\"; filename=\"source.png\"\r\nContent-Type: image/png\r\n\r\n")
        }.toByteArray(Charsets.UTF_8)
        val tail="\r\n--$boundary--\r\n".toByteArray(Charsets.US_ASCII)
        val length=head.size.toLong()+source.size+tail.size
        return post(connection,EDIT_ENDPOINT,"multipart/form-data; boundary=$boundary",length,parent,observeStatus,open){out,call->
            call.check();out.write(head)
            var at=0
            while(at<source.size){call.check();val n=minOf(8192,source.size-at);out.write(source,at,n);at+=n}
            call.check();out.write(tail)
        }
    }
    private fun post(connection:SparkImageConnection,endpoint:String,contentType:String,length:Long,parent:ApiCall,
                     observeStatus:(Int)->Unit,open:(URL)->HttpURLConnection,
                     write:(java.io.OutputStream,ApiCall)->Unit):ByteArray {
        return parent.bounded(DEADLINE).use { scope ->
            val call=scope.call
            try {
                call.check()
                val http=open(URL(endpoint))
                try{
                    call.attach(http)
                    http.instanceFollowRedirects=false
                    http.useCaches=false
                    http.requestMethod="POST"
                    http.connectTimeout=call.timeoutCap(12_000)
                    http.readTimeout=call.timeoutCap(DEADLINE.toInt())
                    http.doOutput=true
                    http.setFixedLengthStreamingMode(length)
                    http.setRequestProperty("Authorization","Bearer "+connection.apiKey)
                    http.setRequestProperty("Content-Type",contentType)
                    http.setRequestProperty("Accept","application/json")
                    http.outputStream.use{write(it,call)}
                    call.check()
                    val status=http.responseCode
                    observeStatus(status)
                    if(status!=200)throw error(status)
                    TookenImageResponse.read(http,call)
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
        val verified=try{decode(bytes,w,h)}catch(_:OutOfMemoryError){call.check();throw imageMemoryFailure()}
        if(!verified)throw IOException("Не удалось декодировать PNG")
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
