package dev.lumen.chat

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class AgentWeatherActivity:Activity() {
    private fun tr(ru:String,en:String)=SparkLocale.t(this,ru,en)

    private var pending:WeatherCall?=null
    private var dead=false
    private lateinit var root:LinearLayout
    private lateinit var status:TextView
    private lateinit var results:LinearLayout
    private lateinit var card:LinearLayout
    private lateinit var scheduleCard:LinearLayout
    private lateinit var query:EditText
    private lateinit var type:Typeface
    private var dark=false
    private var ink=Color.BLACK
    private var bg=Color.WHITE
    private var surface=0xffeeeeee.toInt()
    private var muted=0xff646464.toInt()
    private var selected:WeatherCity?=null
    private var chosenDays=WeatherRecurrence.DAILY
    private var chosenHour=8
    private var chosenMinute=0
    private var configureOnly=false
    private var suppressCityWatch=false
    private var resolvedQuery:String?=null
    private companion object {
        const val STATE_QUERY="weather.query"
        const val STATE_CITY="weather.city"
        const val STATE_HOUR="weather.hour"
        const val STATE_MINUTE="weather.minute"
        const val STATE_DAYS="weather.days"
        const val STATE_IN_FLIGHT="weather.inFlight"
    }
    private fun dp(n:Int)=(n*resources.displayMetrics.density+0.5f).toInt()
    private fun round(c:Int,r:Int=20)=GradientDrawable().apply{setColor(c);cornerRadius=dp(r).toFloat()}
    private fun column()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun label(s:String,size:Float=15f,color:Int=ink,bold:Boolean=false)=TextView(this).apply{ text=s;textSize=size;setTextColor(color);includeFontPadding=false;typeface=if(bold)SparkTypography.ui(this@AgentWeatherActivity,700)else SparkTypography.reading(this@AgentWeatherActivity);setLineSpacing(dp(2).toFloat(),1.08f) }
    private fun rowButton(s:String,primary:Boolean=false,onTap:()->Unit)=label(s,15f,if(primary)bg else ink,true).apply {
        gravity=Gravity.CENTER;minHeight=dp(48);setPadding(dp(13),dp(10),dp(13),dp(10))
        background=RippleDrawable(ColorStateList.valueOf(if(dark)0x22ffffff else 0x19000000),round(if(primary)ink else surface,16),null)
        isClickable=true;isFocusable=true;setOnClickListener{onTap()}
        layoutParams=LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8)}
    }
    private fun section(c:LinearLayout){c.setPadding(dp(18),dp(18),dp(18),dp(18));c.background=round(surface);c.layoutParams=LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(14)};root.addView(c)}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        dark=intent.getBooleanExtra("darkMode",(resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES)
        val palette=SparkVisualStyle.palette(this,dark)
        ink=palette.ink;bg=palette.bg;surface=palette.soft;muted=palette.mutedOnSoft
        window.statusBarColor=bg;window.navigationBarColor=bg;window.decorView.systemUiVisibility=if(dark)0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        type=SparkTypography.ui(this)
        configureOnly=intent.hasExtra("prefillCity")
        val existing=AgentWeatherStore.schedule(this)
        selected=(if(intent.getBooleanExtra("scheduledWeather",false))existing?.city else null)?:AgentWeatherStore.city(this)
        val prefillCity=intent.getStringExtra("prefillCity")?.takeIf{it.isNotBlank()}?.let{WeatherIntent.cityParts(it)}
            ?.let{(name,qualifiers)->(listOf(name)+qualifiers).joinToString(", ")}
        chosenHour=savedInstanceState?.getInt(STATE_HOUR,-1)?.takeIf{it in 0..23}?:intent.getIntExtra("prefillHour",-1).takeIf{it in 0..23}?:existing?.hour?:8
        chosenMinute=savedInstanceState?.getInt(STATE_MINUTE,-1)?.takeIf{it in 0..59}?:intent.getIntExtra("prefillMinute",-1).takeIf{it in 0..59}?:existing?.minute?:0
        chosenDays=savedInstanceState?.getInt(STATE_DAYS,0)?.takeIf(WeatherRecurrence::valid)?:intent.getIntExtra("prefillWeekdays",0).takeIf(WeatherRecurrence::valid)?:existing?.weekdaysMask?:WeatherRecurrence.DAILY
        // A newly specified place is resolved from its complete name + region,
        // never silently substituted with the previous city's matching name.
        if(prefillCity!=null)selected=null
        val restoredQuery=savedInstanceState?.getString(STATE_QUERY)?.take(180)
        if(restoredQuery!=null){
            // The input may be unconfirmed. Restore only a city actually chosen
            // for that exact input, never a default or an untrusted typed value.
            selected=savedInstanceState?.getString(STATE_CITY)?.takeIf{it.length<=4096}
                ?.let{runCatching{WeatherCity.parse(org.json.JSONObject(it))}.getOrNull()}
        }
        val scroll=ScrollView(this).apply{setBackgroundColor(bg);isFillViewport=true}
        root=column().apply{setPadding(dp(20),dp(10),dp(20),dp(36))}
        scroll.addView(root);setContentView(scroll)
        val back=label(tr("‹   Агент", "‹   Agent"),17f,ink,true).apply{minHeight=dp(48);gravity=Gravity.CENTER_VERTICAL;setOnClickListener{finish()};isFocusable=true;contentDescription=tr("Назад", "Back")}
        root.addView(back);root.addView(label(if(configureOnly)tr("Регулярный прогноз", "Scheduled forecast") else tr("Погода", "Weather"),26f,ink,true))
        root.addView(label(if(configureOnly)tr("Проверь город и время, затем подтверди расписание.", "Check the city and time, then confirm the schedule.") else tr("Прогноз без запросов к модели. Только выбранное место, без GPS.", "Forecast without model requests. Only the selected location, no GPS."),14f,muted))
        query=EditText(this).apply{hint=tr("Город, регион (если нужен)", "City, region (if needed)");setTextColor(ink);setHintTextColor(muted);typeface=type;setSingleLine(true);filters=arrayOf(InputFilter.LengthFilter(180));imeOptions=EditorInfo.IME_ACTION_SEARCH;textSize=16f;background=round(surface,14);setPadding(dp(16),dp(10),dp(16),dp(10));minHeight=dp(48)}
        query.setText(restoredQuery?:prefillCity?:selected?.label.orEmpty())
        resolvedQuery=selected?.let{query.text.toString()}
        root.addView(query,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(14)})
        root.addView(rowButton(if(configureOnly)tr("Найти город", "Find city") else tr("Найти город и прогноз", "Find city and forecast")){search()})
        status=label("",14f,muted).apply{setPadding(0,dp(9),0,dp(5));accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
        if(savedInstanceState?.getBoolean(STATE_IN_FLIGHT)==true)status.text=
            if(selected==null)tr("Поиск был прерван. Можно повторить.", "Search interrupted. You can try again.") else tr("Получение прогноза прервано. Можно обновить прогноз.", "Forecast was interrupted. You can refresh it.")
        root.addView(status);results=column();root.addView(results)
        card=column();scheduleCard=column()
        if(configureOnly){section(scheduleCard)}else{
            section(card)
            root.addView(rowButton(tr("Обновить прогноз", "Refresh forecast")){selected?.let{load(it)}?:run{status.text=tr("Сначала выбери город.", "Choose a city first.")}})
            section(scheduleCard)
        }
        root.addView(label(tr("Open-Meteo · CC BY 4.0 · GeoNames. Бесплатный API только для личного некоммерческого использования. Сервис может быть временно недоступен.", "Open-Meteo · CC BY 4.0 · GeoNames. Free API for personal, non-commercial use only. The service may be temporarily unavailable."),12f,muted).apply{setPadding(0,dp(20),0,0)})
        query.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){}
            override fun afterTextChanged(s:Editable?){
                if(suppressCityWatch)return
                if(resolvedQuery!=s?.toString()){
                    // Editing the field invalidates the previously chosen city and any
                    // pending result. A late reply cannot schedule the old city.
                    val needsUpdate=selected!=null||pending!=null||results.childCount>0
                    val old=pending;pending=null;old?.cancel()
                    selected=null;resolvedQuery=null;results.removeAllViews()
                    status.text=tr("Найди новый город по названию.", "Find a new city by name.")
                    if(needsUpdate){renderForecast();renderSchedule()}
                }
            }
        })
        query.setOnEditorActionListener{_,action,event->
            if(action==EditorInfo.IME_ACTION_SEARCH||(event?.keyCode==android.view.KeyEvent.KEYCODE_ENTER&&event.action==android.view.KeyEvent.ACTION_UP)){search();true}else false
        }
        renderForecast();renderSchedule()
        // The user explicitly requested this city when opening the schedule form.
        // Resolve once; no forecast or scheduling call until the actual confirmation.
        if(restoredQuery==null&&configureOnly&&prefillCity!=null)search()
    }
    private fun selectCity(city:WeatherCity){
        selected=city;suppressCityWatch=true
        try{query.setText(city.label);query.setSelection(query.text.length)}finally{suppressCityWatch=false}
        resolvedQuery=query.text.toString();results.removeAllViews()
        status.text=tr("Выбран город: ${city.label}", "Selected city: ${city.label}")
        if(!configureOnly)AgentWeatherStore.select(this,city)
        renderForecast();renderSchedule()
        // Explicit search/selection on the forecast screen means show its real
        // forecast. Schedule configuration must not fetch a forecast by itself.
        if(!configureOnly)load(city)
    }
    private fun search(){
        if(pending!=null){status.text=tr("Поиск уже выполняется.", "Search is already running.");return}
        val entered=query.text.toString().trim()
        val parts=WeatherIntent.cityParts(entered)?:run{status.text=tr("Укажи название города и, если нужно, регион через запятую.", "Enter the city and region if needed, separated by a comma.");return}
        selected?.takeIf{resolvedQuery==query.text.toString()}?.let{city->
            if(configureOnly)status.text=tr("Город уже выбран.", "City already selected.") else load(city)
            return
        }
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(query.windowToken,0)
        selected=null;resolvedQuery=null;results.removeAllViews();status.text=tr("Ищу город…", "Finding city…");renderForecast();renderSchedule()
        // The geocoding API receives only the validated city name; qualifiers are matched locally.
        perform({call->AgentWeather.parseCities(call.get(AgentWeather.searchUrl(parts.first,count=20)))}){items->
            if(query.text.toString().trim()!=entered)return@perform
            val ranked=WeatherCityRanking.rank(parts.first,parts.second,items)
            ranked.selected?.let{city->selectCity(city);return@perform}
            status.text=when{ranked.qualifierMismatch->tr("Город не найден в указанном регионе или стране. Уточни место.", "City not found in the selected region or country. Specify the location.");ranked.unresolvedSameLabel->tr("Уточни район или соседний город.", "Specify the district or a nearby city.");ranked.suggestions.isEmpty()->tr("Город не найден. Проверь название или регион.", "City not found. Check name or region.");else->tr("Выбери нужный город.", "Choose the correct city.")}
            ranked.suggestions.forEach{city->results.addView(rowButton(city.label){selectCity(city)})}
            renderSchedule()
        }
    }
    override fun onSaveInstanceState(outState:Bundle){
        super.onSaveInstanceState(outState)
        if(!::query.isInitialized)return
        val text=query.text.toString().take(180)
        outState.putString(STATE_QUERY,text)
        selected?.takeIf{resolvedQuery==text}?.let{outState.putString(STATE_CITY,it.json().toString())}
        outState.putInt(STATE_HOUR,chosenHour);outState.putInt(STATE_MINUTE,chosenMinute);outState.putInt(STATE_DAYS,chosenDays)
        outState.putBoolean(STATE_IN_FLIGHT,pending!=null)
    }
    private fun load(city:WeatherCity){
        if(pending!=null){status.text=tr("Дождитесь текущего запроса.", "Wait for the current request.");return}
        status.text=tr("Получаю прогноз…", "Fetching forecast…")
        perform({call->AgentWeather.forecast(city,call)}){value->
            if(selected?.id!=city.id)return@perform
            if(AgentWeatherStore.save(this,value)){
                status.text=tr("Прогноз обновлён", "Forecast refreshed");renderForecast()
            }else{
                // The live provider result is still useful on this screen even
                // if storage failed. Do not label an older cache as refreshed.
                status.text=tr("Прогноз получен, но не сохранён.", "Forecast received, but not saved.")
                card.removeAllViews();card.setPadding(0,0,0,0)
                card.addView(WeatherForecastCard.make(this,value,dark,type))
            }
        }
    }
    private fun <T> perform(block:(WeatherCall)->T,success:(T)->Unit){
        val call=WeatherCall();pending=call;renderSchedule()
        Thread{
            val r=runCatching{block(call)}
            runOnUiThread{
                if(dead||pending!==call)return@runOnUiThread
                pending=null
                r.onSuccess(success).onFailure{status.text=(it as? WeatherProviderFailure)?.safeMessage?:tr("Open-Meteo не ответил. Проверь интернет и повтори запрос.", "Open-Meteo did not respond. Check your connection and try again.")}
                renderSchedule()
            }
        }.start()
    }
    private fun renderForecast(){
        if(configureOnly)return
        card.removeAllViews();card.setPadding(dp(18),dp(18),dp(18),dp(18))
        val city=selected;if(city==null){card.addView(label(tr("Место не выбрано", "Location not selected"),20f,ink,true));return}
        val f=AgentWeatherStore.forecast(this,city)
        if(f==null){card.addView(label(city.label,17f,ink,true));card.addView(label(tr("Прогноз ещё не получен.", "Forecast not yet available."),15f,muted));return}
        card.setPadding(0,0,0,0)
        card.addView(WeatherForecastCard.make(this,f,dark,type))
    }
    private fun timeText(hour:Int,minute:Int)=String.format(Locale.ROOT,"%02d:%02d",hour,minute)
    private fun renderSchedule(){
        scheduleCard.removeAllViews();val existing=AgentWeatherStore.schedule(this)
        if(!configureOnly)scheduleCard.addView(label(tr("Регулярный прогноз", "Scheduled forecast"),20f,ink,true))
        if(existing!=null){
            scheduleCard.addView(label(tr("Сейчас: ${existing.city.label} · ${WeatherRecurrence.label(existing.weekdaysMask)} в ${timeText(existing.hour,existing.minute)}", "Current: ${existing.city.label} · ${WeatherRecurrence.label(existing.weekdaysMask,true)} at ${timeText(existing.hour,existing.minute)}"),15f,ink,true))
            scheduleCard.addView(label(if(AgentWeatherStore.pending(this))tr("Запуск назначен Android", "Scheduled by Android") else tr("Запуск не назначен. Можно назначить заново.", "Not scheduled. You can schedule it again."),13f,muted))
            AgentWeatherStore.status(this)?.let{scheduleCard.addView(label(it,13f,muted))}
        }
        val city=selected
        scheduleCard.addView(label(if(city==null)tr("Город пока не выбран", "No city selected yet") else tr("Город: ${city.label}", "City: ${city.label}"),15f,ink,true).apply{setPadding(0,dp(9),0,0)})
        scheduleCard.addView(rowButton(tr("Время · ${timeText(chosenHour,chosenMinute)}", "Time · ${timeText(chosenHour,chosenMinute)}")){
            TimePickerDialog(this,{_,h,m->chosenHour=h;chosenMinute=m;renderSchedule()},chosenHour,chosenMinute,true).show()
        })
        scheduleCard.addView(rowButton(tr("Дни · ${WeatherRecurrence.label(chosenDays)}","Days · ${WeatherRecurrence.label(chosenDays,true)}")){
            val labels=if(SparkLocale.isEnglish(this))arrayOf("Mon","Tue","Wed","Thu","Fri","Sat","Sun") else arrayOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс")
            val checks=BooleanArray(7){chosenDays and (1 shl it)!=0}
            android.app.AlertDialog.Builder(this).setTitle(tr("Дни недели","Days of week"))
                .setMultiChoiceItems(labels,checks){_,index,checked->checks[index]=checked}
                .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Готово","Done")){_,_->
                    val mask=checks.indices.filter{checks[it]}.fold(0){acc,i->acc or (1 shl i)}
                    if(WeatherRecurrence.valid(mask)){chosenDays=mask;renderSchedule()}else status.text=tr("Выбери хотя бы один день","Select at least one day")
                }.show()
        })
        // The visible primary action is the single explicit confirmation. No
        // invisible scheduling, no second redundant dialog, and any replacement is named.
        val unchanged=existing!=null&&city?.id==existing.city.id&&chosenHour==existing.hour&&chosenMinute==existing.minute&&chosenDays==existing.weekdaysMask
        val assigned=unchanged&&AgentWeatherStore.pending(this)
        scheduleCard.addView(label(tr("Open-Meteo будет получать прогноз для этого города в выбранные дни, без запроса к модели. Время приблизительное: Android может задержать запуск.", "Open-Meteo will retrieve a forecast for this city on the selected days without calling a model. Timing is approximate; Android may delay the job."),13f,muted).apply{setPadding(0,dp(10),0,0)})
        val action=when{assigned->tr("Готово", "Done");unchanged->tr("Назначить заново", "Schedule again");existing!=null->tr("Заменить расписание прогноза", "Replace forecast schedule");else->tr("Включить прогноз по расписанию", "Enable scheduled forecast")}
        val confirm=rowButton(action,true){
            if(assigned){finish();return@rowButton}
            val target=selected?:return@rowButton
            if(pending!=null)return@rowButton
            if(AgentWeatherStore.enableIfCurrent(this,existing,target,chosenHour,chosenMinute,newLocalId(),chosenDays)){
                status.text=tr("Расписание включено на ${timeText(chosenHour,chosenMinute)}.", "Scheduled for ${timeText(chosenHour,chosenMinute)}.")
                if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),603)
                else if(!getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled())status.text=tr("Расписание включено. Уведомления отключены Android; прогноз останется в приложении.", "Schedule enabled. Android notifications are off; the forecast stays in the app.")
                else if(configureOnly){finish();return@rowButton}
            }else status.text=tr("Android не назначил расписание. Попробуй ещё раз.", "Android did not schedule the task. Try again.")
            renderSchedule()
        }.apply{isEnabled=city!=null&&pending==null;alpha=if(isEnabled)1f else .45f}
        scheduleCard.addView(confirm)
        if(existing!=null)scheduleCard.addView(rowButton(tr("Отменить расписание", "Cancel schedule")){
            status.text=if(AgentWeatherStore.disableIfCurrent(this,existing))tr("Расписание отменено.", "Schedule cancelled.") else tr("Не удалось подтвердить отмену. Проверь расписание.", "Could not confirm cancellation. Check the schedule.");renderSchedule()
        })
        if(!getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled())scheduleCard.addView(label(tr("Уведомления отключены в Android. Результат останется в приложении.", "Notifications are disabled in Android. The result remains in the app."),12f,muted))
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==603&&!dead&&::scheduleCard.isInitialized){
            status.text=if(grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED)tr("Расписание включено, уведомления разрешены.", "Schedule enabled, notifications allowed.") else tr("Расписание включено. Без разрешения Android прогноз будет сохранён в приложении без уведомления.", "Schedule enabled. Without Android permission, the forecast is saved in the app without a notification.")
            if(configureOnly&&grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED)finish()else renderSchedule()
        }
    }
    override fun onResume(){super.onResume();if(::card.isInitialized){renderForecast();renderSchedule()}}
    override fun onDestroy(){dead=true;pending?.cancel();pending=null;super.onDestroy()}
}
