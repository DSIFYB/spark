package dev.lumen.chat

import java.util.Locale

/** Explicit same-model helper assignment from immutable user task text only. */
internal data class WorkHelperRequest(val task:String,val effort:String)
/** The user's permission only. No parsed substring is an agent assignment. */
internal data class WorkTeamRequest(val count:Int,val effort:String,val authorization:String)

internal object WorkHelperIntent {
    private val levels=setOf("", "none","minimal","low","medium","high","xhigh","max","ultra")
    private val activation=Regex("(?iu)^(?:(?:и|and)\\s+)?(?:пожалуйста[,\\s]+)?(?:подключи|добавь|запусти|привлеки|назначь|попроси|connect|add|launch|ask)\\s+(?:(?:ещ[её]\\s+одного|одного|второго|дополнительного|отдельного|другого|своего|one|second|additional|extra|helper)\\s+)*(?:агента|помощника|субагента|assistant|agent|helper)(?=\\s|[,.:;()—-]|$)")
    private val multiple=Regex("(?iu)^(?:подключи|добавь|запусти|привлеки|connect|add|launch)\\s+(?:[2-9][0-9]*|двух|двое|тр[её]х|нескольких|two|three|multiple)\\s+(?:агент\\p{L}*|помощник\\p{L}*|agents|helpers)(?=\\s|[,.:;]|$)")
    private val deactivation=Regex("(?iu)^(?:(?:не\\s+(?:подключай|добавляй|запускай|используй|привлекай)|отключи|убери|без|do\\s+not\\s+use|don't\\s+use|disable|remove)\\s+(?:(?:дополнительного|второго|отдельного|extra|second|helper)\\s+)*(?:агента|помощника|субагента|agent|helper))(?=\\s|[,.:;!?]|$)")
    // Keep an explicitly named additional-task object itself as the assignment,
    // even if the user did not name the individual exercises. Never invent them.
    private const val EXTRA_TASK_OBJECT="(?:доп\\.?|дополнительн(?:ую|ые))\\s+задач[уи](?=\\s|[:,—-]|$)"
    private const val GIVE_TASK="дай\\s+ему\\s+задач[уи]|дай\\s+ему(?=\\s+$EXTRA_TASK_OBJECT)"
    private val assignmentLead=Regex("(?iu)(?:[,;:—-]\\s*|\\s+)(?:$GIVE_TASK|поручи\\s+ему|пусть\\s+он|попроси\\s+его|его\\s+задача|задача|для\\s+того\\s+чтобы|для|assign\\s+(?:it|him)\\s+(?:the\\s+)?task|have\\s+it|ask\\s+it\\s+to|to)(?=\\s|[:—-]|$)\\s*[:—-]?\\s*")
    private val levelWord=Regex("(?iu)(?<![\\p{L}\\p{N}_])(?:xhigh|high|medium|low|max|none|minimal|ultra|очень\\s+высок\\p{L}*|максим(?:ум|альн\\p{L}*)|высок\\p{L}*|средн\\p{L}*|низк\\p{L}*|миним(?:ум|альн\\p{L}*)|без\\s+рассуждени\\p{L}*|ультра|по\\s+умолчанию|default)(?![\\p{L}\\p{N}_])")
    private val levelSignal=Regex("(?iu)уров(?:ень|ня|нем|не)\\p{L}*|рассуждени\\p{L}*|reasoning|effort")
    private val levelGlue=Regex("(?iu)^(?:\\s|[,():—-]|с(?:о)?\\s+|на\\s+|уров(?:ень|ня|нем|не)\\p{L}*\\s*|рассуждени\\p{L}*\\s*|reasoning\\s*|effort\\s*)*$")
    private val quotedContext=Regex("(?iu)(?:пример(?:\\s+команды)?|например|напр|цитат\\p{L}*|переведи|повтори\\s+фраз\\p{L}*|напиши\\s+фраз\\p{L}*|translate|quote|example)\\s*[:,.;—-]?\\s*$")
    private val joinedCommand=Regex("(?iu)^(?:\\s+(?:и|and)\\s+|,\\s*)")
    private val continuation=Regex("(?iu)^\\s*(?:$GIVE_TASK|поручи\\s+ему|пусть\\s+он|попроси\\s+его|его\\s+задача|задача|assign\\s+(?:it|him)\\s+(?:the\\s+)?task|have\\s+it|ask\\s+it\\s+to)(?=\\s|[:—-]|$)\\s*[:—-]?\\s*")
    private val incompleteExtra=Regex("(?iu)^(?:дай\\s+ему\\s+)?(?:доп\\.?|дополнительн(?:ую|ые))$")
    private val abbreviations=setOf("доп","мат","тех","теор","практ","лаб","рис","табл","см","прим","напр","др","им","стр","гл","проф","акад","мин","макс")

    private sealed interface Decision {
        object Disabled:Decision
        data class Requested(val assignment:String,val level:String?,val count:Int=1):Decision
        data class Invalid(val reason:String):Decision
    }
    private data class Segment(val text:String,val preceding:String)

    /** A known abbreviation followed by its continuation is not a sentence
     * separator. Do not retain it across a newline or another actual command:
     * deactivation and multiple-agent guards still get their own statement. */
    private fun abbreviationDot(raw:String,at:Int):Boolean{
        var first=at
        while(first>0&&raw[first-1].isLetter())first--
        if(raw.substring(first,at).lowercase(Locale.ROOT) !in abbreviations)return false
        var next=at+1
        while(next<raw.length&&raw[next].isWhitespace()&&raw[next]!='\n'&&raw[next]!='\r')next++
        if(next>=raw.length||!raw[next].isLetterOrDigit())return false
        val tail=raw.substring(next,minOf(raw.length,next+180))
        return !activation.containsMatchIn(tail)&&!deactivation.containsMatchIn(tail)&&!multiple.containsMatchIn(tail)
    }

    /** Separate only top-level statements. A quote or code fence is never an
     * independent activating command, even when it contains a newline. */
    private fun segments(raw:String):List<Segment>{
        val result=ArrayList<Segment>()
        var start=0;var i=0;var quote:Char?=null;var fence=false
        fun emit(end:Int){
            val text=raw.substring(start,end).trim()
            if(text.isNotEmpty())result+=Segment(text,raw.substring((start-90).coerceAtLeast(0),start).trim())
        }
        while(i<raw.length){
            if(raw.startsWith("```",i)){fence=!fence;i+=3;continue}
            val ch=raw[i]
            if(!fence){
                if(quote!=null){if(ch==quote)quote=null}
                else {
                    if((ch.isWhitespace()&&ch!='\n')||ch==','){
                        val join=joinedCommand.find(raw.substring(i,minOf(raw.length,i+32)))
                        if(join!=null){
                            val next=i+join.range.last+1
                            val preview=raw.substring(next,minOf(raw.length,next+180))
                            if(activation.containsMatchIn(preview)||deactivation.containsMatchIn(preview)||multiple.containsMatchIn(preview)){
                                emit(i);start=next;i=next;continue
                            }
                        }
                    }
                    when(ch){
                        '«'->quote='»';'“'->quote='”';'‘'->quote='’';'"'->quote='"';'`'->quote='`'
                        '\''->if(i==0||raw[i-1].isWhitespace()||raw[i-1] in "(:[=,")quote='\''
                        '\n',';','!','?'->{emit(i);start=i+1}
                        '.'->if((i+1==raw.length||raw[i+1].isWhitespace())&&!abbreviationDot(raw,i)){emit(i);start=i+1}
                    }
                }
            }
            i++
        }
        emit(raw.length)
        return result
    }
    private fun canonicalLevel(raw:String):String{
        val value=raw.lowercase(Locale.ROOT).replace(Regex("\\s+")," ")
        return when{
            value in levels->value
            value=="default"||value=="по умолчанию"->""
            value.startsWith("очень высок")->"xhigh"
            value.startsWith("максим")->"max"
            value.startsWith("высок")->"high"
            value.startsWith("средн")->"medium"
            value.startsWith("низк")->"low"
            value.startsWith("миним")->"minimal"
            value.startsWith("без рассуждени")->"none"
            value=="ультра"->"ultra"
            else->error("Unsupported normalized level")
        }
    }

    private fun decision(raw:String,team:Boolean=false):Decision?{
        val statements=segments(raw)
        var latest:Decision?=null
        statements.forEachIndexed{i,statement->
            val text=statement.text
            if(quotedContext.containsMatchIn(statement.preceding.replace(Regex("(?iu)\\s+(?:и|and)\\s*$"),"")))return@forEachIndexed
            if(deactivation.containsMatchIn(text)){latest=Decision.Disabled;return@forEachIndexed}
            val many=multiple.find(text)
            if(many!=null&&!team){latest=Decision.Invalid("Можно подключить только одного дополнительного агента.");return@forEachIndexed}
            val count=if(many!=null){
                if(!Regex("""(?iu)(?:^|\s)(?:2|двух|двое|two|нескольких)(?=\s)""").containsMatchIn(many.value)){
                    latest=Decision.Invalid("В Work можно подключить не более двух дополнительных агентов.");return@forEachIndexed
                }
                2
            }else 1
            val command=many?:activation.find(text)?:return@forEachIndexed
            val remainder=text.substring(command.range.last+1).trim()
            val lead=assignmentLead.find(" "+remainder)
            var prefix=if(lead!=null)(" "+remainder).substring(0,lead.range.first).trim() else remainder
            var assignment=if(lead!=null)(" "+remainder).substring(lead.range.last+1).trim() else ""
            val word=levelWord.find(prefix)
            var level:String?=null
            if(word!=null){
                // Recognize a level only when it appears beside the agent noun,
                // never a level-like adjective buried in the assigned task.
                val before=prefix.substring(0,word.range.first)
                if(levelGlue.matches(before)){
                    level=canonicalLevel(word.value)
                    val after=prefix.substring(word.range.last+1).trim(' ', ',', '(', ')', ':', '—', '-')
                    val trailingGlue=levelGlue.matches(after)||after.equals("и",true)||after.equals("and",true)||
                        levelGlue.matches(after.removeSuffix(" и").removeSuffix(" and").trim())
                    if(assignment.isEmpty()&&after.isNotBlank()&&!trailingGlue)assignment=after
                    prefix=before
                    if(lead!=null&&after.isNotBlank()&&!trailingGlue){
                        latest=Decision.Invalid("Укажи один уровень рассуждений перед задачей дополнительного агента.");return@forEachIndexed
                    }
                }
            }
            if(level==null&&levelSignal.containsMatchIn(prefix)){
                latest=Decision.Invalid("Не распознан уровень рассуждений дополнительного агента. Укажи доступный уровень, например high.");return@forEachIndexed
            }
            if(assignment.isEmpty()&&lead==null&&level==null)assignment=remainder.trim(' ', ',', ':', '—', '-')
            if(assignment.isBlank()){
                val next=statements.getOrNull(i+1)?.text
                val nextLead=next?.let{continuation.find(it)}
                if(next!=null&&nextLead!=null)assignment=next.substring(nextLead.range.last+1).trim()
            }
            latest=if(!team&&(assignment.isBlank()||assignment.length>4000||incompleteExtra.matches(assignment)))
                Decision.Invalid("Укажи конкретную задачу для дополнительного агента.")
            else Decision.Requested(assignment,level,count)
        }
        return latest
    }

    private fun latestDecision(task:WorkTask):Decision?{
        var value=decision(task.prompt)
        for(addendum in task.addenda)decision(addendum.text)?.let{value=it}
        return value
    }

    fun explicitlyDisabled(task:WorkTask):Boolean=latestDecision(task)==Decision.Disabled

    /** A generic helper object, unlike a specific assigned analytical action,
     * authorizes the already-running primary planner to choose the subtask. */
    fun mayDelegate(request:WorkHelperRequest):Boolean=Regex("(?iu)^(?:$EXTRA_TASK_OBJECT|дополнительн(?:ая|ую)\\s+работ[ау]|помощь(?:\\s+основному\\s+агенту)?|(?:помоги|помочь|поможет|помогать)(?:\\s+(?:основному\\s+агенту|с\\s+(?:этой\\s+)?задачей|с\\s+(?:этим\\s+)?заданием))?|extra\\s+tasks?|additional\\s+tasks?|help(?:\\s+with\\s+(?:the\\s+)?task)?)$")
        .matches(request.task.trim().trimEnd('.','!','?'))

    /** Exact immutable user task, ordered addenda and selected helper effort.
     * A primary choice from an older scope cannot become a new authorization. */
    fun authorizationFingerprint(task:WorkTask,request:WorkHelperRequest):String {
        val fields=listOf(task.id,task.prompt,request.task,request.effort)+task.addenda.flatMap{listOf(it.id,it.text)}
        val stable=fields.joinToString(""){it.length.toString()+":"+it}
        return java.security.MessageDigest.getInstance("SHA-256").digest(stable.toByteArray(Charsets.UTF_8))
            .joinToString(""){(it.toInt()and 255).toString(16).padStart(2,'0')}
    }
    fun plannedDelegation(task:WorkTask,request:WorkHelperRequest,assignment:String):WorkHelperDelegation?{
        if(!mayDelegate(request)||!validPlannedWorkHelperAssignment(assignment))return null
        return WorkHelperDelegation(authorizationFingerprint(task,request),assignment)
    }
    /** Reuse one validated primary assignment only within that user scope; a
     * new addendum or explicit assignment uses the user instruction itself. */
    fun effective(task:WorkTask,request:WorkHelperRequest):WorkHelperRequest {
        val chosen=task.helperDelegation?.takeIf{mayDelegate(request)&&
            it.authorization==authorizationFingerprint(task,request)&&validPlannedWorkHelperAssignment(it.assignment)}
        return if(chosen==null)request else request.copy(task=chosen.assignment)
    }

    /** Raw task and ordered addenda are already durable user authorization.
     * Captured choices are frozen with the same model/provider; never trust a
     * proposed level from the planner or an attachment. */
    fun resolve(task:WorkTask):WorkHelperRequest? = when(val latest=latestDecision(task)){
        null,Decision.Disabled->null
        is Decision.Invalid->throw IllegalArgumentException(latest.reason)
        is Decision.Requested->{
            val parent=task.reasoning.trim().lowercase(Locale.ROOT).let{if(it=="default")"" else it}
            require(parent in levels){"Уровень рассуждений основного агента недоступен."}
            val effort=latest.level?:parent
            // Older tasks have no declared snapshot. Only the same saved model's
            // confirmed fixed profile and already selected primary effort are allowed.
            val allowed=task.helperAvailableEfforts.toSet().let{ captured ->
                if(captured.isEmpty())ReasoningProfiles.choices(task.baseUrl,ModelInfo(task.model),experimental=false)
                    .filter{it.source==ReasoningSource.DEFAULT||it.source==ReasoningSource.PROFILE}
                    .map{it.id}.toSet()+parent+"" else captured+""
            }
            require(effort in allowed){"Запрошенный уровень рассуждений дополнительного агента не подтверждён для этой модели: "+effort.ifBlank{"по умолчанию"}+"."}
            WorkHelperRequest(latest.assignment,effort)
        }
    }

    /** Team authorization binds to the most recent explicit user helper
     * command, not the paraphrased task and not unrelated later addenda.
     * Primary model sees the complete original request and creates assignments. */
    fun resolveTeam(task:WorkTask):WorkTeamRequest?{
        if(!task.teamMode)return null
        var sourceId:String?=null
        var source=task.prompt
        var latest=decision(task.prompt,true)
        task.addenda.forEach{a->decision(a.text,true)?.let{latest=it;sourceId=a.id;source=a.text}}
        return when(val chosen=latest){
            null,Decision.Disabled->null
            is Decision.Invalid->throw IllegalArgumentException(chosen.reason)
            is Decision.Requested->{
                val parent=task.reasoning.trim().lowercase(Locale.ROOT).let{if(it=="default")"" else it}
                require(parent in levels){"Уровень рассуждений основного агента недоступен."}
                val effort=chosen.level?:parent
                val allowed=task.helperAvailableEfforts.toSet().let{captured->
                    if(captured.isEmpty())ReasoningProfiles.choices(task.baseUrl,ModelInfo(task.model),experimental=false)
                        .filter{it.source==ReasoningSource.DEFAULT||it.source==ReasoningSource.PROFILE}.map{it.id}.toSet()+parent+"" else captured+""
                }
                require(effort in allowed){"Запрошенный уровень рассуждений агента не подтверждён для этой модели: "+effort.ifBlank{"по умолчанию"}+"."}
                val fingerprint=chatArtifactDigest(listOf("work-team-v2",task.id,sourceId.orEmpty(),source,chosen.count.toString(),effort)
                    .joinToString(""){it.length.toString()+":"+it})
                WorkTeamRequest(chosen.count,effort,fingerprint)
            }
        }
    }
}
