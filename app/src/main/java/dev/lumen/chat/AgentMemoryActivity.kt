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
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.net.URI
import java.util.concurrent.Executors

/** A local editor for explicitly saved Agent notes only. It never mines chats,
 * generates facts, calls a model or writes another project's memory. */
class AgentMemoryActivity:Activity(){
    private fun tr(ru:String,en:String)=SparkLocale.t(this,ru,en)

    companion object {
        fun intent(context:Context,endpoint:String,dark:Boolean)=Intent(context,AgentMemoryActivity::class.java).apply{
            putExtra("agent_memory_endpoint",endpoint);putExtra("agent_memory_dark",dark)
        }
    }
    private val worker=Executors.newSingleThreadExecutor()
    private val ui=Handler(Looper.getMainLooper())
    private lateinit var store:ChatStore
    private lateinit var content:LinearLayout
    private lateinit var scroller:ScrollView
    private lateinit var sans:Typeface
    private var endpoint=""
    private var profile:AgentProfile?=null
    private var snapshot:AgentMemorySnapshot?=null
    private var enabled=false
    private var reading=false
    private var writing=false
    private var destroyed=false
    private var problem=""
    private var dark=false
    private var bg=Color.WHITE;private var ink=Color.BLACK;private var muted=0xff666666.toInt();private var soft=0xffeeeeee.toInt()
    private enum class SaveResult { SAVED, BUSY, CONFLICT, FAILED }
    private fun dp(n:Int)=(n*resources.displayMetrics.density+0.5f).toInt()
    private fun ww()=LinearLayout.LayoutParams(-1,-2)
    private fun col()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun bold()=Typeface.create(sans,Typeface.BOLD)
    private fun label(text:String,size:Float=15f,color:Int=ink,face:Typeface=sans)=TextView(this).apply{
        this.text=text;textSize=size;setTextColor(color);typeface=face;setLineSpacing(dp(2).toFloat(),1.08f)
    }
    private fun shape(color:Int,r:Int=16)=GradientDrawable().apply{setColor(color);cornerRadius=dp(r).toFloat()}
    private fun tap(color:Int)=RippleDrawable(ColorStateList.valueOf(if(dark)0x22ffffff else 0x19000000),shape(color),shape(Color.WHITE))
    private fun gap(parent:LinearLayout,n:Int)=parent.addView(View(this),LinearLayout.LayoutParams(1,dp(n)))
    private fun button(text:String,primary:Boolean=false,onTap:()->Unit)=label(text,14f,if(primary)bg else ink,bold()).apply{
        minHeight=dp(48);gravity=Gravity.CENTER;setPadding(dp(9),dp(8),dp(9),dp(8));background=tap(if(primary)ink else soft)
        isFocusable=true;setOnClickListener{onTap()}
    }
    private fun heading(text:String)=label(text,17f,ink,bold()).apply{if(android.os.Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true}
    private fun toast(text:String)=Toast.makeText(this,text,Toast.LENGTH_SHORT).show()
    private fun main(action:()->Unit)=ui.post{if(!destroyed&&!isFinishing)action()}
    private fun normalize(raw:String)=raw.trim().trimEnd('/')
    private fun dialog()=AlertDialog.Builder(this,if(dark)android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)

    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        endpoint=normalize(intent.getStringExtra("agent_memory_endpoint").orEmpty())
        dark=intent.getBooleanExtra("agent_memory_dark",false)
        val palette=SparkVisualStyle.palette(this,dark)
        bg=palette.bg;ink=palette.ink;muted=palette.muted;soft=palette.soft
        window.statusBarColor=bg;window.navigationBarColor=bg
        window.decorView.systemUiVisibility=if(dark)0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        sans=runCatching{Typeface.Builder(assets,SparkDesignTokens.Type.UI_FONT).setFontVariationSettings("'wght' 400").build()}.getOrDefault(Typeface.DEFAULT)
        val root=col().apply{setBackgroundColor(bg)}
        val header=row().apply{setPadding(dp(12),dp(4),dp(12),dp(4))}
        header.addView(button("‹"){onBackPressed()}.apply{contentDescription=tr("Назад", "Back");textSize=25f;setPadding(0,0,0,0)},LinearLayout.LayoutParams(dp(48),dp(48)))
        header.addView(label(tr("Память Agent", "Agent memory"),19f,ink,bold()).apply{gravity=Gravity.CENTER;maxLines=2},LinearLayout.LayoutParams(0,-2,1f))
        header.addView(View(this),LinearLayout.LayoutParams(dp(48),1));root.addView(header,ww())
        scroller=ScrollView(this).apply{isFillViewport=true;clipToPadding=false}
        content=col().apply{setPadding(dp(16),dp(12),dp(16),dp(24))}
        scroller.addView(content,FrameLayout.LayoutParams(-1,-2));root.addView(scroller,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root);load()
    }

    private fun load(){
        if(reading||writing)return
        reading=true;problem="";render()
        worker.execute{
            val result=runCatching{
                if(!::store.isInitialized)store=ChatStore(applicationContext)
                val settings=store.settings()
                check(endpoint.isNotBlank()&&normalize(settings.baseUrl)==endpoint){tr("Подключение изменилось", "Connection changed")}
                val agent=checkNotNull(store.getAgentProfile()){tr("Agent недоступен", "Agent unavailable")}
                Triple(agent,store.agentMemoryFor(endpoint),settings.memoryEnabled)
            }
            main{
                reading=false
                result.onSuccess{(agent,saved,active)->profile=agent;snapshot=saved;enabled=active;problem=""}
                    .onFailure{snapshot=null;profile=null;problem=tr("Не удалось открыть заметки для этого подключения. Вернись в Agent и попробуй снова.", "Could not open notes for this connection. Go back to Agent and try again.")}
                render()
            }
        }
    }

    private fun render(scrollTop:Boolean=false){
        if(!::content.isInitialized)return
        val y=if(scrollTop)0 else scroller.scrollY
        content.removeAllViews()
        content.addView(label(tr("Твои заметки", "Your notes"),24f,ink,bold()),ww());gap(content,5)
        val host=runCatching{URI(endpoint).host}.getOrNull().orEmpty().ifBlank{tr("текущее подключение", "current connection")}
        content.addView(label(tr("Это только заметки, которые ты сам сохранил для Agent. История чата не превращается в сохранённые факты.", "These are notes you saved manually for Agent. Chat history is not converted into saved facts here."),14f,muted),ww());gap(content,8)
        val memoryStatus=if(snapshot==null)host else (if(enabled)tr("Память включена", "Memory on") else tr("Память выключена", "Memory off"))+" · $host"
        content.addView(label(tr("$memoryStatus. При включённой памяти заметки могут передаваться модели в пределах доступного контекста. Не сохраняй ключи и пароли.", "$memoryStatus. When memory is enabled, notes may be sent to the model within the context limit. Do not save keys or passwords."),13f,muted),ww());gap(content,14)
        if(reading&&snapshot==null){content.addView(label(tr("Загружаю заметки…", "Loading notes…"),14f,muted),ww());return}
        if(problem.isNotBlank()){content.addView(label(problem,14f,muted),ww());gap(content,10);content.addView(button(tr("Повторить", "Retry")){load()},ww());return}
        val data=snapshot ?:return
        val noteChars=data.entries.sumOf{it.text.length}
        content.addView(button(tr("+ Добавить заметку", "+ Add note"),true){if(canEdit())editNote(data,null)}.apply{
            isEnabled=!writing&&data.entries.size<AgentMemorySnapshot.MAX_ENTRIES&&noteChars<AgentMemorySnapshot.MAX_NEW_CHARS
            alpha=if(isEnabled)1f else .5f
        },ww());gap(content,8)
        val atLimit=data.entries.size>=AgentMemorySnapshot.MAX_ENTRIES||noteChars>=AgentMemorySnapshot.MAX_NEW_CHARS
        content.addView(label(tr("${data.entries.size} из ${AgentMemorySnapshot.MAX_ENTRIES} · ", "${data.entries.size} of ${AgentMemorySnapshot.MAX_ENTRIES} · ")+if(atLimit)tr("достигнут лимит", "limit reached") else tr("новые заметки сверху", "new notes first"),12f,muted),ww());gap(content,10)
        if(data.entries.isEmpty()){content.addView(label(tr("Отдельных заметок пока нет.", "No separate notes yet."),14f,muted),ww());gap(content,12)}
        data.entries.forEach{entry->
            addCard(entry.text,{openNote(tr("Заметка", "Note"),entry.text){editNote(data,entry)}},{if(canEdit())confirmDelete(data,entry)})
        }
        if(data.legacy.isNotEmpty()){
            gap(content,12);content.addView(heading(tr("Прежняя заметка", "Previous note")),ww());gap(content,5)
            content.addView(label(tr("Исходный ручной текст сохранён целиком; мы не делили его на факты.", "The original manual text is preserved intact; it was not split into facts."),13f,muted),ww());gap(content,8)
            addCard(data.legacy.ifBlank{tr("Пустая заметка", "Empty note")},{openNote(tr("Прежняя заметка", "Previous note"),data.legacy){editLegacy(data)}},{if(canEdit())confirmDelete(data,null)})
        }
        scroller.post{if(!destroyed)scroller.scrollTo(0,y)}
    }
    private fun addCard(text:String,edit:()->Unit,remove:()->Unit){
        val card=col().apply{background=shape(soft,16);setPadding(dp(13),dp(10),dp(13),dp(8))}
        card.addView(label(text,15f).apply{maxLines=5;ellipsize=android.text.TextUtils.TruncateAt.END;setTextIsSelectable(true)},ww());gap(card,6)
        val stacked=resources.configuration.fontScale>=1.65f||resources.configuration.screenWidthDp<300
        val actions=if(stacked)col() else row()
        actions.addView(button(tr("Открыть", "Open")){edit()}.apply{isEnabled=!writing},if(stacked)ww()else LinearLayout.LayoutParams(0,-2,1f))
        if(stacked)gap(actions,6)else actions.addView(View(this),LinearLayout.LayoutParams(dp(8),1))
        actions.addView(button(tr("Удалить", "Delete")){remove()}.apply{isEnabled=!writing},if(stacked)ww()else LinearLayout.LayoutParams(0,-2,1f));card.addView(actions,ww())
        content.addView(card,ww());gap(content,9)
    }
    private fun canEdit():Boolean {
        if(reading||writing)return false
        val agent=profile ?:return false
        if(GenerationCoordinator.isBusy(agent.chatId)){toast(tr("Agent ещё отвечает. Заметки можно изменить после ответа.", "Agent is still responding. You can edit notes after the response."));return false}
        return true
    }
    /** Viewing remains available while Agent answers. Only writing must wait. */
    private fun openNote(title:String,text:String,edit:()->Unit){
        val agent=profile ?:return
        if(!GenerationCoordinator.isBusy(agent.chatId)){edit();return}
        val read=ScrollView(this).apply{
            addView(col().apply{
                setPadding(dp(20),dp(10),dp(20),dp(12))
                addView(label(text.ifBlank{tr("Пустая заметка", "Empty note")}).apply{setTextIsSelectable(true)},ww())
                gap(this,12);addView(label(tr("Изменить можно после ответа Agent.", "You can edit after Agent responds."),13f,muted),ww())
            },FrameLayout.LayoutParams(-1,-2))
        }
        dialog().setTitle(title).setView(read).setPositiveButton(tr("Закрыть", "Close"),null).show()
    }
    private fun editNote(data:AgentMemorySnapshot,entry:AgentMemoryEntry?){
        val initial=entry?.text.orEmpty()
        editor(if(entry==null)tr("Новая заметка", "New note") else tr("Изменить заметку", "Edit note"),initial,AgentMemorySnapshot.MAX_ENTRY_CHARS,data){value->
            val text=value.trim().takeIf{it.isNotBlank()}?:throw IllegalArgumentException(tr("Напиши текст заметки", "Write a note"))
            val now=System.currentTimeMillis()
            val records=if(entry==null)listOf(AgentMemoryEntry(newLocalId(),text,now,now))+data.entries
                else data.entries.map{if(it.id==entry.id)it.copy(text=text,updatedAt=maxOf(it.updatedAt,now))else it}
            require(records.size<=AgentMemorySnapshot.MAX_ENTRIES&&records.sumOf{it.text.length}<=AgentMemorySnapshot.MAX_NEW_CHARS){tr("Достигнут общий лимит заметок", "Total note limit reached")}
            data.copy(entries=records)
        }
    }
    private fun editLegacy(data:AgentMemorySnapshot)=editor(tr("Прежняя заметка", "Previous note"),data.legacy,AgentMemorySnapshot.MAX_LEGACY_CHARS,data){value->data.copy(legacy=value)}
    private fun editor(title:String,initial:String,maxChars:Int,expected:AgentMemorySnapshot,update:(String)->AgentMemorySnapshot){
        val box=EditText(this).apply{setText(initial);setSelection(text.length);setTextColor(ink);setHintTextColor(muted);hint=tr("Текст заметки", "Note text");typeface=sans;textSize=16f
            minLines=3;maxLines=10;gravity=Gravity.TOP or Gravity.START;setPadding(dp(12),dp(10),dp(12),dp(10));background=shape(soft);setSingleLine(false)
            contentDescription=tr("Текст заметки", "Note text")}
        val layout=col().apply{setPadding(dp(16),dp(6),dp(16),dp(6));addView(box,ww())}
        val dlg=dialog().setTitle(title).setView(layout).setNegativeButton(tr("Отмена", "Cancel"),null).setPositiveButton(tr("Сохранить", "Save"),null).create()
        dlg.setOnShowListener{
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                if(!canEdit())return@setOnClickListener
                val raw=box.text.toString()
                if(!AgentMemorySnapshot.validText(raw,maxChars)){box.error=tr("Допустимо до $maxChars символов обычного текста", "Up to $maxChars characters of plain text");return@setOnClickListener}
                val next=runCatching{update(raw)}.getOrElse{box.error=it.message?:tr("Некорректная заметка", "Invalid note");return@setOnClickListener}
                val positive=dlg.getButton(AlertDialog.BUTTON_POSITIVE);val negative=dlg.getButton(AlertDialog.BUTTON_NEGATIVE)
                positive.isEnabled=false;negative.isEnabled=false;dlg.setCancelable(false)
                save(expected,next){result->
                    if(result==SaveResult.SAVED)dlg.dismiss()else{
                        positive.isEnabled=result!=SaveResult.CONFLICT
                        negative.isEnabled=true;dlg.setCancelable(true)
                    }
                }
            }
        }
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dlg.show()
    }
    private fun confirmDelete(data:AgentMemorySnapshot,entry:AgentMemoryEntry?){
        dialog().setTitle(if(entry==null)tr("Удалить прежнюю заметку?", "Delete previous note?") else tr("Удалить заметку?", "Delete note?"))
            .setMessage(tr("Эта запись исчезнет из памяти Agent. История чата и остальные заметки останутся.", "This entry will be removed from Agent memory. Chat history and other notes will remain."))
            .setNegativeButton(tr("Отмена", "Cancel"),null).setPositiveButton(tr("Удалить", "Delete")){_,_->
                if(canEdit())save(data,if(entry==null)data.copy(legacy="")else data.copy(entries=data.entries.filterNot{it.id==entry.id})){ }
            }.show()
    }
    private fun save(expected:AgentMemorySnapshot,value:AgentMemorySnapshot,completed:(SaveResult)->Unit){
        if(!canEdit()){completed(SaveResult.BUSY);return}
        val agent=profile ?:return;writing=true;render()
        worker.execute{
            val result=runCatching{
                var saved=false
                val idle=GenerationCoordinator.mutateIfIdle(listOf(agent.chatId)){
                    saved=store.saveAgentMemoryFor(endpoint,expected,value)
                }
                if(!idle)SaveResult.BUSY else if(saved)SaveResult.SAVED else SaveResult.CONFLICT
            }
            main{
                writing=false
                val outcome=result.getOrDefault(SaveResult.FAILED)
                when(outcome){
                    SaveResult.SAVED->{snapshot=value;setResult(RESULT_OK);render(scrollTop=true)}
                    SaveResult.BUSY->{toast(tr("Agent отвечает. Изменения не сохранены.", "Agent is responding. Changes were not saved."));render()}
                    SaveResult.CONFLICT->{toast(tr("Заметки или подключение изменились. Скопируй правку и открой запись заново.", "Notes or the connection changed. Copy your edit and open the note again."));load()}
                    SaveResult.FAILED->{toast(tr("Не удалось подтвердить сохранение. Проверь заметки.", "Could not confirm saving. Check your notes."));load()}
                }
                completed(outcome)
            }
        }
    }
    override fun onBackPressed(){if(writing){toast(tr("Сохраняю заметку", "Saving note"));return};super.onBackPressed()}
    override fun onDestroy(){destroyed=true;worker.shutdown();ui.removeCallbacksAndMessages(null);super.onDestroy()}
}
