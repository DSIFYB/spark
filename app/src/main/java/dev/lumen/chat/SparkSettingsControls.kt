package dev.lumen.chat

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Shared compact native Settings geometry, using available window bounds
 * instead of a fixed-height sheet. Row heights are minima, not text clamps. */
internal object SettingsLayout {
    const val TAP_DP=48
    const val ROW_DP=52
    const val ICON_SLOT_DP=32
    const val INDICATOR_DP=32
    const val PAGE_DP=16
    const val SECTION_GAP_DP=12
    const val RADIUS_DP=16
    const val ROW_INSET_DP=8
    const val ROW_ICON_GAP_DP=8
    const val ROW_TEXT_INSET_DP=ROW_INSET_DP+ICON_SLOT_DP+ROW_ICON_GAP_DP
    const val SECTION_SPACING_DP=18
    const val TAB_GAP_DP=4
    const val TAB_HORIZONTAL_PAD_DP=9
    const val SHEET_WIDTH_DP=520
    fun width(windowPx:Int,density:Float):Int{
        val inset=if(windowPx/density<320f)8 else 12
        return (windowPx-(2*inset*density).roundToInt()).coerceAtLeast(1)
            .coerceAtMost((SHEET_WIDTH_DP*density).roundToInt().coerceAtLeast(1))
    }
    fun heightCap(windowPx:Int):Int=(windowPx*.78f).roundToInt().coerceAtLeast(1)
    fun stackFooter(width:Int,first:Int,second:Int,gap:Int):Boolean =
        width-gap<2*maxOf(first,second)
    fun tabMinWidth(widestLabelPx:Float,touchPx:Int,horizontalPadPx:Int):Int =
        maxOf(touchPx,kotlin.math.ceil(widestLabelPx.toDouble()).toInt()+2*horizontalPadPx)
}

/** Small native visual primitives shared by the screen and its sheets. They
 * own no preference, API call, model settings, or keyboard behavior. */
internal object SettingsChrome {
    fun mix(base:Int,foreground:Int,alpha:Float):Int{
        val amount=alpha.coerceIn(0f,1f)
        fun channel(shift:Int):Int{
            val a=(base ushr shift) and 255
            val b=(foreground ushr shift) and 255
            return (a+(b-a)*amount).roundToInt()
        }
        return (0xff shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    fun selectionRipple(normal:Int,selected:Int,cornerPx:Float,dark:Boolean):RippleDrawable{
        fun fill(color:Int)=GradientDrawable().apply{setColor(color);cornerRadius=cornerPx}
        val states=StateListDrawable().apply{
            addState(intArrayOf(android.R.attr.state_selected),fill(selected))
            addState(intArrayOf(android.R.attr.state_focused),fill(selected))
            addState(intArrayOf(),fill(normal))
        }
        return RippleDrawable(ColorStateList.valueOf(if(dark)0x28FFFFFF else 0x17000000),states,fill(Color.WHITE))
    }

    fun switchTints(control:Switch,surface:Int,ink:Int,accent:Int){
        val off=mix(surface,ink,.50f)
        val states=arrayOf(intArrayOf(-android.R.attr.state_enabled,android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_enabled),intArrayOf(android.R.attr.state_checked),intArrayOf())
        control.trackTintList=ColorStateList(states,intArrayOf(mix(surface,accent,.28f),mix(surface,ink,.24f),accent,off))
        control.thumbTintList=ColorStateList(states,intArrayOf(mix(surface,SparkDesignTokens.contrastInk(accent),.55f),
            mix(surface,ink,.60f),SparkDesignTokens.contrastInk(accent),SparkDesignTokens.contrastInk(off)))
        control.setSplitTrack(false)
    }

    /** A single accessibility target announces the app label, help and actual
     * native checked state. Both the row and its embedded switch work by touch. */
    fun switchRow(row:LinearLayout,control:Switch,description:String){
        row.contentDescription=description
        row.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
        row.isFocusable=true
        row.isEnabled=control.isEnabled
        control.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        control.isFocusable=false
        row.setAccessibilityDelegate(object:View.AccessibilityDelegate(){
            override fun onInitializeAccessibilityNodeInfo(host:View,info:AccessibilityNodeInfo){
                super.onInitializeAccessibilityNodeInfo(host,info)
                info.className=Switch::class.java.name
                info.isCheckable=true
                info.isChecked=control.isChecked
                info.isEnabled=control.isEnabled
            }
        })
        if(control.isEnabled)row.setOnClickListener{control.isChecked=!control.isChecked}
    }

    fun announceSwitchChange(row:LinearLayout){
        row.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }
}

/** Pure slider mappings; opening a dialog must never quantize the saved preference. */
internal object SettingsControlScale {
    const val MIN_BUDGET=1024
    const val MAX_BUDGET=1_000_000
    const val TEMP_STEPS=20
    private val contextStops=listOf(MIN_BUDGET,4096,8192,16384,32768,65536,100_000,131072,200_000,262144,500_000,750_000,MAX_BUDGET)
    fun validTemperature(value:Double?):Boolean=value==null||value.isFinite()&&value in 0.0..2.0
    fun temperatureProgress(value:Double?):Int=((value?.takeIf{it.isFinite()}?:1.0).coerceIn(0.0,2.0)*10).roundToInt()
    fun temperatureValue(progress:Int):Double=progress.coerceIn(0,TEMP_STEPS)/10.0
    fun temperatureLabel(value:Double?):String=when{
        value==null -> "Авто"
        validTemperature(value)&&temperatureValue(temperatureProgress(value))==value -> String.format(Locale.ROOT,"%.1f",value)
        else -> value.toString() // imported value is shown exactly, not rounded by a thumb
    }
    fun budgetLimit(modelLimit:Int?):Int=modelLimit?.coerceIn(0,MAX_BUDGET)?:MAX_BUDGET
    fun effectiveBudget(value:Int,modelLimit:Int?):Int=minOf(value.coerceIn(MIN_BUDGET,MAX_BUDGET),budgetLimit(modelLimit))
    fun budgetSteps(current:Int,modelLimit:Int?):List<Int>{
        val upper=budgetLimit(modelLimit)
        if(upper<MIN_BUDGET)return emptyList()
        return (contextStops.filter{it<=upper}+listOf(upper)+listOf(current).filter{it in MIN_BUDGET..upper}).distinct().sorted()
    }
    fun nearestBudget(steps:List<Int>,value:Int):Int=steps.indices.minByOrNull{abs(steps[it].toLong()-value.toLong())}?:0
    fun parseBudget(raw:String,current:Int,modelLimit:Int?):Int?{
        if(raw.length>24)return null
        val plain=raw.filterNot{it.isWhitespace()}
        if(plain.isEmpty()||plain.any{it !in '0'..'9'})return null
        val n=plain.toIntOrNull()?.takeIf{it in MIN_BUDGET..MAX_BUDGET}?:return null
        // A stored global budget above a smaller model's current limit is legitimate:
        // reopening/cancelling/saving unchanged must not overwrite it. New edits obey cap.
        return n.takeIf{it==current||it<=budgetLimit(modelLimit)}
    }
    fun grouped(value:Int):String=value.toString().reversed().chunked(3).joinToString(" ").reversed()

    // Only canonical ordinal IDs may occupy an ordered slider. Unranked
    // provider-specific modes (including ambiguous "ultra") remain choices.
    private val reasoningOrder=listOf("none","minimal","low","medium","high","xhigh","max")
    fun reasoningSteps(offered:List<String>):List<String>{
        val actual=offered.toSet()
        return reasoningOrder.filter{it in actual}
    }
}

internal class TemperatureDraft(val original:Double?) {
    var value:Double?=original; private set
    private var manual=original?:1.0
    val auto:Boolean get()=value==null
    val changed:Boolean get()=value!=original
    fun setAuto(on:Boolean){if(on){value?.let{manual=it};value=null}else if(value==null)value=manual}
    fun move(progress:Int){manual=SettingsControlScale.temperatureValue(progress);value=manual}
}

/** Compact selector order is the supplied model order, not an invented ranking.
 * Two columns make ordinary phone choices short, while large system text and
 * narrow windows retain a single accessible column. */
internal object QuickReasoningPolicy {
    fun available(choices:List<ReasoningChoice>):List<ReasoningChoice> = choices.distinctBy{it.id}
    fun ranked(choices:List<ReasoningChoice>):List<ReasoningChoice>{
        val actual=available(choices)
        return SettingsControlScale.reasoningSteps(actual.map{it.id})
            .mapNotNull{id->actual.firstOrNull{it.id==id}}.takeIf{it.size>=2}.orEmpty()
    }
    fun at(ordered:List<ReasoningChoice>,position:Int):ReasoningChoice?=ordered.getOrNull(position)
    fun current(raw:String)=if(raw=="default")"" else raw
    fun columns(count:Int,widthDp:Int,fontScale:Float):Int=if(count>=3&&widthDp>=360&&fontScale<=1.15f)2 else 1
    fun requiresWarning(choice:ReasoningChoice,current:String)=choice.id!=this.current(current)&&choice.source==ReasoningSource.EXPERIMENTAL
    fun shortLabel(choice:ReasoningChoice)=if(choice.id.isBlank())"Авто" else choice.label
}

/** Reasoning is a short ordinal axis, not a continuous numeric setting.
 * The native SeekBar retains its touch, DPAD and accessibility range actions;
 * tick centers coincide with the native seek positions. */
internal object ReasoningStepGeometry {
    const val TRACK_DP=8
    const val SELECTED_DP=26
    const val TOUCH_DP=52
    data class Axis(val centers:List<Float>,val cell:Float,val gap:Float,val inset:Int)
    fun axis(width:Int,density:Float,steps:Int):Axis{
        if(width<=0||density<=0f||!density.isFinite()||steps<2)return Axis(emptyList(),0f,0f,0)
        val outer=minOf(4*density,width/(4f*steps))
        val initialCell=(width-outer*2)/steps
        val inset=(outer+initialCell/2).roundToInt().coerceIn(0,(width-1)/2)
        val cell=(width-2f*inset)/(steps-1)
        return Axis(List(steps){inset+it*cell},cell,minOf(4*density,cell*.18f),inset)
    }
}

/** Once-only dispatch shared by taps, native release, keyboard and accessibility.
 * A callback after the sheet was dismissed cannot apply a preference. */
internal class ReasoningSelectionGuard {
    var closed=false
        private set
    fun take(showing:Boolean):Boolean{
        if(closed||!showing)return false
        closed=true
        return true
    }
}

internal class ReasoningStepBar(context:android.content.Context,private val accent:Int,
                                private val inactive:Int,private val surface:Int):SeekBar(context){
    private val stroke=Paint(Paint.ANTI_ALIAS_FLAG)
    private val density get()=resources.displayMetrics.density
    private fun px(dp:Int)=dp*density
    var manualSelected=false
        set(value){if(field!=value){field=value;invalidate()}}
    init{
        minimumHeight=px(ReasoningStepGeometry.TOUCH_DP).roundToInt()
        isFocusable=true
        // The ordinal scale always runs low-to-high from left to right,
        // including a system locale whose native layout direction is RTL.
        layoutDirection=View.LAYOUT_DIRECTION_LTR
        // The native thumb is transparent; its progress positions still
        // provide the exact framework touch and accessibility range.
        thumb=GradientDrawable().apply{setColor(Color.TRANSPARENT);setSize(2,2)}
        thumbOffset=1
        tickMark=null
        progressDrawable=ColorDrawable(Color.TRANSPARENT)
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        val axis=ReasoningStepGeometry.axis(w,density,max+1)
        if(paddingLeft!=axis.inset||paddingRight!=axis.inset)setPadding(axis.inset,0,axis.inset,0)
        super.onSizeChanged(w,h,oldw,oldh)
    }
    private var cachedAxis:ReasoningStepGeometry.Axis?=null
    private var axisWidth=-1
    private var axisMax=-1
    private var ramp:android.graphics.LinearGradient?=null
    private var rampWidth=-1
    private var rampInset=-1

    override fun onDraw(canvas:Canvas){
        val axis=cachedAxis?.takeIf{axisWidth==width&&axisMax==max}
            ?:ReasoningStepGeometry.axis(width,density,max+1).also{
                cachedAxis=it;axisWidth=width;axisMax=max
            }
        if(axis.centers.isEmpty()||height<=0)return
        val cy=height*.5f
        val start=axis.centers.first()
        val end=axis.centers.last()
        if(end<=start)return
        val x=axis.centers[progress.coerceIn(axis.centers.indices)]
        val radius=minOf(px(ReasoningStepGeometry.SELECTED_DP)/2,axis.cell*.36f,cy*.65f,start)
        val half=minOf(px(ReasoningStepGeometry.TRACK_DP)/2,radius*.35f)
        if(rampWidth!=width||rampInset!=axis.inset){
            rampWidth=width
            rampInset=axis.inset
            ramp=android.graphics.LinearGradient(start,cy,end,cy,
                SettingsChrome.mix(accent,surface,.44f),accent,android.graphics.Shader.TileMode.CLAMP)
        }
        stroke.color=SettingsChrome.mix(surface,inactive,.28f)
        canvas.drawRoundRect(start-half,cy-half,end+half,cy+half,half,half,stroke)
        if(manualSelected){
            stroke.shader=ramp
            canvas.drawRoundRect(start-half,cy-half,x+half,cy+half,half,half,stroke)
            stroke.shader=null
        }
        axis.centers.forEachIndexed{index,center->
            stroke.color=if(manualSelected&&index<progress)surface else inactive
            if(index!=progress||!manualSelected){
                val tick=minOf(density,half*.48f)
                canvas.drawRoundRect(center-tick,cy-half*.62f,center+tick,cy+half*.62f,tick,tick,stroke)
            }
        }
        // Auto has no ordinal position. Draw the thumb only for a real level.
        if(!manualSelected)return
        stroke.color=SettingsChrome.mix(surface,accent,if(isPressed||isFocused).24f else .12f)
        canvas.drawCircle(x,cy,radius*1.38f,stroke)
        stroke.color=accent
        canvas.drawCircle(x,cy,radius,stroke)
        stroke.color=surface
        canvas.drawCircle(x,cy,radius*.78f,stroke)
        stroke.color=accent
        val grip=radius*.22f
        for(i in -1..1){
            val at=x+i*grip
            canvas.drawRoundRect(at-grip*.22f,cy-grip*1.35f,at+grip*.22f,cy+grip*1.35f,grip,grip,stroke)
        }
    }
}

/** Native monochrome settings sheets. No persistence happens here: detailed
 * settings use Save, compact reasoning applies only an explicit chosen item. */
/** Draw a single 18dp checkmark in a fixed, trailing 32dp slot. The row owns
 * click/selection accessibility; unlike a font glyph or RadioButton this never
 * drifts with text scaling and reserves the same width when unselected. */
internal class SettingsSelectionMark(context:android.content.Context,private var tint:Int):View(context){
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{
        style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND
    }
    private var checked=false
    fun update(value:Boolean,color:Int=tint){
        checked=value;tint=color;invalidate()
    }
    init{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO;isClickable=false;isFocusable=false}
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        if(!checked)return
        val d=resources.displayMetrics.density
        val cx=width/2f;val cy=height/2f
        paint.color=tint;paint.strokeWidth=2*d
        val path=Path().apply{
            moveTo(cx-7*d,cy);lineTo(cx-2*d,cy+5*d);lineTo(cx+7*d,cy-5*d)
        }
        canvas.drawPath(path,paint)
    }
}

internal object SparkSettingsControls {
    data class ReasoningRow(val id:String,val title:String,val detail:String?=null)

    private class Sheet(val activity:Activity,val face:Typeface,val dark:Boolean) {
        private val palette=SparkVisualStyle.palette(activity,dark)
        val bg=palette.surface
        val ink=palette.ink
        val muted=palette.muted
        val soft=palette.soft
        val line=palette.line
        val navigationSelection=palette.selection
        val style=SparkAccent.current(activity)
        val accent=style.color(dark,palette.accent)
        // Section heads may remain expressive. Selected rows and action
        // labels are medium, not an 800-weight display headline repeated.
        val headingFace=SparkTypography.title(activity)
        val bold=SparkTypography.reading(activity,SparkDesignTokens.Type.CONTROL_WEIGHT)
        val dialog=Dialog(activity)
        val root=column().apply{
            setPadding(dp(16),dp(14),dp(16),dp(12))
            isFocusableInTouchMode=true
        }
        private var footerRow:LinearLayout?=null
        private var finished=false
        fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
        fun ww()=LinearLayout.LayoutParams(-1,-2)
        fun column()=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
        fun row()=LinearLayout(activity).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        fun gap(parent:LinearLayout,n:Int)=parent.addView(View(activity),LinearLayout.LayoutParams(1,dp(n)))
        fun card(fill:Int,radius:Int,border:Int?=null)=GradientDrawable().apply{
            setColor(fill);cornerRadius=dp(radius).toFloat();border?.let{setStroke(dp(1),it)}
        }
        fun tap(fill:Int,radius:Int)=RippleDrawable(ColorStateList.valueOf(if(dark)0x28FFFFFF else 0x17000000),
            card(fill,radius),card(Color.WHITE,radius))
        fun choiceTap(radius:Int)=SettingsChrome.selectionRipple(Color.TRANSPARENT,
            SettingsChrome.mix(bg,ink,.085f),dp(radius).toFloat(),dark)
        fun text(value:String,sp:Float,color:Int=ink,typeface:Typeface=face)=TextView(activity).apply{
            text=value;textSize=sp;this.typeface=typeface;setTextColor(color);includeFontPadding=false
            paint.isFakeBoldText=false
            setLineSpacing(dp(1).toFloat(),SparkDesignTokens.Type.UI_LINE_MULTIPLIER)
        }
        fun heading(title:String){
            root.addView(text(title,20f,ink,headingFace).apply{
                if(Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
            },ww())
            gap(root,6)
        }
        fun button(label:String,primary:Boolean,action:()->Unit)=Button(activity).apply{
            text=label;textSize=14f;typeface=bold;paint.isFakeBoldText=false;isAllCaps=false
            setTextColor(if(primary)bg else ink);minimumHeight=dp(SettingsLayout.TAP_DP);minHeight=dp(SettingsLayout.TAP_DP)
            setPadding(dp(12),dp(6),dp(12),dp(6));gravity=Gravity.CENTER
            backgroundTintList=null; background=tap(if(primary)ink else Color.TRANSPARENT,14)
            stateListAnimator=null;elevation=0f
            isFocusable=true;setOnClickListener{action()}
        }
        fun setSaveEnabled(save:Button,enabled:Boolean){save.isEnabled=enabled;save.alpha=if(enabled)1f else .42f}
        fun footer(onSave:()->Unit):Button{
            val cancel=button(SparkLocale.t(activity,"Отмена","Cancel"),false){dialog.dismiss()}
            val save=button(SparkLocale.t(activity,"Сохранить","Save"),true){if(!finished){
                finished=true;dialog.dismiss()
                if(!activity.isFinishing&&!activity.isDestroyed)onSave()
            }}
            val spacer=View(activity).apply{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
            val buttons=object:LinearLayout(activity){
                override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
                    // Measure the actual localized labels with the user's scaled font.
                    // Two equal cells look tidy until a word has to break mid-label.
                    fun naturalWidth(button:Button)=maxOf(dp(SettingsLayout.TAP_DP),
                        kotlin.math.ceil(button.paint.measureText(button.text.toString())).toInt()+
                            button.compoundPaddingLeft+button.compoundPaddingRight)
                    val stacked=View.MeasureSpec.getMode(widthMeasureSpec)!=View.MeasureSpec.UNSPECIFIED&&
                        SettingsLayout.stackFooter(View.MeasureSpec.getSize(widthMeasureSpec)-paddingLeft-paddingRight,
                            naturalWidth(cancel),naturalWidth(save),dp(10))
                    val direction=if(stacked)VERTICAL else HORIZONTAL
                    if(orientation!=direction){
                        orientation=direction
                        cancel.layoutParams=if(stacked)LinearLayout.LayoutParams(-1,-2) else LinearLayout.LayoutParams(0,-2,1f)
                        spacer.layoutParams=if(stacked)LinearLayout.LayoutParams(1,dp(8)) else LinearLayout.LayoutParams(dp(10),1)
                        save.layoutParams=if(stacked)LinearLayout.LayoutParams(-1,-2) else LinearLayout.LayoutParams(0,-2,1f)
                    }
                    super.onMeasure(widthMeasureSpec,heightMeasureSpec)
                }
            }.apply{
                orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
                setPadding(dp(16),dp(6),dp(16),dp(12))
                addView(cancel,LinearLayout.LayoutParams(0,-2,1f))
                addView(spacer,LinearLayout.LayoutParams(dp(10),1))
                addView(save,LinearLayout.LayoutParams(0,-2,1f))
            }
            footerRow=buttons
            return save
        }
        fun slider(maximum:Int,position:Int,label:String)=SeekBar(activity).apply{
            max=maximum.coerceAtLeast(0);progress=position.coerceIn(0,max)
            progressTintList=ColorStateList.valueOf(accent)
            progressBackgroundTintList=ColorStateList.valueOf(line)
            thumbTintList=ColorStateList.valueOf(accent)
            minimumHeight=dp(48);setPadding(dp(8),0,dp(8),0)
            contentDescription=label
        }
        /** Native accessibility/touch behavior; visual track 3dp, thumb 16dp,
         * actual touch and focus height always >=48dp. */
        fun thinSlider(maximum:Int,position:Int,label:String,showTicks:Boolean=true)=slider(maximum,position,label).apply{
            val inactiveTrack=SettingsChrome.mix(bg,ink,.27f)
            val backgroundTrack=card(inactiveTrack,2)
            val foregroundTrack=ClipDrawable(card(accent,2),Gravity.START,ClipDrawable.HORIZONTAL)
            progressDrawable=LayerDrawable(arrayOf(backgroundTrack,foregroundTrack)).apply{
                setId(0,android.R.id.background);setId(1,android.R.id.progress)
                for(i in 0..1){setLayerHeight(i,dp(3));setLayerGravity(i,Gravity.FILL_HORIZONTAL or Gravity.CENTER_VERTICAL)}
            }
            progressBackgroundTintList=ColorStateList.valueOf(inactiveTrack)
            val tick=SettingsChrome.mix(bg,ink,.48f)
            tickMark=if(showTicks)GradientDrawable().apply{shape=GradientDrawable.OVAL;setColor(tick);setSize(dp(3),dp(3))} else null
            tickMarkTintList=ColorStateList.valueOf(tick)
            thumbTintList=null
            thumb=GradientDrawable().apply{
                shape=GradientDrawable.OVAL
                setColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf()),
                    intArrayOf(SettingsChrome.mix(bg,ink,.45f),accent)))
                setSize(dp(16),dp(16));setStroke(dp(1),bg)
            }
            thumbOffset=dp(8)
            setPadding(dp(13),0,dp(13),0)
            minimumHeight=dp(SettingsLayout.TAP_DP);isFocusable=true
        }
        fun reasoningSlider(maximum:Int,position:Int,label:String)=ReasoningStepBar(activity,if(accent==palette.accent)palette.highlight else accent,
            SettingsChrome.mix(bg,ink,.55f),bg).apply{
            max=maximum.coerceAtLeast(1);progress=position.coerceIn(0,max)
            contentDescription=label
        }
        fun sliderState(slider:SeekBar,label:String,value:String){
            if(Build.VERSION.SDK_INT>=30){
                slider.contentDescription=label;slider.stateDescription=value
            }else slider.contentDescription="$label, $value"
        }
        fun endpoints(left:String,right:String,slider:SeekBar,parent:LinearLayout=root){
            // Slider is always full-width. Labels never compete with its track at 320dp.
            parent.addView(slider,LinearLayout.LayoutParams(-1,dp(SettingsLayout.TAP_DP)))
            val labels=row().apply{setPadding(dp(13),0,dp(13),0)}
            labels.addView(text(left,12f,muted),LinearLayout.LayoutParams(0,-2,1f))
            labels.addView(text(right,12f,muted).apply{gravity=Gravity.END},LinearLayout.LayoutParams(0,-2,1f))
            parent.addView(labels,ww())
        }
        fun show(){
            if(activity.isFinishing||activity.isDestroyed)return
            // Wrap small sheets to their real content; long/large-font sheets
            // scroll inside a bounded window. Keep actual Save/Cancel reachable.
            val dm=activity.resources.displayMetrics
            val windowSize=if(Build.VERSION.SDK_INT>=30){
                val metrics=activity.windowManager.currentWindowMetrics
                val bars=metrics.windowInsets.getInsetsIgnoringVisibility(
                    android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                Pair((metrics.bounds.width()-bars.left-bars.right).coerceAtLeast(1),
                    (metrics.bounds.height()-bars.top-bars.bottom).coerceAtLeast(1))
            }else Pair(dm.widthPixels,dm.heightPixels)
            val cap=SettingsLayout.heightCap(windowSize.second)
            val frame=object:LinearLayout(activity){
                override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
                    val offered=View.MeasureSpec.getSize(heightMeasureSpec)
                    val limit=if(View.MeasureSpec.getMode(heightMeasureSpec)==View.MeasureSpec.UNSPECIFIED)cap else minOf(cap,offered)
                    super.onMeasure(widthMeasureSpec,View.MeasureSpec.makeMeasureSpec(limit.coerceAtLeast(1),View.MeasureSpec.AT_MOST))
                }
            }.apply{
                orientation=LinearLayout.VERTICAL;background=card(bg,24);clipToOutline=true
            }
            val scroll=ScrollView(activity).apply{
                clipToPadding=false;isFillViewport=false
                addView(root,ViewGroup.LayoutParams(-1,-2))
            }
            frame.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
            footerRow?.let{frame.addView(it,ww())}
            dialog.setContentView(frame);dialog.setCanceledOnTouchOutside(true)
            dialog.window?.apply{
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT));setGravity(Gravity.BOTTOM)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                attributes=attributes.apply{dimAmount=.38f}
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
                setWindowAnimations(0)
            }
            dialog.show()
            dialog.window?.setLayout(SettingsLayout.width(windowSize.first,dm.density),-2)
            root.requestFocus()
            if(android.animation.ValueAnimator.areAnimatorsEnabled()){
                frame.translationY=dp(8).toFloat();frame.alpha=.94f
                frame.animate().translationY(0f).alpha(1f)
                    .setDuration(SparkDesignTokens.Motion.FAST_MS).start()
                dialog.setOnDismissListener{frame.animate().cancel()}
            }
        }
    }

    fun showAccent(activity:Activity,current:SparkAccentStyle,uiTypeface:Typeface,darkMode:Boolean,
                   onSave:(SparkAccentStyle)->Unit){
        val s=Sheet(activity,uiTypeface,darkMode)
        var selected=current
        s.heading(SparkLocale.t(activity,"Цвет акцента","Accent color"))
        s.root.addView(s.text(SparkLocale.t(activity,"Только активные элементы интерфейса. Фон, текст ответов и маскот остаются прежними.","Only active controls change. The background, answer text and mascot stay the same."),13f,s.muted),s.ww())
        s.gap(s.root,8)
        val preview=s.column().apply{background=s.card(s.soft,SettingsLayout.RADIUS_DP);setPadding(s.dp(12),s.dp(9),s.dp(12),s.dp(10))}
        preview.addView(s.text(SparkLocale.t(activity,"Предпросмотр","Preview"),12f,s.muted,s.bold),s.ww());s.gap(preview,5)
        val line=s.row()
        val normal=s.text(SparkLocale.t(activity,"Чат","Chat"),SparkDesignTokens.Type.DOCK_SP,s.muted).apply{
            gravity=Gravity.CENTER;setPadding(s.dp(6),s.dp(5),s.dp(6),s.dp(5))
        }
        val active=s.text(SparkLocale.t(activity,"Работа","Work"),SparkDesignTokens.Type.DOCK_SP,s.ink,s.bold).apply{
            gravity=Gravity.CENTER;setPadding(s.dp(6),s.dp(5),s.dp(6),s.dp(5))
            background=s.card(s.navigationSelection,SparkDesignTokens.Shape.DOCK_SELECTION_RADIUS_DP)
        }
        val tool=s.text(SparkLocale.t(activity,"Поиск включён","Search on"),12.5f,s.ink,s.bold).apply{gravity=Gravity.END}
        line.addView(normal,LinearLayout.LayoutParams(0,-2,1f))
        line.addView(active,LinearLayout.LayoutParams(0,-2,1f))
        line.addView(tool,LinearLayout.LayoutParams(0,-2,2f).apply{leftMargin=s.dp(8)})
        preview.addView(line,s.ww());s.gap(preview,7)
        preview.addView(s.text(SparkLocale.t(activity,"Текст ответа остаётся таким же.","Answer text stays the same."),14f,s.ink),s.ww())
        s.root.addView(preview,s.ww());s.gap(s.root,6)
        data class Visual(val value:SparkAccentStyle,val row:LinearLayout,val marker:SettingsSelectionMark,val title:TextView)
        val views=ArrayList<Visual>()
        fun update(){
            val tint=selected.color(darkMode,s.ink)
            // The navigation selection is neutral in the real dock. Only
            // supported controls (such as enabled search) show the accent.
            tool.setTextColor(tint)
            for(v in views){
                val checked=v.value==selected
                v.row.isSelected=checked
                v.title.typeface=if(checked)s.bold else uiTypeface
                v.marker.update(checked,v.value.color(darkMode,s.accent))
                if(Build.VERSION.SDK_INT>=30)v.row.stateDescription=if(checked)SparkLocale.t(activity,"Выбрано","Selected") else SparkLocale.t(activity,"Не выбрано","Not selected")
            }
        }
        SparkAccentStyle.entries.forEach{value->
            val item=s.row().apply{
                minimumHeight=s.dp(SettingsLayout.TAP_DP);setPadding(s.dp(8),s.dp(4),s.dp(6),s.dp(4))
                isFocusable=true;contentDescription=value.localizedLabel(activity)
                background=s.choiceTap(SettingsLayout.RADIUS_DP)
            }
            item.addView(View(activity).apply{
                background=s.card(value.color(darkMode,s.ink),10)
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },LinearLayout.LayoutParams(s.dp(20),s.dp(20)))
            val name=s.text(value.localizedLabel(activity),15f,s.ink).apply{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
            item.addView(name,LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=s.dp(10)})
            val marker=SettingsSelectionMark(activity,s.accent)
            item.addView(marker,LinearLayout.LayoutParams(s.dp(SettingsLayout.INDICATOR_DP),s.dp(SettingsLayout.INDICATOR_DP)))
            views.add(Visual(value,item,marker,name))
            item.setOnClickListener{selected=value;update()}
            s.root.addView(item,s.ww())
        }
        s.footer{if(selected!=current)onSave(selected)}
        update();s.show()
    }

    /** Same compact native sheet as other settings, genuine selected answer
     * typeface and size. The preference is committed only on explicit Save. */
    fun showAnswerSize(activity:Activity,current:Int,minimum:Int,maximum:Int,answerTypeface:Typeface,
                       uiTypeface:Typeface,darkMode:Boolean,onSave:(Int)->Unit){
        val s=Sheet(activity,uiTypeface,darkMode)
        var size=current.coerceIn(minimum,maximum)
        s.heading(SparkLocale.t(activity,"Размер ответов","Response text size"))
        val preview=s.column().apply{background=s.card(s.soft,SettingsLayout.RADIUS_DP);setPadding(s.dp(12),s.dp(10),s.dp(12),s.dp(10))}
        val top=s.row()
        top.addView(s.text(SparkLocale.t(activity,"Пример ответа","Response preview"),12f,s.muted,s.bold),LinearLayout.LayoutParams(0,-2,1f))
        val value=s.text("$size sp",14f,s.ink,s.bold)
        top.addView(value,LinearLayout.LayoutParams(-2,-2));preview.addView(top,s.ww());s.gap(preview,6)
        val sample=s.text(SparkLocale.t(activity,"Хороший ответ объясняет сложное простыми словами и помогает разобраться в задаче.","A good answer explains complex ideas simply and helps you solve a problem."),size.toFloat(),s.ink,answerTypeface)
        preview.addView(sample,s.ww());s.root.addView(preview,s.ww());s.gap(s.root,8)
        val slider=s.thinSlider(maximum-minimum,size-minimum,SparkLocale.t(activity,"Размер текста ответа","Response text size"),showTicks=false)
        s.endpoints(minimum.toString(),maximum.toString(),slider)
        fun update(){
            sample.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,size.toFloat())
            SparkTypography.applyAnswerRhythm(sample)
            value.text="$size sp";s.sliderState(slider,SparkLocale.t(activity,"Размер текста ответа","Response text size"),value.text.toString())
        }
        slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(view:SeekBar?,p:Int,fromUser:Boolean){if(fromUser){size=(minimum+p).coerceIn(minimum,maximum);update()}}
            override fun onStartTrackingTouch(view:SeekBar?)=Unit
            override fun onStopTrackingTouch(view:SeekBar?)=Unit
        })
        s.footer{if(size!=current)onSave(size)}
        update();s.show()
    }

    fun showTemperature(activity:Activity,current:Double?,uiTypeface:Typeface,darkMode:Boolean,onSave:(Double?)->Unit){
        val s=Sheet(activity,uiTypeface,darkMode)
        val draft=TemperatureDraft(current)
        s.heading(SparkLocale.t(activity,"Температура","Temperature"))
        s.root.addView(s.text(SparkLocale.t(activity,"Ниже — сдержаннее, выше — вариативнее. Результат зависит от модели.","Lower is more restrained, higher is more varied. The effect depends on the model."),13f,s.muted),s.ww())
        s.gap(s.root,8)
        val modeRow=s.row().apply{
            minimumHeight=s.dp(SettingsLayout.ROW_DP);background=s.choiceTap(SettingsLayout.RADIUS_DP);setPadding(s.dp(6),s.dp(6),s.dp(6),s.dp(6))
        }
        val autoLabel=SparkLocale.t(activity,"Автоматическая температура","Automatic temperature")
        val modeText=s.column().apply{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS}
        modeText.addView(s.text(SparkLocale.t(activity,"Авто","Auto"),16f,s.ink,s.bold),s.ww())
        val modeDetail=s.text("",13f,s.muted)
        modeText.addView(modeDetail,s.ww())
        modeRow.addView(modeText,LinearLayout.LayoutParams(0,-2,1f))
        val auto=Switch(activity).apply{
            minimumHeight=s.dp(48);minHeight=s.dp(48)
            isChecked=draft.auto
        }
        SettingsChrome.switchTints(auto,s.bg,s.ink,s.accent)
        SettingsChrome.switchRow(modeRow,auto,autoLabel)
        modeRow.addView(auto,LinearLayout.LayoutParams(s.dp(56),s.dp(SettingsLayout.TAP_DP)));s.root.addView(modeRow,s.ww())
        val manualPanel=s.column()
        s.gap(manualPanel,9)
        val value=s.text(SettingsControlScale.temperatureLabel(draft.value),24f,s.ink,s.bold).apply{
            gravity=Gravity.CENTER
        }
        manualPanel.addView(value,s.ww())
        val slider=s.thinSlider(SettingsControlScale.TEMP_STEPS,SettingsControlScale.temperatureProgress(draft.value),SparkLocale.t(activity,"Температура","Temperature"),showTicks=false)
        s.endpoints("0.0","2.0",slider,manualPanel)
        val note=s.text("",12.5f,s.muted)
        manualPanel.addView(note,s.ww());s.root.addView(manualPanel,s.ww())
        val save=s.footer{if(draft.changed&&SettingsControlScale.validTemperature(draft.value))onSave(draft.value)}
        fun refresh(){
            val selected=draft.value
            value.text=if(draft.auto)SparkLocale.t(activity,"Авто","Auto") else SettingsControlScale.temperatureLabel(selected)
            modeDetail.text=if(draft.auto)SparkLocale.t(activity,"Параметр не отправляется в API","Parameter is not sent to the API") else SparkLocale.t(activity,"Указывается вручную","Manually selected")
            manualPanel.visibility=if(draft.auto)View.GONE else View.VISIBLE
            slider.isEnabled=!draft.auto;slider.alpha=if(draft.auto).45f else 1f
            slider.progress=SettingsControlScale.temperatureProgress(selected)
            s.sliderState(slider,SparkLocale.t(activity,"Температура","Temperature"),value.text.toString())
            note.text=when{
                draft.auto -> SparkLocale.t(activity,"Модель использует собственное значение по умолчанию.","The model uses its own default.")
                !SettingsControlScale.validTemperature(selected) -> SparkLocale.t(activity,"Сохранённое значение вне диапазона 0–2. Выбери Авто или измени ползунок. Без изменения оно не сбрасывается.","Saved value is outside 0–2. Select Auto or move the slider. It will not be reset unless you change it.")
                selected!=null&&SettingsControlScale.temperatureValue(SettingsControlScale.temperatureProgress(selected))!=selected ->
                    SparkLocale.t(activity,"Точное сохранённое значение сохранится, пока ты не передвинешь ползунок. Шаг 0.1.","The exact saved value remains until you move the slider. Step: 0.1.")
                else -> SparkLocale.t(activity,"Шаг 0.1","Step 0.1")
            }
            s.setSaveEnabled(save,SettingsControlScale.validTemperature(selected))
        }
        auto.setOnCheckedChangeListener{_,checked->draft.setAuto(checked);refresh();SettingsChrome.announceSwitchChange(modeRow)}
        slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(view:SeekBar?,p:Int,fromUser:Boolean){if(fromUser&&!draft.auto){draft.move(p);refresh()}}
            override fun onStartTrackingTouch(view:SeekBar?)=Unit
            // Only a real fromUser progress change edits the saved precise value.
            override fun onStopTrackingTouch(view:SeekBar?)=Unit
        })
        refresh();s.show()
    }

    fun showContextBudget(activity:Activity,current:Int,modelLimit:Int?,uiTypeface:Typeface,darkMode:Boolean,onSave:(Int)->Unit){
        val s=Sheet(activity,uiTypeface,darkMode)
        val steps=SettingsControlScale.budgetSteps(current,modelLimit)
        val upper=SettingsControlScale.budgetLimit(modelLimit)
        var selected:Int?=current.takeIf{it in SettingsControlScale.MIN_BUDGET..SettingsControlScale.MAX_BUDGET}
        var updating=false
        s.heading(SparkLocale.t(activity,"Бюджет контекста","Context budget"))
        s.root.addView(s.text(if(modelLimit==null)
            SparkLocale.t(activity,"Лимит модели не заявлен. 1 000 000 — потолок приложения, не гарантия API.","The model limit is unknown. 1,000,000 is the app ceiling, not an API guarantee.")
        else SparkLocale.t(activity,"Лимит модели после резерва: ${SettingsControlScale.grouped(upper)} ток.","Model limit after reserve: ${SettingsControlScale.grouped(upper)} tokens."),13f,s.muted),s.ww())
        s.gap(s.root,9)
        val value=s.text("",24f,s.ink,s.bold).apply{gravity=Gravity.CENTER}
        s.root.addView(value,s.ww())
        val effective=s.text("",13f,s.muted).apply{gravity=Gravity.CENTER}
        s.root.addView(effective,s.ww())
        val slider=s.thinSlider((steps.size-1).coerceAtLeast(0),SettingsControlScale.nearestBudget(steps,current),SparkLocale.t(activity,"Бюджет контекста","Context budget"),showTicks=false)
        slider.isEnabled=steps.size>1
        if(steps.size<=1)slider.alpha=.45f
        if(steps.size>1)s.endpoints(SettingsControlScale.grouped(steps.first()),SettingsControlScale.grouped(steps.last()),slider)
        s.gap(s.root,6)
        s.root.addView(s.text(SparkLocale.t(activity,"Точное значение, токены","Exact value, tokens"),13f,s.ink,s.bold),s.ww())
        s.gap(s.root,4)
        val field=EditText(activity).apply{
            setText(current.toString())
            setSingleLine(true);textSize=16f;typeface=uiTypeface
            setTextColor(s.ink);setHintTextColor(s.muted)
            inputType=InputType.TYPE_CLASS_NUMBER;typeface=uiTypeface;imeOptions=EditorInfo.IME_ACTION_DONE
            contentDescription=SparkLocale.t(activity,"Точное значение бюджета контекста в токенах","Exact context budget in tokens")
            setPadding(s.dp(13),s.dp(9),s.dp(13),s.dp(9));minimumHeight=s.dp(52)
            background=s.card(s.soft,14,s.line);backgroundTintList=null
            isEnabled=upper>=SettingsControlScale.MIN_BUDGET
        }
        s.root.addView(field,s.ww())
        s.gap(s.root,5)
        val note=s.text("",12.5f,s.muted)
        s.root.addView(note,s.ww())
        val save=s.footer{selected?.takeIf{it!=current}?.let(onSave)}
        fun refresh(){
            selected=SettingsControlScale.parseBudget(field.text.toString(),current,modelLimit)
            val n=selected
            value.text=n?.let{SettingsControlScale.grouped(it)+SparkLocale.t(activity," ток."," tokens")}?:"—"
            effective.text=if(n==null)"" else SparkLocale.t(activity,"Фактически: ${SettingsControlScale.grouped(SettingsControlScale.effectiveBudget(n,modelLimit))} ток.","Effective: ${SettingsControlScale.grouped(SettingsControlScale.effectiveBudget(n,modelLimit))} tokens.")
            if(n!=null){
                slider.progress=SettingsControlScale.nearestBudget(steps,n)
                s.sliderState(slider,SparkLocale.t(activity,"Бюджет контекста","Context budget"),value.text.toString())
            }
            note.text=when{
                upper<SettingsControlScale.MIN_BUDGET -> SparkLocale.t(activity,"После резерва окно модели меньше минимального бюджета. Выбери модель с большим контекстом.","After reserve, the model context is below the minimum. Choose a model with more context.")
                n==null -> SparkLocale.t(activity,"Укажи целое число от 1 024 до ${SettingsControlScale.grouped(upper)}.","Enter an integer from 1,024 to ${SettingsControlScale.grouped(upper)}.")
                n>upper -> SparkLocale.t(activity,"Сохранённый потолок выше текущего лимита. Без изменения он останется прежним.","The saved ceiling is above the current limit. It remains unchanged until edited.")
                else -> SparkLocale.t(activity,"Ползунок предлагает готовые значения. Здесь можно ввести точное число.","The slider provides presets. Enter an exact value here.")
            }
            s.setSaveEnabled(save,n!=null)
        }
        fun selectStep(p:Int){
            val n=steps.getOrNull(p)?:return
            if(selected==n)return
            updating=true;field.setText(n.toString());field.setSelection(field.text.length);updating=false
            refresh()
        }
        slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(view:SeekBar?,p:Int,fromUser:Boolean){if(fromUser)selectStep(p)}
            override fun onStartTrackingTouch(view:SeekBar?)=Unit
            // Do not round a typed exact value on a stationary thumb tap.
            override fun onStopTrackingTouch(view:SeekBar?)=Unit
        })
        field.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(v:CharSequence?,start:Int,count:Int,after:Int)=Unit
            override fun onTextChanged(v:CharSequence?,start:Int,before:Int,count:Int){if(!updating)refresh()}
            override fun afterTextChanged(v:Editable?)=Unit
        })
        refresh();s.show()
    }

    /** Chat/Work quick picker: no duplicate slider, preview or Save step. Only
     * the user tapping an offered level (or confirming an experimental one)
     * changes the caller's preference. Back/outside dismissal changes nothing. */
    fun showQuickReasoning(activity:Activity,current:String,choices:List<ReasoningChoice>,uiTypeface:Typeface,darkMode:Boolean,
                           moreLabel:String?=null,onMore:(()->Unit)?=null,onSelect:(String)->Unit){
        val s=Sheet(activity,uiTypeface,darkMode)
        s.root.setPadding(s.dp(12),s.dp(12),s.dp(12),s.dp(8))
        val options=QuickReasoningPolicy.available(choices)
        val selected=QuickReasoningPolicy.current(current)
        val ordered=QuickReasoningPolicy.ranked(options)
        val separate=options.filter{choice->ordered.none{it.id==choice.id}}
        val config=activity.resources.configuration
        val selectionGuard=ReasoningSelectionGuard()
        val title=s.text(SparkLocale.t(activity,"Уровень рассуждений","Reasoning level"),16f,s.ink,s.bold).apply{
            setPadding(s.dp(6),0,s.dp(6),0)
            if(Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
        }
        s.root.addView(title,s.ww());s.gap(s.root,4)
        val currentChoice=options.firstOrNull{it.id==selected}
        if(currentChoice==null){
            s.root.addView(s.text(SparkLocale.t(activity,"Текущий уровень недоступен","Current level is unavailable"),12f,s.muted).apply{setPadding(s.dp(6),0,s.dp(6),0)},s.ww())
        }
        fun alive()=!activity.isFinishing&&!activity.isDestroyed
        fun choose(choice:ReasoningChoice){
            if(!alive()||options.none{it==choice}||!selectionGuard.take(s.dialog.isShowing))return
            s.dialog.dismiss()
            if(choice.id==selected)return
            if(QuickReasoningPolicy.requiresWarning(choice,selected)){
                AlertDialog.Builder(activity,if(darkMode)android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
                    .setTitle(SparkLocale.t(activity,"Экспериментальный уровень","Experimental level"))
                    .setMessage(SparkLocale.t(activity,"API не подтвердил этот уровень. Если сервис его отклонит, приложение не повторит запрос с другим значением.","The API has not confirmed this level. If rejected, the app will not retry with a different value."))
                    .setNegativeButton(SparkLocale.t(activity,"Отмена","Cancel"),null)
                    .setPositiveButton(SparkLocale.t(activity,"Использовать","Use")){_,_->if(alive())onSelect(choice.id)}.show()
            }else if(alive())onSelect(choice.id)
        }
        fun detail(choice:ReasoningChoice)=when(choice.source){
            ReasoningSource.DEFAULT->SparkLocale.t(activity,"Параметр не отправляется","Parameter is not sent")
            ReasoningSource.DECLARED->SparkLocale.t(activity,"Заявлено API","Declared by API")
            ReasoningSource.PROFILE->SparkLocale.t(activity,"По профилю модели","From model profile")
            ReasoningSource.EXPERIMENTAL->SparkLocale.t(activity,"Экспериментально, API может отклонить","Experimental; API may reject")
        }
        fun caption(choice:ReasoningChoice)=SparkLocale.reasoningLabel(activity,choice.id,QuickReasoningPolicy.shortLabel(choice))+(if(choice.source==ReasoningSource.EXPERIMENTAL)SparkLocale.t(activity," · тест"," · test") else "")
        if(ordered.isNotEmpty()){
            val original=ordered.indexOfFirst{it.id==selected}.coerceAtLeast(0)
            val chosenLabel=s.text("",22f,s.accent,SparkTypography.title(activity)).apply{setPadding(s.dp(6),0,s.dp(6),0)}
            s.root.addView(chosenLabel,s.ww())
            val bar=s.reasoningSlider(ordered.lastIndex,original,SparkLocale.t(activity,"Уровень рассуждений","Reasoning level"))
            var dragging=false
            var cancelled=false
            fun preview(v:ReasoningChoice?){
                chosenLabel.text=v?.let(::caption)?:SparkLocale.t(activity,"Выбери уровень","Select a level")
                chosenLabel.setTextColor(if(v!=null&&v.id.isNotBlank())s.accent else s.muted)
                bar.manualSelected=v!=null&&ordered.any{it.id==v.id}
                val access=v?.let{caption(it)+". "+detail(it)}?:SparkLocale.t(activity,"Текущий уровень недоступен","Current level is unavailable")
                s.sliderState(bar,SparkLocale.t(activity,"Уровень рассуждений","Reasoning level"),access)
            }
            preview(currentChoice)
            // Intermediate touch movements preview; release selects once.
            // Accessibility click can explicitly select even the first tick
            // when Auto is active. Native adjust actions remain available.
            bar.setOnClickListener{QuickReasoningPolicy.at(ordered,bar.progress)?.let(::choose)}
            bar.setOnTouchListener{_,event->
                if(event.actionMasked==MotionEvent.ACTION_DOWN)cancelled=false
                if(event.actionMasked==MotionEvent.ACTION_CANCEL)cancelled=dragging
                false
            }
            bar.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onStartTrackingTouch(view:SeekBar?){dragging=true}
                override fun onProgressChanged(view:SeekBar?,p:Int,fromUser:Boolean){
                    if(!fromUser||cancelled)return
                    val choice=QuickReasoningPolicy.at(ordered,p)?:return
                    if(dragging)bar.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    preview(choice)
                    if(!dragging)choose(choice)
                }
                override fun onStopTrackingTouch(view:SeekBar?){
                    dragging=false
                    if(cancelled){cancelled=false;bar.progress=original;preview(currentChoice);return}
                    view?.let{QuickReasoningPolicy.at(ordered,it.progress)}?.let(::choose)
                }
            })
            s.root.addView(bar,LinearLayout.LayoutParams(-1,s.dp(ReasoningStepGeometry.TOUCH_DP)))
            val endpoints=s.row().apply{layoutDirection=View.LAYOUT_DIRECTION_LTR;setPadding(s.dp(6),0,s.dp(6),0)}
            endpoints.addView(s.text(SparkLocale.reasoningLabel(activity,ordered.first().id,QuickReasoningPolicy.shortLabel(ordered.first())),12f,s.muted),
                LinearLayout.LayoutParams(0,-2,1f))
            endpoints.addView(s.text(SparkLocale.reasoningLabel(activity,ordered.last().id,QuickReasoningPolicy.shortLabel(ordered.last())),12f,s.muted).apply{gravity=Gravity.END},
                LinearLayout.LayoutParams(0,-2,1f))
            s.root.addView(endpoints,s.ww());s.gap(s.root,6)
        }
        fun item(choice:ReasoningChoice):LinearLayout{
            val checked=choice.id==selected
            return s.row().apply{
                minimumHeight=s.dp(SettingsLayout.TAP_DP);setPadding(s.dp(8),s.dp(5),s.dp(8),s.dp(5))
                background=s.choiceTap(12);isSelected=checked;isFocusable=true
                contentDescription=QuickReasoningPolicy.shortLabel(choice)+". "+detail(choice)+(if(checked)SparkLocale.t(activity,". Выбрано",". Selected") else "")
                if(Build.VERSION.SDK_INT>=30)stateDescription=if(checked)SparkLocale.t(activity,"Выбрано","Selected") else SparkLocale.t(activity,"Не выбрано","Not selected")
                addView(s.text(caption(choice),14f,if(checked)s.accent else s.ink,if(checked)s.bold else uiTypeface).apply{
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },LinearLayout.LayoutParams(0,-2,1f))
                addView(SettingsSelectionMark(activity,s.accent).apply{update(checked)},LinearLayout.LayoutParams(s.dp(SettingsLayout.INDICATOR_DP),s.dp(SettingsLayout.INDICATOR_DP)))
                setOnClickListener{choose(choice)}
            }
        }
        // Only the exceptional set remains in rows, not every ordinal level.
        val columns=QuickReasoningPolicy.columns(separate.size,config.screenWidthDp,config.fontScale)
        for(group in separate.chunked(columns)){
            if(columns==1)s.root.addView(item(group.single()),s.ww())
            else{
                val row=s.row()
                row.addView(item(group[0]),LinearLayout.LayoutParams(0,-2,1f))
                row.addView(View(activity),LinearLayout.LayoutParams(s.dp(4),1))
                row.addView(group.getOrNull(1)?.let(::item)?:View(activity),LinearLayout.LayoutParams(0,-2,1f))
                s.root.addView(row,s.ww())
            }
        }
        if(moreLabel!=null&&onMore!=null){
            s.root.addView(s.text(moreLabel,13f,s.muted,s.bold).apply{
                minimumHeight=s.dp(SettingsLayout.TAP_DP);gravity=Gravity.CENTER_VERTICAL;setPadding(s.dp(8),0,s.dp(8),0)
                background=s.choiceTap(12);isFocusable=true
                setOnClickListener{if(alive()&&selectionGuard.take(s.dialog.isShowing)){s.dialog.dismiss();onMore()}}
            },s.ww())
        }
        s.show()
    }

    fun showReasoning(activity:Activity,current:String,choices:List<ReasoningRow>,uiTypeface:Typeface,darkMode:Boolean,
                      experimentControlLabel:String?=null,onExperimentToggle:((String)->Unit)?=null,onSave:(String)->Unit){
        val s=Sheet(activity,uiTypeface,darkMode)
        val available=choices.distinctBy{it.id}
        var selected=if(current=="default"&&available.any{it.id.isBlank()})"" else current
        val rankedIds=SettingsControlScale.reasoningSteps(available.map{it.id})
        val ranked=rankedIds.mapNotNull{id->available.firstOrNull{it.id==id}}.takeIf{it.size>=2}.orEmpty()
        val separate=available.filter{choice->ranked.none{it.id==choice.id}}
        var lastPosition=ranked.indexOfFirst{it.id==selected}.coerceAtLeast(0)
        s.heading(SparkLocale.t(activity,"Уровень рассуждений","Reasoning level"))
        s.root.addView(s.text(SparkLocale.t(activity,"Авто не отправляет параметр. Уровни зависят от модели.","Auto omits the parameter. Levels depend on the model."),13f,s.muted),s.ww())
        s.gap(s.root,8)
        data class Visual(val choice:ReasoningRow,val row:LinearLayout,val radio:SettingsSelectionMark)
        val views=ArrayList<Visual>()
        val note=s.text("",13f,s.muted)
        var save:Button?=null
        var slider:ReasoningStepBar?=null
        var value:TextView?=null
        var detail:TextView?=null
        fun refresh(){
            val rank=ranked.indexOfFirst{it.id==selected}
            if(rank>=0)lastPosition=rank
            for(v in views){
                val checked=selected==v.choice.id
                v.radio.update(checked);v.row.isSelected=checked
                if(Build.VERSION.SDK_INT>=30)v.row.stateDescription=if(checked)SparkLocale.t(activity,"Выбрано","Selected") else SparkLocale.t(activity,"Не выбрано","Not selected")
            }
            val chosen=ranked.getOrNull(rank)
            value?.text=chosen?.title ?: SparkLocale.t(activity,"Выбрать вручную","Select manually")
            detail?.text=chosen?.detail ?: SparkLocale.t(activity,"Передвинь ползунок, чтобы выбрать доступный уровень.","Move the slider to select an available level.")
            slider?.let{bar->
                if(bar.progress!=lastPosition)bar.progress=lastPosition
                bar.manualSelected=chosen!=null
                s.sliderState(bar,SparkLocale.t(activity,"Уровень рассуждений","Reasoning level"),chosen?.title ?: SparkLocale.t(activity,"Ручной уровень не выбран","No manual level selected"))
            }
            val valid=available.any{it.id==selected}
            note.text=if(!valid)SparkLocale.t(activity,"Сохранённый уровень сейчас не подтверждён. Выбери доступный вариант или оставь настройку без изменений (Отмена).","The saved level is not confirmed. Select an available one or leave it unchanged (Cancel).") else ""
            note.visibility=if(valid)View.GONE else View.VISIBLE
            save?.let{s.setSaveEnabled(it,valid)}
        }
        fun addChoice(choice:ReasoningRow){
            val row=s.row().apply{
                minimumHeight=s.dp(SettingsLayout.ROW_DP);setPadding(s.dp(10),s.dp(6),s.dp(6),s.dp(6))
                background=s.choiceTap(14)
                isFocusable=true;contentDescription=listOfNotNull(choice.title,choice.detail).joinToString(". ")
            }
            val names=s.column().apply{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS}
            names.addView(s.text(if(choice.id.isBlank())SparkLocale.t(activity,"Авто","Auto") else choice.title,15f,s.ink,s.bold),s.ww())
            if(!choice.detail.isNullOrBlank()){
                s.gap(names,3);names.addView(s.text(choice.detail,12f,s.muted),s.ww())
            }
            row.addView(names,LinearLayout.LayoutParams(0,-2,1f))
            val check=SettingsSelectionMark(activity,s.accent)
            row.addView(check,LinearLayout.LayoutParams(s.dp(SettingsLayout.INDICATOR_DP),s.dp(SettingsLayout.INDICATOR_DP)))
            row.setOnClickListener{selected=choice.id;refresh()}
            views.add(Visual(choice,row,check));s.root.addView(row,s.ww())
        }

        // Auto is intentionally separate, not an invented step on the scale.
        separate.filter{it.id.isBlank()}.forEach(::addChoice)
        if(ranked.isNotEmpty()){
            s.gap(s.root,7)
            val panel=s.column().apply{
                setPadding(s.dp(6),s.dp(6),s.dp(6),s.dp(6))
            }
            val title=s.text("",20f,s.ink,s.bold)
            value=title;panel.addView(title,s.ww());s.gap(panel,2)
            val provenance=s.text("",12f,s.muted)
            detail=provenance;panel.addView(provenance,s.ww())
            val bar=s.reasoningSlider(ranked.lastIndex,lastPosition,SparkLocale.t(activity,"Уровень рассуждений","Reasoning level"))
            slider=bar;panel.addView(bar,LinearLayout.LayoutParams(-1,s.dp(ReasoningStepGeometry.TOUCH_DP)))
            val endpoints=s.row().apply{layoutDirection=View.LAYOUT_DIRECTION_LTR}
            endpoints.addView(s.text(SparkLocale.t(activity,"Быстрее","Faster"),12f,s.muted),LinearLayout.LayoutParams(0,-2,1f))
            endpoints.addView(s.text(SparkLocale.t(activity,"Глубже","Deeper"),12f,s.muted).apply{gravity=Gravity.END},LinearLayout.LayoutParams(0,-2,1f))
            panel.addView(endpoints,s.ww())
            s.root.addView(panel,s.ww())
            fun choosePosition(position:Int){
                val actual=ranked.getOrNull(position)?:return
                if(selected!=actual.id){
                    selected=actual.id;lastPosition=position
                    bar.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    refresh()
                }
            }
            var beforeDrag=selected
            var beforePosition=lastPosition
            var cancelled=false
            bar.setOnClickListener{choosePosition(bar.progress)}
            bar.setOnTouchListener{_,event->
                if(event.actionMasked==MotionEvent.ACTION_DOWN)cancelled=false
                if(event.actionMasked==MotionEvent.ACTION_CANCEL)cancelled=true
                false
            }
            bar.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(view:SeekBar?,p:Int,fromUser:Boolean){if(fromUser)choosePosition(p)}
                override fun onStartTrackingTouch(view:SeekBar?){beforeDrag=selected;beforePosition=lastPosition}
                override fun onStopTrackingTouch(view:SeekBar?){
                    if(cancelled){cancelled=false;selected=beforeDrag;lastPosition=beforePosition;refresh()}
                    else view?.let{choosePosition(it.progress)}
                }
            })
        }
        val special=separate.filter{it.id.isNotBlank()}
        if(special.isNotEmpty()){
            s.gap(s.root,7)
            if(ranked.isNotEmpty())s.root.addView(s.text(SparkLocale.t(activity,"Другие режимы","Other modes"),12f,s.muted,s.bold),s.ww())
            special.forEach(::addChoice)
        }
        s.gap(s.root,6);s.root.addView(note,s.ww())
        if(experimentControlLabel!=null&&onExperimentToggle!=null){
            s.gap(s.root,8)
            s.root.addView(s.button(experimentControlLabel,false){
                s.dialog.dismiss();if(!activity.isFinishing&&!activity.isDestroyed)onExperimentToggle(selected)
            },s.ww())
        }
        // Explicit Save also confirms the caller's local experimental-visibility
        // draft. No selection is persisted by touching a slider or changing modes.
        save=s.footer{if(available.any{it.id==selected})onSave(selected)}
        refresh();s.show()
    }
}
