package dev.lumen.chat

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Pure sizing and animation policy, shared by the native chrome and host tests. */
internal object SparkChromeMotion {
    fun slides(previous:Int?,selected:Int,reduced:Boolean)=!reduced&&previous!=null&&previous in 0..2&&selected in 0..2&&previous!=selected
    fun menuWidth(windowWidth:Int,desiredWidth:Int,gutter:Int)=minOf(desiredWidth,windowWidth-2*gutter).coerceAtLeast(0)
    fun menuHeight(contentHeight:Int,availableAbove:Int)=minOf(contentHeight,availableAbove).coerceAtLeast(0)
    fun menuLeft(anchorX:Int,left:Int,right:Int,width:Int,gutter:Int):Int {
        val min=left+gutter;val max=maxOf(min,right-width-gutter)
        return anchorX.coerceIn(min,max)
    }
}

/** The same compact, native chrome in Chat, Work and Agent. All targets at least 48dp. */
internal object SparkCompactNavigation {
    fun headerGeometry(context:Context)=SparkHeaderGeometry.from(
        context.resources.configuration.screenWidthDp,context.resources.configuration.fontScale)
    private fun dp(c:Context,n:Int)=(n*c.resources.displayMetrics.density+0.5f).toInt()
    private fun rounded(c:Context,color:Int,r:Int)=GradientDrawable().apply{
        setColor(color);cornerRadius=dp(c,r).toFloat()
    }
    private fun ripple(c:Context,ink:Int,fill:Int=Color.TRANSPARENT,r:Int=12)=RippleDrawable(
        ColorStateList.valueOf((ink and 0x00ffffff) or 0x18000000),rounded(c,fill,r),rounded(c,Color.WHITE,r))
    private fun text(c:Context,label:String,color:Int,size:Float,face:Typeface)=TextView(c).apply{
        text=label;setTextColor(color);textSize=size;typeface=face;includeFontPadding=false
        gravity=Gravity.CENTER;isSingleLine=true;ellipsize=TextUtils.TruncateAt.END
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private class SelectionRail(context:Context,private val selected:Int,
                                color:Int,private val top:Boolean,
                                private val dividerColor:Int?=null):LinearLayout(context){
        private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{this.color=color}
        private val divider=Paint().apply{this.color=dividerColor?:Color.TRANSPARENT}
        init{orientation=HORIZONTAL;gravity=Gravity.CENTER;setWillNotDraw(false)}
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas)
            if(dividerColor!=null)canvas.drawRect(0f,0f,width.toFloat(),dp(context,1).toFloat(),divider)
            if(childCount!=2)return
            // Use the laid-out position (including RTL). The indicator is a
            // static state, not a second animation competing with navigation.
            val item=getChildAt(selected)
            if(item.width<=0)return
            val center=(item.left+item.right)*.5f
            val half=dp(context,if(top)9 else 8).toFloat()
            val y=if(top)0f else height-dp(context,5).toFloat()
            val radius=dp(context,1).toFloat()
            canvas.drawRoundRect(center-half,y,center+half,y+2*radius,radius,radius,pen)
        }
    }

    /** Two direct destinations without an enclosing track, sized by labels.
     * The restrained underline says where you are without taking another row. */
    fun modeSwitch(context:Context,isWork:Boolean,ink:Int,muted:Int,face:Typeface,onSwitch:()->Unit):View {
        val c=context
        val selectedInk=ink
        val chatLabel=SparkLocale.t(c,"Чат","Chat")
        val workLabel=SparkLocale.t(c,"Работа","Work")
        val metrics=c.resources.displayMetrics
        val labelPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            typeface=face;textSize=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,13f,metrics)
        }
        fun natural(name:String)=maxOf(dp(c,48),kotlin.math.ceil(labelPaint.measureText(name)).toInt()+dp(c,12))
        val chatWidth=natural(chatLabel);val workWidth=natural(workLabel)
        val width=chatWidth+workWidth
        return object:FrameLayout(c){
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
                val actual=when(View.MeasureSpec.getMode(widthMeasureSpec)){
                    View.MeasureSpec.EXACTLY->View.MeasureSpec.getSize(widthMeasureSpec)
                    View.MeasureSpec.AT_MOST->minOf(width,View.MeasureSpec.getSize(widthMeasureSpec))
                    else->width
                }
                super.onMeasure(View.MeasureSpec.makeMeasureSpec(actual,View.MeasureSpec.EXACTLY),heightMeasureSpec)
            }
        }.apply{
            minimumHeight=dp(c,48)
            val modes=SelectionRail(c,if(isWork)1 else 0,selectedInk,top=false)
            fun choice(name:String,selected:Boolean)=FrameLayout(c).apply{
                val title=text(c,name,if(selected)selectedInk else muted,13f,face)
                val cell=FrameLayout.LayoutParams(-1,-1,Gravity.CENTER).apply{marginStart=dp(c,3);marginEnd=dp(c,3)}
                addView(title,cell)
                minimumHeight=dp(c,48);isSelected=selected;isFocusable=true
                contentDescription=name+(if(selected)SparkLocale.t(c,", выбран",", selected") else SparkLocale.t(c,", переключиться",", switch"))
                foreground=ripple(c,ink)
                if(!selected)setOnClickListener{onSwitch()}
            }
            modes.addView(choice(chatLabel,!isWork),LinearLayout.LayoutParams(0,dp(c,48),chatWidth.toFloat()))
            modes.addView(choice(workLabel,isWork),LinearLayout.LayoutParams(0,dp(c,48),workWidth.toFloat()))
            addView(modes,FrameLayout.LayoutParams(-1,dp(c,48),Gravity.CENTER))
        }
    }

    /** Shared one-row toolbar. Divider and background are painted only here. */
    fun headerBar(context:Context,bg:Int,line:Int):LinearLayout =
        object:LinearLayout(context){
            private val rule=Paint().apply{color=line}
            init{
                orientation=HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
                setPaddingRelative(dp(context,9),0,dp(context,11),0)
                minimumHeight=dp(context,SparkDesignTokens.Shape.HEADER_DP)
                setBackgroundColor(bg);setWillNotDraw(false)
            }
            override fun onDraw(canvas:Canvas){
                super.onDraw(canvas)
                canvas.drawRect(0f,height-dp(context,1).toFloat(),width.toFloat(),height.toFloat(),rule)
            }
        }

    /** Three equal destinations and one quiet neutral selection on the inset dock.
     * Text/labels reflow above/below icons when the actual measured width is narrow. */
    fun bottomBar(context:Context,selected:Int,darkMode:Boolean,ink:Int,muted:Int,bg:Int,
                  face:Typeface,onChat:()->Unit,onWork:()->Unit,onAgent:()->Unit):LinearLayout =
        navigationBar(context,selected,darkMode,ink,muted,bg,face,onChat,onWork,onAgent)

    private fun navigationBar(context:Context,selected:Int,darkMode:Boolean,ink:Int,muted:Int,bg:Int,
                  @Suppress("UNUSED_PARAMETER") face:Typeface,onChat:()->Unit,onWork:(()->Unit)?,onAgent:()->Unit):LinearLayout {
        val c=context
        val p=SparkVisualStyle.palette(c,darkMode)
        val active=selected.coerceIn(-1,2)
        val cells=ArrayList<Destination>()
        val bar=object:LinearLayout(c){
            init{
                orientation=HORIZONTAL;gravity=Gravity.CENTER
                setPaddingRelative(dp(c,12),dp(c,2),dp(c,12),dp(c,2))
                minimumHeight=dp(c,SparkDesignTokens.Shape.DOCK_DP);setBackgroundColor(bg)
            }
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
                // All tabs choose the SAME layout from the largest actual,
                // localized label including the user's real scaled TextPaint.
                // Otherwise 2x "Работа" alone stacks and the icons jump.
                val width=View.MeasureSpec.getSize(widthMeasureSpec)
                val available=(width-paddingStart-paddingEnd).coerceAtLeast(0)
                val stacked=View.MeasureSpec.getMode(widthMeasureSpec)!=View.MeasureSpec.UNSPECIFIED&&
                    ChatChromeSizing.stackNavigation(available,cells.size,cells.maxOfOrNull{it.inlineWidth()}?:0)
                cells.forEach{it.reflow(stacked)}
                super.onMeasure(widthMeasureSpec,heightMeasureSpec)
            }
        }
        fun destination(name:String,isCurrent:Boolean,icon:View,action:()->Unit){
            val color=if(isCurrent)ink else muted
            val caption=text(c,name,color,SparkDesignTokens.Type.DOCK_SP,
                SparkTypography.reading(c,if(isCurrent)SparkDesignTokens.Type.DOCK_SELECTED_WEIGHT else SparkDesignTokens.Type.REGULAR)).apply{
                // The caller's heading typeface cannot leak into a nav label.
                // Respect the configured sp and platform accessibility weight.
                isSingleLine=false;maxLines=2;ellipsize=null;paint.isFakeBoldText=false
            }
            val cell=Destination(c,isCurrent,caption,icon,p.selection,p.highlight).apply{
                contentDescription=name
                isFocusable=true;isClickable=true;isSelected=isCurrent
                if(Build.VERSION.SDK_INT>=30&&isCurrent)stateDescription=SparkLocale.t(c,"Выбрано","Selected")
                foreground=ripple(c,ink,r=16)
                setOnClickListener{if(!isCurrent)action()}
            }
            cells.add(cell)
            bar.addView(cell,LinearLayout.LayoutParams(0,-2,1f))
        }
        val mascot=SparkMascotView(c).apply{
            setDarkMode(darkMode);setReducedMotion(true);setDecorative(true)
            setState(SparkMascotView.State.IDLE);alpha=if(active==2)1f else .7f
        }
        destination(SparkLocale.t(c,"Чат","Chat"),active==0,Glyph(c,"chat",if(active==0)ink else muted),onChat)
        if(onWork!=null)destination(SparkLocale.t(c,"Работа","Work"),active==1,Glyph(c,"work",if(active==1)ink else muted),onWork)
        destination(SparkLocale.t(c,"Агент","Agent"),active==2,mascot,onAgent)
        return bar
    }

    /** Visible selection hugs icon + caption; hit target remains the full
     * equal-width tab. No second large grey capsule underneath the composer. */
    private class Destination(
        context:Context,private val current:Boolean,private val caption:TextView,
        private val icon:View,private val selection:Int,private val focusColor:Int
    ):LinearLayout(context){
        private val fill=Paint(Paint.ANTI_ALIAS_FLAG)
        private val gap=dp(context,5)
        private val iconSize=dp(context,SparkDesignTokens.Shape.DOCK_ICON_DP)
        init{
            orientation=HORIZONTAL;gravity=Gravity.CENTER;minimumHeight=dp(context,SparkDesignTokens.Shape.TAP_DP)
            setPaddingRelative(dp(context,4),dp(context,3),dp(context,4),dp(context,3))
            setWillNotDraw(false)
            icon.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(icon,LayoutParams(iconSize,iconSize))
            addView(caption,LayoutParams(-2,-2).apply{marginStart=gap})
        }
        fun inlineWidth():Int=paddingStart+paddingEnd+iconSize+gap+
            kotlin.math.ceil(caption.paint.measureText(caption.text.toString())).toInt()
        fun reflow(stacked:Boolean){
            val next=if(stacked)VERTICAL else HORIZONTAL
            if(orientation==next)return
            orientation=next
            (caption.layoutParams as LayoutParams).apply{marginStart=if(stacked)0 else gap;topMargin=if(stacked)dp(context,2) else 0}
        }
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas)
            if(!current&&!hasFocus())return
            val pad=dp(context,14)
            val h=dp(context,7)
            val left=(minOf(icon.left,caption.left)-pad).coerceAtLeast(dp(context,3)).toFloat()
            val right=(maxOf(icon.right,caption.right)+pad).coerceAtMost(width-dp(context,3)).toFloat()
            val top=(minOf(icon.top,caption.top)-h).coerceAtLeast(dp(context,3)).toFloat()
            val bottom=(maxOf(icon.bottom,caption.bottom)+h).coerceAtMost(height-dp(context,3)).toFloat()
            if(right<=left||bottom<=top)return
            val r=dp(context,SparkDesignTokens.Shape.DOCK_SELECTION_RADIUS_DP).toFloat()
            if(current){
                fill.style=Paint.Style.FILL;fill.color=selection
                canvas.drawRoundRect(left,top,right,bottom,r,r,fill)
            }
            if(hasFocus()&&!isInTouchMode){
                fill.style=Paint.Style.STROKE;fill.strokeWidth=dp(context,1).toFloat();fill.color=focusColor
                canvas.drawRoundRect(left,top,right,bottom,r,r,fill)
            }
        }
        override fun onFocusChanged(gainFocus:Boolean,direction:Int,previouslyFocusedRect:Rect?){
            super.onFocusChanged(gainFocus,direction,previouslyFocusedRect);invalidate()
        }
        override fun onInitializeAccessibilityNodeInfo(info:android.view.accessibility.AccessibilityNodeInfo){
            super.onInitializeAccessibilityNodeInfo(info);info.className="android.widget.Button"
            info.isSelected=current
        }
    }

    /** Details are not a top-level destination, so both tabs can be tapped. */
    fun detailBottomBar(context:Context,darkMode:Boolean,ink:Int,muted:Int,bg:Int,
                        face:Typeface,onChats:()->Unit,onAgent:()->Unit):LinearLayout =
        navigationBar(context,-1,darkMode,ink,muted,bg,face,onChats,null,onAgent)

    /** Legacy source compatibility while existing call sites migrate. */
    fun bottomBar(context:Context,agentSelected:Boolean,darkMode:Boolean,ink:Int,muted:Int,bg:Int,
                  face:Typeface,onChats:()->Unit,onAgent:()->Unit):LinearLayout =
        navigationBar(context,if(agentSelected)2 else 0,darkMode,ink,muted,bg,face,onChats,null,onAgent)

    /** Reclaim the destination dock while a real keyboard is on screen.
     * The controls return when the keyboard closes. Layout events, not a
     * polling animation, are used; remove the observer with its owning view. */
    fun hideWhileKeyboard(root:View,bar:View){
        val visible=Rect()
        fun update(){
            val insets=root.rootWindowInsets
            val showing=if(Build.VERSION.SDK_INT>=30&&insets!=null)insets.isVisible(WindowInsets.Type.ime())
            else {
                root.getWindowVisibleDisplayFrame(visible)
                // DecorView includes status/nav bars; in multi-window/PiP their
                // height must not be interpreted as a keyboard.
                val bars=insets?.let{it.stableInsetTop+it.stableInsetBottom}?:dp(root.context,48)
                ChatChromeSizing.legacyImeVisible(root.rootView.height,visible.height(),bars,dp(root.context,84))
            }
            val desired=if(showing)View.GONE else View.VISIBLE
            if(bar.visibility!=desired)bar.visibility=desired
        }
        val listener=ViewTreeObserver.OnGlobalLayoutListener{update()}
        var observer:ViewTreeObserver?=null
        val owner=object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View){
                if(observer!=null)return
                observer=root.viewTreeObserver.also{it.addOnGlobalLayoutListener(listener)}
                update()
            }
            override fun onViewDetachedFromWindow(v:View){
                observer?.takeIf{it.isAlive}?.removeOnGlobalLayoutListener(listener)
                observer=null
            }
        }
        root.addOnAttachStateChangeListener(owner)
        if(root.isAttachedToWindow)owner.onViewAttachedToWindow(root)
    }

    private class Glyph(context:Context,private val shape:String,color:Int):View(context){
        private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            this.color=color;style=Paint.Style.STROKE;strokeWidth=1.65f
            strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND
        }
        init{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas);canvas.save();canvas.translate(width/2f,height/2f)
            val scale=minOf(width,height)/24f;canvas.scale(scale,scale)
            SparkIconGlyphs.draw(canvas,shape,pen)
            canvas.restore()
        }
    }
}
