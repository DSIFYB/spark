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
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** Local skill library and explicit picker, not an automation or model runner. */
class SkillActivity:Activity(){
    private fun tr(ru:String,en:String)=SparkLocale.t(this,ru,en)

    companion object {
        const val REQUEST_CODE=78
        private const val CHAT="skill_chat_id"
        fun intent(context:Context,chatId:String,dark:Boolean)=Intent(context,SkillActivity::class.java).apply{
            putExtra(CHAT,chatId);putExtra("dark",dark)
        }
        internal fun selection(data:Intent?):SkillSelection? {
            data?:return null
            val chat=data.getStringExtra(CHAT)?.takeIf(SkillStore::validId)?:return null
            val entry=SparkSkill(data.getStringExtra("skill_id")?:return null,
                data.getStringExtra("skill_name")?:return null,data.getStringExtra("skill_description")?:return null,
                data.getStringExtra("skill_body")?:return null)
            return SkillSelection(chat,entry).takeIf{SkillStore.valid(entry)}
        }
    }
    private data class EditBuffer(val revision:Long,val id:String?,val original:SparkSkill?,
                                  val name:String,val description:String,val body:String)
    private val worker=Executors.newSingleThreadExecutor()
    private val ui=Handler(Looper.getMainLooper())
    private lateinit var store:SkillStore
    private lateinit var sans:Typeface
    private lateinit var content:LinearLayout
    private lateinit var title:TextView
    private lateinit var createAction:Button
    private lateinit var scroll:ScrollView
    private var nameField:EditText?=null;private var descriptionField:EditText?=null;private var bodyField:EditText?=null
    private var chatId="";private var dark=false;private var disposed=false;private var busy=false
    private var snapshot:SkillSnapshot?=null;private var edit:EditBuffer?=null;private var problem=""
    private var bg=Color.WHITE;private var ink=Color.BLACK;private var muted=0xff606060.toInt();private var soft=0xfff0f0ef.toInt()
    private fun dp(n:Int)=(n*resources.displayMetrics.density+0.5f).toInt()
    private fun ww()=LinearLayout.LayoutParams(-1,-2)
    private fun col()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun bold()=Typeface.create(sans,Typeface.BOLD)
    private fun label(text:String,size:Float=15f,color:Int=ink,face:Typeface=sans)=TextView(this).apply{
        this.text=text;textSize=size;setTextColor(color);typeface=face;setLineSpacing(dp(2).toFloat(),1.08f)
    }
    private fun shape(color:Int,r:Int=15)=GradientDrawable().apply{setColor(color);cornerRadius=dp(r).toFloat()}
    private fun ripple(color:Int)=RippleDrawable(ColorStateList.valueOf(if(dark)0x22ffffff else 0x19000000),shape(color),shape(Color.WHITE))
    private fun gap(parent:LinearLayout,n:Int)=parent.addView(View(this),LinearLayout.LayoutParams(1,dp(n)))
    private fun button(text:String,primary:Boolean=false,onTap:()->Unit)=Button(this).apply{
        this.text=text;isAllCaps=false;textSize=14f;typeface=bold();minHeight=dp(48);minimumHeight=dp(48)
        setTextColor(if(primary)bg else ink);background=ripple(if(primary)ink else soft);setPadding(dp(9),dp(8),dp(9),dp(8))
        setOnClickListener{if(!busy)onTap()}
    }
    private fun dialog()=AlertDialog.Builder(this,if(dark)android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
    private fun toast(text:String)=Toast.makeText(this,text,Toast.LENGTH_SHORT).show()
    private fun main(action:()->Unit){ui.post{if(!disposed&&!isFinishing)action()}}

    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        chatId=intent.getStringExtra(CHAT).orEmpty()
        if(!SkillStore.validId(chatId)){finish();return}
        store=SkillStore(applicationContext);dark=intent.getBooleanExtra("dark",false)
        val palette=SparkVisualStyle.palette(this,dark)
        bg=palette.bg;ink=palette.ink;muted=palette.muted;soft=palette.soft
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.statusBarColor=bg;window.navigationBarColor=bg
        window.decorView.systemUiVisibility=if(dark)0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        sans=runCatching{Typeface.Builder(assets,SparkDesignTokens.Type.UI_FONT).setFontVariationSettings("'wght' 400").build()}.getOrDefault(Typeface.DEFAULT)
        val root=col().apply{setBackgroundColor(bg)}
        val header=row().apply{setPadding(dp(8),0,dp(8),0)}
        header.addView(button("‹"){onBackPressed()}.apply{contentDescription=tr("Назад", "Back");textSize=23f;background=ripple(bg);setPadding(0,0,0,0)},LinearLayout.LayoutParams(dp(48),dp(48)))
        title=label(tr("Навыки", "Skills"),18f,ink,bold()).apply{gravity=Gravity.CENTER;maxLines=2}
        header.addView(title,LinearLayout.LayoutParams(0,-2,1f))
        createAction=button("+"){
            val list=snapshot?:return@button
            if(edit==null&&list.entries.size<SkillStore.MAX_SKILLS){edit=EditBuffer(list.revision,null,null,"","","");problem="";render();scroll.scrollTo(0,0)}
        }.apply{contentDescription=tr("Создать навык", "Create skill");textSize=22f;background=ripple(bg);setPadding(0,0,0,0)}
        header.addView(createAction,LinearLayout.LayoutParams(dp(48),dp(48)));root.addView(header,ww())
        scroll=ScrollView(this).apply{isFillViewport=true;clipToPadding=false}
        content=col().apply{val edge=if(resources.configuration.screenWidthDp<320)12 else 16;setPadding(dp(edge),dp(8),dp(edge),dp(16))}
        scroll.addView(content,FrameLayout.LayoutParams(-1,-2));root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
        // Keep only the explicit unsaved editor text in normal Android instance state.
        savedInstanceState?.takeIf{it.getBoolean("editing")}?.let{state->
            val id=state.getString("id")?.takeIf(SkillStore::validId)
            val original=if(id==null)null else SparkSkill(id,state.getString("original_name").orEmpty(),
                state.getString("original_description").orEmpty(),state.getString("original_body").orEmpty()).takeIf(SkillStore::valid)
            edit=EditBuffer(state.getLong("revision"),id,original,state.getString("name").orEmpty().take(SkillStore.MAX_NAME),
                state.getString("description").orEmpty().take(SkillStore.MAX_DESCRIPTION),state.getString("body").orEmpty().take(SkillStore.MAX_BODY))
        }
        load()
    }
    private fun capture():EditBuffer?=edit?.let{buffer->buffer.copy(name=nameField?.text?.toString()?:buffer.name,
        description=descriptionField?.text?.toString()?:buffer.description,body=bodyField?.text?.toString()?:buffer.body)}
    override fun onSaveInstanceState(outState:Bundle){
        super.onSaveInstanceState(outState)
        capture()?.let{b->
            outState.putBoolean("editing",true);outState.putLong("revision",b.revision);outState.putString("id",b.id)
            outState.putString("name",b.name);outState.putString("description",b.description);outState.putString("body",b.body)
            outState.putString("original_name",b.original?.name);outState.putString("original_description",b.original?.description);outState.putString("original_body",b.original?.body)
        }
    }
    private fun load(){
        if(busy)return
        edit=capture();busy=true;problem="";render()
        worker.execute{
            val result=runCatching{store.snapshot()}
            main{busy=false;result.onSuccess{snapshot=it}.onFailure{snapshot=null;problem=tr("Не удалось прочитать навыки. Существующий файл не перезаписываю.", "Could not read skills. The existing file will not be overwritten.")};render()}
        }
    }
    private fun render(){
        nameField=null;descriptionField=null;bodyField=null;content.removeAllViews()
        title.text=if(edit==null)tr("Навыки", "Skills") else if(edit?.id==null)tr("Новый навык", "New skill") else tr("Изменить навык", "Edit skill")
        createAction.visibility=if(!busy&&edit==null&&snapshot!=null&&snapshot!!.entries.size<SkillStore.MAX_SKILLS)View.VISIBLE else View.INVISIBLE
        if(problem.isNotBlank()){content.addView(label(problem,14f,muted),ww());gap(content,12)}
        if(busy){content.addView(label(if(snapshot==null)tr("Загружаю…", "Loading…") else tr("Сохраняю…", "Saving…"),15f,muted),ww());return}
        val list=snapshot
        if(list==null){content.addView(button(tr("Повторить", "Retry"),true){load()},ww());return}
        val buffer=edit
        if(buffer!=null){renderEditor(buffer,list);return}
        content.addView(label(tr("Нажми на навык, чтобы выбрать его для чата. Инструкция применяется при отправке.", "Tap a skill to use it in chat. Its instructions apply when you send a message."),13f,muted),ww())
        gap(content,10)
        if(list.entries.isEmpty())content.addView(label(tr("Пока нет навыков. Создай инструкцию через +.", "No skills yet. Create an instruction using +."),15f,muted),ww())
        for(skill in list.entries){
            val card=row().apply{background=shape(soft,16)}
            val choose=col().apply{
                minimumHeight=dp(52);setPadding(dp(12),dp(9),dp(6),dp(9));background=ripple(soft)
                isFocusable=true;contentDescription=tr("Применить навык ${skill.name}", "Use skill ${skill.name}");setOnClickListener{if(!busy)select(skill)}
                addView(label(skill.name,15f,ink,bold()),ww())
                val detail=skill.description.ifBlank{skill.body}
                gap(this,3);addView(label(detail,13f,muted).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END},ww())
            }
            card.addView(choose,LinearLayout.LayoutParams(0,-2,1f))
            card.addView(button("✎"){
                edit=EditBuffer(list.revision,skill.id,skill,skill.name,skill.description,skill.body);problem="";render();scroll.scrollTo(0,0)
            }.apply{contentDescription=tr("Изменить навык ${skill.name}", "Edit skill ${skill.name}");textSize=20f;setPadding(0,0,0,0)},LinearLayout.LayoutParams(dp(48),dp(48)))
            content.addView(card,ww());gap(content,6)
        }
        content.addView(label(tr("${list.entries.size} из ${SkillStore.MAX_SKILLS} · только на этом устройстве", "${list.entries.size} of ${SkillStore.MAX_SKILLS} · on this device only"),12f,muted),ww())
    }
    private fun field(value:String,caption:String,limit:Int,multiline:Boolean):EditText{
        content.addView(label(caption,14f,ink,bold()),ww());gap(content,4)
        val input=EditText(this).apply{
            setTextColor(ink);setHintTextColor(muted);typeface=sans;textSize=15f;contentDescription=caption
            inputType=InputType.TYPE_CLASS_TEXT or if(multiline)InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES else 0
            filters=arrayOf(InputFilter.LengthFilter(limit));setText(value);setSingleLine(!multiline)
            if(multiline){minLines=5;gravity=Gravity.TOP or Gravity.START}else minimumHeight=dp(48)
            setPadding(dp(12),dp(10),dp(12),dp(10));background=shape(soft)
        }
        content.addView(input,ww());gap(content,10);return input
    }
    private fun renderEditor(buffer:EditBuffer,list:SkillSnapshot){
        nameField=field(buffer.name,tr("Название", "Name"),SkillStore.MAX_NAME,false)
        descriptionField=field(buffer.description,tr("Описание (необязательно)", "Description (optional)"),SkillStore.MAX_DESCRIPTION,false)
        bodyField=field(buffer.body,tr("Инструкция для ИИ", "Instructions for AI"),SkillStore.MAX_BODY,true)
        content.addView(label(tr("Инструкция применяется при отправке выбранного навыка. Скрипты и фоновые действия не запускаются.", "Instructions apply when sending with this skill selected. Scripts and background actions will not run."),12f,muted),ww());gap(content,10)
        if(buffer.revision!=list.revision){
            content.addView(label(tr("Список навыков уже изменился. Черновик не перезапишет более свежие данные.", "The skill list has changed. Your draft will not overwrite newer data."),14f,muted),ww());gap(content,8)
            content.addView(button(tr("Сохранить как новый навык", "Save as new skill")){
                edit=capture()?.copy(id=null,original=null,revision=list.revision);problem="";render()
            }.apply{isEnabled=list.entries.size<SkillStore.MAX_SKILLS},ww())
        }else content.addView(button(tr("Сохранить", "Save"),true){save()},ww())
        if(buffer.id!=null&&buffer.original!=null&&buffer.revision==list.revision){gap(content,10)
            content.addView(button(tr("Удалить навык", "Delete skill")){
                dialog().setTitle(tr("Удалить навык?", "Delete skill?")).setMessage(tr("«${buffer.original.name}» будет удалён из списка. Уже отправленные сообщения и черновики чатов останутся.", "“${buffer.original.name}” will be removed from the list. Sent messages and chat drafts will remain."))
                    .setNegativeButton(tr("Отмена", "Cancel"),null).setPositiveButton(tr("Удалить", "Delete")){_,_->delete(buffer)}.show()
            },ww())
        }
    }
    private fun save(){
        val buffer=capture()?:return
        edit=buffer
        if(buffer.name.isBlank()){nameField?.error=tr("Укажи название", "Enter a name");nameField?.requestFocus();return}
        if(buffer.body.isBlank()){bodyField?.error=tr("Напиши инструкцию", "Write an instruction");bodyField?.requestFocus();return}
        mutate(tr("Навык сохранён", "Skill saved")){store.save(buffer.revision,buffer.id,buffer.name,buffer.description,buffer.body)}
    }
    private fun delete(buffer:EditBuffer){
        val id=buffer.id?:return
        edit=capture();mutate(tr("Навык удалён", "Skill deleted")){store.delete(buffer.revision,id)}
    }
    private fun mutate(done:String,action:()->SkillSnapshot?){
        if(busy)return
        busy=true;problem="";render()
        worker.execute{
            val result=runCatching(action)
            main{
                busy=false
                if(result.isSuccess&&result.getOrNull()!=null){snapshot=result.getOrThrow();edit=null;toast(done);render();scroll.scrollTo(0,0)}
                else if(result.isSuccess){load()}
                else{problem=if(result.exceptionOrNull() is IllegalArgumentException)tr("Проверь поля: одинаковые названия и превышение лимитов не сохраняются.", "Check the fields: duplicate names and entries exceeding limits cannot be saved.")
                    else tr("Не удалось подтвердить сохранение. Черновик оставлен.", "Could not confirm saving. Your draft was kept.");render()}
            }
        }
    }
    private fun select(skill:SparkSkill){
        // Selection only returns an explicit user choice. No API, automation,
        // permission or command execution occurs during selection.
        if(busy||snapshot?.entries?.none{it==skill}!=false||!SkillStore.valid(skill))return
        val result=Intent().apply{putExtra(CHAT,chatId);putExtra("skill_id",skill.id);putExtra("skill_name",skill.name)
            putExtra("skill_description",skill.description);putExtra("skill_body",skill.body)}
        setResult(RESULT_OK,result);finish()
    }
    @Deprecated("Framework Activity back")
    override fun onBackPressed(){
        if(busy){finish();return}
        val buffer=capture()?:run{finish();return}
        edit=buffer
        val modified=buffer.original?.let{buffer.name!=it.name||buffer.description!=it.description||buffer.body!=it.body}
            ?:(buffer.name.isNotBlank()||buffer.description.isNotBlank()||buffer.body.isNotBlank())
        fun close(){edit=null;problem="";render();scroll.scrollTo(0,0)}
        if(modified)dialog().setTitle(tr("Не сохранять изменения?", "Discard changes?")).setNegativeButton(tr("Продолжить редактирование", "Keep editing"),null)
            .setPositiveButton(tr("Не сохранять", "Discard")){_,_->close()}.show() else close()
    }
    override fun onDestroy(){disposed=true;worker.shutdown();ui.removeCallbacksAndMessages(null);super.onDestroy()}
}
