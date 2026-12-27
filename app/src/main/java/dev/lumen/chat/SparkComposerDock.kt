package dev.lumen.chat

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import kotlin.math.roundToInt

/**
 * Shared native bottom composer for Chat, Agent and both Work routes.
 * Reflow measures the actual control widths: it never swaps or reparents the
 * EditText and does not depend on focus, contents, drafts or IME visibility.
 */
internal class SparkComposerDock(
    context:Context,
    private val editor:EditText,
    private val leading:View?=null,
    private val tools:View?=null,
    private val trailing:View?=null,
    private val reserveToolsWidth:()->Int={0},
):ViewGroup(context) {
    private val density=resources.displayMetrics.density
    private fun dp(value:Int)=(value*density).roundToInt()
    private var hasEditor=false
    private var inline=false
    private var splitTools=false
    private var splitTrailing=false
    private var controlsHeight=0
    private var toolsRowHeight=0
    private var contentWidth=0

    init {
        val pad=dp(SparkDesignTokens.Shape.COMPOSER_PAD_DP)
        setPadding(pad,pad,pad,pad)
        addView(editor,LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.WRAP_CONTENT))
        listOfNotNull(leading,tools,trailing).forEach {
            addView(it,it.layoutParams?:LayoutParams(LayoutParams.WRAP_CONTENT,LayoutParams.WRAP_CONTENT))
        }
    }

    private fun visible(v:View?)=v!=null&&v.visibility!=GONE
    private fun w(v:View?)=if(visible(v))v!!.measuredWidth else 0
    private fun h(v:View?)=if(w(v)>0)v!!.measuredHeight else 0
    private fun measuredWrap(v:View?,available:Int) {
        if(!visible(v))return
        v!!
        val spec=MeasureSpec.makeMeasureSpec(available,MeasureSpec.AT_MOST)
        val height=MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED)
        val childWidth=v.layoutParams.width.let{if(it>=0)it.coerceAtMost(available) else it}
        v.measure(getChildMeasureSpec(spec,0,childWidth),getChildMeasureSpec(height,0,v.layoutParams.height))
    }

    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
        val width=if(MeasureSpec.getMode(widthMeasureSpec)==MeasureSpec.UNSPECIFIED)
            resources.displayMetrics.widthPixels else MeasureSpec.getSize(widthMeasureSpec)
        contentWidth=(width-paddingLeft-paddingRight).coerceAtLeast(0)
        listOf(leading,tools,trailing).forEach{measuredWrap(it,contentWidth)}
        hasEditor=visible(editor)
        val leadingW=w(leading);val toolsW=w(tools);val trailingW=w(trailing)
        // Android's non-linear font scaling is already reflected in TextPaint.
        // Measure a short localized input sample, never the draft (which would
        // change layout on every keystroke or hide an action while typing).
        val sample=editor.hint?.toString()?.takeIf{it.isNotBlank()} ?: SparkLocale.t(context,"Сообщение…","Message…")
        val minimumInput=maxOf(dp(96),kotlin.math.ceil(editor.paint.measureText(sample)).toInt()+
            editor.paddingStart+editor.paddingEnd+dp(4))
        val geometry=ChatChromeSizing.composerLayout(contentWidth,leadingW,toolsW,trailingW,
            minimumInput,hasEditor,reserveToolsWidth())
        inline=geometry.inline
        splitTools=geometry.splitTools
        splitTrailing=geometry.splitTrailing
        toolsRowHeight=if(splitTools)h(tools) else 0
        controlsHeight=maxOf(h(leading),if(splitTools)0 else h(tools),if(splitTrailing)0 else h(trailing))
        // Constrain the scrolling EditText first. Otherwise a resolved parent
        // height can clip the entire actions row in split-screen or landscape.
        val controls=if(inline)0 else controlsHeight+toolsRowHeight+(if(splitTrailing)h(trailing) else 0)
        val editorH=if(hasEditor){
            val limit=ChatChromeSizing.editorLimit(MeasureSpec.getSize(heightMeasureSpec),
                paddingTop+paddingBottom,controls)
            val heightSpec=if(MeasureSpec.getMode(heightMeasureSpec)==MeasureSpec.UNSPECIFIED)
                MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED)
                else MeasureSpec.makeMeasureSpec(limit,MeasureSpec.AT_MOST)
            editor.measure(MeasureSpec.makeMeasureSpec(geometry.editorWidth,MeasureSpec.EXACTLY),heightSpec)
            editor.measuredHeight
        }else 0
        val rows=if(inline)maxOf(editorH,controlsHeight)
            else editorH+controlsHeight+toolsRowHeight+(if(splitTrailing)h(trailing) else 0)
        val height=if(rows==0)0 else paddingTop+rows+paddingBottom
        setMeasuredDimension(resolveSize(width,widthMeasureSpec),resolveSize(height,heightMeasureSpec))
    }

    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int) {
        val leadingW=w(leading);val toolsW=w(tools);val trailingW=w(trailing)
        val rtl=layoutDirection==LAYOUT_DIRECTION_RTL
        fun place(view:View?,start:Int,top:Int,rowHeight:Int) {
            if(!visible(view))return
            view!!
            val x=paddingLeft+ChatChromeSizing.composerLeft(contentWidth,start,view.measuredWidth,rtl)
            val y=top+(rowHeight-view.measuredHeight).coerceAtLeast(0)/2
            view.layout(x,y,x+view.measuredWidth,y+view.measuredHeight)
        }
        val editorH=if(hasEditor)editor.measuredHeight else 0
        var y=paddingTop
        if(inline) {
            val rowH=maxOf(controlsHeight,editorH)
            val controlsY=y+rowH-controlsHeight
            place(leading,0,controlsY,controlsHeight)
            place(editor,leadingW,y,rowH)
            place(tools,contentWidth-toolsW-trailingW,controlsY,controlsHeight)
            place(trailing,contentWidth-trailingW,controlsY,controlsHeight)
            return
        }
        if(hasEditor){place(editor,0,y,editorH);y+=editorH}
        place(leading,0,y,controlsHeight)
        if(!splitTools)place(tools,leadingW,y,controlsHeight)
        if(!splitTrailing)place(trailing,contentWidth-trailingW,y,controlsHeight)
        y+=controlsHeight
        if(splitTools){place(tools,0,y,toolsRowHeight);y+=toolsRowHeight}
        if(splitTrailing)place(trailing,contentWidth-trailingW,y,h(trailing))
    }

    /** Track the existing native EditText's focus without replacing the
     * caller's focus/watch callbacks, touching IME dispatch or moving views. */
    private var focusObserver:ViewTreeObserver?=null
    private var composerSurface:ComposerSurface?=null
    private val focusListener=ViewTreeObserver.OnGlobalFocusChangeListener{_,_->
        composerSurface?.active(editor.hasFocus())
    }

    override fun onAttachedToWindow(){
        super.onAttachedToWindow()
        // Work detail owns its background; Chat and Work draft use a parent.
        composerSurface=(background as? ComposerSurface)?:((parent as? View)?.background as? ComposerSurface)
        composerSurface?.active(editor.hasFocus(),animate=false)
        if(composerSurface!=null)focusObserver=viewTreeObserver.also{it.addOnGlobalFocusChangeListener(focusListener)}
    }

    override fun onDetachedFromWindow(){
        focusObserver?.takeIf{it.isAlive}?.removeOnGlobalFocusChangeListener(focusListener)
        focusObserver=null;composerSurface?.active(false,animate=false);composerSurface=null
        super.onDetachedFromWindow()
    }

    private class ComposerSurface(context:Context,dark:Boolean):GradientDrawable(){
        private val density=context.resources.displayMetrics.density
        private val p=SparkVisualStyle.palette(context,dark)
        private val strokeWidth=density.roundToInt().coerceAtLeast(1)
        private var focused=false
        private val focusColor=SparkAccent.color(context,dark,p.highlight)
        private var edge=p.line
        private var focusMotion:ValueAnimator?=null
        init{
            cornerRadius=SparkDesignTokens.Shape.COMPOSER_RADIUS_DP*density
            orientation=GradientDrawable.Orientation.TL_BR
            colors=GlassSurface.tint(p.surface,focusColor,dark)
            setStroke(strokeWidth,edge)
        }
        fun active(value:Boolean,animate:Boolean=true){
            if(value==focused&&animate)return
            focused=value
            focusMotion?.cancel()
            focusMotion=null
            val to=if(value)SettingsChrome.mix(p.line,focusColor,.68f) else p.line
            if(edge==to)return
            if(!animate||!ValueAnimator.areAnimatorsEnabled()){
                edge=to;setStroke(strokeWidth,to);return
            }
            // Only tint animates. Layout, draft, selections and IME remain native.
            focusMotion=ValueAnimator.ofArgb(edge,to).apply{
                duration=SparkDesignTokens.Motion.FAST_MS
                interpolator=DecelerateInterpolator()
                addUpdateListener{
                    edge=it.animatedValue as Int
                    setStroke(strokeWidth,edge)
                }
                start()
            }
        }
    }

    companion object {
        /** Light, singular composer surface: translucent surface with a focus edge.
         * Selected navigation is intentionally not another enclosing capsule. */
        fun surface(context:Context,dark:Boolean):GradientDrawable=ComposerSurface(context,dark)

        /** Keep the native inline selection and multiline IME behavior. */
        fun prepareEditor(editor:EditText,maxLines:Int) = editor.apply {
            val d=resources.displayMetrics.density
            fun dp(value:Int)=(value*d).roundToInt()
            background=null
            typeface=SparkTypography.reading(context)
            textSize=SparkDesignTokens.Type.COMPOSER_SP
            paint.isFakeBoldText=false
            setLineSpacing((textSize*1.35f-paint.fontSpacing).coerceAtLeast(0f),1f)
            minLines=1
            this.maxLines=maxLines
            minHeight=dp(SparkDesignTokens.Shape.TAP_DP)
            gravity=Gravity.START or Gravity.CENTER_VERTICAL
            includeFontPadding=false
            setPaddingRelative(dp(3),dp(7),dp(3),dp(7))
            isVerticalScrollBarEnabled=true
        }
    }
}

/** The same centered 34dp action disc inside a 48dp touch target in each mode. */
internal class SparkComposerAction(
    context:Context,
    shape:String,
    description:String,
    private val dark:Boolean,
    private val accent:Int,
    private val ink:Int,
    private val muted:Int,
    onClick:()->Unit,
):View(context){
    private val density=resources.displayMetrics.density
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG)
    private val palette=SparkVisualStyle.palette(context,dark)
    var stronger=true
        set(value){if(value!=field){field=value;invalidate()}}
    var shape=shape
        set(value){if(value!=field){field=value;invalidate()}}
    init{
        val hit=(SparkDesignTokens.Shape.TAP_DP*density).roundToInt()
        layoutParams=ViewGroup.LayoutParams(hit,hit)
        minimumWidth=hit;minimumHeight=hit
        contentDescription=description;tooltipText=description
        isFocusable=true
        background=RippleDrawable(
            ColorStateList.valueOf(if(dark)0x26FFFFFF else 0x17000000),
            null,GradientDrawable().apply{setColor(Color.WHITE);cornerRadius=24*density})
        setOnClickListener{onClick()}
    }
    override fun onInitializeAccessibilityNodeInfo(info:AccessibilityNodeInfo){
        super.onInitializeAccessibilityNodeInfo(info)
        info.className="android.widget.Button"
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val saved=canvas.save()
        canvas.translate(width*.5f,height*.5f);canvas.scale(density,density)
        val filled=(shape=="send"&&stronger&&isEnabled)||shape=="stop"
        val p=palette
        if(filled||shape=="send"){
            pen.color=if(filled)accent else p.selection;pen.style=Paint.Style.FILL
            canvas.drawCircle(0f,0f,SparkDesignTokens.Shape.PRIMARY_DISC_DP/2f,pen)
        }
        pen.color=if(filled)SparkDesignTokens.contrastInk(accent)else if(shape=="plus"&&isEnabled)ink else if(shape=="send")p.subtle else muted
        pen.strokeWidth=1.8f;pen.strokeCap=Paint.Cap.ROUND;pen.strokeJoin=Paint.Join.ROUND
        pen.style=Paint.Style.STROKE
        when(shape){
            "plus"->SparkIconGlyphs.draw(canvas,"plus",pen)
            "stop"->{
                pen.style=Paint.Style.FILL
                canvas.drawRoundRect(-5f,-5f,5f,5f,1.3f,1.3f,pen)
            }
            "busy"->{
                pen.style=Paint.Style.FILL
                for(x in -1..1)canvas.drawCircle(x*4.5f,0f,1.2f,pen)
            }
            else->{
                canvas.drawLine(0f,6f,0f,-6f,pen)
                canvas.drawLine(0f,-6f,-5.3f,-.7f,pen)
                canvas.drawLine(0f,-6f,5.3f,-.7f,pen)
            }
        }
        canvas.restoreToCount(saved)
    }
}
