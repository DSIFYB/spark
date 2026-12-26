package dev.lumen.chat

/** Material explicitly shown as a removable attachment before a new Work request.
 * Completed source task remains immutable. Material does not include original documents, artifact bytes,
 * helper memo, provider key, technical events or other chats may be inherited. */
internal object WorkFollowupContext {
    const val MAX_CHARS=16_000
    const val DISPLAY_NAME="Предыдущий ответ Work.txt"
    /** Identical source for the on-screen response and selectable follow-up.
     * Legacy document jobs never presented their raw compose step as a reply. */
    fun visibleAnswer(task:WorkTask):String{
        if(!task.autoOutputs)return ""
        return task.steps.lastOrNull{
            it.status==WorkStepStatus.COMPLETED&&it.tool in setOf(WorkTool.COMPOSE,WorkTool.REVIEW)
        }?.output.orEmpty()
    }
    fun material(task:WorkTask):WorkInput?{
        if(task.status!=WorkStatus.COMPLETE)return null
        val answer=visibleAnswer(task)
        if(answer.isBlank())return null
        var snapshot=answer.take(MAX_CHARS)
        if(snapshot.lastOrNull()?.isHighSurrogate()==true)snapshot=snapshot.dropLast(1)
        if(snapshot.isBlank())return null
        return WorkInput(newLocalId(),DISPLAY_NAME,"text/plain",snapshot,answer.length>snapshot.length)
    }

    /** A separate explicit user-source selection, not implicit conversation
     * memory. A named original belongs only to the immediate prior Work turn. */
    sealed interface SourceSelection {
        data object None:SourceSelection
        data object Ambiguous:SourceSelection
        data class Selected(val files:List<WorkInput>):SourceSelection
    }
    private val sourceReference=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:из\s+(?:(?:этого|предыдущего|прикрепл[её]нного|загруженного)\s+)?(?:файла|документа)|по\s+(?:(?:этому|предыдущему|прикрепл[её]нному|загруженному)\s+)?(?:файлу|документу)|в\s+(?:(?:этом|предыдущем|прикрепл[её]нном|загруженном)\s+)?(?:файле|документе)|(?:from|using|in|based\s+on)\s+(?:(?:the|this|previous|attached|uploaded)\s+){0,2}(?:file|document))(?![\p{L}\p{N}_])""")
    private val readAction=Regex("""(?iu)^\s*(?:пожалуйста[,\s]+|please\s+)?(?:прочитай|открой|изучи|проверь|проанализируй|разбери|объясни|найди|сравни|перескажи|read|open|inspect|analyze|analyse|summarize|find|compare)(?![\p{L}\p{N}_])""")
    private val prohibited=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:не\s+(?:читай|читать|открывай|открывать|используй|использовать|анализируй|бери|прикрепляй|загружай|отправляй|из|по|в|(?:сам\s+)?файл\p{L}*|(?:сам\s+)?документ\p{L}*|содержимое|исходник\p{L}*)|без\s+(?:файла|документа|вложений|инструментов)|(?:do\s+not|don't)\s+(?:read|open|use|analyze|attach|send)|not\s+(?:from|using|in|(?:the\s+)?(?:file|document|contents|original))|without\s+(?:the\s+)?(?:file|document|tools))(?![\p{L}\p{N}_])""")
    private val quotedRequest=Regex("""(?iu)^\s*(?:["«>]|(?:переведи|цитируй|объясни\s+фразу|translate|quote|meaning\s+of)(?![\p{L}\p{N}_]))""")
    fun sourceSelection(task:WorkTask,prompt:String):SourceSelection{
        if(prompt.isBlank()||quotedRequest.containsMatchIn(prompt)||prompt.contains("```")||
            prohibited.containsMatchIn(prompt)||CalculatorIntent.toolsForbidden(prompt))return SourceSelection.None
        val files=task.files.filter{it.name!=DISPLAY_NAME||it.original!=null}
        val retained=files.filter{it.original!=null}
        val generic=sourceReference.containsMatchIn(prompt)
        val reading=readAction.containsMatchIn(prompt)
        fun namedRanges(file:WorkInput):List<IntRange>{
            val name=Regex.escape(file.name)
            val suffix="(?![\\p{L}\\p{N}_-]|\\.[\\p{L}\\p{N}_-])"
            val exact=Regex("(?iu)(?<![\\p{L}\\p{N}_.-])$name$suffix")
            if(reading||generic)return exact.findAll(prompt).map{it.range}.toList()
            val referenced=Regex("(?iu)(?<![\\p{L}\\p{N}_])(?:из|по|в|from|using|in)\\s+[«\"']?($name)$suffix")
            return referenced.findAll(prompt).mapNotNull{it.groups[1]?.range}.toList()
        }
        val ranges=files.associateWith(::namedRanges)
        val mentioned=ranges.filterValues{it.isNotEmpty()}.keys.toList()
        // A filename-like token explicitly not present in the selected turn
        // must not silently resolve to a different sole retained document.
        if(generic||reading||mentioned.isNotEmpty()){
            val known=ranges.values.flatten()
            val extensions=Regex("""(?iu)(?<=[\p{L}\p{N}_-])\.(?:pdf|docx|doc|odt|txt|md|csv|xlsx|pptx|rtf|json|xml|html|js|py)(?![\p{L}\p{N}_])""")
            if(extensions.findAll(prompt).any{match->known.none{match.range.first in it&&match.range.last in it}})
                return SourceSelection.Ambiguous
        }
        if(mentioned.isNotEmpty()){
            if(mentioned.any{it.original==null}||mentioned.map{it.name.lowercase(java.util.Locale.ROOT)}.distinct().size!=mentioned.size)
                return SourceSelection.Ambiguous
            return SourceSelection.Selected(mentioned)
        }
        if(!generic)return SourceSelection.None
        return if(retained.size==1&&files.size==1)SourceSelection.Selected(retained)else SourceSelection.Ambiguous
    }
}
