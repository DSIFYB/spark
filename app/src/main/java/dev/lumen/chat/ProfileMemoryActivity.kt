package dev.lumen.chat

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import java.util.concurrent.Executors

/** Separate, explicit profile-memory management. No network or model calls. */
class ProfileMemoryActivity:Activity(){
    companion object{
        const val REQUEST_CODE=763
        fun intent(context:Context,endpoint:String,dark:Boolean)=Intent(context,ProfileMemoryActivity::class.java)
            .putExtra("endpoint",endpoint).putExtra("dark",dark)
    }
    private lateinit var store:ChatStore
    private lateinit var endpoint:String
    private val worker=Executors.newSingleThreadExecutor()
    private var snapshot:ProfileMemorySnapshot?=null
    private var busy=false
    private var changed=false
    private var status=""
    private var dark=false
    private var scroll:ScrollView?=null
    private val palette get()=SparkVisualStyle.palette(this,dark)
    private val bg get()=palette.bg
    private val ink get()=palette.ink
    private val soft get()=palette.soft
    private val muted get()=palette.muted
    private val accent get()=SparkAccent.color(this,dark,palette.accent)
    private fun tr(ru:String,en:String)=SparkLocale.t(this,ru,en)
    private fun dp(v:Int)=(v*resources.displayMetrics.density+.5f).toInt()
    private fun col()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun shape(color:Int,r:Int=14)=GradientDrawable().apply{setColor(color);cornerRadius=dp(r).toFloat()}
    private fun text(v:String,size:Float=14f,color:Int=ink,bold:Boolean=false)=TextView(this).apply{
        this.text=v;textSize=size;setTextColor(color);includeFontPadding=false
        typeface=if(bold)Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        setLineSpacing(dp(2).toFloat(),1.08f)
    }
    private fun gap(parent:LinearLayout,n:Int){parent.addView(View(this),LinearLayout.LayoutParams(1,dp(n)))}
    private fun btn(v:String,strong:Boolean=false,action:()->Unit)=text(v,14f,if(strong)bg else ink,true).apply{
        minHeight=dp(48);gravity=Gravity.CENTER;setPadding(dp(10),dp(6),dp(10),dp(6))
        background=RippleDrawable(ColorStateList.valueOf(if(dark)0x28FFFFFF else 0x17000000),
            shape(if(strong)ink else soft),shape(Color.WHITE))
        isEnabled=!busy;isFocusable=true;setOnClickListener{if(!busy)action()}
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        store=ChatStore(applicationContext);endpoint=intent.getStringExtra("endpoint").orEmpty()
        if(endpoint.isBlank()){finish();return}
        dark=intent.getBooleanExtra("dark",false)
        load()
    }
    override fun finish(){
        if(changed)setResult(RESULT_OK)
        super.finish()
    }
    override fun onDestroy(){worker.shutdown();super.onDestroy()}
    private fun load(){
        if(busy)return
        busy=true;status=tr("Загружаю…","Loading…");draw()
        worker.execute{
            val result=runCatching{store.profileMemoryFor(endpoint)}
            runOnUiThread{
                if(isDestroyed||isFinishing)return@runOnUiThread
                busy=false
                result.onSuccess{snapshot=it;status=""}.onFailure{
                    snapshot=null;status=tr("Не удалось прочитать память. Записи не удалены.","Could not read memory. Records were not deleted.")
                }
                draw()
            }
        }
    }
    private fun save(expected:ProfileMemorySnapshot,next:ProfileMemorySnapshot){
        if(busy||snapshot!=expected||next==expected)return
        busy=true;status=tr("Сохраняю…","Saving…");draw()
        worker.execute{
            val result=runCatching{store.saveProfileMemoryFor(endpoint,expected,next)}
            runOnUiThread{
                if(isDestroyed||isFinishing)return@runOnUiThread
                busy=false
                if(result.getOrDefault(false)){snapshot=next;changed=true;status=tr("Сохранено","Saved");draw()}
                else{
                    status=tr("Память изменилась или сохранение не удалось. Обновляю список.","Memory changed or save failed. Refreshing the list.")
                    android.widget.Toast.makeText(this,status,android.widget.Toast.LENGTH_SHORT).show()
                    load()
                }
            }
        }
    }
    private fun draw(){
        val offset=scroll?.scrollY?:0
        window.statusBarColor=bg;window.navigationBarColor=bg
        window.decorView.systemUiVisibility=if(dark)0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val root=col().apply{setBackgroundColor(bg);setPadding(dp(16),dp(6),dp(16),dp(8))}
        val header=row()
        header.addView(btn("‹"){finish()}.apply{isEnabled=true;setOnClickListener{finish()};contentDescription=tr("Назад","Back")},LinearLayout.LayoutParams(dp(48),dp(48)))
        header.addView(text(tr("Память профиля","Profile memory"),20f,ink,true).apply{
            setPadding(dp(10),0,0,0);if(android.os.Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
        },LinearLayout.LayoutParams(0,-2,1f));root.addView(header)
        val body=col();val sc=ScrollView(this).apply{overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS;addView(body)}
        scroll=sc;root.addView(sc,LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
        sc.post{if(scroll===sc)sc.scrollTo(0,offset)}
        gap(body,10)
        body.addView(text(tr(
            "Когда память включена, модель может выбрать точный факт из твоего нового сообщения. Факты могут отправляться текущему API в обычных чатах и Agent. Проекты и временные чаты их не получают. Записи остаются на устройстве.",
            "When enabled, the model may select an exact fact from your new message. Facts may be sent to this API in ordinary chats and Agent, never projects or temporary chats. Records stay on this device."),13f,muted))
        if(status.isNotBlank()){gap(body,6);body.addView(text(status,12.5f,muted))}
        val current=snapshot
        if(current==null){gap(body,8);body.addView(btn(tr("Обновить","Refresh")){load()});return}
        gap(body,10)
        val toggle=row().apply{background=shape(soft);setPadding(dp(12),dp(6),dp(8),dp(6));minimumHeight=dp(52)}
        val labels=col()
        labels.addView(text(tr("Использовать память","Use profile memory"),15f,ink,true))
        labels.addView(text(if(current.enabled)tr("Включено · только подтверждённые факты","On · verified facts only")
            else tr("Выключено · записи не отправляются","Off · facts are not sent"),12.5f,muted))
        toggle.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
        val sw=Switch(this).apply{
            minHeight=dp(48);isChecked=current.enabled;isEnabled=!busy;contentDescription=tr("Использовать память","Use profile memory")
            val states=arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf())
            thumbTintList=ColorStateList(states,intArrayOf(bg,ink))
            trackTintList=ColorStateList(states,intArrayOf(accent,muted))
            setOnCheckedChangeListener{_,checked->save(current,current.copy(enabled=checked))}
        }
        toggle.addView(sw);toggle.setOnClickListener{if(!busy)sw.isChecked=!sw.isChecked};body.addView(toggle)
        gap(body,12)
        val heading=row()
        heading.addView(text(tr("Факты","Facts")+" · "+current.facts.size+"/"+ProfileMemorySnapshot.MAX_FACTS,15f,ink,true),LinearLayout.LayoutParams(0,-2,1f))
        heading.addView(btn(tr("Добавить","Add")){edit(current,null)});body.addView(heading)
        if(current.facts.isEmpty())body.addView(text(tr("Пока нет сохранённых фактов.","No saved facts yet."),14f,muted))
        for(fact in current.facts.sortedByDescending{it.updatedAt}){
            gap(body,6)
            val item=col().apply{background=shape(soft);setPadding(dp(12),dp(9),dp(8),dp(4))}
            item.addView(text(fact.text,15f))
            val actions=row()
            actions.addView(text(if(fact.sourceTurn!=null)tr("Из сообщения","From your message") else tr("Изменено вручную","Edited manually"),12f,muted),LinearLayout.LayoutParams(0,-2,1f))
            actions.addView(btn(tr("Изменить","Edit")){edit(current,fact)})
            actions.addView(btn(tr("Удалить","Delete")){save(current,current.copy(facts=current.facts.filterNot{it.id==fact.id}))})
            item.addView(actions);body.addView(item)
        }
        if(current.facts.isNotEmpty()){
            gap(body,10);body.addView(btn(tr("Очистить все факты","Clear all facts")){
                AlertDialog.Builder(this).setTitle(tr("Удалить все факты?","Delete all facts?"))
                    .setMessage(tr("История чатов останется.","Chat history will remain."))
                    .setNegativeButton(tr("Отмена","Cancel"),null)
                    .setPositiveButton(tr("Удалить","Delete")){_,_->save(current,current.copy(facts=emptyList()))}.show()
            })
        }
    }
    private fun edit(current:ProfileMemorySnapshot,fact:ProfileMemoryFact?){
        if(busy)return
        val field=EditText(this).apply{
            minHeight=dp(72);setPadding(dp(14),dp(8),dp(14),dp(8));setText(fact?.text.orEmpty())
            filters=arrayOf(InputFilter.LengthFilter(ProfileMemorySnapshot.MAX_FACT_CHARS))
            setSelection(text.length);setSingleLine(false);hint=tr("Например, предпочитаю краткие ответы","For example, I prefer concise answers")
        }
        val dialog=AlertDialog.Builder(this)
            .setTitle(if(fact==null)tr("Новый факт","New fact") else tr("Изменить факт","Edit fact"))
            .setMessage(tr("Не сохраняй пароли, ключи и чувствительные данные.","Do not store passwords, credentials or sensitive data."))
            .setView(field).setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Сохранить","Save"),null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val content=field.text.toString().trim()
            val other=current.facts.filterNot{it.id==fact?.id}
            if(!ProfileFactPolicy.validManual(content)||other.any{ProfileFactPolicy.same(it.text,content)}||
                other.size>=ProfileMemorySnapshot.MAX_FACTS||other.sumOf{it.text.length}+content.length>ProfileMemorySnapshot.MAX_TOTAL_CHARS){
                field.error=tr("Недопустимый, повторный факт или память заполнена","Invalid, duplicate fact or memory is full");return@setOnClickListener
            }
            val value=fact?.copy(text=content,updatedAt=maxOf(fact.updatedAt,System.currentTimeMillis()),sourceTurn=null)
                ?:ProfileMemoryFact(text=content)
            dialog.dismiss();save(current,current.copy(facts=other+value))
        }
        field.requestFocus()
    }
}
