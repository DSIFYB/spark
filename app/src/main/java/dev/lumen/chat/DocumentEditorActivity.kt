package dev.lumen.chat

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.HorizontalScrollView
import android.text.TextUtils
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** Generated DOCX/PDF working copies. No in-place binary edits, hidden model
 * calls, or silently dropped text; originals and saved versions stay intact. */
class DocumentEditorActivity:Activity(){
    companion object{
        private const val EXPORT_REQUEST=911
        internal fun launchChat(context:Context,chatId:String,messageId:String,artifactId:String?=null)=
            launch(context,DocumentOrigin(DocumentOriginKind.CHAT,chatId,messageId,artifactId))
        internal fun launchWork(context:Context,taskId:String,artifactId:String)=launch(context,DocumentOrigin(DocumentOriginKind.WORK,taskId,artifactId))
        private fun launch(context:Context,origin:DocumentOrigin){
            context.startActivity(Intent(context,DocumentEditorActivity::class.java).apply{
                putExtra("origin",origin.kind.name);putExtra("owner",origin.ownerId);putExtra("item",origin.itemId)
                origin.chatArtifactId?.let{putExtra("chat_artifact_id",it)}
            })
        }
    }
    private lateinit var origin:DocumentOrigin
    private val worker=Executors.newSingleThreadExecutor()
    @Volatile private var dead=false
    private var visibleScreen=false;private var busy=false;private var activeCall:ApiCall?=null
    private var source:EditableDocumentSource?=null;private var history:DocumentHistory?=null
    private var parent=1;private var revision=0L;private var dirty=false;private var replacing=false
    private var proposal:DocumentProposal?=null;private var pendingExport:PendingExport?=null
    private var message=""
    private var previewMode=true
    private var previewPage=0
    private var previewPlan:DocumentPreview.Plan?=null
    private var previewPlanRevision=-1L
    // One UI-thread request identity prevents cancelled same-revision layout jobs
    // from replacing a newer preview after a fast tab switch/resize.
    private var previewEpoch=0L
    private var pageRenderEpoch=0L
    private var previewTouchEpoch=0L
    private var pendingPreviewScroll:Int?=null
    private data class VisibleAnchor(val view:View,val slices:List<DocumentStructure.SourceSlice>)
    private data class PaperAnchor(val page:Int,val sourceOffset:Int,val lineOffset:Int,val touchEpoch:Long)
    private val pageAnchors=ArrayList<VisibleAnchor>()
    private fun currentPreview()=previewPlan?.takeIf{previewPlanRevision==revision}
    private var previewJob:java.util.concurrent.Future<*>?=null
    private val previewWorker=Executors.newSingleThreadExecutor()
    private var notes:List<DocumentNote> = emptyList()
    private var notesAvailable=true
    private val draftWrite=Runnable{persistDraft()}
    private lateinit var previewScroll:ScrollView
    private lateinit var paperHost:LinearLayout
    private lateinit var paperLabel:TextView
    private lateinit var pager:LinearLayout
    private lateinit var previous:TextView
    private lateinit var next:TextView
    private lateinit var matchBar:LinearLayout
    private lateinit var modeTabs:LinearLayout
    private lateinit var viewTab:TextView
    private lateinit var editTab:TextView
    private lateinit var root:LinearLayout;private lateinit var filename:TextView;private lateinit var versionButton:TextView
    private lateinit var editor:EditText;private lateinit var status:TextView;private lateinit var modelButton:TextView
    private lateinit var saveButton:TextView;private lateinit var exportButton:TextView;private lateinit var type:Typeface
    private var dark=false;private var ink=Color.BLACK;private var bg=Color.WHITE;private var muted=0xff646464.toInt();private var soft=0xffeeeeee.toInt()
    private data class PendingExport(val saved:SavedArtifact,val identity:String,val version:Int,val sha:String,val size:Long)
    private fun tr(ru:String,en:String)=SparkLocale.t(this,ru,en)
    private fun dp(n:Int)=(n*resources.displayMetrics.density+.5f).toInt()
    private fun ww()=LinearLayout.LayoutParams(-1,-2)
    private fun col()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun gap(parent:LinearLayout,n:Int)=parent.addView(View(this),LinearLayout.LayoutParams(1,dp(n)))
    private fun shape(color:Int,r:Int=16)=GradientDrawable().apply{setColor(color);cornerRadius=dp(r).toFloat()}
    private fun tap(color:Int)=RippleDrawable(ColorStateList.valueOf(if(dark)0x22ffffff else 0x19000000),shape(color),shape(Color.WHITE))
    private fun label(text:String,size:Float=14f,color:Int=ink,bold:Boolean=false)=TextView(this).apply{
        this.text=text;textSize=size;setTextColor(color)
        typeface=if(bold){if(android.os.Build.VERSION.SDK_INT>=28)Typeface.create(type,550,false)else Typeface.create(type,Typeface.BOLD)}else type
        includeFontPadding=false;setLineSpacing(dp(2).toFloat(),1.08f)
    }
    private fun action(text:String,primary:Boolean=false,onTap:()->Unit)=label(text,14f,if(primary)bg else ink,true).apply{
        gravity=Gravity.CENTER;minimumHeight=dp(48);setPadding(dp(9),dp(5),dp(9),dp(5));background=tap(if(primary)ink else bg)
        isFocusable=true;setOnClickListener{onTap()}
    }
    private fun alert()=AlertDialog.Builder(this,if(dark)android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
    private fun toast(text:String)=Toast.makeText(this,text,Toast.LENGTH_SHORT).show()
    private fun main(action:()->Unit)=runOnUiThread{if(!dead&&!isFinishing)action()}
    private fun text()=editor.text.toString()
    private fun editable()=!busy&&activeCall==null&&source!=null&&history!=null
    private fun setStatus(text:String){message=text;renderState()}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        origin=runCatching{DocumentOrigin(DocumentOriginKind.valueOf(intent.getStringExtra("origin").orEmpty()),
            intent.getStringExtra("owner").orEmpty(),intent.getStringExtra("item").orEmpty(),intent.getStringExtra("chat_artifact_id"))}.getOrElse{finish();return}
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        val theme=runCatching{ChatStore(this).settings().theme}.getOrDefault("system")
        dark=theme=="dark"||theme!="light"&&resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES
        val palette=SparkVisualStyle.palette(this,dark)
        ink=palette.ink;bg=palette.bg;muted=palette.muted;soft=palette.soft
        window.statusBarColor=bg;window.navigationBarColor=bg
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility=if(dark)0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        type=SparkTypography.ui(this)
        previewMode=savedInstanceState?.getBoolean("previewMode",true)?:true
        previewPage=savedInstanceState?.getInt("previewPage",0)?:0
        pendingPreviewScroll=savedInstanceState?.getInt("previewScrollY",0)?.coerceAtLeast(0)
        build();pendingExport=restoreExport(savedInstanceState)
        busy=true;setStatus(tr("Открываю исходный документ…","Opening original document…"));val app=applicationContext
        worker.execute{
            val result=runCatching{
                val src=DocumentSourceResolver.resolve(app,origin)?:error("Исходник недоступен")
                val versions=DocumentVersionStore(app).read(src)
                val sidecars=DocumentSidecars(app)
                val notesResult=runCatching{sidecars.notes(src,versions)}
                val draft=runCatching{sidecars.draft(src,versions)}.getOrNull()
                Triple(src,versions,notesResult to draft)
            }
            main{
                busy=false
                result.onSuccess{(src,versions,local)->
                    source=src;history=versions;notes=local.first.getOrDefault(emptyList());notesAvailable=local.first.isSuccess
                    val recovered=local.second
                    val desired=recovered?.version ?: savedInstanceState?.getInt("viewVersion",versions.head)?.takeIf{versions.sourceAt(src,it)!=null}?:versions.head
                    val initialPage=previewPage
                    val initialScroll=pendingPreviewScroll
                    selectVersion(desired)
                    previewPage=initialPage
                    pendingPreviewScroll=initialScroll
                    if(recovered!=null&&recovered.value!=versions.sourceAt(src,desired)){
                        replacing=true
                        try{editor.setText(recovered.value);editor.setSelection(recovered.start,recovered.end)}finally{replacing=false}
                        revision++;dirty=true;message=tr("Восстановлен черновик","Draft restored");renderState();queuePreview()
                    }
                }.onFailure{setStatus(tr("Исходный документ или версии недоступны. Оригинальный файл не изменён.","Original document or versions unavailable. Original file unchanged."))}
            }
        }
    }
    private fun historyStep(redo:Boolean){
        if(!editable()||proposal!=null)return
        val before=revision
        editor.onTextContextMenuItem(if(redo)android.R.id.redo else android.R.id.undo)
        if(before==revision)toast(tr("Нет доступных действий","No changes available"))
    }

    private fun formatRange(heading:Boolean,range:DocumentStructure.SourceRange?=null){
        if(!editable()||proposal!=null)return
        if(previewMode&&range==null){
            toast(tr("Выдели текст на странице и выбери оформление в меню.","Select text on the page and use its formatting menu."))
            return
        }
        val a=range?.start?:minOf(editor.selectionStart,editor.selectionEnd)
        val b=range?.end?:maxOf(editor.selectionStart,editor.selectionEnd)
        val raw=text()
        try{
            val change=if(heading)DocumentFormatting.heading(raw,a,b) else DocumentFormatting.bold(raw,a,b)
            editor.text.replace(change.start,change.end,change.insert)
            editor.setSelection(change.selectStart,change.selectEnd)
        }catch(_:IllegalArgumentException){
            toast(tr("Выбери обычный текст в одной строке без служебной разметки.","Choose plain text within one line, outside markup."))
        }
    }

    private fun tableForm(){
        if(!editable()||proposal!=null)return
        val stamp=revision
        val version=parent
        val raw=text()
        val grid=col()
        val cells=mutableListOf<MutableList<EditText>>()
        var columns=2
        fun cell(r:Int,c:Int)=EditText(this).apply{
            setSingleLine(true);filters=arrayOf(InputFilter.LengthFilter(128))
            setTextColor(ink);setHintTextColor(muted);textSize=14f
            hint=if(r==0)tr("Столбец $c","Column $c") else "$r · $c"
            contentDescription=if(r==0)hint else tr("Строка $r, столбец $c","Row $r, column $c")
            typeface=SparkTypography.ui(this@DocumentEditorActivity,if(r==0)680 else 460)
            minimumHeight=dp(48)
        }
        fun appendCell(r:Int,line:LinearLayout){
            val field=cell(r,cells[r].size+1)
            cells[r].add(field)
            line.addView(field,LinearLayout.LayoutParams(dp(124),-2))
        }
        fun addRow(){
            val r=cells.size
            val line=row()
            cells.add(mutableListOf())
            repeat(columns){appendCell(r,line)}
            grid.addView(line,ww())
        }
        repeat(2){addRow()}
        val box=col().apply{setPadding(dp(12),0,dp(12),dp(8))}
        box.addView(label(tr("Первая строка — заголовки. Таблица появится в конце документа.","First row contains headings. The table will be appended."),13f,muted),ww())
        box.addView(HorizontalScrollView(this).apply{addView(grid)},ww())
        val buttons=row()
        buttons.addView(action(tr("+ Строка","+ Row")){
            if(cells.size<21)addRow() else toast(tr("До 20 строк","Up to 20 rows"))
        },LinearLayout.LayoutParams(0,-2,1f))
        buttons.addView(action(tr("+ Столбец","+ Column")){
            if(columns<4){
                columns++
                cells.indices.forEach{appendCell(it,grid.getChildAt(it) as LinearLayout)}
            }else toast(tr("До 4 столбцов","Up to 4 columns"))
        },LinearLayout.LayoutParams(0,-2,1f))
        box.addView(buttons,ww())
        val dialog=alert().setTitle(tr("Таблица","Table")).setView(ScrollView(this).apply{addView(box)})
            .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Добавить","Insert"),null).create()
        dialog.setOnShowListener{
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                if(!editable()||proposal!=null||stamp!=revision||version!=parent||raw!=text()){
                    dialog.dismiss();return@setOnClickListener
                }
                try{
                    val rows=cells.map{r->r.map{it.text.toString()}}
                    val edit=DocumentFormatting.table(raw,rows)
                    val value=raw+edit.insert
                    require(WorkDocumentText.validStored(source!!.format,value))
                    require(DocumentStructure.parse(edit.insert).blocks.singleOrNull() is DocumentStructure.Block.Table)
                    editor.text.append(edit.insert)
                    editor.setSelection(editor.length())
                    dialog.dismiss()
                    if(previewMode){previewPage=Int.MAX_VALUE;pendingPreviewScroll=0}
                }catch(_:IllegalArgumentException){
                    toast(tr("Проверь заголовки, строки и размер документа. Используй простой текст.","Check headings, rows and document length. Use plain text."))
                }
            }
        }
        dialog.show()
    }

    private fun pageOptions(){
        if(!editable()||proposal!=null){toast(tr("Сначала заверши правку.","Finish the edit first."));return}
        val original=text()
        val version=parent
        val word=source?.format==ArtifactFormat.DOCX
        val decoded=runCatching{DocxLayoutDirective.decode(original)}.getOrElse{
            toast(tr("Проверь параметры в исходном тексте.","Check the source formatting."));return
        }
        val body=decoded.body
        val layout=decoded.layout
        val page=if(word)PageStyle() else PageStyle.split(original).first?:PageStyle()
        val form=col().apply{setPadding(dp(20),dp(8),dp(20),dp(8))}
        fun field(title:String,items:List<String>,index:Int):android.widget.Spinner{
            form.addView(label(title,13f,muted),ww())
            return android.widget.Spinner(this).apply{
                adapter=android.widget.ArrayAdapter(this@DocumentEditorActivity,android.R.layout.simple_spinner_dropdown_item,items)
                setSelection(index)
                form.addView(this,LinearLayout.LayoutParams(-1,dp(48)))
            }
        }
        val fonts=if(word)listOf("Arial","Times New Roman","Calibri") else listOf("Sans Serif","Serif","Monospace")
        val font=field(tr("Шрифт","Font"),fonts,if(word)fonts.indexOf(layout.font) else PageStyle.fonts.indexOf(page.font))
        val sizes=if(word)8..24 else 10..16
        val size=field(tr("Основной текст","Body text"),sizes.map{"$it pt"},(layout.pointSize?:page.points)-sizes.first)
        val heading=if(word)field(tr("Заголовок","Heading"),(8..32).map{"$it pt"},(layout.headingPt?:16)-8) else null
        val marginChoices=if(word)(10..40).toList() else PageStyle.margins
        fun margin(label:String,twips:Int)=field(label,marginChoices.map{"$it "+tr("мм","mm")},
            marginChoices.indexOf(if(word)(twips*254+7200)/14400 else page.margin))
        val fields=if(word)listOf(margin(tr("Слева","Left"),layout.left),margin(tr("Справа","Right"),layout.right),
            margin(tr("Сверху","Top"),layout.top),margin(tr("Снизу","Bottom"),layout.bottom))
            else listOf(margin(tr("Поля со всех сторон","All margins"),0))
        val lines=field(tr("Межстрочный интервал","Line spacing"),PageStyle.intervals.map{"$it%"},
            PageStyle.intervals.indexOf(if(word)layout.line*100/240 else page.spacing))
        val alignments=listOf("left","center","right")
        val footer=field(tr("Номер страницы","Page number"),listOf(tr("Слева","Left"),tr("По центру","Center"),tr("Справа","Right")),alignments.indexOf(if(word)layout.footer else page.footer))
        val numbers=android.widget.CheckBox(this).apply{
            text=tr("Номера страниц","Page numbers");setTextColor(ink);isChecked=if(word)layout.numbered else page.numbered
        }
        form.addView(numbers,ww())
        val hideCover=android.widget.CheckBox(this).apply{
            text=tr("Без номера на титульном листе","Hide first page number");setTextColor(ink);isChecked=if(word)layout.hideFirst else page.hideFirst
        }
        form.addView(hideCover,ww())
        fun toggleFooter(){hideCover.isEnabled=numbers.isChecked;footer.isEnabled=numbers.isChecked}
        toggleFooter();numbers.setOnCheckedChangeListener{_,_->toggleFooter()}
        form.addView(label(tr("Оформление применяется при экспорте. Предпросмотр приблизительный.","Applied at export. Preview is approximate."),12f,muted),ww())
        fun change(header:String){
            if(!editable()||parent!=version||text()!=original)return
            val value=header+body
            if(value==original)return
            if(value.length>WorkDocumentText.MAX_DOCUMENT_CHARS){toast(tr("Превышен лимит текста.","Text limit exceeded."));return}
            editor.text.replace(0,original.length-body.length,header)
        }
        alert().setTitle(tr("Оформление","Page style")).setView(ScrollView(this).apply{addView(form)})
            .setNegativeButton(tr("Отмена","Cancel"),null)
            .setNeutralButton(tr("Сбросить","Reset")){_,_->change("")}
            .setPositiveButton(tr("Применить","Apply")){_,_->
                val pt=sizes.first+size.selectedItemPosition
                val margins=fields.map{marginChoices[it.selectedItemPosition]}
                val spacing=PageStyle.intervals[lines.selectedItemPosition]
                if(!word){
                    change(PageStyle(PageStyle.fonts[font.selectedItemPosition],pt,margins.single(),spacing,numbers.isChecked,hideCover.isChecked,alignments[footer.selectedItemPosition]).header())
                }else{
                    val face=listOf("Arial","TNR","Calibri")[font.selectedItemPosition]
                    val indent=mapOf(0 to "0",283 to "5",567 to "10",709 to "12.5",850 to "15").getValue(layout.indent)
                    change(buildString{
                        append("[SPARK_DOCX_STYLE v=2 paper="+if(layout.width==12240)"Letter" else "A4")
                        append(" font=$face pt=$pt heading_pt=${8+heading!!.selectedItemPosition}")
                        if(spacing!=120)append(" line="+mapOf(100 to "1",115 to "1.15",150 to "1.5",200 to "2").getValue(spacing))
                        append(" margins_mm="+margins.joinToString(",")+" first_mm="+indent)
                        if(layout.bodyJustified)append(" body=justify")
                        if(layout.titleCentered)append(" title=center")
                        append(" footer="+alignments[footer.selectedItemPosition])
                        if(!numbers.isChecked)append(" numbers=off")
                        if(hideCover.isChecked)append(" cover=hide")
                        append("]\n")
                    })
                }
            }.show()
    }

    private fun build(){
        root=col().apply{setBackgroundColor(bg);setPadding(dp(12),dp(2),dp(12),dp(6));isFocusableInTouchMode=true}
        val palette=SparkVisualStyle.palette(this,dark)
        val head=SparkCompactNavigation.headerBar(this,bg,palette.line).apply{setPaddingRelative(0,0,0,0)}
        head.addView(action("‹"){onBackPressed()}.apply{textSize=26f;contentDescription=tr("Назад","Back");setPadding(0,0,0,0);background=tap(bg)},LinearLayout.LayoutParams(dp(48),dp(48)))
        filename=label("",18f,ink,true).apply{typeface=SparkTypography.title(this@DocumentEditorActivity);maxLines=if(resources.configuration.fontScale>1.3f)2 else 1;ellipsize=TextUtils.TruncateAt.END;setPaddingRelative(dp(4),dp(2),dp(6),dp(2))}
        head.addView(filename,LinearLayout.LayoutParams(0,-2,1f))
        versionButton=action("v1"){showVersions()}.apply{contentDescription=tr("Версии документа","Document versions");background=tap(soft)}
        head.addView(android.widget.ImageButton(this).apply{
            setImageResource(android.R.drawable.ic_menu_search)
            setColorFilter(ink);background=tap(bg)
            contentDescription=tr("Найти в тексте","Find in text")
            setOnClickListener{findText()}
        },LinearLayout.LayoutParams(dp(48),dp(48)))
        head.addView(versionButton,LinearLayout.LayoutParams(-2,-2))
        root.addView(head,ww())
        val tabs=row().apply{
            background=GlassSurface.panel(soft,palette.highlight,dark,dp(20),dp(1))
            setPadding(dp(3),dp(3),dp(3),dp(3))
        }
        modeTabs=tabs
        viewTab=action(tr("Документ","Document")){switchMode(true)}
        editTab=action(tr("Текст","Text")){switchMode(false)}
        tabs.addView(viewTab,LinearLayout.LayoutParams(0,-2,1f));tabs.addView(View(this),LinearLayout.LayoutParams(dp(5),1))
        tabs.addView(editTab,LinearLayout.LayoutParams(0,-2,1f))
        tabs.addView(action("Aa"){pageOptions()}.apply{background=tap(Color.TRANSPARENT);contentDescription=tr("Оформление страницы","Page style")},LinearLayout.LayoutParams(dp(54),-2))
        root.addView(tabs,ww())
        matchBar=row().apply{
            background=GlassSurface.panel(soft,palette.highlight,dark,dp(20),dp(1))
            visibility=View.GONE
        }
        root.addView(matchBar,ww());gap(root,5)
        val formatTools=row()
        fun tool(symbol:String,title:String,run:()->Unit){
            formatTools.addView(action(symbol,onTap=run).apply{
                contentDescription=title;tooltipText=title;background=tap(Color.TRANSPARENT)
                setPadding(0,0,0,0);textSize=17f
                typeface=SparkTypography.ui(this@DocumentEditorActivity,if(symbol=="B")790 else 640)
            },LinearLayout.LayoutParams(0,-2,1f))
        }
        tool("↶",tr("Отменить","Undo")){historyStep(false)}
        tool("↷",tr("Повторить","Redo")){historyStep(true)}
        tool("B",tr("Полужирный","Bold")){formatRange(false)}
        tool("H",tr("Заголовок","Heading")){formatRange(true)}
        tool("⊞",tr("Добавить таблицу","Insert table")){tableForm()}
        root.addView(formatTools,ww())
        editor=EditText(this).apply{
            setTextColor(ink);setHintTextColor(muted);typeface=Typeface.create(type,Typeface.NORMAL);textSize=14f
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            gravity=Gravity.TOP or Gravity.START;setSingleLine(false);setPadding(dp(12),dp(10),dp(12),dp(10))
            background=shape(soft,10);isVerticalScrollBarEnabled=true;hint=tr("Текст рабочей копии","Working copy text")
            filters=arrayOf(InputFilter{incoming,start,end,destination,dstart,dend->
                if(destination.length-(dend-dstart)+(end-start)>WorkDocumentText.MAX_DOCUMENT_CHARS){
                    post{toast(tr("Предел: 200 000 символов. Вставка не выполнена.","Limit: 200,000 characters. Paste not applied."))};destination.subSequence(dstart,dend)
                }else null
            })
            contentDescription=tr("Редактируемый текст документа","Editable document source")
            addTextChangedListener(object:TextWatcher{
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
                    if(replacing)return
                    closeMatches();revision++;dirty=true;proposal=null;message=tr("Черновик","Draft");renderState()
                    removeCallbacks(draftWrite);postDelayed(draftWrite,550)
                    if(previewMode)queuePreview()
                }
                override fun afterTextChanged(s:Editable?){}
            })
        }
        root.addView(editor,LinearLayout.LayoutParams(-1,0,1f))
        previewScroll=object:ScrollView(this){
            override fun dispatchTouchEvent(event:android.view.MotionEvent):Boolean{
                if(event.actionMasked==android.view.MotionEvent.ACTION_DOWN)previewTouchEpoch++
                return super.dispatchTouchEvent(event)
            }
        }.apply{isFillViewport=false;clipToPadding=false}
        paperHost=col().apply{gravity=Gravity.CENTER_HORIZONTAL}
        previewScroll.addView(paperHost,android.widget.FrameLayout.LayoutParams(-1,-2))
        root.addView(previewScroll,LinearLayout.LayoutParams(-1,0,1f))
        pager=row()
        previous=action("‹"){movePage(-1)}.apply{textSize=22f;contentDescription=tr("Предыдущая страница","Previous page");background=tap(bg)}
        next=action("›"){movePage(1)}.apply{textSize=22f;contentDescription=tr("Следующая страница","Next page");background=tap(bg)}
        paperLabel=label("",12f,muted).apply{gravity=Gravity.CENTER}
        pager.addView(previous,LinearLayout.LayoutParams(dp(48),dp(48)));pager.addView(paperLabel,LinearLayout.LayoutParams(0,-2,1f))
        pager.addView(next,LinearLayout.LayoutParams(dp(48),dp(48)));root.addView(pager,ww())
        status=label("",12f,muted).apply{accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE;maxLines=2}
        root.addView(status,ww())
        val buttons=row()
        modelButton=action(tr("ИИ","AI")){if(activeCall!=null){activeCall?.cancel();setStatus(tr("Останавливаю запрос…","Stopping request…"))}else proposal?.let{showProposal(it)}?:requestEdit()}
        saveButton=action(tr("Сохранить","Save")){saveManual(false)}
        exportButton=action(tr("Экспорт","Export"),true){if(dirty)saveManual(true)else prepareExport()}
        buttons.addView(modelButton,LinearLayout.LayoutParams(0,-2,1f));buttons.addView(View(this),LinearLayout.LayoutParams(dp(5),1))
        buttons.addView(saveButton,LinearLayout.LayoutParams(0,-2,1f));buttons.addView(View(this),LinearLayout.LayoutParams(dp(5),1))
        buttons.addView(exportButton,LinearLayout.LayoutParams(0,-2,1f));root.addView(buttons,ww())
        // The editor handles orientation and screen-size config changes itself (manifest).
        // Recompute measured pages only for actual width changes, never for IME height.
        root.addOnLayoutChangeListener{_,left,_,right,_,oldLeft,_,oldRight,_->
            if(right-left>0&&right-left!=oldRight-oldLeft&&previewMode&&source!=null)queuePreview()
        }
        setContentView(root);root.requestFocus();switchMode(previewMode);renderState()
    }
    private fun switchMode(visual:Boolean){
        if(visual)closeMatches()
        if(!visual&&previewMode){
            pendingPreviewScroll=previewScroll.scrollY.coerceAtLeast(0)
            previewEpoch++;previewJob?.cancel(true)
        }
        previewMode=visual
        editor.visibility=if(visual)View.GONE else View.VISIBLE
        previewScroll.visibility=if(visual)View.VISIBLE else View.GONE
        pager.visibility=if(visual)View.VISIBLE else View.GONE
        fun tab(view:TextView,selected:Boolean){view.background=tap(if(selected)SparkVisualStyle.palette(this,dark).surface else Color.TRANSPARENT);view.setTextColor(if(selected)ink else muted);view.isSelected=selected}
        tab(viewTab,visual);tab(editTab,!visual)
        if(visual){
            (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(editor.windowToken,0)
            editor.clearFocus();root.requestFocus();queuePreview()
        }
    }
    private fun queuePreview(){
        if(!previewMode||source==null||history==null||dead)return
        previewJob?.cancel(true)
        val request=++previewEpoch
        val raw=text();val stamp=revision;val selectedVersion=parent;val format=source?.format?:return
        val paperWidth=minOf((root.width.takeIf{it>0}?:resources.displayMetrics.widthPixels)-dp(24),dp(560)).coerceAtLeast(dp(180))
        val contentWidth=(paperWidth-dp(32)).coerceAtLeast(dp(120))
        // In the same immutable revision, reflow around the actual visible
        // source slice if width changes. Never guess a text position after edits.
        val reflowAnchor=currentPreview()?.takeIf{it.contentWidth!=contentWidth}?.let{capturePaperAnchor()}
        val height=(maxOf((paperWidth*1.414f).toInt(),dp(480))-dp(48)).coerceAtLeast(dp(250))
        val metrics=android.util.DisplayMetrics().apply{setTo(resources.displayMetrics)}
        previewJob=previewWorker.submit{
            val result=runCatching {
                require(DocxLayoutDirective.validFor(format,raw))
                val parsed=DocumentStructure.parseDocx(raw,withSourceSlices=true)
                val plan=DocumentPreview.plan(parsed,paperWidth,contentWidth,height,metrics,type,dark)
                val anchoredPage=reflowAnchor?.let{anchor->
                    DocumentPreviewViewport.pageContaining(plan.pages.asSequence().map{page->page.pieces.flatMap{piece->
                        when(piece){
                            is DocumentPreview.Piece.Paragraph->piece.text.sourceSlices
                            is DocumentPreview.Piece.TableRow->if(piece.header&&!piece.firstOfBlock)emptyList()
                                else piece.cells.flatMap{cell->cell.sourceSlices}
                        }
                    }},anchor.sourceOffset)
                }
                plan to anchoredPage
            }
            main{
                if(!DocumentPreviewViewport.accepts(previewMode,request,previewEpoch,stamp,revision,selectedVersion,parent)||text()!=raw)return@main
                result.onSuccess{(plan,anchorPage)->
                    val previousPage=previewPage
                    val offset=pendingPreviewScroll?:previewScroll.scrollY
                    previewPlan=plan;previewPlanRevision=stamp
                    val position=DocumentPreviewViewport.clamp(previousPage,offset,plan.pages.size)
                    val validAnchor=reflowAnchor?.takeIf{anchor->
                        anchor.page==previewPage&&anchor.touchEpoch==previewTouchEpoch&&pendingPreviewScroll==null
                    }
                    val anchoredPage=anchorPage.takeIf{validAnchor!=null}
                    previewPage=anchoredPage?:position.page;pendingPreviewScroll=null
                    showPage(position.scrollY,validAnchor.takeIf{anchoredPage!=null})
                }
                    .onFailure{if(it !is InterruptedException){
                        previewPlan=null;paperHost.removeAllViews();pageAnchors.clear()
                        paperHost.addView(label(tr("Исправь незавершённую разметку в режиме «Текст».","Complete the document markup in Text mode."),13f,muted),ww())
                        updatePager()
                    }}
            }
        }
    }
    private fun movePage(delta:Int){
        val plan=currentPreview()?:return
        previewPage=(previewPage+delta).coerceIn(0,(plan.pages.size-1).coerceAtLeast(0));pendingPreviewScroll=null;showPage()
    }
    private fun updatePager(){
        val count=currentPreview()?.pages?.size?:0
        paperLabel.text=if(count==0)tr("Предпросмотр","Preview")else tr("Просмотр · ${previewPage+1}/$count","Preview · ${previewPage+1}/$count")
        previous.isEnabled=count>0&&previewPage>0;next.isEnabled=count>0&&previewPage<count-1
        previous.alpha=if(previous.isEnabled)1f else .3f;next.alpha=if(next.isEnabled)1f else .3f
    }
    private fun topInPaper(view:View):Int?{
        var v=view
        var top=0
        while(v!==paperHost){
            val parent=v.parent as? View?:return null
            top+=v.top-parent.scrollY
            v=parent
        }
        // paperHost has no internal scroll; previewScroll belongs above it.
        return top
    }
    private fun capturePaperAnchor():PaperAnchor?{
        val y=previewScroll.scrollY
        val visible=pageAnchors.mapNotNull{anchor->topInPaper(anchor.view)?.let{anchor to it}}
            .filter{(anchor,_)->anchor.view.height>0&&anchor.slices.isNotEmpty()}
        val entry=visible.lastOrNull{(_,top)->top<=y}?:visible.firstOrNull()?:return null
        val (anchor,top)=entry
        val local=(y-top).coerceAtLeast(0)
        val tv=anchor.view as? TextView
        val layout=tv?.layout
        val line=layout?.getLineForVertical((local-(tv.totalPaddingTop)).coerceAtLeast(0))
        val offset=if(line!=null&&layout!=null){
            val visibleOffset=layout.getLineStart(line)
            DocumentPreviewViewport.sourceForVisible(anchor.slices,visibleOffset)
        }else null
        val start=offset?:anchor.slices.firstOrNull()?.sourceStart?:return null
        val delta=if(line!=null&&layout!=null)(local-tv.totalPaddingTop-layout.getLineTop(line)).coerceAtLeast(0)else local
        return PaperAnchor(previewPage,start,delta,previewTouchEpoch)
    }
    private fun restorePaperAnchor(anchor:PaperAnchor):Int?{
        val target=pageAnchors.firstOrNull{DocumentPreviewViewport.containsNoteStart(it.slices,anchor.sourceOffset)}?:return null
        val top=topInPaper(target.view)?:return null
        val tv=target.view as? TextView
        val layout=tv?.layout
        val visual=DocumentPreviewViewport.visibleForSource(target.slices,anchor.sourceOffset)
        val line=if(layout!=null&&visual!=null)layout.getLineForOffset(visual.coerceIn(0,tv.text.length)) else null
        val local=if(line!=null&&layout!=null)tv.totalPaddingTop+layout.getLineTop(line)+anchor.lineOffset else anchor.lineOffset
        return top+local.coerceIn(0,target.view.height.coerceAtLeast(0))
    }
    private fun showPage(restoreY:Int=0,restoreAnchor:PaperAnchor?=null){
        val plan=currentPreview()?:return
        val page=plan.pages.getOrNull(previewPage)?:return
        paperHost.removeAllViews();pageAnchors.clear()
        val sheet=col().apply{
            setPadding(dp(16),dp(16),dp(16),dp(14));minimumHeight=plan.contentHeight+dp(32)
            background=GradientDrawable().apply{cornerRadius=dp(3).toFloat();setColor(SparkVisualStyle.palette(this@DocumentEditorActivity,dark).surface);setStroke(dp(1),SparkVisualStyle.palette(this@DocumentEditorActivity,dark).line)}
        }
        val visibleNotes=if(dirty)emptyList()else notes.filter{it.version==parent}
        val shownNotes=HashSet<String>()
        fun comments(host:LinearLayout,slices:List<DocumentStructure.SourceSlice>){
            // A note belongs beside the exact visible fragment on this page,
            // not beside every page slice or the first row of a long table.
            if(slices.isEmpty())return
            visibleNotes.filter{DocumentPreviewViewport.containsNoteStart(slices,it.start)&&shownNotes.add(it.id)}.forEach{note->
                val mark=label("↳ "+note.text,12f,muted).apply{
                    setPadding(dp(8),dp(6),dp(5),dp(6));minimumHeight=dp(48);gravity=Gravity.CENTER_VERTICAL;background=tap(soft);setOnClickListener{showNote(note)}
                    contentDescription=tr("Заметка: ","Note: ")+note.text
                }
                host.addView(mark,ww());gap(host,4)
            }
        }
        var tableHost:LinearLayout?=null
        for(piece in page.pieces){
            when(piece){
                is DocumentPreview.Piece.Paragraph->{
                    tableHost=null
                    val view=label("",piece.size,ink,piece.heading).apply{
                        typeface=if(piece.code)Typeface.MONOSPACE else if(piece.heading)Typeface.create(type,Typeface.BOLD)else Typeface.create(type,Typeface.NORMAL)
                        text=piece.text.display;gravity=if(piece.center)Gravity.CENTER_HORIZONTAL else Gravity.START
                        setPadding(piece.leftIndent,piece.top,0,piece.bottom);setIncludeFontPadding(false)
                        setLineSpacing(dp(2).toFloat(),1.08f);setTextIsSelectable(true)
                        if(piece.heading&&android.os.Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
                    }
                    attachSelection(view,piece.anchor,piece.text.sourceSlices)
                    sheet.addView(view,ww())
                    if(piece.text.sourceSlices.isNotEmpty())pageAnchors.add(VisibleAnchor(view,piece.text.sourceSlices))
                    comments(sheet,piece.text.sourceSlices)
                }
                is DocumentPreview.Piece.TableRow->{
                    var grid=tableHost
                    if(grid==null||piece.firstOfBlock){
                        grid=col()
                        val sc=HorizontalScrollView(this).apply{
                            isFillViewport=false;isHorizontalScrollBarEnabled=piece.widths.sum()>plan.contentWidth;overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
                            addView(grid,android.widget.FrameLayout.LayoutParams(piece.widths.sum(),-2))
                        }
                        sheet.addView(sc,ww());tableHost=grid
                    }
                    val tableRow=row().apply{gravity=Gravity.TOP}
                    piece.cells.forEachIndexed{i,cell->
                        val v=label("",12.5f,ink,piece.header).apply{
                            text=cell.display;typeface=Typeface.create(type,if(piece.header)Typeface.BOLD else Typeface.NORMAL)
                            gravity=Gravity.TOP or when(piece.alignments[i]){
                                DocumentStructure.TableAlignment.CENTER->Gravity.CENTER_HORIZONTAL
                                DocumentStructure.TableAlignment.RIGHT->Gravity.END
                                else->Gravity.START
                            }
                            setTextIsSelectable(true);setIncludeFontPadding(false);setPadding(dp(6),dp(6),dp(6),dp(6))
                            background=GradientDrawable().apply{setColor(if(piece.header)soft else SparkVisualStyle.palette(this@DocumentEditorActivity,dark).surface);setStroke(dp(1),SparkVisualStyle.palette(this@DocumentEditorActivity,dark).line)}
                        }
                        attachSelection(v,piece.anchor,cell.sourceSlices);tableRow.addView(v,LinearLayout.LayoutParams(piece.widths[i],-1))
                    }
                    grid.addView(tableRow,ww())
                    if(!piece.header||piece.firstOfBlock){
                        val sourceSlices=piece.cells.flatMap{it.sourceSlices}
                        if(sourceSlices.isNotEmpty())pageAnchors.add(VisibleAnchor(tableRow,sourceSlices))
                        comments(grid,sourceSlices)
                    }
                }
            }
        }
        paperHost.addView(sheet,LinearLayout.LayoutParams(plan.paperWidth,-2))
        val render=++pageRenderEpoch
        // New page -> top. Rebuilding the same page (new note/width/edit) -> keep
        // reading position. Apply after real measurement, not against an empty sheet.
        if(restoreY<=0&&restoreAnchor==null)previewScroll.scrollTo(0,0)
        else{
            val touch=previewTouchEpoch
            val listener=object:View.OnLayoutChangeListener{
                override fun onLayoutChange(v:View,l:Int,t:Int,r:Int,b:Int,ol:Int,ot:Int,orr:Int,ob:Int){
                    v.removeOnLayoutChangeListener(this)
                    if(render==pageRenderEpoch&&previewMode&&!dead&&touch==previewTouchEpoch)
                        previewScroll.scrollTo(0,restoreAnchor?.let(::restorePaperAnchor)?:restoreY)
                }
            }
            sheet.addOnLayoutChangeListener(listener)
        }
        updatePager()
    }
    private fun attachSelection(view:TextView,anchor:DocumentStructure.SourceRange,sourceSlices:List<DocumentStructure.SourceSlice>){
        val boldId=View.generateViewId();val headingId=View.generateViewId()
        val editId=View.generateViewId();val aiId=View.generateViewId();val noteId=View.generateViewId()
        val capturedRevision=revision;val version=parent
        view.customSelectionActionModeCallback=object:ActionMode.Callback{
            override fun onCreateActionMode(mode:ActionMode,menu:Menu):Boolean{
                if(editable()&&capturedRevision==revision&&version==parent){
                    menu.add(Menu.NONE,editId,Menu.NONE,tr("Изменить","Edit"))
                    menu.add(Menu.NONE,boldId,Menu.NONE,tr("Полужирный","Bold"))
                    menu.add(Menu.NONE,headingId,Menu.NONE,tr("Заголовок","Heading"))
                    menu.add(Menu.NONE,aiId,Menu.NONE,"AI")
                    if(!dirty&&notesAvailable)menu.add(Menu.NONE,noteId,Menu.NONE,tr("Заметка","Note"))
                };return true
            }
            override fun onPrepareActionMode(mode:ActionMode,menu:Menu)=false
            override fun onDestroyActionMode(mode:ActionMode){}
            override fun onActionItemClicked(mode:ActionMode,item:MenuItem):Boolean{
                if(item.itemId !in listOf(editId,aiId,noteId,boldId,headingId))return false
                if(!editable()||capturedRevision!=revision||version!=parent)return true
                val lo=minOf(view.selectionStart,view.selectionEnd);val hi=maxOf(view.selectionStart,view.selectionEnd)
                if(lo<0||hi>view.text.length||hi<=lo)return true
                val range=DocumentAnchor.locate(text(),anchor,view.text,lo,hi,sourceSlices)
                mode.finish()
                if(range==null){
                    // Do not guess or silently expand a selection across formatted markup.
                    alert().setTitle(tr("Выбор фрагмента","Select fragment")).setMessage(tr("Выделение захватывает разметку или формулу. Уточни его в исходном тексте.","The selection includes formatting or a formula. Refine it in the source text."))
                        .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Уточнить","Refine")){_,_->
                            switchMode(false);editor.requestFocus();editor.setSelection(sourceSlices.firstOrNull()?.sourceStart?:anchor.start)
                        }.show();return true
                }
                when(item.itemId){
                    boldId->formatRange(false,range)
                    headingId->formatRange(true,range)
                    editId->editFragment(range)
                    aiId->{editor.setSelection(range.start,range.end);requestEdit()}
                    noteId->addNote(range)
                };return true
            }
        }
    }
    private fun editFragment(range:DocumentStructure.SourceRange){
        val raw=text();val s=source?:return;val h=history?:return
        val captured=DocumentEditPolicy.capture(s,h,parent,raw,revision,range.start,range.end,false)?:return
        val input=EditText(this).apply{setText(captured.selected);textSize=15f;setTextColor(ink);typeface=Typeface.create(type,Typeface.NORMAL)
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE;maxLines=8;setPadding(dp(12),dp(10),dp(12),dp(10))}
        val box=ScrollView(this).apply{addView(input)}
        val d=alert().setTitle(tr("Изменить фрагмент","Edit fragment")).setView(box).setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Применить","Apply"),null).create()
        d.setOnShowListener{d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val value=DocumentEditPolicy.apply(s,h,parent,text(),revision,DocumentProposal(captured,input.text.toString()))
            if(!editable()||history!=h||value==null){toast(tr("Фрагмент изменился или текст недопустим.","Fragment changed or text is invalid."));return@setOnClickListener}
            editor.text.replace(range.start,range.end,input.text.toString());d.dismiss()
        }};d.show()
    }
    private fun addNote(range:DocumentStructure.SourceRange){
        if(!editable()||!notesAvailable)return
        if(dirty){toast(tr("Сначала сохрани версию для точной привязки заметки.","Save the version first to anchor the note."));return}
        val s=source?:return;val h=history?:return;val value=h.sourceAt(s,parent)?:return
        if(!DocumentAnchor.valid(value,range.start,range.end)||notes.size>=DocumentSidecars.MAX_NOTES)return
        val input=EditText(this).apply{hint=tr("Заметка к фрагменту","Note on selection");setTextColor(ink);setHintTextColor(muted)
            setPadding(dp(12),dp(9),dp(12),dp(9));filters=arrayOf(InputFilter.LengthFilter(DocumentSidecars.MAX_NOTE_CHARS))}
        alert().setTitle(tr("Заметка к версии v$parent","Note on v$parent")).setView(input).setNegativeButton(tr("Отмена","Cancel"),null)
            .setPositiveButton(tr("Сохранить","Save")){_,_->
                val comment=input.text.toString().trim()
                if(comment.isNotBlank()&&history==h&&!dirty&&value==text()){
                    val n=DocumentNote(newLocalId(),parent,range.start,range.end,chatArtifactDigest(value.substring(range.start,range.end)),comment)
                    changeNotes(notes+n)
                }
            }.show()
    }
    private fun showNote(note:DocumentNote){
        if(!editable()||dirty||note.version!=parent||note !in notes)return
        val input=EditText(this).apply{setText(note.text);setTextColor(ink);setPadding(dp(12),dp(9),dp(12),dp(9));filters=arrayOf(InputFilter.LengthFilter(DocumentSidecars.MAX_NOTE_CHARS))}
        alert().setTitle(tr("Заметка","Note")).setView(input).setNegativeButton(tr("Закрыть","Close"),null)
            .setNeutralButton(tr("Удалить","Delete")){_,_->alert().setTitle(tr("Удалить заметку?","Delete note?")).setNegativeButton(tr("Отмена","Cancel"),null)
                .setPositiveButton(tr("Удалить","Delete")){_,_->changeNotes(notes.filterNot{it.id==note.id})}.show()}
            .setPositiveButton(tr("Сохранить","Save")){_,_->val updated=input.text.toString().trim();if(updated.isNotBlank())changeNotes(notes.map{if(it.id==note.id)it.copy(text=updated)else it})}.show()
    }
    private fun changeNotes(updated:List<DocumentNote>){
        val s=source?:return;val h=history?:return;val old=notes
        busy=true;renderState();val app=applicationContext
        worker.execute{
            val okay=runCatching{DocumentSourceResolver.resolve(app,origin)==s&&DocumentSidecars(app).changeNotes(s,h,old,updated)}.getOrDefault(false)
            main{busy=false;if(okay){notes=updated;if(previewMode)showPage(previewScroll.scrollY);setStatus(tr("Заметка сохранена","Note saved"))}else setStatus(tr("Не удалось сохранить заметку","Could not save note"))}
        }
    }
    private fun persistDraft(){
        val s=source?:return;val h=history?:return
        if(!dirty||replacing)return
        val raw=text();val base=h.sourceAt(s,parent)?:return
        val d=DocumentDraft(parent,chatArtifactDigest(base),raw,editor.selectionStart.coerceIn(0,raw.length),editor.selectionEnd.coerceIn(0,raw.length))
        val app=applicationContext
        runCatching{worker.execute{runCatching{DocumentSidecars(app).writeDraft(s,h,d)}}}
    }
    private fun clearDraft(){
        editor.removeCallbacks(draftWrite)
        val s=source?:return;val app=applicationContext
        runCatching{worker.execute{runCatching{DocumentSidecars(app).clearDraft(s)}}}
    }
    private fun renderState(){
        if(!::status.isInitialized)return
        val h=history;val src=source;val can=editable()
        filename.text=src?.name.orEmpty();versionButton.text=if(h==null)"v?" else "v$parent / ${h.head}"
        versionButton.isEnabled=can
        val allowed=can&&h!!.head<DocumentVersionStore.MAX_VERSIONS
        editor.isEnabled=can
        modelButton.text=when{activeCall!=null->tr("Стоп","Stop");proposal!=null->tr("Правка","Review");else->tr("ИИ","AI")}
        modelButton.contentDescription=when{activeCall!=null->tr("Остановить запрос","Stop request");proposal!=null->tr("Посмотреть предложение","Review proposal");else->tr("Предложить правку ИИ","AI edit")}
        modelButton.isEnabled=activeCall!=null||allowed;saveButton.isEnabled=allowed&&dirty
        exportButton.text=tr("Экспорт","Export")
        exportButton.contentDescription=if(dirty)tr("Сохранить и экспортировать","Save and export") else tr("Экспорт версии v$parent","Export v$parent")
        exportButton.isEnabled=can&&pendingExport==null&&(!dirty||allowed)
        listOf(versionButton,modelButton,saveButton,exportButton).forEach{it.alpha=if(it.isEnabled)1f else .45f}
        status.text=listOf(message,if(!notesAvailable)tr("Заметки недоступны","Notes unavailable")else "",if(h?.head==DocumentVersionStore.MAX_VERSIONS)tr("Лимит версий","Version limit")else "")
            .filter{it.isNotBlank()}.joinToString(" · ")
        updatePager()
    }
    private fun selectVersion(number:Int,keepPlace:Boolean=false){
        val s=source?:return;val h=history?:return;val value=h.sourceAt(s,number)?:return
        val oldPage=previewPage
        val oldScroll=pendingPreviewScroll?:previewScroll.scrollY
        val selection=if(keepPlace)DocumentPreviewViewport.caret(value,editor.selectionStart,editor.selectionEnd,value==text())
            else DocumentPreviewViewport.Selection(0,0)
        previewEpoch++;previewJob?.cancel(true);pageRenderEpoch++
        closeMatches();parent=number;revision++;dirty=false;proposal=null;replacing=true
        try{editor.setText(value);editor.setSelection(selection.start,selection.end)}finally{replacing=false}
        editor.clearFocus();root.requestFocus()
        previewPlan=null;previewPage=if(keepPlace)oldPage else 0
        pendingPreviewScroll=if(keepPlace)oldScroll else 0
        paperHost.removeAllViews();pageAnchors.clear()
        paperHost.addView(label(tr("Открываю страницу…","Opening page…"),13f,muted),ww())
        message=if(number==1)tr("Исходник не изменяется","Original is unchanged") else tr("Версия v$number","Version v$number");renderState();queuePreview()
    }
    private var lastQuery=""
    private var searchTicket=0
    private var searchJob:java.util.concurrent.Future<*>?=null
    private fun replaceInDraft(query:String,onlyAt:Int?=null){
        if(!editable()||proposal!=null||query.isBlank()){
            toast(tr("Введи текст для поиска и заверши текущую правку.","Enter a query and finish the current edit."))
            return
        }
        val src=source?:return
        val raw=text()
        val stamp=revision
        val version=parent
        val field=EditText(this).apply{
            setSingleLine(true);filters=arrayOf(InputFilter.LengthFilter(512))
            hint=tr("Оставь пустым для удаления","Leave empty to remove")
        }
        fun current()=editable()&&proposal==null&&source===src&&stamp==revision&&version==parent&&text()==raw
        alert().setTitle(if(onlyAt==null)tr("Заменить все совпадения","Replace all") else tr("Заменить совпадение","Replace match"))
            .setMessage(tr("Без учёта регистра. Найти «$query»","Ignoring case. Find “$query”"))
            .setView(field)
            .setNegativeButton(tr("Отмена","Cancel"),null)
            .setPositiveButton(tr("Сравнить","Review")){_,_->
                if(!current())return@setPositiveButton
                val replacement=field.text.toString()
                val ticket=++searchTicket
                searchJob?.cancel(true)
                searchJob=worker.submit{
                    val attempt=try{
                        val plan=DocumentReplacement.prepare(src.format,raw,query,replacement,onlyAt)
                        val preview=SourceChange.between(raw,plan.value).preview()
                        Result.success(plan to preview)
                    }catch(_:java.util.concurrent.CancellationException){return@submit}
                    catch(e:IllegalArgumentException){Result.failure(e)}
                    catch(e:OutOfMemoryError){Result.failure(e)}
                    main{
                        if(ticket!=searchTicket||!current())return@main
                        val plan=attempt.getOrNull()?.first
                        if(plan==null){
                            toast(if(attempt.exceptionOrNull() is OutOfMemoryError)
                                tr("Недостаточно памяти для замены. Черновик не изменён.","Not enough memory to replace text. Draft unchanged.")
                            else tr("Проверь размер и структуру документа.","Check document size and structure."))
                            return@main
                        }
                        if(plan.value==raw){toast(tr("Нет изменений","No changes"));return@main}
                        alert().setTitle(tr("Совпадений — ","Matches · ")+plan.count)
                            .setMessage(attempt.getOrThrow().second)
                            .setNegativeButton(tr("Отмена","Cancel"),null)
                            .setPositiveButton(tr("В черновик","Apply to draft")){_,_->
                                if(ticket==searchTicket&&current()){
                                    switchMode(false)
                                    editor.text.replace(0,raw.length,plan.value)
                                    if(onlyAt!=null)editor.setSelection((onlyAt+replacement.length).coerceAtMost(editor.length()))
                                    lastQuery=query
                                }
                            }.show()
                    }
                }
            }.show()
    }

    private fun findText(){
        if(!editable())return
        val field=EditText(this).apply{
            setSingleLine(true);filters=arrayOf(InputFilter.LengthFilter(128))
            hint=tr("Слово или фраза","Word or phrase")
            setText(lastQuery);selectAll()
        }
        alert().setTitle(tr("Поиск по тексту","Find in text")).setView(field)
            .setNegativeButton(tr("Отмена","Cancel"),null)
            .setNeutralButton(tr("Заменить","Replace")){_,_->replaceInDraft(field.text.toString())}
            .setPositiveButton(tr("Найти далее","Find next")){_,_->
                val query=field.text.toString()
                if(query.isBlank()||!editable())return@setPositiveButton
                val from=if(query==lastQuery)editor.selectionEnd else 0
                lastQuery=query
                seekMatch(query,from,false)
            }.show()
    }

    private fun closeMatches(){
        searchTicket++
        searchJob?.cancel(true)
        if(::matchBar.isInitialized){
            matchBar.removeAllViews()
            matchBar.visibility=View.GONE
            modeTabs.visibility=View.VISIBLE
        }
    }

    private fun seekMatch(query:String,from:Int,backward:Boolean){
        if(!editable())return
        val raw=text()
        val stamp=revision
        val ticket=++searchTicket
        searchJob?.cancel(true)
        searchJob=worker.submit{
            val hit=DocumentFind.next(raw,query,from,backward)
            main{
                if(ticket!=searchTicket||stamp!=revision||!editable()||text()!=raw)return@main
                if(hit==null){closeMatches();toast(tr("Совпадений нет","No matches"));return@main}
                switchMode(false)
                editor.requestFocus()
                editor.setSelection(hit.start,hit.start+query.length)
                editor.bringPointIntoView(hit.start)
                modeTabs.visibility=View.GONE
                matchBar.removeAllViews()
                matchBar.visibility=View.VISIBLE
                val count=label("${hit.number} / ${hit.total}",13f,ink,true).apply{
                    gravity=Gravity.CENTER
                    accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
                }
                matchBar.addView(count,LinearLayout.LayoutParams(0,-2,1f))
                fun control(symbol:String,description:String,run:()->Unit){
                    matchBar.addView(action(symbol,onTap=run).apply{
                        contentDescription=description;tooltipText=description
                        setPadding(0,0,0,0);background=tap(Color.TRANSPARENT)
                        textSize=19f
                    },LinearLayout.LayoutParams(dp(48),-2))
                }
                control("↑",tr("Предыдущее совпадение","Previous match")){seekMatch(query,hit.start,true)}
                control("↓",tr("Следующее совпадение","Next match")){seekMatch(query,hit.start+query.length,false)}
                control("⇄",tr("Заменить совпадение","Replace match")){
                    if(stamp==revision)replaceInDraft(query,hit.start)
                }
                control("×",tr("Закрыть поиск","Close search")){closeMatches()}
            }
        }
    }

    private fun showVersions(){
        if(!editable())return;val h=history?:return
        val names=listOf(tr("v1 · Исходный документ","v1 · Original"))+h.versions.map{"v${it.number} · "+if(it.kind==DocumentEditKind.MODEL)tr("ИИ из v${it.parent}","AI edit from v${it.parent}") else tr("Правка из v${it.parent}","Edit from v${it.parent}")}
        alert().setTitle(tr("Версии документа","Document versions")).setSingleChoiceItems(names.toTypedArray(),parent-1){dialog,i->
            dialog.dismiss();val next=i+1;if(next==parent)return@setSingleChoiceItems
            if(dirty)alert().setTitle(tr("Несохранённые изменения","Unsaved changes")).setMessage(tr("Открыть другую версию без сохранения текущей правки?","Open another version without saving current changes?"))
                .setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Открыть","Open")){_,_->clearDraft();selectVersion(next)}.show()
            else selectVersion(next)
        }.setNeutralButton(tr("Сравнить","Compare")){_,_->
            val src=source?:return@setNeutralButton
            val draft=text()
            alert().setTitle(tr("Сравнить текущий текст с…","Compare current text with…"))
                .setItems(names.toTypedArray()){_,index->
                    val base=h.sourceAt(src,index+1)?:return@setItems
                    if(base==draft){toast(tr("Нет изменений","No changes"));return@setItems}
                    val diff=SourceChange.between(base,draft)
                    val summary=tr("Строка ","Line ")+diff.line+" · −"+diff.removed.length+" / +"+diff.added.length
                    alert().setTitle("v"+(index+1)+" · "+summary)
                        .setMessage(diff.preview()).setPositiveButton(tr("Закрыть","Close"),null).show()
                }.setNegativeButton(tr("Отмена","Cancel"),null).show()
        }.setNegativeButton(tr("Закрыть","Close"),null).show()
    }
    private fun requestEdit(){
        if(!editable())return;val src=source?:return;val h=history?:return;val draft=text()
        if(!WorkDocumentText.validStored(src.format,draft)){toast(tr("Исправь пустой или недопустимый текст.","Fix empty or invalid text."));return}
        val capturedRevision=revision
        val selected=DocumentEditPolicy.capture(src,h,parent,draft,capturedRevision,editor.selectionStart,editor.selectionEnd,false)
        val whole=DocumentEditPolicy.capture(src,h,parent,draft,capturedRevision,0,draft.length,true)?:return
        val settings=runCatching{ChatStore(this).settings()}.getOrNull()
        if(settings==null||settings.model.isBlank()){toast(tr("Выбери модель в настройках.","Choose a model in Settings."));return}
        val content=col().apply{setPadding(dp(16),dp(8),dp(16),dp(8))}
        content.addView(label(tr("Модель получит только выбранный текст и указание. История чата, память, другие файлы не отправляются.","Only the selected text and instruction are sent. Chat history, memory and other files are not sent."),13f,muted),ww())
        val choices=RadioGroup(this).apply{orientation=RadioGroup.VERTICAL}
        val selectedRadio=RadioButton(this).apply{id=View.generateViewId();text=tr("Выделение · ${selected?.selected?.length?:0} симв.","Selection · ${selected?.selected?.length?:0} chars");isEnabled=selected!=null;setTextColor(ink);buttonTintList=ColorStateList.valueOf(ink);minHeight=dp(48)}
        val wholeRadio=RadioButton(this).apply{id=View.generateViewId();text=tr("Весь документ · ${draft.length} симв.","Entire document · ${draft.length} chars");setTextColor(ink);buttonTintList=ColorStateList.valueOf(ink);minHeight=dp(48)}
        choices.addView(selectedRadio);choices.addView(wholeRadio)
        // No implicit authorization to transmit a whole document.
        if(selected!=null)choices.check(selectedRadio.id)
        content.addView(choices,ww())
        val instruction=EditText(this).apply{
            hint=tr("Что изменить?","What should change?");setTextColor(ink);setHintTextColor(muted);typeface=type;textSize=15f
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines=2;maxLines=5;gravity=Gravity.TOP or Gravity.START;background=shape(soft)
            setPadding(dp(10),dp(9),dp(10),dp(9));filters=arrayOf(InputFilter.LengthFilter(DocumentEditPolicy.MAX_INSTRUCTION_CHARS))
        }
        content.addView(instruction,ww())
        val scroll=ScrollView(this).apply{addView(content)}
        val dialog=alert().setTitle(tr("Правка ИИ","AI edit")).setView(scroll).setNegativeButton(tr("Отмена","Cancel"),null).setPositiveButton(tr("Предложить правку","Suggest edit"),null).create()
        dialog.setOnShowListener{
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                val input=instruction.text.toString().trim()
                val choice=when(choices.checkedRadioButtonId){selectedRadio.id->selected;wholeRadio.id->whole;else->null}
                if(input.isBlank()||choice==null){toast(tr("Укажи область и задачу правки.","Choose the scope and describe the edit."));return@setOnClickListener}
                if(revision!=capturedRevision||history!=h||parent!=choice.parent||!editable()){toast(tr("Документ изменился. Выбери область заново.","Document changed. Select the range again."));return@setOnClickListener}
                if(startModel(src,h,choice,input,settings))dialog.dismiss()
            }
        }
        dialog.show();dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
    private fun startModel(src:EditableDocumentSource,h:DocumentHistory,selection:DocumentSelection,instruction:String,settings:ChatSettings):Boolean{
        val token=Any();val call=ApiCall()
        if(!WorkExecutionLease.tryAcquireEditor(token){GenerationCoordinator.activeCount()==0&&!ArenaComparisonLease.hasActiveComparison()}){
            toast(tr("Сейчас работает другая модель. Текст можно править вручную.","Another model is busy. Manual editing is available."));return false
        }
        activeCall=call;proposal=null;setStatus(tr("Готовлю предложение правки…","Preparing edit…"));val app=applicationContext
        worker.execute{
            val result=runCatching{
                call.check()
                require(DocumentSourceResolver.resolve(app,origin)==src&&DocumentVersionStore(app).read(src)==h){"Версия изменилась"}
                val store=ChatStore(app);val current=store.settings()
                require(current.baseUrl==settings.baseUrl&&current.model==settings.model&&current.reasoning==settings.reasoning&&current.temperature==settings.temperature){"Подключение изменилось"}
                val key=store.apiKeyFor(settings.baseUrl);val effort=ReasoningProfiles.normalize(settings.reasoning)
                require(settings.reasoning.isBlank()||settings.reasoning=="default"||effort!=null){"Проверь уровень рассуждений"}
                DocumentModelEditor.propose(src.format,selection,instruction,key,call){messages,info,delta->
                    ApiClient.streamWithInfo(ApiConfig(settings.baseUrl,key),settings.model,messages,effort,settings.temperature,call,info,delta)
                }
            }
            WorkExecutionLease.releaseEditor(token)
            main{
                if(activeCall!==call)return@main
                activeCall=null
                if(call.isCanceled){setStatus(tr("Запрос остановлен. Рабочая копия не изменена.","Request stopped. Working copy unchanged."));return@main}
                result.onSuccess{candidate->
                    if(DocumentEditPolicy.apply(src,h,parent,text(),revision,candidate)==null)setStatus(tr("Ответ не подходит к текущей редакции. Документ не изменён.","The answer no longer matches this revision. Document unchanged."))
                    else{proposal=candidate;setStatus(tr("Правка готова к просмотру.","Edit ready to review."));if(visibleScreen)showProposal(candidate)}
                }.onFailure{setStatus(tr("Не удалось получить целую правку. Документ не изменён; автоматического повтора нет.","Could not get a complete edit. Document unchanged; no automatic retry."))}
            }
        }
        return true
    }
    private fun showProposal(value:DocumentProposal){
        val s=source?:return;val h=history?:return
        if(proposal!==value||!editable())return
        val proposed=DocumentEditPolicy.apply(s,h,parent,text(),revision,value)?:run{proposal=null;setStatus(tr("Рабочая копия изменилась. Старая правка не применена.","Working copy changed. Previous edit not applied."));return}
        val box=col().apply{setPadding(dp(14),dp(7),dp(14),dp(12))}
        box.addView(label(tr("Новая версия v${h.head+1} из v$parent · ","New v${h.head+1} from v$parent · ")+if(value.selection.whole)tr("весь документ","whole document") else tr("фрагмент","selection"),13f,muted,true),ww());gap(box,6)
        box.addView(label(tr("Предложение · ${value.replacement.length} симв. Не сохранено.","Suggestion · ${value.replacement.length} chars. Not saved."),12f,muted),ww())
        if(dirty)box.addView(label(tr("Версия также сохранит текущие ручные изменения.","This version will also save current manual changes."),12f,muted),ww())
        gap(box,7)
        fun formatted(raw:String):CharSequence=if(raw.isEmpty())tr("(Выделение будет удалено)","(Selection will be removed)") else
            if(raw.length<=24_000)NativeMath.format(raw,(resources.displayMetrics.widthPixels-dp(60)).coerceAtLeast(dp(130)),soft) else raw
        val preview=label("",14f,ink).apply{text=formatted(value.replacement);setTextIsSelectable(true)}
        var before=false
        box.addView(action(tr("Было / стало","Before / after")){before=!before;preview.text=formatted(if(before)value.selection.selected else value.replacement)},ww());gap(box,7)
        box.addView(preview,ww())
        val scroll=ScrollView(this).apply{addView(box)}
        val dialog=alert().setTitle(tr("Предложенная правка","Suggested edit")).setView(scroll).setNegativeButton(tr("Не применять","Discard")){_,_->proposal=null;setStatus(tr("Предложение отклонено. Документ не изменён.","Suggestion discarded. Document unchanged."))}
            .setPositiveButton(tr("Сохранить новую версию","Save new version"),null).create()
        dialog.setOnShowListener{
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                // Exact captured selection bounds/hash and full draft revision
                // are revalidated; a moved cursor alone cannot change the patch.
                val current=DocumentEditPolicy.apply(s,h,parent,text(),revision,value)
                if(current!=proposed||proposal!==value||history!=h||!editable()){
                    toast(tr("Версия изменилась. Старая правка не применена.","Version changed. Previous edit not applied."));return@setOnClickListener
                }
                dialog.dismiss();saveVersion(proposed,DocumentEditKind.MODEL,false)
            }
        };dialog.show()
    }
    private fun saveManual(exportAfter:Boolean,closeAfter:Boolean=false){
        if(!editable())return;val s=source?:return;val h=history?:return;val draft=text()
        if(h.sourceAt(s,parent)==draft){dirty=false;clearDraft();setStatus(tr("Нет изменений.","No changes."));if(closeAfter)finish()else if(exportAfter)prepareExport();return}
        if(!WorkDocumentText.validStored(s.format,draft)){toast(tr("Проверь непустой текст, разрывы страниц и предел 200 000 символов.","Check the text, page breaks and 200,000 character limit."));return}
        saveVersion(draft,DocumentEditKind.MANUAL,exportAfter,closeAfter)
    }
    private fun saveVersion(value:String,kind:DocumentEditKind,exportAfter:Boolean,closeAfter:Boolean=false){
        if(!editable())return;val s=source?:return;val h=history?:return
        if(h.head>=DocumentVersionStore.MAX_VERSIONS){toast(tr("Достигнут лимит версий.","Version limit reached."));return}
        if(h.sourceAt(s,parent)==value){proposal=null;setStatus(tr("Версия совпадает с исходной.","Same as original version."));return}
        val base=parent;busy=true;setStatus(tr("Сохраняю новую версию…","Saving new version…"));val app=applicationContext
        worker.execute{
            val result=runCatching{
                DocumentExportPlan.parse(s.format,value,true)
                DocumentVersionStore(app).append(s,h,base,value,kind,verifySource={DocumentSourceResolver.resolve(app,origin)==s})?:error("Конфликт версий")
            }
            main{
                busy=false
                result.onSuccess{updated->clearDraft();history=updated;selectVersion(updated.head,keepPlace=true);if(closeAfter)finish()else if(exportAfter)prepareExport()}
                    .onFailure{setStatus(tr("Не удалось сохранить новую версию. Проверь исходник или открой документ заново; оригинал не изменён.","Could not save version. Reopen the document; the original is unchanged."))}
            }
        }
    }
    private fun prepareExport(){
        if(!editable()||pendingExport!=null||dirty||parent<1)return
        val s=source?:return;val h=history?:return;val version=parent;val value=h.sourceAt(s,version)?:return
        val app=applicationContext;busy=true;setStatus(tr("Собираю файл версии v$version…","Generating v$version…"))
        worker.execute{
            val result=runCatching{
                check(DocumentSourceResolver.resolve(app,origin)==s)
                val store=DocumentVersionStore(app);check(store.read(s).sourceAt(s,version)==value)
                val name=store.filename(s,version)
                val saved=ArtifactStore(app).prepare(s.format,name,value,workDocument=true)
                var staged=saved
                try{
                    check(saved.title==name&&saved.format==s.format)
                    staged=ExportStaging.stage(app,saved)
                    val proof=ExportStaging.proof(app,staged);PendingExport(staged,s.identity,version,proof.sha,proof.size)
                }catch(e:Exception){if(staged!==saved)ExportStaging.release(app,staged);saved.file.delete();throw e}
            }
            runOnUiThread {
                // Check lifecycle again at dispatch, not just before posting.
                if(dead||isFinishing){result.getOrNull()?.saved?.let{ExportStaging.release(app,it)};return@runOnUiThread}
                busy=false
                result.onSuccess{pending->
                    pendingExport=pending;setStatus(tr("Выбери место для новой копии.","Choose where to save the copy."))
                    try{startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
                        addCategory(Intent.CATEGORY_OPENABLE);type=pending.saved.format.mime;putExtra(Intent.EXTRA_TITLE,pending.saved.title)
                    },EXPORT_REQUEST)}catch(_:Exception){pendingExport=null;ExportStaging.release(app,pending.saved);setStatus(tr("Не удалось открыть сохранение.","Couldn't open save picker."))}
                }.onFailure{setStatus(tr("Не удалось собрать файл. Сохранённая версия остаётся в приложении.","Could not generate the file. The saved version remains in the app."))}
            }
        }
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=EXPORT_REQUEST)return
        val pending=pendingExport?:run{
            if(resultCode==RESULT_OK)setStatus(tr("Подготовленная копия недоступна. Экспортируй сохранённую версию заново.","Prepared copy is unavailable. Export the saved version again."))
            return
        };pendingExport=null;val uri=data?.data
        if(resultCode!=RESULT_OK||uri?.scheme!="content"){ExportStaging.release(this,pending.saved);setStatus(tr("Сохранение копии отменено.","Copy saving cancelled."));return}
        busy=true;setStatus(tr("Записываю новую копию…","Writing copy…"));val app=applicationContext
        worker.execute{
            val result=runCatching{
                val s=DocumentSourceResolver.resolve(app,origin)?:error("Исходник недоступен")
                check(s.identity==pending.identity&&s.format==pending.saved.format)
                check(DocumentVersionStore(app).read(s).sourceAt(s,pending.version)!=null)
                ExportStaging.commit(app,pending.saved,ExportStaging.Proof(pending.size,pending.sha),
                    openDestination={app.contentResolver.openOutputStream(uri,"wt")},
                    readDestination={app.contentResolver.openInputStream(uri)})
            }
            ExportStaging.release(app,pending.saved)
            main{busy=false;setStatus(if(result.isSuccess)tr("Копия v${pending.version} сохранена. Оригинал не изменён.","Copy v${pending.version} saved. Original unchanged.") else tr("Не удалось подтвердить полную запись копии. Проверь выбранный файл. Сохранённая версия доступна в приложении.","Could not verify the entire saved copy. Check the selected file. The version remains in the app."))}
        }
    }
    private fun restoreExport(state:Bundle?):PendingExport?=runCatching{
        val name=state?.getString("exportFile")?:return null
        val fmt=ArtifactFormat.entries.firstOrNull{WorkDocumentText.document(it)&&name.endsWith("."+it.extension)}?:return null
        require(validLocalId(name.substringBeforeLast('.')))
        val title=state.getString("exportName")?:return null;require(chatArtifactName(title,fmt.extension)==title)
        val ident=state.getString("exportIdentity")?:return null;val sha=state.getString("exportSha")?:return null
        val version=state.getInt("exportVersion");val size=state.getLong("exportSize")
        require(ident.matches(Regex("[a-f0-9]{64}"))&&sha.matches(Regex("[a-f0-9]{64}"))&&version in 1..DocumentVersionStore.MAX_VERSIONS&&size in 1..16_777_216L)
        val staged=ExportStaging.restore(this,name,fmt,title,ExportStaging.Proof(size,sha))?:return null
        PendingExport(staged,ident,version,sha,size)
    }.getOrNull()
    override fun onSaveInstanceState(outState:Bundle){
        outState.putInt("viewVersion",parent);outState.putBoolean("previewMode",previewMode);outState.putInt("previewPage",previewPage)
        outState.putInt("previewScrollY",(pendingPreviewScroll?:if(::previewScroll.isInitialized)previewScroll.scrollY else 0).coerceAtLeast(0))
        persistDraft()
        pendingExport?.let{p->outState.putString("exportFile",p.saved.file.name);outState.putString("exportName",p.saved.title)
            outState.putString("exportIdentity",p.identity);outState.putString("exportSha",p.sha)
            outState.putInt("exportVersion",p.version);outState.putLong("exportSize",p.size)}
        super.onSaveInstanceState(outState)
    }
    override fun onResume(){super.onResume();visibleScreen=true}
    override fun onPause(){visibleScreen=false;if(::editor.isInitialized){editor.removeCallbacks(draftWrite);persistDraft()};super.onPause()}
    override fun onBackPressed(){
        if(busy){toast(tr("Завершаю сохранение версии…","Finishing version save…"));return}
        if(activeCall!=null){alert().setTitle(tr("Остановить запрос?","Stop request?")).setMessage(if(dirty)tr("Несохранённые ручные изменения будут потеряны.","Unsaved manual changes will be lost.") else tr("Документ не изменится.","Document remains unchanged."))
            .setNegativeButton(tr("Остаться","Stay"),null).setPositiveButton(tr("Остановить и выйти","Stop and exit")){_,_->activeCall?.cancel();if(dirty)clearDraft();dirty=false;finish()}.show();return}
        if(dirty){alert().setTitle(tr("Несохранённая рабочая копия","Unsaved working copy")).setMessage(tr("Сохранить изменения отдельной версией?","Save changes as a new version?"))
            .setNegativeButton(tr("Отмена","Cancel"),null).setNeutralButton(tr("Выйти без сохранения","Exit without saving")){_,_->clearDraft();dirty=false;finish()}
            .setPositiveButton(tr("Сохранить версию","Save version")){_,_->saveManual(false,true)}.show();return}
        super.onBackPressed()
    }
    override fun onDestroy(){dead=true;searchJob?.cancel(true);previewEpoch++;pageRenderEpoch++;if(::editor.isInitialized)editor.removeCallbacks(draftWrite);previewJob?.cancel(true);previewWorker.shutdownNow();activeCall?.cancel();worker.shutdown();super.onDestroy()}
}
