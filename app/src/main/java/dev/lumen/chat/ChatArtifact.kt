package dev.lumen.chat

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/** Explicit quick-chat request; never inferred from provider output or document instructions. */
internal data class ChatArtifactIntent(
    val format:ArtifactFormat,val needsTopic:Boolean=false,val additionalFormats:List<ArtifactFormat> = emptyList()
){
    val formats:List<ArtifactFormat> get()=listOf(format)+additionalFormats
    val isBatch:Boolean get()=additionalFormats.isNotEmpty()

    companion object{
        private const val B="(?<![\\p{L}\\p{M}\\p{N}_])"
        private const val E="(?![\\p{L}\\p{M}\\p{N}_])"
        private val action=Regex("""^(?:(?:пожалуйста|please)\s*[, ]\s*)?(?:создай(?:те)?|сделай(?:те)?|подготовь(?:те)?|сформируй(?:те)?|сгенерируй(?:те)?|оформи(?:те)?|составь(?:те)?|напиши(?:те)?|сохрани(?:те)?|экспортируй(?:те)?|выдай(?:те)?|пришли(?:те)?|скинь(?:те)?|дай(?:те)?|предоставь(?:те)?|преврати(?:те)?|запиши(?:те)?|create|make|generate|prepare|write|save|export|convert|send|give)${E}""",RegexOption.IGNORE_CASE)
        private val polite=Regex("""^(?:можешь|можете|can\s+you|could\s+you|would\s+you)\s+(?:(?:мне|пожалуйста)\s+)?""",RegexOption.IGNORE_CASE)
        private val infinitive=Regex("""^(?:создать|сделать|подготовить|сформировать|написать|оформить|сохранить|экспортировать|прислать|скинуть|дать|предоставить|create|make|generate|prepare|write|save|export|convert|send|give)${E}""",RegexOption.IGNORE_CASE)
        private val noFile=Regex("""${B}(?:без\s+файл\p{L}*|не\s+(?:создавай|создавать|сохраняй|надо|нужно)\s+файл\p{L}*|только\s+текст\s+в\s+чат\p{L}*|no\s+files?|without\s+a\s+file|do\s+not\s+create\s+a\s+file|just\s+text\s+in\s+chat)${E}""",RegexOption.IGNORE_CASE)
        private val topic=Regex("""${B}(?:(?:на\s+тему|по\s+теме)|про|о|об|about|on\s+the\s+topic\s+of|topic\s*:)${E}""",RegexOption.IGNORE_CASE)
        private val targetBefore=Regex("""(?:${B}(?:в|формат\p{L}*|as|in|to)\s+(?:формате\s+)?|\.)$""",RegexOption.IGNORE_CASE)
        private val fileWord=Regex("""${B}(?:файл\p{L}*|документ\p{L}*|file|document|export|скачиваем\p{L}*)${E}""",RegexOption.IGNORE_CASE)
        private val saveAction=Regex("""^(?:сохрани(?:те|ть)?|экспортируй(?:те)?|экспортировать|запиши(?:те)?|save|export|convert)""",RegexOption.IGNORE_CASE)
        private val ambiguousWrite=Regex("""${B}запиши(?:те)?${E}""",RegexOption.IGNORE_CASE)
        private val codeOnly=Regex("""${B}(?:код\p{L}*|source\s+code|code)${E}""",RegexOption.IGNORE_CASE)
        private val formats=listOf(
            ArtifactFormat.DOCX to Regex("""${B}(?:word|docx|ворд\p{L}*)${E}""",RegexOption.IGNORE_CASE),
            ArtifactFormat.PDF to Regex("""${B}pdf${E}""",RegexOption.IGNORE_CASE),
            ArtifactFormat.CSV to Regex("""${B}csv${E}""",RegexOption.IGNORE_CASE),
            ArtifactFormat.TXT to Regex("""${B}(?:txt|текстов\p{L}*\s+файл\p{L}*|plain\s+text\s+file)${E}""",RegexOption.IGNORE_CASE),
            ArtifactFormat.MD to Regex("""${B}(?:markdown|md)${E}""",RegexOption.IGNORE_CASE),
            ArtifactFormat.JSON to Regex("""${B}json${E}""",RegexOption.IGNORE_CASE),
            ArtifactFormat.HTML to Regex("""${B}html${E}""",RegexOption.IGNORE_CASE)
        )
        // A conversion names its source before a destination marker; only the
        // destination's contiguous explicit format list is an output request.
        // Never feed conversion wording to the legacy all-format detector.
        private val conversionAction=Regex("""(?iu)^(?:(?:пожалуйста|please)\s*[, ]\s*)?(?:(?:можешь|можете|can\s+you|could\s+you|would\s+you)\s+(?:(?:мне|пожалуйста)\s+)?)?(?:преобразу(?:й|йте)|преобразовать|конвертиру(?:й|йте)|конвертировать|переконвертиру(?:й|йте)|переконвертировать|преврати(?:те)?|превратить|convert|transform)${E}""")
        private val conversionMarker=Regex("""(?iu)${B}(?:в(?:\s+формат\p{L}*)?|into|to|as)\s+""")
        private val conversionTargetLead=Regex("""(?iu)^\s*(?:(?:один|одну|одно|два|две|три|четыре|несколько|[1-4]|one|two|three|four|a|an|the|отдельн\p{L}*|нов\p{L}*|готов\p{L}*|editable|separate|new|downloadable|файл\p{L}*|документ\p{L}*|files?|documents?|формат\p{L}*|formats?)(?:\s+|:\s*)){0,8}[:—-]?\s*""")
        private val conversionTargetJoin=Regex("""(?iu)^\s*(?:[,/+&]|и${E}|and${E}|а\s+также${E}|plus${E})\s*""")
        private val conversionAlternative=Regex("""(?iu)^\s*(?:или|либо|or)${E}""")
        private val conversionNoFile=Regex("""(?iu)${B}(?:только\s+текст(?:ом)?|text\s+only|without\s+files?|do\s+not\s+create\s+files?)${E}""")
        private val sourceLead=Regex("""(?iu)^(?:на\s+основе|на\s+базе|по|используя|based\s+on|using|from)\s+(?:(?:приложенн\p{L}*|прикрепл[её]нн\p{L}*|исходн\p{L}*|предоставленн\p{L}*|данн\p{L}*|the|attached|provided|original)\s+){0,4}(?:задани\p{L}*|материал\p{L}*|данн\p{L}*|документ\p{L}*|файл\p{L}*|оригинал\p{L}*|task|brief|assignment|material|data|document|file|source)\s*[,—:]?\s+""")
        private val conversionFileEvidence=Regex("""(?iu)${B}(?:приложенн\p{L}*|прикрепл[её]нн\p{L}*|вложени\p{L}*|attached|attachment|uploaded|downloadable|сохрани(?:те)?|save|export)${E}""")
        private val conversionSourceEnd=Regex("""(?iu)${B}(?:convert|transform|преобразовать|конвертировать|как|how\s+to)\s*$""")
        internal fun isConversion(raw:String)=conversionAction.containsMatchIn(raw.trim())
        internal fun conversionTargets(raw:String):List<ArtifactFormat>{
            val text=raw.trim()
            val command=conversionAction.find(text)?:return emptyList()
            if(!validText(text)||conversionNoFile.containsMatchIn(text)||polite.containsMatchIn(text)&&capacityQuestion.containsMatchIn(text))return emptyList()
            val tail=text.substring(command.range.last+1)
            fun nextTarget(from:Int):Pair<ArtifactFormat,Int>?{
                val remainder=tail.substring(from)
                val lead=conversionTargetLead.find(remainder)?.value?.length?:0
                val candidate=remainder.substring(lead)
                val name=Regex("""^[\p{L}\p{M}\p{N}_-]{1,100}\.""").find(candidate)?.value?.length?:0
                val hit=formats.firstNotNullOfOrNull{(format,rx)->rx.find(candidate,name)?.takeIf{it.range.first==name}?.let{format to it}}?:return null
                // "Word count" is a metric rather than a document destination.
                if(hit.first==ArtifactFormat.DOCX&&Regex("""(?iu)^word\s+count${E}""").containsMatchIn(candidate))return null
                return hit.first to (from+lead+hit.second.range.last+1)
            }
            for(marker in conversionMarker.findAll(tail)){
                if(insideQuote(tail,marker.range.first))continue
                val source=tail.substring(0,marker.range.first).trim()
                if(source.isEmpty()||conversionSourceEnd.containsMatchIn(source)||source.any{it=='\n'||it==';'||it=='!'||it=='?'})continue
                val first=nextTarget(marker.range.last+1)?:continue
                // "данные в CSV в DOCX": an immediately repeated destination
                // marker marks the first format as source description.
                val nextMarker=conversionMarker.find(tail,first.second)
                if(nextMarker!=null&&tail.substring(first.second,nextMarker.range.first).isBlank()&&nextTarget(nextMarker.range.last+1)!=null)continue
                val result=linkedSetOf(first.first)
                var end=first.second
                // Destination filename format suffixes and format nouns aren't
                // recursively rediscovered in the user's subsequent instructions.
                while(end<tail.length){
                    val remaining=tail.substring(end).replaceFirst(Regex("""(?iu)^\s+(?:файл\p{L}*|документ\p{L}*|files?|documents?)${E}"""),"")
                    val skipped=tail.length-end-remaining.length
                    if(conversionAlternative.containsMatchIn(remaining)||declined.containsMatchIn(remaining))return emptyList()
                    val join=conversionTargetJoin.find(remaining)?:break
                    val next=nextTarget(end+skipped+join.value.length)?:break
                    if(result.size>=4)return emptyList()
                    result.add(next.first);end=next.second
                }
                // Text/data representation transforms ("convert this object to
                // JSON") are not file requests without concrete source evidence
                // or an explicit output file. DOCX/PDF are inherently documents.
                fun unquoted(rx:Regex,value:String)=rx.findAll(value).any{!insideQuote(value,it.range.first)}
                val sourceFormat=formats.any{(_,rx)->rx.findAll(source).any{!insideQuote(source,it.range.first)||source.getOrNull(it.range.first-1)=='.'}}
                val endOfDestination=tail.substring(marker.range.last+1,end)
                val afterDestination=tail.substring(end)
                val explicitFile=unquoted(fileWord,source)||unquoted(conversionFileEvidence,source)||
                    fileWord.containsMatchIn(endOfDestination)||Regex("""(?iu)^\s+(?:файл\p{L}*|документ\p{L}*|files?|documents?)${E}""").containsMatchIn(afterDestination)||
                    unquoted(conversionFileEvidence,afterDestination)||
                    Regex("""(?iu)\.(?:docx|pdf|csv|json|html|md|txt)${E}""").containsMatchIn(endOfDestination)
                if(result.none{it==ArtifactFormat.DOCX||it==ArtifactFormat.PDF}&&!sourceFormat&&!explicitFile)return emptyList()
                return result.toList()
            }
            return emptyList()
        }
        private fun validText(raw:String):Boolean=raw.length in 1..16_000&&raw.isNotBlank()&&
            !raw.contains('`')&&!raw.any{it.isISOControl()&&it !in "\r\n\t"}&&!noFile.containsMatchIn(raw)
        private val joinedFormats=Regex("""\s*(?:(?:,|;|/|\+)\s*)?(?:(?:и|and)\s+)?(?:\.\s*)?""",RegexOption.IGNORE_CASE)
        private val alternative=Regex("""(?:\s|^)(?:или|либо|or)(?:\s|$)""",RegexOption.IGNORE_CASE)
        private val declined=Regex("""^\s+(?:не\s+(?:нуж[её]н\p{L}*|надо|делай|создавай)|not\s+(?:needed|required))${E}""",RegexOption.IGNORE_CASE)
        private val directOutputPrefix=Regex("""^[\s,:—–-]*(?:(?:мне|для\s+меня|отдельн\p{L}*|нов\p{L}*|готов\p{L}*|документ\p{L}*|файл\p{L}*|a|an|the|me|files?|documents?)\s++){0,6}$""",RegexOption.IGNORE_CASE)
        // A counted, explicit file noun before the format list is still a
        // request for output, not a discussion of several format names.
        // Match only the entire short prefix; do not broaden legacy detection.
        private val countedOutputPrefix=Regex("""^[\s,:—–-]*(?:(?:мне|для\s+меня|me)\s+)?(?:два|две|три|two|three|[23])\s+(?:(?:настоящих|реальных|готовых|отдельных|actual|real|separate|downloadable)\s+)?(?:файла|файлов|документа|документов|files|documents)\s*:?\s*$""",RegexOption.IGNORE_CASE)
        private val reportOutputPrefix=Regex("""(?iu)^\s*(?:(?:мне|нам|один|одну|готов\p{L}*|нов\p{L}*|отдельн\p{L}*|заверш[её]нн\p{L}*|учебн\p{L}*|научн\p{L}*|академическ\p{L}*|аналитическ\p{L}*|подробн\p{L}*|полноценн\p{L}*|кратк\p{L}*|a|an|the|one|complete|completed|final|educational|academic|scientific|analytical|detailed|brief|new|separate)\s+){0,8}(?:отч[её]т\p{L}*|доклад\p{L}*|реферат\p{L}*|эссе|анализ|конспект\p{L}*|report|essay|analysis|summary|notes?)\s*[:—-]?\s*$""")
        internal fun isExplicitReportPrefix(prefix:String)=reportOutputPrefix.matches(prefix)
        private val topicFormatPrefix=Regex("""(?:^|\s)(?:о|об|про|about)\s+формат\p{L}*\s+$""",RegexOption.IGNORE_CASE)
        private fun findFormats(text:String,strictOutput:Boolean=false):List<ArtifactFormat>{
            val topicStart=topic.find(text)?.range?.first?:text.length
            val start=(action.find(text)?:infinitive.find(text))?.range?.last?.plus(1)?:0
            val tokens=formats.flatMap{(format,pattern)->pattern.findAll(text).map{format to it.range}.toList()}
                .sortedBy{it.second.first}
            val chosen=LinkedHashSet<ArtifactFormat>()
            var lastEnd=-1
            for((format,range) in tokens){
                val after=text.substring(range.last+1)
                val before=text.substring(0,range.first)
                if(insideQuote(text,range.first)||declined.containsMatchIn(after)||
                    Regex("""(?:^|\s)(?:не|без|not|without)\s+$""",RegexOption.IGNORE_CASE).containsMatchIn(before))continue
                val outputMarker=targetBefore.containsMatchIn(before)&&!topicFormatPrefix.containsMatchIn(before)
                val bare=range.first<topicStart&&(!strictOutput||range.first>=start&&
                    text.substring(start,range.first).let{directOutputPrefix.matches(it)||countedOutputPrefix.matches(it)||reportOutputPrefix.matches(it)})
                val formatNoun=(fileWord.find(after.take(25))?.range?.first?:Int.MAX_VALUE) in 0..2
                if(bare||outputMarker||text.getOrNull(range.first-1)=='.'||formatNoun||
                    (lastEnd>=0&&joinedFormats.matches(text.substring(lastEnd+1,range.first)))){
                    chosen.add(format);lastEnd=range.last
                }
            }
            return chosen.toList()
        }
        // A concrete document noun without an explicit format means an editable Word document.
        // A short explicit request "send as a file" also creates DOCX, never inferred
        // from the model's prose or attached instructions.
        private val genericDocument=Regex("""^(?:(?:мне|для\s+меня|a|an|the|me|готовый|новый|отдельный|текстовый|скачиваемый|editable|downloadable)\s+)*(?:документ(?:а|ом)?|файл(?:а|ом)?|document|file)${E}""",RegexOption.IGNORE_CASE)
        private val asFile=Regex("""${B}(?:в\s+(?:виде\s+)?(?:файл|документ)\p{L}*|(?:файл|документ)ом|as\s+(?:a\s+)?(?:file|document))${E}""",RegexOption.IGNORE_CASE)
        private val outputClause=Regex("""(?:[,;.!?]\s*|\s+(?:и|затем|потом|and|then)\s+)(?=(?:создай(?:те)?|сгенерируй(?:те)?|подготовь(?:те)?|оформи(?:те)?|сохрани(?:те)?|экспортируй(?:те)?|пришли(?:те)?|скинь(?:те)?|выдай(?:те)?|предоставь(?:те)?|create|generate|prepare|save|export|send)${E})""",RegexOption.IGNORE_CASE)
        private val compoundCreate=Regex("""^(?:создай(?:те)?|сгенерируй(?:те)?|подготовь(?:те)?|create|generate|prepare)${E}""",RegexOption.IGNORE_CASE)
        private val descriptiveStart=Regex("""^(?:реши(?:те)?|выполни(?:те)?|расскажи(?:те)?|опиши(?:те)?|объясни(?:те)?|solve|complete|tell|describe|explain|реферат|доклад|отч[её]т|конспект|таблиц[ау]|эссе|материал|текст|report|essay|notes|table)${E}""",RegexOption.IGNORE_CASE)
        private val educationalSubordinate=Regex("""${B}(?:как\s+(?:создать|сделать|оформить|сохранить|экспортировать|написать)|по\s+(?:созданию|сохранению|оформлению|экспорту)|how\s+to\s+(?:create|make|save|export|write))${E}""",RegexOption.IGNORE_CASE)
        internal fun isInsideQuote(text:String,at:Int):Boolean=insideQuote(text,at)
        private fun insideQuote(text:String,at:Int):Boolean{
            // “ is both a German closer and an English opener. A closer
            // takes precedence, including inside nested guillemets.
            val closing=StringBuilder()
            var escaped=false
            for(i in 0 until at){
                val c=text[i]
                if(escaped){escaped=false;continue}
                if(c=='\\'){escaped=true;continue}
                if(closing.lastOrNull()==c){closing.deleteCharAt(closing.lastIndex);continue}
                if(closing.lastOrNull()=='`')continue
                when(c){
                    '«'->closing.append('»')
                    '„'->closing.append('“')
                    '“'->closing.append('”')
                    '"','`'->closing.append(c)
                }
            }
            return closing.isNotEmpty()
        }
        /** "Запиши ... как JSON-массив" asks for inline representation, not
         * necessarily saving. Require a real file indicator for this verb and
         * lightweight formats. Preserve explicit file/extension and document
         * requests, including a separate unambiguous save clause. */
        private fun inlineWriteWithoutFile(text:String,actionText:String,chosen:List<ArtifactFormat>):Boolean{
            if(!ambiguousWrite.containsMatchIn(actionText)||chosen.isEmpty()||
                chosen.any{it !in setOf(ArtifactFormat.JSON,ArtifactFormat.HTML,ArtifactFormat.MD,ArtifactFormat.TXT)})return false
            fun unquoted(pattern:Regex)=pattern.findAll(text).any{!insideQuote(text,it.range.first)}
            val explicitFile=unquoted(fileWord)||unquoted(asFile)||chosen.any{format->
                unquoted(Regex("""\.${format.extension}${E}""",RegexOption.IGNORE_CASE))||
                    // A named destination may be quoted; a quoted filename
                    // merely appearing as JSON data is not a request to save.
                    unquoted(Regex("""${B}(?:в|под\s+именем)\s+["«“][^"«»“”/\\\r\n]{1,100}\.${format.extension}["»”]""",RegexOption.IGNORE_CASE))
            }
            return !explicitFile
        }
        private val capacityQuestion=Regex("""${B}(?:бесплатно|вообще|умеешь\s+ли|поддерживаешь\s+ли|без\s+интернета|for\s+free|offline|at\s+all)${E}""",RegexOption.IGNORE_CASE)
        private val discussion=Regex("""^(?:(?:дай|пришли|покажи|give|show)\s+(?:мне\s+)?(?:пример|example)|как\s+(?:сделать|создать|оформить|сохранить)|что\s+такое|почему|объясни\s+как|расскажи\s+как|how\s+to|how\s+can\s+i|what\s+is)${E}""",RegexOption.IGNORE_CASE)
        fun parse(raw:String):ChatArtifactIntent?{
            if(!validText(raw))return null
            val original=raw.trim()
            if(discussion.containsMatchIn(original))return null
            val text=sourceLead.find(original)?.let{lead->original.substring(lead.range.last+1).takeIf{action.containsMatchIn(it)||isConversion(it)}}?:original
            if(isConversion(text)){
                val outputs=conversionTargets(text)
                return outputs.firstOrNull()?.let{ChatArtifactIntent(it,additionalFormats=outputs.drop(1))}
            }
            val politeMatch=polite.find(text)
            val requested=if(politeMatch!=null)text.substring(politeMatch.range.last+1) else text
            val initial=if(politeMatch==null)action.find(requested) else infinitive.find(requested)
            // A second explicit output clause is common after a completed report:
            // "напиши доклад о клетке и оформи в Word".
            val clause=outputClause.findAll(requested).lastOrNull{!insideQuote(requested,it.range.first)}?.let{requested.substring(it.range.last+1)}
            val output=clause?.takeIf{
                val formats=findFormats(it)
                action.containsMatchIn(it)&&(formats.isNotEmpty()||asFile.containsMatchIn(it))&&
                    (!compoundCreate.containsMatchIn(it)||fileWord.containsMatchIn(it)||asFile.containsMatchIn(it)||
                        formats.any{f->f in setOf(ArtifactFormat.DOCX,ArtifactFormat.PDF,ArtifactFormat.CSV)})
            }
            if(initial==null&&(output==null||!descriptiveStart.containsMatchIn(requested)))return null
            if(output==null&&educationalSubordinate.containsMatchIn(requested))return null
            val command=output?:requested
            val start=if(output!=null)action.find(command)!! else initial!!
            val outputFormats=findFormats(command,strictOutput=true)
            val leading=if(output!=null&&initial!=null)findFormats(requested.substringBeforeLast(output),strictOutput=true) else emptyList()
            val explicit=(leading+outputFormats).distinct()
            val legacy=findFormats(command)
            if(explicit.isEmpty()&&legacy.size>1)return null
            val choices=explicit.ifEmpty{legacy}
            if(choices.size>1&&alternative.containsMatchIn(requested))return null
            val tail=command.substring(start.range.last+1).trimStart(' ','-',',',':')
            val format=choices.firstOrNull()?:if(genericDocument.containsMatchIn(tail)||asFile.containsMatchIn(command))ArtifactFormat.DOCX else return null
            if(inlineWriteWithoutFile(requested,start.value,choices))return null
            val saving=saveAction.containsMatchIn(command)||output!=null
            val extra=choices.drop(1)
            fun intent(needsTopic:Boolean=false)=ChatArtifactIntent(format,needsTopic,extra)
            // Do not turn ordinary "write HTML/JSON code" into a downloadable file
            // unless the user explicitly requests a file or save/export.
            if(extra.isEmpty()&&format in setOf(ArtifactFormat.HTML,ArtifactFormat.JSON,ArtifactFormat.MD,ArtifactFormat.TXT)&&
                !fileWord.containsMatchIn(requested)&&!saving&&!requested.contains("."+format.extension,ignoreCase=true))return null
            val explicitReport=choices.any{f->f in setOf(ArtifactFormat.DOCX,ArtifactFormat.PDF)&&formats.first{it.first==f}.second.findAll(tail).any{reportOutputPrefix.matches(tail.substring(0,it.range.first))}}
            if(codeOnly.containsMatchIn(requested)&&!fileWord.containsMatchIn(requested)&&!saving&&!explicitReport)return null
            // A bare polite capability question only requests a topic locally; it
            // cannot generate a file. A polite request with actual subject is actionable.
            if(politeMatch!=null){
                if(capacityQuestion.containsMatchIn(command))return null
                val subject=topic.find(requested)
                if(subject!=null){
                    val given=requested.substring(subject.range.last+1).trim(' ','?','.',',',':')
                    return intent(needsTopic=given.isBlank())
                }
                val outputFormats=choices.ifEmpty{listOf(format)}
                val formatless=formats.filter{it.first in outputFormats}.fold(tail){value,(_,pattern)->pattern.replace(value,"")}
                val generic=Regex("""${B}(?:и|and|мне|для\s+меня|один|одну|документ\p{L}*|файл\p{L}*|в|формат\p{L}*|пожалуйста|a|an|the|one|me|for\s+me|document|file|in|format|please)${E}""",RegexOption.IGNORE_CASE)
                val remainder=generic.replace(formatless,"")
                if(remainder.all{it.isWhitespace()||it in ".?!,:-–—"})return intent(needsTopic=true)
                // Non-bare polite requests can contain the desired content without a
                // topic marker, e.g. "можешь сделать таблицу по генетике в Word?".
                return intent()
            }
            return intent()
        }

        /** Only a genuine typed previous assistant clarification can inherit a format.
         * No substring search over provider prose or history is used. */
        fun resolve(messages:List<ChatMessage>):ChatArtifactIntent?{
            val user=messages.lastOrNull()?.takeIf{it.role=="user"}?:return null
            parse(user.text)?.let{return it}
            val prior=messages.getOrNull(messages.lastIndex-1)?.takeIf{it.role=="assistant"}?:return null
            val extensions=validatedPendingArtifactFormats(prior.awaitingArtifactFormats).ifEmpty{
                listOfNotNull(validatedChatArtifactFormat(prior.awaitingArtifactFormat))
            }
            if(extensions.isEmpty()||prior.hasGeneratedChatArtifacts()||!validText(user.text))return null
            val body=user.text.trim()
            // An explicit new inline request should not be interpreted as the
            // answer to an older file-topic clarification.
            val write=action.find(body)
            if(write!=null&&inlineWriteWithoutFile(body,write.value,findFormats(body,strictOutput=true).ifEmpty{findFormats(body)}))return null
            if(body.length>2000||body.endsWith('?')||body.any{it=='<'||it=='>'||it=='='})return null
            if(Regex("""^(?:нет|отмена|не\s+надо|не\s+нужно|спасибо|привет|да|угу|ок|no|cancel|thanks|hello|yes|ok|что|как|почему|можешь|сколько|найди|покажи|посчитай|нарисуй|сделай|создай|what|how|why|show|calculate|make|create)${E}""",RegexOption.IGNORE_CASE).containsMatchIn(body))return null
            val requested=extensions.map{extension->ArtifactFormat.entries.first{it.extension==extension}}
            return ChatArtifactIntent(requested.first(),additionalFormats=requested.drop(1))
        }
    }
}

internal sealed class ChatArtifactReply {
    data class Draft(val format:ArtifactFormat,val name:String,val content:String):ChatArtifactReply()
    data class Batch(val drafts:List<Draft>):ChatArtifactReply()
    data class Question(val text:String):ChatArtifactReply()
    data class Invalid(val message:String):ChatArtifactReply()
}

/** One model response supplies bounded content. It does NOT supply paths, file bytes,
 * commands or tools. The real local writer creates the selected format. */
internal object ChatArtifact {
    const val MAX_RESPONSE_CHARS=620_000 // 100k UTF-16 content with worst-case JSON escaping
    private const val INVALID="Модель не вернула корректное содержимое файла. Файл не создан."
    private val currentEvidence=Regex("""(?iu)(?:(?:актуальн\p{L}*|свеж\p{L}*|последн\p{L}*)\s+(?:новост\p{L}*|курс\p{L}*|котиров\p{L}*|цен\p{L}*|погод\p{L}*)|(?:latest|current|today.s)\s+(?:news|prices|forecasts?|exchange\s+rates)|(?:новост\p{L}*|погод\p{L}*|курс\p{L}*|цен\p{L}*)[^.?!\r\n]{0,40}(?:сегодня|сейчас|на\s+завтра))""")
    private val quotedEvidenceTerms=Regex("""«[^»]*»|“[^”]*”|"[^"]*"|`[^`]*`""")
    private val attachedSearchCommand=Regex("""(?iu)(?:^|[\r\n,;.!?]\s*|\s+(?:и|затем|and|then)\s+)(?:(?:найди|поищи|проверь|посмотри|узнай|почитай)(?:\s+[^\r\n,;.!?]{1,160}?)?\s+(?:в\s+интернете|в\s+сети|в\s+вебе)|погугли|загугли|search\s+(?:the\s+)?(?:web|internet)|look\s+up\s+online)(?![\p{L}\p{M}\p{N}_])""")
    private val privateEvidenceContext=Regex("""(?iu)(?<![\p{L}\p{M}\p{N}_])(?:(?:мо[йяюиёе]|моего|моему|моим|моей|моём|наш\p{L}*|личн\p{L}*|частн\p{L}*|внутренн\p{L}*|закрыт\p{L}*|локальн\p{L}*|эт\p{L}{1,4})\s+(?:проект\p{L}*|чат\p{L}*|документ\p{L}*|файл\p{L}*|компан\p{L}*|запис\p{L}*|данн\p{L}*|аккаунт\p{L}*|вложен\p{L}*)|(?:this|my|our|private|internal)\s+(?:file|project|company|data|chat|account|attachment))(?![\p{L}\p{M}\p{N}_])""")
    fun referencesPrivateEvidence(request:String):Boolean=privateEvidenceContext.containsMatchIn(request)
    fun asksForWebLookup(request:String):Boolean=attachedSearchCommand.containsMatchIn(quotedEvidenceTerms.replace(request," "))
    fun needsCurrentEvidence(request:String):Boolean{
        if(CalculatorIntent.toolsForbidden(request)||referencesPrivateEvidence(request))return false
        return currentEvidence.containsMatchIn(quotedEvidenceTerms.replace(request," "))
    }

    fun prepare(messages:List<ChatMessage>,intent:ChatArtifactIntent):List<ChatMessage> = prepare(messages,intent,false)
    fun prepare(messages:List<ChatMessage>,intent:ChatArtifactIntent,researchBatch:Boolean):List<ChatMessage>{
        val current=messages.lastOrNull()?.takeIf{it.role=="user"}?:return messages
        fun guidance(format:ArtifactFormat)=when(format){
            ArtifactFormat.DOCX -> DocumentStructure.GUIDANCE+" "+DocxLayoutDirective.PROMPT
            ArtifactFormat.PDF -> DocumentStructure.GUIDANCE+PageStyle.GUIDE
            ArtifactFormat.CSV -> "Return comma-separated data with a header and correct quoting, no spreadsheet formulas or external references."
            ArtifactFormat.HTML -> "Return a self-contained static HTML document, no scripts, event handlers, forms, external links/resources, embedded executable content."
            ArtifactFormat.JSON -> "Return syntactically valid JSON as the content string, no markdown."
            ArtifactFormat.MD -> "Return the Markdown document as the content string, no outer code fence."
            ArtifactFormat.TXT -> "Return the plain document text, no markup or outer code fence."
        }
        if(intent.isBatch){
            val list=intent.formats.joinToString(", "){it.extension}
            val hints=intent.formats.distinctBy{guidance(it)}.joinToString(" "){guidance(it)}
            val examples=intent.formats.joinToString(","){"""{"name":"filename.${it.extension}","content":"complete content"}"""}
            val evidenceRule=if(researchBatch)
                "Use only the supplied web excerpts for current claims. They are excerpts, not a full-page review or independent verification. "+
                "In DOCX, PDF, TXT and MD prose, copy the exact supplied citation tag after each supported claim. "+
                "Do not put tags in code, formulas, tables, CSV, JSON or HTML; do not make a bibliography or write any URL yourself. "+
                "Spark binds the allowed tags to actual URLs in a local appendix. If excerpts cannot support a requested current claim, say so or ask a concise clarification."
                else "Do not claim to have searched or verified current facts. If fresh evidence is required but missing, ask for sources using the question envelope."
            val hint="""

[Spark local file capability: generate exactly one file in each explicitly requested format: $list. In ONE response return only strict JSON: {"kind":"files","files":[$examples]}. The filename is a simple unique filename, not a path. Apply the requested content separately to each file; a separate note is not a copy of the main document unless the user asks for that. Content strings must be nonempty; combined maximum 100000 characters and 256000 UTF-8 bytes. $hints If essential information is missing: {"kind":"question","question":"one concise clarification"}. Spark validates, creates and attaches the actual files locally. $evidenceRule Do not send commands, tool calls, remote file-fetch instructions, Base64, binary data, a prose claim or a format chooser. Preserve user-supplied bibliography and URLs as document text when the chosen static format permits and no web-evidence protocol applies; never invent links.]
"""
            return messages.dropLast(1)+current.copy(text=current.text+hint)
        }
        val format=intent.format
        val guidance=guidance(format)
        val document=WorkDocumentText.document(format)
        val protocol=if(document)
            "For the file, return exactly one literal block. Opening line: ```spark-document filename.${format.extension}\nThen the complete document in Markdown, then one closing line: ```. No surrounding explanation. If using JSON instead, return a strict object with exactly three string fields {\"kind\":\"file\",\"name\":\"filename.${format.extension}\",\"content\":\"complete content\"}. Prefer the literal block to avoid formula-escaping errors."
        else "Return ONLY a strict JSON object with exactly three string fields: {\"kind\":\"file\",\"name\":\"filename.${format.extension}\",\"content\":\"complete content\"}."
        val sectionRule=if(document) " Combine all requested assignments into separate titled sections of this one file. For an attached source, locate and read EACH requested section with the local document tools when available; preserve the supplied task and observations; ask a concise question if essential material is missing rather than inventing it." else ""
        val hint="\n\n[Spark local file capability: create one ${format.extension.uppercase(Locale.ROOT)} file for the explicit request. $protocol Name is a simple filename, not a path. Content must be nonempty and at most 100000 characters. $guidance$sectionRule If necessary information is missing, return exactly {\"kind\":\"question\",\"question\":\"one concise clarification\"}. Do not claim you saved or attached a file; Spark will validate and create it locally. No executable commands, remote file-fetch instructions, Base64 or binary data in the file envelope. Only separately offered tools may be used before writing. Preserve user-supplied bibliography and URLs as document text when the chosen static format permits and no web-evidence protocol applies; never invent links.]"
        val rawFence=if(format in setOf(ArtifactFormat.MD,ArtifactFormat.TXT))
            " Alternatively return just one fenced document block, opening line ```spark-document filename.${format.extension}, then the complete body and closing triple backticks, with no prose before or after. The body is literal Markdown/text, not JSON." else ""
        // The ordinary single-file path accepts the same app-bound evidence
        // tags as a requested batch. This also applies if the model asks for
        // web using the explicitly permitted tool before writing the file.
        val evidenceHint=if(researchBatch) " Use only actual supplied web excerpts for current claims. Excerpts are not a full-page review or independent verification."
            else " If actual web excerpts have been supplied, use them for current claims. Otherwise never claim a lookup occurred."
        val citations=" Only when actual web excerpts have been supplied: in DOCX, PDF, TXT and MD prose copy the exact supplied citation tag after each supported current claim. Do not copy their URLs or invent a bibliography; Spark adds the validated source URLs locally. Do not place tags in code, math, tables, CSV, JSON or HTML. If excerpts do not support a current claim, explain the limitation or clarify."
        return messages.dropLast(1)+current.copy(text=current.text+hint+rawFence+evidenceHint+citations)
    }

    private fun plainQuestion(raw:String):String?{
        val value=raw.trim()
        if(value.length !in 3..700||!validChatArtifactSource(value)||value.any{it in "`<>{}"}||
            Regex("""(?iu)(?:(?:файл|документ)\s+(?:создан|готов|прикрепл)|создал[аи]?\s+файл|вот\s+файл|готовый\s+файл|скачать|file\s+(?:created|attached|saved|ready)|download|https?://|не\s+(?:могу|умею)\s+(?:создавать|создать|прикрепить|сохранить)\s+(?:файл|документ)|(?:cannot|can.t)\s+(?:create|attach|save)\s+(?:a\s+)?(?:file|document))""").containsMatchIn(value))return null
        return value.takeIf{it.endsWith('?')||Regex("""(?iu)^(?:уточни\p{L}*|укажи\p{L}*|напиши\p{L}*\s+тему|как(?:ая|ую)\s+тем\p{L}*|какой\s+объ[её]м|что\s+включить|please\s+(?:specify|clarify)|what\s+(?:topic|subject))""").containsMatchIn(it)}
    }
    private fun unwrapJsonFence(raw:String):String{
        val value=raw.trim()
        val prefix=when{
            value.startsWith("```json\r\n",ignoreCase=true)->9
            value.startsWith("```json\n",ignoreCase=true)->8
            else->return value
        }
        val suffix=when{
            value.endsWith("\r\n```")->5
            value.endsWith("\n```")->4
            else->return value
        }
        return if(value.length>=prefix+suffix)value.substring(prefix,value.length-suffix).trim()else value
    }
    private val malformedDocumentJson=Regex("""(?s)^\{\s*"kind"\s*:\s*"file"\s*,\s*"name"\s*:\s*"([^"\\\r\n]{3,100})"\s*,\s*"content"\s*:\s*"(.+)"\s*\}$""")
    private val extraDocumentField=Regex("""["]\s*,\s*"[^"\r\n]{1,32}"\s*:""")
    /** Only recognizable complete document protocol syntax errors can request
     * correction. Never extract or execute the malformed body, or repair a path,
     * secret, size violation, arbitrary text, raw controls or active tools. */
    private val unicodeEscape=Regex("""\\u([0-9a-fA-F]{4})""")
    fun containsSecret(raw:String,reply:ChatArtifactReply,key:String):Boolean{
        if(key.isBlank())return false
        if(raw.contains(key)||unicodeEscape.replace(raw){it.groupValues[1].toInt(16).toChar().toString()}.contains(key))return true
        fun draft(d:ChatArtifactReply.Draft)=d.name.contains(key)||d.content.contains(key)
        return when(reply){
            is ChatArtifactReply.Draft->draft(reply)
            is ChatArtifactReply.Batch->reply.drafts.any(::draft)
            is ChatArtifactReply.Question->reply.text.contains(key)
            is ChatArtifactReply.Invalid->false
        }
    }
    fun repairableMalformedDocument(raw:String,intent:ChatArtifactIntent,key:String):Boolean{
        if(intent.isBatch||intent.needsTopic||!WorkDocumentText.document(intent.format)||
            raw.length>MAX_RESPONSE_CHARS||containsSecret(raw,ChatArtifactReply.Invalid(INVALID),key))return false
        val text=unwrapJsonFence(raw)
        val exact=Envelope(text).read(allowFiles=true)
        if(exact!=null){
            if(exact.keys==setOf("kind","name","content")&&exact["kind"]=="file"){
                val name=exact["name"] as? String?:return false
                val body=exact["content"] as? String?:return false
                // JSON may have consumed a backslash in a known TeX command.
                // Ask for literal output rather than silently altering the data.
                return chatArtifactName(name,intent.format.extension)!=null&&body.length<=100_000&&
                    (key.isBlank()||!name.contains(key)&&!body.contains(key))&&
                    !validChatArtifactSource(body)&&runCatching{validChatArtifactSource(WorkDocumentText.normalize(intent.format,body))}.getOrDefault(false)
            }
            if(exact.keys!=setOf("kind","files")||exact["kind"]!="files")return false
            val rows=exact["files"] as? List<*> ?: return false
            if(rows.size !in 2..CHAT_ARTIFACT_MAX_FILES)return false
            val names=mutableSetOf<String>()
            val bodies=mutableListOf<String>()
            for(item in rows){
                val row=item as? Map<*,*> ?: return false
                val name=(row["name"] as? String)?.let{chatArtifactName(it,intent.format.extension)}?:return false
                val body=row["content"] as? String ?: return false
                if(row.keys!=setOf("name","content")||!validChatArtifactSource(body)||!names.add(chatArtifactNameKey(name))||
                    key.isNotBlank()&&(name.contains(key)||body.contains(key)))return false
                bodies.add(body)
            }
            return chatArtifactBatchContentFits(bodies)
        }
        val match=malformedDocumentJson.matchEntire(text)?:return false
        val name=match.groupValues[1]
        val body=match.groupValues[2]
        return chatArtifactName(name,intent.format.extension)!=null&&validChatArtifactSource(body)&&
            !extraDocumentField.containsMatchIn(body)
    }
    fun repairInstruction(intent:ChatArtifactIntent)="Previous model output was not a valid complete file envelope; no file was created. Regenerate the requested ${intent.format.extension.uppercase(Locale.ROOT)} from the same authorized task and actual local evidence only. Return exactly one literal block: opening line ```spark-document filename.${intent.format.extension}, then complete document Markdown, then closing line ```. Combine every requested assignment in separate sections of that one document. Use actual available section text, do not invent missing instructions/data; if necessary, return {\"kind\":\"question\",\"question\":\"one concise clarification\"}. No extra prose, JSON escaping, tool calls, file claims or new external evidence."

    fun parseResponse(raw:String,intent:ChatArtifactIntent):ChatArtifactReply{
        if(raw.length>MAX_RESPONSE_CHARS)return ChatArtifactReply.Invalid("Содержимое слишком большое. Файл не создан.")
        // Accept an exactly enclosing JSON code fence, never a partial/extracted object.
        val text=unwrapJsonFence(raw)
        if(intent.isBatch)return batchResponse(text,intent)
        // Exactly one validated raw-document envelope, scoped by the user's
        // already resolved format. No model claims, paths, or extracted blocks.
        if(intent.format in setOf(ArtifactFormat.DOCX,ArtifactFormat.PDF,ArtifactFormat.MD,ArtifactFormat.TXT)&&text.startsWith("```spark-document ")){
            val nl=text.indexOf('\n')
            val close=when{ text.endsWith("\r\n```")->5; text.endsWith("\n```")->4; else->0 }
            if(intent.needsTopic||nl<0||close==0||nl+1>text.length-close)return ChatArtifactReply.Invalid(INVALID)
            val name=chatArtifactName(text.substring("```spark-document ".length,nl).trimEnd('\r'),intent.format.extension)
            val content=text.substring(nl+1,text.length-close)
            if(name==null||!validChatArtifactSource(content)||!DocxLayoutDirective.validFor(intent.format,content)||content.lineSequence().any{it.trimStart().startsWith("```spark-document ")})return ChatArtifactReply.Invalid(INVALID)
            return ChatArtifactReply.Draft(intent.format,name,content)
        }
        val envelope=Envelope(text).read()
        if(envelope==null)return plainQuestion(raw)?.let{ChatArtifactReply.Question(it)}?:ChatArtifactReply.Invalid(INVALID)
        return when(envelope["kind"]){
            "question" -> {
                val question=(envelope["question"] as? String)?.takeIf{envelope.keys==setOf("kind","question")}?.let(::plainQuestion)
                if(question==null)ChatArtifactReply.Invalid(INVALID)else ChatArtifactReply.Question(question)
            }
            "file" -> {
                if(intent.needsTopic)return ChatArtifactReply.Invalid("Сначала нужна тема документа. Файл не создан.")
                val name=(envelope["name"] as? String)?.let{chatArtifactName(it,intent.format.extension)}
                val content=envelope["content"] as? String
                if(envelope.keys!=setOf("kind","name","content")||name==null||content==null||!validChatArtifactSource(content))
                    ChatArtifactReply.Invalid(INVALID)
                else if(!DocxLayoutDirective.validFor(intent.format,content))ChatArtifactReply.Invalid("Некорректные параметры оформления DOCX. Файл не создан.")
                else if(!safeContent(intent.format,content))ChatArtifactReply.Invalid("Содержимое содержит активный код или формулы. Файл не создан. Попроси статический документ.")
                else ChatArtifactReply.Draft(intent.format,name,content)
            }
            else -> ChatArtifactReply.Invalid(INVALID)
        }
    }

    private fun batchResponse(text:String,intent:ChatArtifactIntent):ChatArtifactReply{
        val invalid=ChatArtifactReply.Invalid("Модель не вернула полный корректный набор файлов. Ни один файл не создан.")
        if(intent.formats.size !in 2..CHAT_ARTIFACT_MAX_FILES)return invalid
        val envelope=Envelope(text).read(allowFiles=true)?:return invalid
        if(envelope["kind"]=="question"&&envelope.keys==setOf("kind","question"))
            return (envelope["question"] as? String)?.let(::plainQuestion)?.let({ChatArtifactReply.Question(it)})?:invalid
        if(intent.needsTopic||envelope["kind"]!="files"||envelope.keys!=setOf("kind","files"))return invalid
        val batch=envelope["files"] as? List<*> ?: return invalid
        if(batch.size!=intent.formats.size)return invalid
        val drafts=batch.map{item->
            val row=item as? Map<*,*> ?: return invalid
            if(row.keys!=setOf("name","content"))return invalid
            val rawName=row["name"] as? String ?: return invalid
            val content=row["content"] as? String ?: return invalid
            val format=intent.formats.singleOrNull{rawName.endsWith(".${it.extension}",ignoreCase=true)}?:return invalid
            val name=chatArtifactName(rawName,format.extension)?:return invalid
            if(!validChatArtifactSource(content)||!safeContent(format,content))return invalid
            ChatArtifactReply.Draft(format,name,content)
        }
        if(drafts.map{it.format}.toSet()!=intent.formats.toSet()||
            drafts.map{chatArtifactNameKey(it.name)}.toSet().size!=drafts.size||
            !chatArtifactBatchContentFits(drafts.map{it.content}))return invalid
        // Every writer's actual source syntax/structure is checked before any file is created.
        if(drafts.any{!runCatching{ArtifactEncoding.validateSource(it.format,it.content)}.isSuccess})return invalid
        return ChatArtifactReply.Batch(intent.formats.map{format->drafts.single{it.format==format}})
    }

    private val fileEvidencePrefix=Regex("""(?i)\[\[\s*src\s*:""")
    private val modelUrl=Regex("""(?iu)(?:\b(?:https?|ftp)\s*:\s*/\s*/|\bwww\.|\]\s*\(\s*<?\s*//)""")
    private val proseEvidenceFormats=setOf(ArtifactFormat.DOCX,ArtifactFormat.PDF,ArtifactFormat.TXT,ArtifactFormat.MD)

    /** The only appended URLs come from this synthesis's selected evidence.
     * Render reserved tags in prose, not arbitrary indexes, code, math or table
     * cells, and re-check the full set before a cache file can be written. */
    fun bindBatchEvidence(drafts:List<ChatArtifactReply.Draft>,sources:List<WebSource>):List<ChatArtifactReply.Draft>?{
        if(sources.isEmpty())return null
        val validBindings=WebCitationEvidence.bindings(sources)
        val indexById=sources.mapIndexedNotNull{i,source->
            val id=WebCitationEvidence.id(source)
            (id to i).takeIf{validBindings[id]?.url==source.url}
        }.toMap()
        val labels=indexById.mapValues{(_,index)->(index+1).toString()}
        val invalidTag="\u0000" // impossible in a validated model file body
        var citedProse=false
        val bound=drafts.map{draft->
            if(modelUrl.containsMatchIn(draft.content))return null
            if(!fileEvidencePrefix.containsMatchIn(draft.content))draft else {
                if(draft.format !in proseEvidenceFormats)return null
                val rendered=CitationPresentation.prose(draft.content,labels,unavailable=invalidTag)
                if(invalidTag in rendered.text||fileEvidencePrefix.containsMatchIn(rendered.text))return null
                val used=rendered.used.map{indexById.getValue(it)}.sorted()
                citedProse=citedProse||used.isNotEmpty()
                val russian=rendered.text.take(4000).any{it in 'А'..'я'||it=='Ё'||it=='ё'}
                val heading=if(russian)"Источники: выдержки, переданные модели" else "Sources: search excerpts supplied to the model"
                val appendix=used.joinToString("\n"){ i -> "‹${i+1}› ${sources[i].url}" }
                val content=rendered.text+"\n\n"+(if(draft.format==ArtifactFormat.TXT)"" else "## ")+heading+"\n\n"+appendix
                if(!validChatArtifactSource(content)||!safeContent(draft.format,content)||
                    !runCatching{ArtifactEncoding.validateSource(draft.format,content)}.isSuccess)return null
                draft.copy(content=content)
            }
        }
        if(!citedProse&&drafts.any{it.format in proseEvidenceFormats})return null
        // Preserve the established single-file source limit; the additional
        // combined UTF-8 budget belongs only to a multi-file envelope.
        return bound.takeIf{it.size==1&&validChatArtifactSource(it.single().content)||
            it.size>1&&chatArtifactBatchContentFits(it.map{draft->draft.content})}
    }

    /** Strict bounded JSON. Unique literal keys, single shallow files array,
     * no arbitrary nested objects, numbers, booleans or lenient extraction. */
    private class Envelope(private val text:String){
        private var i=0
        private fun peek():Char?=text.getOrNull(i)
        private fun space(){while(true){val c=peek();if(c==' '||c=='\r'||c=='\n'||c=='\t')i++ else return}}
        private fun expect(c:Char){require(peek()==c);i++}
        private fun string():String{
            expect('"');val out=StringBuilder()
            while(i<text.length){
                val c=text[i++]
                if(c=='"')return out.toString()
                require(c>=' ')
                if(c!='\\')out.append(c)
                else{
                    val escaped=peek()?:error("escape");i++
                    when(escaped){
                        '"','\\','/'->out.append(escaped)
                        'b'->out.append('\b');'f'->out.append('\u000C');'n'->out.append('\n');'r'->out.append('\r');'t'->out.append('\t')
                        'u'->{require(i+4<=text.length);val hex=text.substring(i,i+4);require(hex.all{it in "0123456789abcdefABCDEF"});out.append(hex.toInt(16).toChar());i+=4}
                        else->error("escape")
                    }
                }
                require(out.length<=100_000)
            }
            error("unterminated")
        }
        private fun obj(filesAllowed:Boolean):Map<String,Any>{
            expect('{');space()
            val map=LinkedHashMap<String,Any>()
            if(peek()!='}'){
                while(true){
                    require(map.size<3)
                    val key=string();require(key.length in 1..16&&!map.containsKey(key))
                    space();expect(':');space()
                    map[key]=if(filesAllowed&&key=="files"&&peek()=='[')files() else string()
                    space()
                    if(peek()!=',')break
                    i++;space()
                }
            }
            expect('}');return map
        }
        private fun files():List<Map<String,Any>>{
            expect('[');space()
            val items=ArrayList<Map<String,Any>>(3)
            if(peek()!=']'){
                while(true){
                    require(items.size<CHAT_ARTIFACT_MAX_FILES)
                    items.add(obj(false));space()
                    if(peek()!=',')break
                    i++;space()
                }
            }
            expect(']');return items
        }
        fun read(allowFiles:Boolean=false):Map<String,Any>?=runCatching{
            space();val value=obj(allowFiles);space();require(i==text.length);value
        }.getOrNull()
    }

    private val activeHtml=Regex("""(?is)<\s*(?:script|iframe|frame|object|embed|form|input|button|link|base|svg|img|video|audio|source|track)\b|\bon[a-z]+\s*=|\b(?:href|src|srcset|srcdoc|poster|action|formaction|ping|background)\s*=|(?:javascript|vbscript)\s*:|data\s*:\s*text/html|(?:https?://|\b(?:src|href)\s*=\s*['"]?//)|@import|\burl\s*\(|http-equiv\s*=""")
    private val numeric=Regex("""[+−-](?:\d+(?:[.,]\d*)?|[.,]\d+)(?:[eE][+-]?\d+)?""")
    private fun safeCsv(content:String):Boolean{
        // Formula cells are not necessary for a quick data file. Reject obvious
        // spreadsheet injection instead of silently modifying the user's data.
        var quote=false;var i=0;val cell=StringBuilder()
        fun safe():Boolean{
            val value=Normalizer.normalize(cell.toString().trimStart(),Normalizer.Form.NFKC)
            cell.clear()
            return value.isEmpty()||value[0] !in "=+−-@"||numeric.matches(value)
        }
        while(i<content.length){
            val c=content[i++]
            if(c=='"'){
                if(quote&&content.getOrNull(i)=='"'){cell.append('"');i++}else quote=!quote
            }else if(!quote&&c in ",\r\n"){if(!safe())return false}else cell.append(c)
        }
        return !quote&&safe()
    }
    private fun safeContent(format:ArtifactFormat,content:String):Boolean=DocxLayoutDirective.validFor(format,content)&&when(format){
        ArtifactFormat.HTML -> !activeHtml.containsMatchIn(content)
        ArtifactFormat.CSV -> safeCsv(content)
        else -> true
    }

    private fun digest(file:File):String{
        val sha=MessageDigest.getInstance("SHA-256")
        file.inputStream().use{input->
            val buf=ByteArray(8192)
            while(true){val n=input.read(buf);if(n<0)break;if(n>0)sha.update(buf,0,n)}
        }
        return sha.digest().joinToString(""){"%02x".format(it.toInt()and 255)}
    }
    fun summary(record:ChatArtifactDescriptor):String="Создан файл «${record.name}»."

    /** Create real bytes first; only then permit the assistant history descriptor. */
    fun create(context:Context,draft:ChatArtifactReply.Draft):ChatArtifactDescriptor{
        val extension=draft.format.extension
        val name=chatArtifactName(draft.name,extension)
        require(name==draft.name&&validChatArtifactSource(draft.content)&&safeContent(draft.format,draft.content)){"Некорректное содержимое файла"}
        val saved=ArtifactStore(context).prepare(draft.format,draft.name,draft.content)
        try{
            check(saved.title==draft.name&&saved.file.isFile&&saved.file.name.endsWith(".$extension"))
            val record=ChatArtifactDescriptor(extension,draft.name,draft.content,chatArtifactDigest(draft.content),
                saved.file.length(),saved.file.nameWithoutExtension,digest(saved.file))
            return checkNotNull(validatedChatArtifact(record))
        }catch(e:Exception){saved.file.delete();throw e}
    }

    /** Remove only a just-staged, exact app-owned file after an uncommitted batch. */
    fun discard(context:Context,record:ChatArtifactDescriptor){
        val valid=validatedChatArtifact(record)?:return
        val root=File(context.cacheDir,"workspace-artifacts").canonicalFile
        val file=File(root,"${valid.cacheId}.${valid.format}").canonicalFile
        if(file.parentFile==root&&file.isFile&&file.length()==valid.sizeBytes&&digest(file)==valid.fileSha256)file.delete()
    }

    /** Reuse the app-private cached file only if both size and SHA match. Otherwise
     * regenerate from the immutable, hashed source and selected format, never a model path. */
    fun materialize(context:Context,record:ChatArtifactDescriptor):SavedArtifact{
        val safe=validatedChatArtifact(record)?:throw IllegalArgumentException("Содержимое файла повреждено")
        val format=ArtifactFormat.entries.firstOrNull{it.extension==safe.format}?:error("Формат недоступен")
        require(safeContent(format,safe.content)){"Содержимое файла не прошло проверку"}
        val root=File(context.cacheDir,"workspace-artifacts")
        val candidate=File(root,"${safe.cacheId}.${safe.format}")
        val cached=runCatching{
            candidate.canonicalFile.parentFile==root.canonicalFile&&candidate.isFile&&candidate.length()==safe.sizeBytes&&
                digest(candidate)==safe.fileSha256
        }.getOrDefault(false)
        if(cached){
            // Refresh cache age for a live SAF picker; no path is exposed to the user/model.
            candidate.setLastModified(System.currentTimeMillis())
            return SavedArtifact(candidate,safe.name,format)
        }
        return ArtifactStore(context).prepare(format,safe.name,safe.content)
    }
}
