package dev.lumen.chat

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.text.DateFormat
import java.util.Date
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException
import kotlin.math.roundToInt

internal sealed class WeatherChatResult {
    data class Forecast(val value:WeatherForecast):WeatherChatResult()
    data class Clarify(val cities:List<WeatherCity>,val message:String):WeatherChatResult()
    data class Unavailable(val message:String):WeatherChatResult()
    /** Persist only this real, human-readable result. Never append model-generated forecasts. */
    val card:WeatherChatCard? get()=when(this){
        is Forecast->with(value){validatedWeatherCard(WeatherChatCard(city.label,temperature,weatherCondition(condition),feels,wind,localTime,timeZone, minC=min,maxC=max,humidityPercent=humidity,precipitationMaxPercent=rain,cityId=city.id))}
        else->null
    }
    val text:String get()=when(this){
        is Forecast->with(value){
            "Расчётная текущая погода · ${city.label}\n\n${weatherDegrees(temperature)}C · ${weatherCondition(condition)}\nОщущается как ${weatherDegrees(feels)}C\nСегодня: ${weatherDegrees(min)} / ${weatherDegrees(max)}\nВлажность: ${humidity.roundToInt()}%\nВетер: ${wind.roundToInt()} км/ч\nМакс. вероятность осадков сегодня: ${rain?.let{"${it.roundToInt()}%"}?:"—"}\n\nДанные на ${localTime.replace('T',' ')} (${timeZone?: "местное время города"}). Получено ${DateFormat.getDateTimeInstance().format(Date(received))}.\nИсточник: Open-Meteo (CC BY 4.0), GeoNames."
        }
        is Clarify->message+if(cities.isEmpty())"" else "\n"+cities.joinToString("\n"){ "• ${it.label}" }
        is Unavailable->message
    }
}
internal class WeatherPayloadFailure:Exception()
internal class WeatherProviderFailure(val status:Int):Exception(){
    val safeMessage:String get()=when(status){
        429->"Open-Meteo ограничил частоту запросов. Попробуй позже."
        401,403->"Open-Meteo отклонил запрос (HTTP $status). Данных сейчас нет."
        else->"Open-Meteo не вернул данные (HTTP $status). Попробуй позже."
    }
}
internal object WeatherChatTool {
    /** Testable transport seam. Search receives ONLY extracted city; never pass user prompt. */
    fun resolve(intent:WeatherIntent,selectedCity:WeatherCity?,search:(String)->List<WeatherCity>,forecast:(WeatherCity)->WeatherForecast):WeatherChatResult {
        intent.unsupportedReason?.let{return WeatherChatResult.Unavailable(it)}
        val q=intent.cityQuery
        if(q==null)return if(selectedCity==null)WeatherChatResult.Clarify(emptyList(),"Для какого города нужен прогноз? Напиши, например: «Погода в Москве».") else WeatherChatResult.Forecast(forecast(selectedCity))
        val ranked=WeatherCityRanking.rank(q,intent.qualifiers,search(q))
        ranked.selected?.let{return WeatherChatResult.Forecast(forecast(it))}
        val choices=ranked.suggestions
        if(ranked.qualifierMismatch)return WeatherChatResult.Clarify(emptyList(),"Не нашёл город «$q» в указанном регионе или стране. Уточни место; прогноз другого города не подставляю.")
        if(ranked.unresolvedSameLabel)return WeatherChatResult.Clarify(choices,"Сервис нашёл разные места с одинаковым названием в одном регионе. Укажи район или ближайший город; повторять уже указанные название и регион не нужно.")
        if(choices.isEmpty())return WeatherChatResult.Clarify(emptyList(),"Не нашёл город «$q». Уточни название города.")
        val explanation=if(ranked.exact)"Какой город ты имеешь в виду?" else "Уточни название города."
        val example=choices.firstOrNull{WeatherIntent.cityParts(it.label)!=null}?.let{" Например: «Погода в ${it.label}»."}.orEmpty()
        return WeatherChatResult.Clarify(choices,explanation+example)
    }
    internal fun get(url:String,call:ApiCall):JSONObject{
        call.check()
        val target=URL(url);require(target.protocol=="https" && target.host in setOf("geocoding-api.open-meteo.com","api.open-meteo.com"))
        val c=(target.openConnection() as HttpURLConnection).apply{
            connectTimeout=12000;readTimeout=12000;instanceFollowRedirects=false
            setRequestProperty("Accept","application/json")
        }
        try{
            call.attach(c);call.check()
            val status=c.responseCode;if(status !in 200..299)throw WeatherProviderFailure(status)
            val body=c.inputStream.use{input->val out=java.io.ByteArrayOutputStream(); val buf=ByteArray(8192);while(true){call.check();val n=input.read(buf);if(n<0)break;if(out.size()+n>1_000_000)error("Weather response too large");out.write(buf,0,n)};out.toString("UTF-8")}
            call.check()
            return JSONObject(body)
        }finally{call.detach(c);c.disconnect()}
    }
    fun lookup(intent:WeatherIntent,selectedCity:WeatherCity?,call:ApiCall,onProgress:(String)->Unit = {}):WeatherChatResult {
        try {
            call.check()
            val result=resolve(intent,selectedCity,{q->onProgress("Ищу город в Open-Meteo…");AgentWeather.parseCities(get(AgentWeather.searchUrl(q,count=20),call))},
              {city->onProgress("Получаю прогноз Open-Meteo…");val raw=get(AgentWeather.forecastUrl(city),call)
                  runCatching{WeatherForecast.parse(city,raw)}.getOrElse{throw WeatherPayloadFailure()}})
            call.check()
            if(result is WeatherChatResult.Forecast && result.card==null)return WeatherChatResult.Unavailable("Сервис вернул некорректные данные о погоде. Повтори запрос позже.")
            return result
        } catch(e:CancellationException){throw e}
        catch(e:WeatherProviderFailure){call.check();return WeatherChatResult.Unavailable(e.safeMessage)}
        catch(e:WeatherPayloadFailure){call.check();return WeatherChatResult.Unavailable("Open-Meteo вернул неполные или некорректные данные о погоде. Прогноз не подставляю.")}
        catch(e:Exception){call.check();return WeatherChatResult.Unavailable("Не удалось получить погоду от Open-Meteo. Проверь интернет и повтори запрос.")}
    }
    fun fetchCity(city:WeatherCity,call:WeatherCall):WeatherChatResult=runCatching{WeatherChatResult.Forecast(AgentWeather.forecast(city,call))}.getOrElse{WeatherChatResult.Unavailable("Не удалось получить свежую погоду от Open-Meteo. Проверь интернет и повтори запрос.")}
}
/** Reusable native data card (no WebView, external resources or invented values). */
internal object WeatherForecastCard {
    private fun conditionText(context:Context,raw:String):String {
        if(!SparkLocale.isEnglish(context))return raw
        return when(raw){
            "Ясно"->"Clear"; "Преимущественно ясно"->"Mostly clear"; "Переменная облачность"->"Partly cloudy"; "Пасмурно"->"Overcast"
            "Туман"->"Fog"; "Морось"->"Drizzle"; "Дождь"->"Rain"; "Снег"->"Snow"; "Гроза"->"Thunderstorm"; "Состояние не определено"->"Unknown conditions";else->raw
        }
    }
    /** A measured-width inline summary, not a second forecast screen. */
    internal fun inlineMetrics(widthDp:Int,fontScale:Float)=widthDp>=260&&fontScale<=1.2f
    private class Card(val context:Context,private val darkMode:Boolean,val typeface:Typeface){
        private val density=context.resources.displayMetrics.density
        fun dp(n:Int)=(n*density+.5f).toInt()
        private val device=if(darkMode)0xFF0C0D0E.toInt() else 0xFF121315.toInt()
        private val deviceLine=0xFF34363A.toInt()
        val ink=0xFFF6F7F8.toInt()
        val muted=0xFFA8AAB0.toInt()
        private val headline=SparkTypography.ui(context,700)
        val box=LinearLayout(context).apply{
            orientation=LinearLayout.VERTICAL
            setPadding(dp(15),dp(13),dp(15),dp(13))
            background=GradientDrawable().apply{
                setColor(device);cornerRadius=dp(19).toFloat();setStroke(dp(1),deviceLine)
            }
        }
        private fun label(t:String,sp:Float,color:Int=ink,bold:Boolean=false,matrix:Boolean=false)=
            (if(matrix)SparkSignalDigits(context) else TextView(context)).apply{
            text=t;textSize=sp;setTextColor(color);this.typeface=if(bold)headline else typeface
            setLineSpacing(dp(1).toFloat(),1.07f);includeFontPadding=false
        }
        fun add(t:String,sp:Float,color:Int=ink,bold:Boolean=false,gap:Int=0){
            box.addView(label(t,sp,color,bold).apply{setPadding(0,dp(gap),0,0)},LinearLayout.LayoutParams(-1,-2))
        }
        fun current(location:String,temperature:Double?,condition:String,feels:Double?){
            add(location,16f,ink,true)
            val value=label(weatherDegrees(temperature),36f,ink,true,matrix=true).apply{
                gravity=Gravity.START or Gravity.CENTER_VERTICAL
                SparkSignalMatrix.layout(text.toString())?.let{grid->
                    minWidth=kotlin.math.ceil(grid.columns*(textSize*.93f/SparkSignalMatrix.ROWS)).toInt()
                }
            }
            val detail=label(conditionText(context,condition)+SparkLocale.t(context,"\nОщущается ","\nFeels like ")+weatherDegrees(feels),14f,ink)
            val reading=LinearLayout(context).apply{
                orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
                addView(value,LinearLayout.LayoutParams(-2,-2))
                val kind=WeatherConditionMark.kind(condition)
                if(kind!=null)addView(WeatherConditionMark(context,kind,true),
                    LinearLayout.LayoutParams(dp(26),dp(26)).apply{marginStart=dp(5)})
            }
            val pair=object:LinearLayout(context){
                private var horizontal:Boolean?=null
                override fun onMeasure(w:Int,h:Int){
                    val width=View.MeasureSpec.getSize(w)/density
                    val wide=inlineMetrics(width.toInt(),context.resources.configuration.fontScale)
                    if(horizontal!=wide){
                        horizontal=wide;orientation=if(wide)HORIZONTAL else VERTICAL;gravity=Gravity.CENTER_VERTICAL
                        reading.layoutParams=LinearLayout.LayoutParams(-2,-2)
                        detail.layoutParams=if(wide)LinearLayout.LayoutParams(0,-2,1f).apply{leftMargin=dp(10)}
                            else LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(4)}
                    }
                    super.onMeasure(w,h)
                }
            }.apply{setPadding(0,dp(5),0,0);addView(reading);addView(detail)}
            box.addView(pair,LinearLayout.LayoutParams(-1,-2))
        }
        fun chanceOfPrecipitation(raw:Double?,historical:Boolean=false){
            val caption=if(historical)SparkLocale.t(context,"Макс. вероятность осадков за день прогноза","Daily max precipitation chance (forecast date)") else SparkLocale.t(context,"Макс. вероятность осадков сегодня","Daily max precipitation chance today")
            val chance=raw?.takeIf{it.isFinite()&&it in 0.0..100.0}
            if(chance==null){
                add(caption+" —",14f,muted,false,4)
                return
            }
            val row=LinearLayout(context).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(4),0,0)}
            row.addView(SparkSignalDotScale(context,ink,deviceLine,1).apply{update((chance/100).toFloat())},
                LinearLayout.LayoutParams(dp(44),dp(9)).apply{marginEnd=dp(7)})
            row.addView(label(caption+" "+chance.roundToInt()+"%",14f,muted),
                LinearLayout.LayoutParams(0,-2,1f))
            box.addView(row,LinearLayout.LayoutParams(-1,-2))
        }
        fun footer(text:String){
            box.addView(View(context).apply{setBackgroundColor(deviceLine)},
                LinearLayout.LayoutParams(-1,dp(1)).apply{topMargin=dp(10);bottomMargin=dp(6)})
            add(text,12f,muted)
            add("Open-Meteo · CC BY 4.0 · GeoNames",12f,muted,false,3)
        }
    }
    /** Historical snapshots use persisted DTO only; no network or geocode. */
    fun make(context:Context,card:WeatherChatCard,darkMode:Boolean,typeface:Typeface):LinearLayout =
        Card(context,darkMode,typeface).apply{
            current(card.location,card.temperatureC,card.condition,card.feelsLikeC)
            if(card.minC!=null||card.maxC!=null)add(SparkLocale.t(context,"На день прогноза: ","Forecast date: ")+weatherDegrees(card.minC)+" / "+weatherDegrees(card.maxC),15f,ink,true,7)
            val wind=card.windKmh?.let{SparkLocale.t(context,"${it.roundToInt()} км/ч","${it.roundToInt()} km/h")}?: "—"
            val humidity=card.humidityPercent?.let{SparkLocale.t(context,"Влажность ${it.roundToInt()}% · ","Humidity ${it.roundToInt()}% · ")}.orEmpty()
            add(humidity+SparkLocale.t(context,"Ветер  ","Wind  ")+wind,14f,muted,false,6)
            if(card.precipitationMaxPercent!=null)chanceOfPrecipitation(card.precipitationMaxPercent,historical=true)
            footer(SparkLocale.t(context,"Данные на ","Observed at ")+(card.observedAt?.replace('T',' ') ?: "—")+(card.timeZone?.let{" ($it)"}?:SparkLocale.t(context," (местное время города)"," (local city time)")))
        }.box
    fun make(context:Context,forecast:WeatherForecast,darkMode:Boolean,typeface:Typeface):LinearLayout {
        return Card(context,darkMode,typeface).apply{with(forecast){
            current(city.label,temperature,weatherCondition(condition),feels)
            val today=WeatherForecast.forecastIsToday(localTime,timeZone,java.time.Instant.now())
            add((if(today)SparkLocale.t(context,"Сегодня  ","Today  ") else SparkLocale.t(context,"На день прогноза: ","Forecast date: "))+weatherDegrees(min)+" / "+weatherDegrees(max),15f,ink,true,7)
            add(SparkLocale.t(context,"Влажность ${humidity.roundToInt()}% · Ветер ${wind.roundToInt()} км/ч","Humidity ${humidity.roundToInt()}% · Wind ${wind.roundToInt()} km/h"),14f,muted,false,5)
            chanceOfPrecipitation(rain,historical=!today)
            footer(SparkLocale.t(context,"Данные на ","Observed at ")+localTime.replace('T',' ')+" ("+(timeZone?:SparkLocale.t(context,"местное время города","local city time"))+")"+SparkLocale.t(context,"\nПолучено: ","\nReceived: ")+DateFormat.getDateTimeInstance().format(Date(received)))
        }}.box
    }
}

/** Weather icon reflects the real condition; unknown conditions have no decorative icon. */
internal class WeatherConditionMark(context:Context,private val kind:Kind,private val dark:Boolean):View(context){
    enum class Kind { SUN, CLOUD, PARTLY, FOG, RAIN, SNOW, STORM }
    companion object {
        fun kind(raw:String):Kind?=when(raw){
            "Ясно"->Kind.SUN
            "Преимущественно ясно","Переменная облачность"->Kind.PARTLY
            "Пасмурно"->Kind.CLOUD
            "Туман"->Kind.FOG
            "Морось","Дождь"->Kind.RAIN
            "Снег"->Kind.SNOW
            "Гроза"->Kind.STORM
            else->null
        }
    }
    private val signal=SparkVisualStyle.isSignal(context)
    private val palette=SparkVisualStyle.palette(context,dark)
    private val pen=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{
        style=android.graphics.Paint.Style.STROKE;strokeWidth=1.6f;strokeCap=android.graphics.Paint.Cap.ROUND;strokeJoin=android.graphics.Paint.Join.ROUND
    }
    init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
    override fun onDraw(canvas:android.graphics.Canvas){
        super.onDraw(canvas);canvas.save();canvas.translate(width/2f,height/2f)
        val scale=minOf(width,height)/24f;canvas.scale(scale,scale)
        val amber=if(signal)palette.ink else if(dark)0xFFF2B268.toInt() else 0xFF985817.toInt()
        val blue=if(signal)palette.ink else if(dark)0xFF92C7EE.toInt() else 0xFF2F719D.toInt()
        fun line(x1:Float,y1:Float,x2:Float,y2:Float){canvas.drawLine(x1,y1,x2,y2,pen)}
        fun sun(cx:Float,cy:Float,r:Float){
            pen.color=amber;canvas.drawCircle(cx,cy,r,pen)
            for(i in 0 until 8){val a=Math.toRadians(i*45.0);val x=kotlin.math.cos(a).toFloat();val y=kotlin.math.sin(a).toFloat()
                line(cx+x*(r+2),cy+y*(r+2),cx+x*(r+3.3f),cy+y*(r+3.3f))}
        }
        fun cloud(dy:Float=0f){
            pen.color=palette.muted
            val path=android.graphics.Path().apply{
                moveTo(-6.8f,3.8f+dy);cubicTo(-12f,3.8f+dy,-11.2f,-2.8f+dy,-6.7f,-3.3f+dy)
                cubicTo(-6.3f,-9f+dy,1.8f,-9.6f+dy,4.7f,-4f+dy)
                cubicTo(10.6f,-4.5f+dy,12f,3.8f+dy,6f,3.8f+dy);close()
            }
            canvas.drawPath(path,pen)
        }
        when(kind){
            Kind.SUN->sun(0f,0f,4.7f)
            Kind.PARTLY->{sun(-4.2f,-3.6f,2.4f);cloud(3f)}
            Kind.CLOUD->cloud()
            Kind.FOG->{pen.color=palette.muted;for(i in -1..1)line(-8f+i,4f*i,7f-i,4f*i)}
            Kind.RAIN->{cloud(-1.6f);pen.color=blue;for(i in -1..1)line(i*5f+1,5f,i*5f-1,9f)}
            Kind.SNOW->{cloud(-1.6f);pen.color=blue;for(i in -1..1){line(i*5f,5.1f,i*5f,9f);line(i*5f-1.6f,7f,i*5f+1.6f,7f)}}
            Kind.STORM->{cloud(-1.6f);pen.color=amber;line(1f,3f,-2f,6f);line(-2f,6f,1f,6f);line(1f,6f,-1f,10f)}
        }
        canvas.restore()
    }
}
