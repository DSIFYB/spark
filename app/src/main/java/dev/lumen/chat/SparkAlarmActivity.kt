package dev.lumen.chat

import android.app.Activity
import android.app.NotificationManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Management of already requested alarms only. New alarms are created from
 * the Agent conversation; the system's next-alarm affordance opens this screen. */
class SparkAlarmActivity:Activity(){
    private fun tr(ru:String,en:String)=SparkLocale.t(this,ru,en)

    private val theme by lazy { runCatching { ChatStore(this).settings().theme }.getOrDefault("system") }
    private val dark:Boolean get()=when(theme){"dark"->true;"light"->false;else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES}
    private val palette get()=SparkVisualStyle.palette(this,dark)
    private val ink:Int get()=palette.ink
    private val bg:Int get()=palette.bg
    private val soft:Int get()=palette.soft
    private val muted:Int get()=palette.muted
    private var expandedPast=false
    private var alarmScroll:ScrollView?=null
    private var restoredOffset=0
    private fun dp(value:Int)=(value*resources.displayMetrics.density+.5f).toInt()
    private fun label(text:String,sp:Float,color:Int=ink)=TextView(this).apply{
        this.text=text;textSize=sp;setTextColor(color);includeFontPadding=false;typeface=SparkTypography.reading(this@SparkAlarmActivity)
        setLineSpacing(dp(2).toFloat(),1.1f)
    }
    private fun column()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun shape(fill:Int)=GradientDrawable().apply{setColor(fill);cornerRadius=dp(14).toFloat()}
    private fun button(title:String,primary:Boolean=false,onTap:()->Unit)=label(title,14f,if(primary)bg else ink).apply{
        typeface=SparkTypography.ui(this@SparkAlarmActivity,700);minHeight=dp(48)
        setPadding(dp(13),dp(8),dp(13),dp(8));gravity=Gravity.CENTER
        background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(if(dark)0x28FFFFFF else 0x17000000),
            shape(if(primary)ink else soft),shape(Color.WHITE))
        isFocusable=true;setOnClickListener{onTap()}
    }
    private fun gap(parent:LinearLayout,n:Int){parent.addView(View(this),LinearLayout.LayoutParams(1,dp(n)))}
    private fun heading(parent:LinearLayout,title:String){
        parent.addView(label(title,13f,muted).apply{
            typeface=SparkTypography.ui(this@SparkAlarmActivity,700);setPadding(dp(2),dp(2),0,dp(6))
            if(android.os.Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
        })
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        expandedPast=savedInstanceState?.getBoolean("alarmPastExpanded")?:false
        restoredOffset=savedInstanceState?.getInt("alarmScrollY")?:0
    }
    override fun onResume(){super.onResume();draw()}
    override fun onSaveInstanceState(outState:Bundle){
        outState.putBoolean("alarmPastExpanded",expandedPast)
        outState.putInt("alarmScrollY",alarmScroll?.scrollY?:restoredOffset)
        super.onSaveInstanceState(outState)
    }
    private fun toast(value:String){Toast.makeText(this,value,Toast.LENGTH_SHORT).show()}
    private fun draw(){
        val offset=alarmScroll?.scrollY?:restoredOffset
        restoredOffset=0
        window.statusBarColor=bg;window.navigationBarColor=bg
        window.decorView.systemUiVisibility=if(dark)0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val gutter=if(resources.configuration.screenWidthDp<320)12 else 16
        val shell=column().apply{setBackgroundColor(bg);setPadding(dp(gutter),dp(8),dp(gutter),dp(8))}
        val header=row()
        header.addView(button("‹"){finish()}.apply{contentDescription=tr("Назад", "Back");background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(if(dark)0x28FFFFFF else 0x17000000),shape(Color.TRANSPARENT),shape(Color.WHITE))},LinearLayout.LayoutParams(dp(48),dp(48)))
        header.addView(label(tr("Будильники", "Alarms"),20f).apply{
            typeface=SparkTypography.ui(this@SparkAlarmActivity,800);setPadding(dp(10),0,0,0)
            if(android.os.Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
        },LinearLayout.LayoutParams(0,-2,1f))
        shell.addView(header,LinearLayout.LayoutParams(-1,-2))
        val body=column().apply{setPadding(0,dp(8),0,dp(14))}
        val scroll=ScrollView(this).apply{
            overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(body,android.view.ViewGroup.LayoutParams(-1,-2))
        }
        alarmScroll=scroll
        shell.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        // Stop is always available, including a ring starting while this
        // screen is already open or when the alarm ledger cannot be read.
        gap(shell,6)
        shell.addView(button(tr("Остановить звонок", "Stop ringing"),true){toast(SparkAlarms.stopPlayback(this).text);draw()},LinearLayout.LayoutParams(-1,-2))
        setContentView(shell)
        scroll.post{if(alarmScroll===scroll)scroll.scrollTo(0,offset)}
        body.addView(label(tr("Добавляй будильники сообщением в Agent. Время — по телефону.", "Add alarms by messaging Agent. Times use your phone's time zone."),13f,muted))
        val access=SparkAlarms.access(this)
        when(access){
            SparkAlarms.Access.EXACT_PERMISSION->{
                gap(body,8);body.addView(label(tr("Android не разрешает точные будильники.", "Android does not allow exact alarms."),13f,muted))
                body.addView(button(tr("Разрешить точные будильники", "Allow exact alarms")){
                    runCatching{startActivity(SparkAlarms.permissionIntent(this))}.onFailure{toast(tr("Открой системный раздел «Будильники и напоминания».", "Open the system Alarms and reminders settings."))}
                },LinearLayout.LayoutParams(-1,-2))
            }
            SparkAlarms.Access.NOTIFICATION_PERMISSION,SparkAlarms.Access.NOTIFICATIONS_BLOCKED->{
                gap(body,8);body.addView(label(tr("Для звонка и остановки нужны уведомления Spark.", "Spark needs notifications to ring and stop alarms."),13f,muted))
                body.addView(button(tr("Разрешить уведомления", "Allow notifications")){
                    if(android.os.Build.VERSION.SDK_INT>=33&&access==SparkAlarms.Access.NOTIFICATION_PERMISSION)
                        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),851)
                    else runCatching{
                        val nm=getSystemService(NotificationManager::class.java)
                        val intent=if(nm.areNotificationsEnabled())SparkAlarms.notificationsIntent(this)
                            else android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,packageName)
                        startActivity(intent)
                    }.onFailure{toast(tr("Открой уведомления Spark в настройках Android.", "Open Spark notifications in Android settings."))}
                },LinearLayout.LayoutParams(-1,-2))
            }
            SparkAlarms.Access.READY->Unit
        }
        gap(body,12)
        val records=runCatching{SparkAlarms.records(this)}.getOrElse{
            body.addView(label(tr("Не удалось прочитать список. Записи не удалены.", "Could not read the list. Existing records were not removed."),14f,muted));return
        }.sortedBy{it.triggerAt}
        val active=records.filter{it.enabled||it.lastRingAt!=null}
        val past=records.filterNot{it in active}.sortedByDescending{it.triggerAt}
        fun record(r:SparkAlarmRecord){
            val names=column()
            names.addView(label(r.summary(SparkLocale.isEnglish(this@SparkAlarmActivity)),15f).apply{typeface=SparkTypography.ui(this@SparkAlarmActivity,700)})
            gap(names,3);names.addView(label(SparkAlarms.status(this,r),12.5f,muted))
            val card=column().apply{background=shape(soft);setPadding(dp(12),dp(8),dp(8),dp(8))}
            if(r.enabled||r.lastRingAt!=null){
                val disable=button(tr("Отключить", "Disable")){
                    val result=runCatching{SparkAlarms.disable(this,r.id)}
                    toast(if(result.getOrDefault(false))tr("Будильник отключён", "Alarm disabled") else tr("Не удалось отключить запись", "Could not disable the alarm"))
                    draw()
                }.apply{contentDescription=tr("Отключить ", "Disable ")+r.summary(SparkLocale.isEnglish(this@SparkAlarmActivity))}
                val narrow=resources.configuration.screenWidthDp<360||resources.configuration.fontScale>1.2f
                if(narrow){
                    card.addView(names,LinearLayout.LayoutParams(-1,-2));gap(card,4)
                    card.addView(disable,LinearLayout.LayoutParams(-1,-2))
                }else{
                    val line=row()
                    line.addView(names,LinearLayout.LayoutParams(0,-2,1f))
                    line.addView(disable,LinearLayout.LayoutParams(-2,-2))
                    card.addView(line,LinearLayout.LayoutParams(-1,-2))
                }
            }else card.addView(names,LinearLayout.LayoutParams(-1,-2))
            body.addView(card,LinearLayout.LayoutParams(-1,-2));gap(body,6)
        }
        if(active.isEmpty()){
            body.addView(label(if(records.isEmpty())tr("Пока нет будильников.", "No alarms yet.") else tr("Нет активных будильников.", "No active alarms."),15f,muted))
            gap(body,8)
        }else{
            heading(body,tr("Активные · ", "Active · ")+active.size)
            active.forEach(::record)
        }
        if(past.isNotEmpty()){
            val toggle=button((if(expandedPast)tr("Скрыть", "Hide") else tr("Прошедшие и отключённые", "Past and disabled"))+" · "+past.size){
                expandedPast=!expandedPast;draw()
            }.apply{
                if(android.os.Build.VERSION.SDK_INT>=30)stateDescription=if(expandedPast)tr("Раскрыто", "Expanded") else tr("Свёрнуто", "Collapsed")
            }
            body.addView(toggle,LinearLayout.LayoutParams(-1,-2));gap(body,6)
            if(expandedPast)past.forEach(::record)
        }
        gap(body,8)
        body.addView(label(tr("Учитываются громкость и режимы Android. При принудительной остановке Spark, запрете уведомлений или отзыве точного доступа звонок не гарантируется.", "Android volume and modes apply. Ringing is not guaranteed after Spark is force-stopped, notifications are blocked, or exact alarm access is revoked."),12f,muted))
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults);if(requestCode==851)draw()
    }
}
