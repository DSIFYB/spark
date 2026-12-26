package dev.lumen.chat

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** The notification's exact playback session, independent of OS callbacks. */
internal class AlarmPlaybackStopFence(private val mint:()->String={java.util.UUID.randomUUID().toString()}) {
    private var token=mint()
    fun uri()="spark-alarm://stop/$token"
    fun matches(value:String?)=value==uri()
    fun retire(){token=mint()}
}
/** Audio belongs to the alarm itself, not the model or an external Clock.
 * The OS alarm stream and DND settings remain authoritative. No fullscreen
 * permission, volume override or endless wake lock. */
class SparkAlarmPlaybackService:Service(){
    private val ui=Handler(Looper.getMainLooper())
    private val claims=LinkedHashSet<AlarmRingClaim>()
    // Notification Stop buttons belong to this playback session. A delayed
    // tap from a retired notification cannot stop a later ringing alarm.
    private val stopFence=AlarmPlaybackStopFence()
    private var ringtone:Ringtone?=null
    private var tone:ToneGenerator?=null
    private var vibration:Vibrator?=null
    private var wake:PowerManager.WakeLock?=null
    private val audio=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private val tick=object:Runnable{
        override fun run(){
            val expired=claims.filter{claim->!runCatching{SparkAlarms.ringValid(this@SparkAlarmPlaybackService,claim)}.getOrDefault(false)}.toSet()
            if(expired.isNotEmpty()){
                runCatching{SparkAlarms.clearRings(this@SparkAlarmPlaybackService,expired)}
                claims.removeAll(expired)
            }
            if(claims.isEmpty()||SparkAlarms.access(this@SparkAlarmPlaybackService)!=SparkAlarms.Access.READY){finish();return}
            val r=ringtone
            if(r!=null){
                if(!runCatching{if(!r.isPlaying)r.play();r.isPlaying}.getOrDefault(false)){
                    runCatching{r.stop()};ringtone=null
                }
            }
            if(ringtone==null){
                if(tone==null)tone=runCatching{ToneGenerator(AudioManager.STREAM_ALARM,80)}.getOrNull()
                runCatching{tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD,700)}
            }
            ui.postDelayed(this,900L)
        }
    }
    private val hardStop=Runnable{finish()}
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent?.action==SparkAlarms.STOP){
            if(stopFence.matches(intent.dataString)&&claims.isNotEmpty())finish()
            else if(claims.isEmpty())stopSelf()
            return START_NOT_STICKY
        }
        if(intent?.action!=SparkAlarms.PLAY){stopSelf();return START_NOT_STICKY}
        val id=intent.getStringExtra(SparkAlarms.ID).orEmpty()
        val at=intent.getLongExtra(SparkAlarms.AT,-1L)
        val claim=AlarmRingClaim(id,at)
        // Every startForegroundService invocation is promoted, even stale
        // ones. The durable claim is still checked before playing anything.
        try{
            SparkAlarms.ensureChannel(this)
            val note=notification()
            if(Build.VERSION.SDK_INT>=34)startForeground(NOTIFICATION_ID,note,ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            else startForeground(NOTIFICATION_ID,note)
        }catch(_:Exception){
            runCatching{SparkAlarms.clearRings(this,setOf(claim))}
            finish();return START_NOT_STICKY
        }
        val allowed=runCatching{SparkAlarms.ringValid(this,claim)&&SparkAlarms.access(this)==SparkAlarms.Access.READY}.getOrDefault(false)
        if(!allowed){
            runCatching{SparkAlarms.clearRings(this,setOf(claim))}
            if(claims.isEmpty())finish()
            return START_NOT_STICKY
        }
        if(!claims.add(claim))return START_NOT_STICKY
        if(claims.size==1){
            takeWakeLock()
            startAudio()
            startVibration()
            ui.post(tick)
            ui.postDelayed(hardStop,120_000L)
        }
        return START_NOT_STICKY
    }
    private fun notification():Notification {
        val open=PendingIntent.getActivity(this,9822,SparkAlarms.managementIntent(this),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop=PendingIntent.getService(this,9823,Intent(this,SparkAlarmPlaybackService::class.java).apply{action=SparkAlarms.STOP;data=android.net.Uri.parse(stopFence.uri())},
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this,SparkAlarms.CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("Будильник Spark")
            .setContentText("Остановить звонок").setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null,"Остановить",stop).build())
            .build()
    }
    private fun takeWakeLock(){
        runCatching{
            wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Spark:alarm")
                .apply{setReferenceCounted(false);acquire(125_000L)}
        }
    }
    private fun startAudio(){
        ringtone=runCatching{
            val uri=RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            RingtoneManager.getRingtone(this,uri)?.apply{
                audioAttributes=audio
                if(Build.VERSION.SDK_INT>=28)isLooping=true
                play()
            }
        }.getOrNull()
        // If a chosen device ringtone is unavailable (e.g. direct boot),
        // tick uses Android's tone generator on the same ALARM stream.
    }
    @Suppress("DEPRECATION")
    private fun startVibration(){
        runCatching{
            vibration=if(Build.VERSION.SDK_INT>=31)getSystemService(VibratorManager::class.java).defaultVibrator
                else getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            vibration?.takeIf{it.hasVibrator()}?.vibrate(VibrationEffect.createWaveform(longArrayOf(0,600,500),0),audio)
        }
    }
    private fun release(){
        ui.removeCallbacks(tick);ui.removeCallbacks(hardStop)
        runCatching{ringtone?.stop()};ringtone=null
        runCatching{tone?.stopTone();tone?.release()};tone=null
        runCatching{vibration?.cancel()};vibration=null
        runCatching{wake?.takeIf{it.isHeld}?.release()};wake=null
        val finished=claims.toSet();claims.clear();stopFence.retire()
        if(finished.isNotEmpty())runCatching{SparkAlarms.clearRings(this,finished)}
    }
    private fun finish(){
        release();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()
    }
    override fun onDestroy(){release();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy()}
    private companion object{const val NOTIFICATION_ID=812098}
}
