package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.crypto.KeyGenerator

private object NoWeatherFiles:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no files")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no files")
    override fun openInputStream(uri:Uri):InputStream?=error("no files")
}
private const val DAILY="можешь каждое утро в 7 утра писать погоду"
private const val NAMED="$DAILY Бузулук"
fun main(){
    val home=Files.createTempDirectory("spark-weather-followup").toFile()
    try{
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoWeatherFiles)
        val key=KeyGenerator.getInstance("AES").apply{init(256)}.generateKey()
        fun reopen()=ChatStore(ctx,key)
        val store=reopen();val endpoint="https://qa-weather.invalid/v1"
        store.saveSettings(store.settings().copy(baseUrl=endpoint,memoryEnabled=false,model="fixture"))
        val profile=store.getOrCreateAgentProfile()
        val city=WeatherCity(80,"Бузулук","Оренбургская область","Россия",52.78,52.26,86000,"PPLA2","RU")
        val wrong=city.copy(id=81,region="Волгоградская область",latitude=50.0,longitude=44.0,population=90000)
        val nearby=city.copy(id=82,latitude=52.781,longitude=52.261,population=600,featureCode="PPL")
        val sample=WeatherForecast(city,1000L,"2026-12-24T05:30",-14.0,-16.0,3,80.0,12.0,-17.0,-11.0,10.0,"Asia/Yekaterinburg")
        var schedule:WeatherSchedule?=null;var writes=0;var calls=0;var paid=0;var allowed=true;var commit=true;var providerFailure=false
        var rows=listOf(wrong,nearby,city,city)
        var lastCommand:AgentActionIntent.ScheduleWeather?=null
        fun reset(history:List<ChatMessage> = emptyList()){
            val t=checkNotNull(store.getChat(profile.chatId));store.saveChat(t.copy(messages=history,draft=""));schedule=null
        }
        fun run(text:String):GenerationSnapshot{
            val db=reopen();val t=checkNotNull(db.getChat(profile.chatId)).copy(draft=text,draftAttachments=emptyList());db.saveChat(t)
            val user=ChatMessage("user",text);val messages=t.messages+user
            val req=GenerationRequest(t,messages,t.title,true,db.settings(),ApiConfig(endpoint,""),null,false,"",
                projectScope=t.projectId,memoryEndpoint=endpoint,modelDirectedTools=true)
            val ledger=GenerationLedger(); val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
            val storage=GenerationWorkerStorage(db)
            fun geocode(name:String):List<WeatherCity>{check(name=="Бузулук");calls++;if(providerFailure)throw WeatherProviderFailure(503);return rows}
            GenerationRunner.run(ledger,job,GenerationBackend(save=storage::save,committed={},readImage={error("no attachments")},scopeCheck=storage::scopeCheck,
                stream={_,_,_,_->paid++;error("unexpected model")},elapsedMillis={100L},
                agentAction={actual,r,call,progress->
                    check(actual==AgentActionIntent.resolve(r.thread,r.messages,r.consumeDraft));check(sameChatLineage(checkNotNull(db.getChat(t.id)).messages,messages))
                    val cmd=actual as AgentActionIntent.ScheduleWeather;lastCommand=cmd
                    val result=try{AgentActionLogic.schedule(cmd,schedule,schedule!=null,null,allowed,::geocode,call::check,progress){c,h,m->
                        writes++;if(commit){schedule=WeatherSchedule(user.id,c,h,m,checkNotNull(cmd.prefill).weekdaysMask);true}else false
                    }}catch(e:WeatherProviderFailure){AgentActionResult(e.safeMessage+" Расписание не изменено.",false)}
                    GenerationToolResult(result.text,result.weatherCard,failed=!result.successful,weatherScheduleChoices=result.weatherScheduleChoices)
                },tool={intent,_,_->
                    val real=WeatherChatTool.resolve((intent as DirectToolIntent.Weather).intent,null,::geocode,{sample.copy(city=it)})
                    GenerationToolResult(real.text,real.card,failed=real is WeatherChatResult.Unavailable,awaitingWeatherCity=real is WeatherChatResult.Clarify)
                }))
            return checkNotNull(ledger.snapshot(t.id))
        }
        fun history()=checkNotNull(reopen().getChat(profile.chatId)).messages
        fun resolve(raw:String,h:List<ChatMessage> = history(),agent:Boolean=true):AgentActionIntent?{
            val t=ChatThread(id=if(agent)profile.chatId else newLocalId(),projectId=if(agent)profile.projectId else null,messages=h,draft=raw)
            return AgentActionIntent.resolve(t,h+ChatMessage("user",raw),true)
        }
        // Exact full path: real weather card metadata, disk reload, one schedule
        // mutation from omitted city, proof overrides noisy geo duplicates.
        check(run("Погода в Бузулуке, Оренбургская область, Россия").failure==null)
        check(history().last().weatherCard?.cityId==city.id)
        val before=writes
        val scheduled=run(DAILY);check(scheduled.failure==null&&scheduled.text.contains(city.label)&&scheduled.text.contains("07:00"))
        check(schedule?.city?.id==city.id&&schedule?.hour==7&&schedule?.minute==0&&schedule?.weekdaysMask==127&&writes==before+1)
        check(lastCommand?.confirmedCityId==city.id)
        check(run(NAMED).failure==null&&writes==before+1) // same confirmed schedule, no duplicate write
        val now=ZonedDateTime.of(2026,12,24,7,30,0,0,ZoneId.of("Asia/Yekaterinburg"))
        check(AgentWeatherStore.nextRun(now,7,0,127).toString().startsWith("2026-12-25T07:00"))
        println("PASS: real weather tool card + durable reload + exact Agent runner omitted and matching named city, one typed schedule, preserves daily phone civil time")
        // Legacy cards have only displayed label; rank with real exact region,
        // merge nearby same-place duplicates, never pick another region.
        val oldCard=checkNotNull(history().first{it.weatherCard!=null}.weatherCard).copy(cityId=null)
        reset(listOf(ChatMessage("user","Погода в Бузулуке"),ChatMessage("assistant","Реальный прогноз",weatherCard=oldCard)))
        check(run(DAILY).failure==null&&schedule?.city?.id==city.id)
        println("PASS: legacy typed qualified card, exact region ranking and near duplicate controls")
        // Real ambiguity, one local question, then only a short indexed/full
        // selection. Date/time/security metadata is serialized in ChatStore.
        reset();val w=writes;val q=run(NAMED);check(q.failure!=null&&writes==w)
        val pending=checkNotNull(history().last().weatherSchedulePending)
        check(pending.hour==7&&pending.minute==0&&pending.weekdaysMask==127&&pending.choices.size==2&&pending.userId==history()[history().lastIndex-1].id)
        check(q.text.contains("Напиши номер")&&q.text.contains("07:00"))
        val ambiguousHistory=history()
        check(resolve("да")==null&&resolve("спасибо")==null&&resolve("напиши код")==null&&resolve("4")==null)
        check(resolve("1",agent=false)==null)
        check(resolve("1",ambiguousHistory+ChatMessage("user","привет")+ChatMessage("assistant","Привет"))==null)
        check(resolve("1",ambiguousHistory.dropLast(1)+ambiguousHistory.last().copy(text="fake",weatherSchedulePending=null))==null)
        check(resolve("1",ambiguousHistory.dropLast(1)+ambiguousHistory.last().copy(weatherSchedulePending=pending.copy(hour=6)))==null)
        check(resolve("1",ambiguousHistory.dropLast(1)+ambiguousHistory.last().copy(weatherSchedulePending=pending.copy(choices=pending.choices.reversed())))==null)
        check(resolve("1",ambiguousHistory.dropLast(2)+ambiguousHistory[ambiguousHistory.lastIndex-1].copy(text="Привет")+ambiguousHistory.last())==null)
        check(resolve("1",ambiguousHistory.dropLast(1)+ambiguousHistory.last().copy(answerPassport=AnswerPassport("fixture")))==null)
        val selected=pending.choices[1]
        check(run("2").failure==null&&schedule?.city?.id==selected.id&&schedule?.hour==7&&writes==w+1)
        check(history().last().weatherSchedulePending==null&&paid==0)
        println("PASS: typed two-choice clarification survives actual ChatStore reopen; short numeric selection preserves time; forged/stale/cross-scope/other text blocked")
        // Distinct same-name towns in one region need a real district choice;
        // the actual stored schedule and receipt retain that district.
        reset();val districtA=city.copy(admin2="Бузулукский район")
        val districtB=city.copy(id=83,latitude=53.6,longitude=53.0,admin2="Другой район",population=85000)
        rows=listOf(districtA,districtB)
        check(run(NAMED).failure!=null)
        val sameLabel=checkNotNull(history().last().weatherSchedulePending);check(sameLabel.choices.size==2)
        val chosenDistrict=sameLabel.choices.first();check(run("1").failure==null)
        check(schedule?.city?.id==chosenDistrict.id&&schedule?.city?.label==chosenDistrict.label&&schedule?.city?.displayDistrict?.isNotBlank()==true)
        rows=listOf(wrong,nearby,city,city)
        // Missing city question accepts one bare name, preserves original weekly
        // recurrence; user can also choose exact full label; unrelated scope never uses it.
        reset();val weekly="Присылай погоду по воскресеньям в 08:15"
        check(run(weekly).failure!=null&&history().last().weatherSchedulePending?.weekdaysMask==64)
        check(run(city.label).failure==null&&schedule?.city?.id==city.id&&schedule?.hour==8&&schedule?.minute==15&&schedule?.weekdaysMask==64)
        // A real prior ID disappearing/conflicting never maps to replacement.
        reset(listOf(ChatMessage("user","Погода в Бузулуке"),ChatMessage("assistant","Реальный прогноз",weatherCard=oldCard.copy(cityId=city.id))))
        rows=listOf(nearby,wrong);val x=writes
        check(run(DAILY).failure!=null&&writes==x&&history().last().weatherSchedulePending!=null)
        rows=listOf(city.copy(region="Другая область"),city);val changed=writes
        reset(listOf(ChatMessage("assistant","Реальный прогноз",weatherCard=oldCard.copy(cityId=city.id))))
        check(run(DAILY).failure!=null&&writes==changed)
        // Full new command takes priority over pending and a conflicting explicit region.
        check(resolve("Присылай погоду в Москве каждый день в 9") is AgentActionIntent.ScheduleWeather)
        reset(listOf(ChatMessage("assistant","Реальный прогноз",weatherCard=oldCard.copy(cityId=city.id))))
        val different=resolve("$DAILY Бузулук, Волгоградская область") as AgentActionIntent.ScheduleWeather
        check(different.confirmedCityId==null&&different.prefill?.city?.contains("Волгоградская")==true)
        // No notification or failed provider/store: no false successful receipt and no model.
        reset();rows=listOf(city);allowed=false;val y=writes
        check(run(NAMED).failure!=null&&writes==y&&history().last().weatherSchedulePending==null)
        allowed=true;providerFailure=true;check(run(NAMED).failure!=null&&writes==y&&history().last().weatherSchedulePending==null)
        providerFailure=false;commit=false;check(run(NAMED).failure!=null&&schedule==null&&writes==y+1&&paid==0)
        println("PASS: short full city, weekly time, conflicting/vanished ID, notification/provider/commit failure; zero model calls")
    }finally{home.deleteRecursively()}
}
