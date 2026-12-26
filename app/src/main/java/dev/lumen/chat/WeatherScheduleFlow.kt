package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject

/** Public geocoder identity only, no coordinates. Choices are app-owned.
 * An actual typed question carries the exact previously authorized civil time. */
data class WeatherScheduleChoice(val id:Long,val label:String)
data class WeatherSchedulePending(val userId:String,val hour:Int,val minute:Int,val weekdaysMask:Int,
                                  val replace:Boolean,val currentWeather:Boolean,val choices:List<WeatherScheduleChoice>){
    internal fun toJson():JSONObject=JSONObject().put("userId",userId).put("hour",hour).put("minute",minute)
        .put("weekdaysMask",weekdaysMask).put("replace",replace).put("currentWeather",currentWeather)
        .put("choices",JSONArray(choices.map{JSONObject().put("id",it.id).put("label",it.label)}))
    companion object {
        internal fun validated(v:WeatherSchedulePending?):WeatherSchedulePending? {
            v?:return null
            if(!validLocalId(v.userId)||v.hour !in 0..23||v.minute !in 0..59||!WeatherRecurrence.valid(v.weekdaysMask)||v.choices.size>3)return null
            if(v.choices.any{!WeatherScheduleFlow.validChoice(it)}||v.choices.map{it.id}.distinct().size!=v.choices.size||
                v.choices.map{WeatherIntent.normalized(it.label)}.distinct().size!=v.choices.size)return null
            return v
        }
        internal fun fromJson(j:JSONObject):WeatherSchedulePending? {
            if(j.keys().asSequence().toSet()!=setOf("userId","hour","minute","weekdaysMask","replace","currentWeather","choices"))return null
            val a=j.optJSONArray("choices")?:return null
            if(a.length()>3)return null
            val choices=(0 until a.length()).map{i->
                val c=a.optJSONObject(i)?:return null
                if(c.keys().asSequence().toSet()!=setOf("id","label"))return null
                WeatherScheduleChoice((c.opt("id") as? Number)?.toString()?.toLongOrNull()?:return null,c.opt("label") as? String?:return null)
            }
            return validated(WeatherSchedulePending(j.opt("userId") as? String?:return null,
                j.opt("hour") as? Int?:return null,j.opt("minute") as? Int?:return null,j.opt("weekdaysMask") as? Int?:return null,
                j.opt("replace") as? Boolean?:return null,j.opt("currentWeather") as? Boolean?:return null,choices))
        }
    }
}

internal object WeatherScheduleFlow {
    private const val RECENT_MESSAGES=12
    fun validChoice(c:WeatherScheduleChoice):Boolean=c.id>0&&c.label.length in 2..160&&
        WeatherIntent.cityParts(c.label)!=null&&safePublicSearchText("weather ${c.label}",1000)!=null
    fun choice(city:WeatherCity):WeatherScheduleChoice?=WeatherScheduleChoice(city.id,city.label).takeIf(::validChoice)
    private fun place(raw:String)=WeatherIntent.cityParts(raw)?.takeIf{safePublicSearchText("weather $raw",1000)!=null}
    private fun qualifierKey(raw:String)=WeatherIntent.regionQualificationKey(raw)?:WeatherIntent.normalized(raw)
    private fun matches(request:Pair<String,List<String>>,card:Pair<String,List<String>>)=
        WeatherIntent.placeNameKey(request.first)==WeatherIntent.placeNameKey(card.first)&&
            request.second.all{q->qualifierKey(q) in card.second.map(::qualifierKey)}
    /** A public named place confirmed by a real stored weather result. An old
     * card without ID supplies only the complete explicit label for ranking. */
    private fun card(message:ChatMessage):WeatherChatCard? {
        if(message.role!="assistant"||message.attachments.isNotEmpty())return null
        val c=validatedWeatherCard(message.weatherCard)?:return null
        val p=place(c.location)?:return null
        return c.takeIf{it.temperatureC!=null&&it.observedAt!=null&&(p.second.isNotEmpty()||it.cityId!=null)}
    }
    fun withRecent(command:AgentActionIntent.ScheduleWeather,history:List<ChatMessage>):AgentActionIntent.ScheduleWeather {
        val p=command.prefill?:return command
        if(p.hour==null||p.minute==null||command.confirmedCityId!=null)return command
        val requested=p.city?.let(::place)
        if(p.city!=null&&requested==null)return command
        val cards=if(requested==null)listOfNotNull(history.lastOrNull()?.let(::card))
            else history.takeLast(RECENT_MESSAGES).mapNotNull(::card).filter{matches(requested,checkNotNull(place(it.location)))}
        if(cards.isEmpty())return command
        val labels=cards.map{WeatherIntent.normalized(it.location)}.distinct()
        val ids=cards.mapNotNull{it.cityId}.distinct()
        // Never reinterpret a recently seen homonym or conflicting candidate.
        if(labels.size!=1||ids.size>1)return command
        val c=cards.lastOrNull{it.cityId!=null}?:cards.last()
        return command.copy(prefill=p.copy(city=c.location),confirmedCityId=c.cityId)
    }
    /** Only the previous assistant's typed question, bound to its own user
     * turn, can continue; model prose, bare yes, stale messages and unrelated
     * history never create a schedule. */
    fun followup(history:List<ChatMessage>,latest:ChatMessage):AgentActionIntent.ScheduleWeather?=followup(history,latest,0)
    private fun followup(history:List<ChatMessage>,latest:ChatMessage,depth:Int):AgentActionIntent.ScheduleWeather? {
        if(depth>=6||latest.role!="user"||latest.attachments.isNotEmpty())return null
        val response=history.lastOrNull()?.takeIf{it.role=="assistant"&&it.answerPassport==null&&it.attachments.isEmpty()&&it.weatherCard==null&&
            it.routeCard==null&&it.generatedImage==null&&!it.hasGeneratedChatArtifacts()&&!it.awaitingWeatherCity&&it.alarmReceipt==null&&it.timerReceipt==null}?:return null
        val pending=WeatherSchedulePending.validated(response.weatherSchedulePending)?:return null
        val prior=history.getOrNull(history.lastIndex-1)?.takeIf{it.role=="user"&&it.id==pending.userId&&it.attachments.isEmpty()}?:return null
        if(prior.id==response.id||latest.id in setOf(prior.id,response.id)||
            history.count{it.id==prior.id}!=1||history.count{it.id==response.id}!=1||history.any{it.id==latest.id})return null
        // A numeric choice must correspond to the displayed app-owned option.
        // Corrupt local metadata cannot make the same number mean another city.
        if(pending.choices.withIndex().any{(i,c)->response.text.lineSequence().count{it=="${i+1}. ${c.label}"}!=1})return null
        // Re-authorize the carried time/frequency against the actual prior
        // user command; a second clarification traces its own adjacent typed
        // predecessor, bounded to six turns. Forged metadata after prose,
        // or a changed replacement flag/time, cannot grant a new action.
        val source=when(val parsed=AgentActionIntent.parse(prior.text)){
            is AgentActionIntent.ScheduleWeather->parsed
            null->followup(history.dropLast(2),prior,depth+1)
            else->null
        }?:return null
        val time=source.prefill?:return null
        if(time.hour!=pending.hour||time.minute!=pending.minute||time.weekdaysMask!=pending.weekdaysMask||
            source.replace!=pending.replace||source.currentWeather!=pending.currentWeather)return null
        // The carried authorization is stored only on actual local questions.
        // A numeric choice cannot identify a hidden or duplicated label.
        val text=latest.text.trim();if(text.isBlank()||text.length>180||text.any{it.isISOControl()})return null
        val number=Regex("^[1-3][.)]?$" ).matchEntire(text)?.value?.first()?.digitToInt()?.minus(1)
        val chosen=if(number!=null)pending.choices.getOrNull(number)?:return null else
            pending.choices.singleOrNull{WeatherIntent.normalized(it.label)==WeatherIntent.normalized(text.trimEnd('.','!'))}
        val requested=if(chosen!=null)chosen.label else {
            val p=WeatherIntent.followup(text)?:return null
            val name=p.cityQuery?:return null
            val label=(listOf(name)+p.qualifiers).joinToString(", ")
            if(place(label)==null)return null
            label
        }
        // Same local phone-civil time and recurrence, never derive a time from the reply.
        return AgentActionIntent.ScheduleWeather(WeatherSchedulePrefill(requested,pending.hour,pending.minute,pending.weekdaysMask),
            pending.replace,pending.currentWeather,chosen?.id)
    }
    fun pending(command:AgentActionIntent.ScheduleWeather,userId:String,choices:List<WeatherScheduleChoice>?):WeatherSchedulePending? {
        val p=command.prefill?:return null
        return WeatherSchedulePending.validated(WeatherSchedulePending(userId,p.hour?:return null,p.minute?:return null,p.weekdaysMask,
            command.replace,command.currentWeather,choices?:return null))
    }
}
