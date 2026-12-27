package dev.lumen.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.time.LocalDate

class AgentWeatherJobService : JobService() {
    private val ui=Handler(Looper.getMainLooper())
    private var running:WeatherCall?=null
    private var runningParams:JobParameters?=null
    override fun onStartJob(params:JobParameters):Boolean {
        val token=params.extras.getString("token")?:return false
        val s=AgentWeatherStore.schedule(this)?.takeIf{it.token==token}?:return false
        if(AgentWeatherStore.fetching(token))return false
        val now=java.time.ZonedDateTime.now()
        if(!AgentWeatherStore.dueOn(now,s)||!AgentWeatherStore.claimDay(this,s,now.toLocalDate())) {
            // No second request for the same date, even after clock movement.
            ui.post { if(AgentWeatherStore.current(this,s.token)&&!AgentWeatherStore.fetching(s.token)&&!AgentWeatherStore.enqueueCurrent(this,s))
                AgentWeatherStore.saveStatus(this,s.token,"Android не смог назначить следующий запуск. Открой настройки погоды.") }
            return false
        }
        val call=WeatherCall()
        if(!AgentWeatherStore.beginFetch(this,token,call))return false
        // The job ID can be reused by an edited schedule. A later OS stop
        // callback for the old JobParameters must never cancel the new call.
        running?.let{previous->
            previous.cancel();runningParams?.extras?.getString("token")?.let{AgentWeatherStore.endFetch(it,previous)}
        }
        running=call;runningParams=params
        Thread {
            val result=runCatching{AgentWeather.forecast(s.city,call)}
            ui.post {
                if(running!==call||runningParams!==params)return@post
                running=null;runningParams=null
                try{
                    AgentWeatherStore.finishIfCurrent(this,token){
                        result.onSuccess{f->
                            if(AgentWeatherStore.save(this,f,scheduled=true)){
                                AgentWeatherStore.saveStatus(this,token,"Обновлено: "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(f.received)))
                                notifyWeather(f)
                            }else AgentWeatherStore.saveStatus(this,token,"Прогноз получен, но не удалось сохранить. Следующая попытка по расписанию.")
                        }.onFailure{AgentWeatherStore.saveStatus(this,token,"Не удалось обновить прогноз. Следующая попытка по расписанию, без повторного запроса сегодня.")}
                    }
                    jobFinished(params,false)
                    if(AgentWeatherStore.current(this,token)&&!AgentWeatherStore.enqueueCurrent(this,s))AgentWeatherStore.saveStatus(this,token,"Android не смог назначить следующий запуск. Откройте настройки погоды.")
                }finally{AgentWeatherStore.endFetch(token,call)}
            }
        }.start()
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {
        val token=params.extras.getString("token")?:return false
        if(runningParams===params){
            val call=running
            running=null;runningParams=null
            if(call!=null){call.cancel();AgentWeatherStore.endFetch(token,call)}
        }
        // OS reschedule is safe: claimed date prevents another network call today.
        return AgentWeatherStore.current(this,token)
    }
    override fun onDestroy(){
        val call=running;val token=runningParams?.extras?.getString("token")
        running=null;runningParams=null
        if(call!=null){call.cancel();if(token!=null)AgentWeatherStore.endFetch(token,call)}
        super.onDestroy()
    }
    private fun notifyWeather(f:WeatherForecast) {
        try {
            val nm=getSystemService(NotificationManager::class.java)
            if(!nm.areNotificationsEnabled())return
            val channel="spark_weather"
            nm.createNotificationChannel(NotificationChannel(channel,"Прогноз погоды",NotificationManager.IMPORTANCE_DEFAULT))
            val pending=PendingIntent.getActivity(this,483109,Intent(this,AgentWeatherActivity::class.java).putExtra("scheduledWeather",true),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val public=Notification.Builder(this,channel).setSmallIcon(android.R.drawable.ic_menu_today).setContentTitle("Monolith").setContentText("Прогноз обновлён").build()
            val n=Notification.Builder(this,channel).setSmallIcon(android.R.drawable.ic_menu_today)
              .setContentTitle(f.city.name+" · "+weatherDegrees(f.temperature))
              .setContentText(weatherCondition(f.condition)+"  ·  "+weatherDegrees(f.min)+" / "+weatherDegrees(f.max))
              .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(public).setContentIntent(pending).setAutoCancel(true).build()
            nm.notify(483109,n)
        }catch(_:Exception){/* forecast remains available in local store */}
    }
}
