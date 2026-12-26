package dev.lumen.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.util.TypedValue
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Native drawing with standard accessible controls. Exact data is available
 * in ordinary selectable text, including when a screen reader is active. */
internal object NativeChartView {
    fun make(context:Context,chart:NativeChartProtocol.Chart,dark:Boolean,inspectPoints:Boolean=false):View{
        val p=SparkDesignTokens.palette(dark)
        val dm=context.resources.displayMetrics
        fun dp(n:Int)=(n*dm.density+.5f).toInt()
        val en=SparkLocale.isEnglish(context)
        fun tr(ru:String,eng:String)=if(en)eng else ru
        fun text(value:String,sp:Float=14f,weight:Int=SparkDesignTokens.Type.REGULAR,color:Int=p.ink)=TextView(context).apply{
            this.text=value;textSize=sp;typeface=SparkTypography.ui(context,weight);setTextColor(color)
            setPadding(0,dp(3),0,dp(3));setTextIsSelectable(true)
        }
        val outer=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;setPadding(0,dp(8),0,dp(8))}
        fun add(v:View)=outer.addView(v,LinearLayout.LayoutParams(-1,-2))
        chart.title?.let{add(text(it,16f,SparkDesignTokens.Type.TITLE_WEIGHT))}
        val axis=text(chart.yLabel,13f,color=p.muted)
        add(axis)
        val plot=Plot(context,chart,p)
        add(plot)
        chart.xLabel?.let{add(text(it,13f,color=p.muted).apply{gravity=Gravity.END})}
        if(inspectPoints&&chart is NativeChartProtocol.Line){
            val value=text("",14f,SparkDesignTokens.Type.MEDIUM).apply{
                accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
            fun select(index:Int){
                val point=chart.points[index]
                plot.selectedPoint=index
                value.text="${chart.xLabel} = ${point.x.text}   ·   ${chart.yLabel} = ${point.y.text}"
            }
            select(0)
            add(value)
            add(SeekBar(context).apply {
                max=chart.points.lastIndex
                progress=0
                keyProgressIncrement=1
                minimumHeight=dp(48)
                contentDescription=tr("Выбрать точку графика","Select a chart point")
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                    override fun onStartTrackingTouch(bar:SeekBar)=Unit
                    override fun onStopTrackingTouch(bar:SeekBar)=Unit
                    override fun onProgressChanged(bar:SeekBar,progress:Int,fromUser:Boolean)=select(progress)
                })
            })
        }

        var percent=false
        var expanded=false
        val bar=chart as? NativeChartProtocol.Bar
        val rows=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;visibility=View.GONE}
        fun renderData(){
            rows.removeAllViews()
            if(!expanded)return
            val header=when(chart){
                is NativeChartProtocol.Line->chart.xLabel+"  ·  "+chart.yLabel
                is NativeChartProtocol.Bar->(chart.xLabel?:tr("Категория","Category"))+"  ·  "+chart.yLabel+
                    if(percent)"  ·  "+tr("Доля","Share") else ""
            }
            rows.addView(text(header,13f,SparkDesignTokens.Type.MEDIUM,p.muted),LinearLayout.LayoutParams(-1,-2))
            when(chart){
                is NativeChartProtocol.Line->for(item in chart.points)rows.addView(text(item.x.text+"  ·  "+item.y.text),LinearLayout.LayoutParams(-1,-2))
                is NativeChartProtocol.Bar->for(item in chart.bars)rows.addView(text(item.label+"  ·  "+item.value.text+
                    if(percent)"  ·  "+chart.percentText(item) else ""),LinearLayout.LayoutParams(-1,-2))
            }
        }
        fun control(label:String,action:()->Unit)=TextView(context).apply{
            text=label;textSize=14f;typeface=SparkTypography.ui(context,SparkDesignTokens.Type.CONTROL_WEIGHT)
            setTextColor(p.ink);gravity=Gravity.CENTER;minHeight=dp(48);setPadding(dp(8),dp(8),dp(8),dp(8))
            background=GradientDrawable().apply{setColor(p.soft);cornerRadius=dp(SparkDesignTokens.Shape.CONTROL_RADIUS_DP).toFloat()}
            isClickable=true;isFocusable=true
            accessibilityDelegate=object:View.AccessibilityDelegate(){
                override fun onInitializeAccessibilityNodeInfo(host:View,info:android.view.accessibility.AccessibilityNodeInfo){
                    super.onInitializeAccessibilityNodeInfo(host,info);info.className="android.widget.Button"
                }
            }
            setOnClickListener{action()}
        }
        val actions=LinearLayout(context).apply{orientation=LinearLayout.HORIZONTAL}
        if(bar?.percentToggle==true){
            lateinit var button:TextView
            button=control(tr("Доли, %","Shares, %")){
                percent=!percent
                plot.percent=percent
                axis.text=if(percent)tr("Доля от суммы, %","Share of total, %") else chart.yLabel
                button.text=if(percent)tr("Значения","Values") else tr("Доли, %","Shares, %")
                renderData()
            }
            actions.addView(button,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(8)})
        }
        lateinit var dataButton:TextView
        dataButton=control(tr("Данные","Data")){
            expanded=!expanded
            dataButton.text=if(expanded)tr("Скрыть данные","Hide data") else tr("Данные","Data")
            rows.visibility=if(expanded)View.VISIBLE else View.GONE
            renderData()
        }
        actions.addView(dataButton,LinearLayout.LayoutParams(0,-2,1f))
        add(actions);add(rows)
        return outer
    }

    private class Plot(context:Context,private val chart:NativeChartProtocol.Chart,private val p:SparkDesignTokens.Palette):View(context){
        private val dm=resources.displayMetrics
        private val density=dm.density
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        private val path=Path()
        private val face=SparkTypography.ui(context)
        private val line=SparkTypography.ui(context,SparkDesignTokens.Type.MEDIUM)
        private val en=SparkLocale.isEnglish(context)
        private val textPx get()=TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,12f,dm)
        // Immutable chart/axis arithmetic: do not format BigDecimal ticks or
        // recompute domain on every redraw, point drag or accessibility pass.
        private val lineX=(chart as? NativeChartProtocol.Line)?.let(NativeChartGeometry::x)
        private val lineTicks=lineX?.let(NativeChartGeometry::axis).orEmpty()
        private val valueY=NativeChartGeometry.y(chart)
        private val valueTicks=NativeChartGeometry.axis(valueY)
        private val percentY by lazy(LazyThreadSafetyMode.NONE){NativeChartGeometry.y(chart,true)}
        private val percentTicks by lazy(LazyThreadSafetyMode.NONE){NativeChartGeometry.axis(percentY)}
        private val percentValues by lazy(LazyThreadSafetyMode.NONE){
            (chart as? NativeChartProtocol.Bar)?.let{bar->bar.bars.map{bar.percent(it) to bar.percentText(it)}}.orEmpty()
        }
        var selectedPoint:Int?=null
            set(value){if(field!=value){field=value;invalidate()}}
        var percent=false
            set(v){field=v&&chart is NativeChartProtocol.Bar&&chart.percentToggle;describe();invalidate()}
        init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_YES;describe()}
        private fun describe(){
            val n=when(chart){is NativeChartProtocol.Line->chart.points.size;is NativeChartProtocol.Bar->chart.bars.size}
            val kind=if(en)if(chart is NativeChartProtocol.Line)"Line chart" else "Bar chart" else if(chart is NativeChartProtocol.Line)"Линейный график" else "Столбчатая диаграмма"
            val instruction=if(en)"$n data points. Open Data for exact values." else "$n значений. Точные значения в разделе Данные."
            contentDescription=kind+". "+(chart.title?.let{"$it. "}?:"")+instruction
        }
        override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
            val w=MeasureSpec.getSize(widthMeasureSpec)
            val h=max(220*density, min(320*density,w*.70f))+textPx*2.7f
            setMeasuredDimension(resolveSize(w,widthMeasureSpec),resolveSize(ceil(h).toInt(),heightMeasureSpec))
        }
        private fun text(c:Canvas,s:String,x:Float,y:Float,align:Paint.Align,maxWidth:Float,color:Int=p.muted){
            if(maxWidth<textPx)return
            paint.style=Paint.Style.FILL;paint.color=color;paint.textSize=textPx;paint.typeface=face;paint.textAlign=align
            val fitting=if(paint.measureText(s)<=maxWidth)s else TextUtils.ellipsize(s,android.text.TextPaint(paint),maxWidth,TextUtils.TruncateAt.END).toString()
            c.drawText(fitting,x,y,paint)
        }
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas)
            val w=width.toFloat();val h=height.toFloat()
            val y=if(percent)percentY else valueY
            val yTicks=if(percent)percentTicks else valueTicks
            paint.textSize=textPx;paint.typeface=face
            val gutter=min(w*.38f,yTicks.maxOf{paint.measureText(it.label)}+12*density)
            val x0=max(28*density,gutter);val x1=w-8*density
            val top=textPx*.8f;val bottom=h-textPx*1.95f
            if(x1-x0<40*density||bottom-top<40*density)return
            fun sx(v:Double)=(x0+(x1-x0)*v).toFloat()
            fun sy(v:Double)=(bottom-(bottom-top)*y.at(v)).toFloat()
            paint.strokeWidth=density
            for(tick in yTicks){
                val at=sy(tick.value)
                paint.color=if(tick.value==0.0)p.muted else p.line;paint.style=Paint.Style.STROKE
                canvas.drawLine(x0,at,x1,at,paint)
                text(canvas,tick.label,x0-6*density,(at+textPx*.33f).coerceIn(textPx,h-textPx),Paint.Align.RIGHT,x0-8*density)
            }
            if(y.low<0&&y.high>0&&yTicks.none{it.value==0.0}){
                paint.style=Paint.Style.STROKE;paint.color=p.muted
                canvas.drawLine(x0,sy(0.0),x1,sy(0.0),paint)
            }
            paint.color=p.muted;paint.style=Paint.Style.STROKE
            canvas.drawLine(x0,top,x0,bottom,paint)
            canvas.drawLine(x0,bottom,x1,bottom,paint)
            val available=x1-x0
            when(chart){
                is NativeChartProtocol.Line->{
                    val xs=checkNotNull(lineX)
                    if(xs.low<0&&xs.high>0){
                        paint.color=p.muted;val at=sx(xs.at(0.0));canvas.drawLine(at,top,at,bottom,paint)
                    }
                    for(tick in lineTicks){
                        val px=sx(tick.fraction)
                        paint.color=p.muted;paint.strokeWidth=density;paint.style=Paint.Style.STROKE
                        canvas.drawLine(px,bottom,px,bottom+4*density,paint)
                    }
                    for(slot in NativeChartGeometry.lineLabels(available,textPx,3*density)){
                        val align=when(slot.align){-1->Paint.Align.LEFT;1->Paint.Align.RIGHT;else->Paint.Align.CENTER}
                        text(canvas,lineTicks[slot.index].label,x0+slot.anchor,bottom+textPx*1.45f,align,slot.width)
                    }
                    path.rewind()
                    for((i,point) in chart.points.withIndex()){
                        val px=sx(xs.at(point.x.value));val py=sy(point.y.value)
                        if(i==0)path.moveTo(px,py) else path.lineTo(px,py)
                    }
                    paint.color=p.highlight;paint.style=Paint.Style.STROKE;paint.strokeWidth=2.2f*density;paint.strokeJoin=Paint.Join.ROUND
                    canvas.drawPath(path,paint)
                    paint.style=Paint.Style.FILL
                    for(point in chart.points)canvas.drawCircle(sx(xs.at(point.x.value)),sy(point.y.value),3.3f*density,paint)
                    val selected=selectedPoint?.let{chart.points.getOrNull(it)}
                    if(selected!=null){
                        paint.style=Paint.Style.STROKE;paint.color=p.ink;paint.strokeWidth=1.5f*density
                        canvas.drawCircle(sx(xs.at(selected.x.value)),sy(selected.y.value),5.5f*density,paint)
                    }
                }
                is NativeChartProtocol.Bar->{
                    val count=chart.bars.size
                    val labelWidth=available/count
                    val step=ceil((textPx*3.4f)/labelWidth).toInt().coerceAtLeast(1)
                    for((i,item) in chart.bars.withIndex()){
                        val edges=NativeChartGeometry.barEdges(i,count)
                        val value=if(percent)percentValues[i].first else item.value.value
                        val base=sy(0.0);val end=sy(value)
                        paint.color=p.highlight;paint.style=Paint.Style.FILL
                        // Zero remains zero, rather than inventing a visible height.
                        if(abs(end-base)>0f)canvas.drawRect(sx(edges.first),min(base,end),sx(edges.second),max(base,end),paint)
                        // Small series carry their exact value right at the bar.
                        // Long numbers still remain intact in the Data panel.
                        if(count<=6){
                            val valueLabel=if(percent)percentValues[i].second else item.value.text
                            val center=sx(NativeChartGeometry.barCenter(i,count))
                            paint.textSize=textPx;paint.typeface=line
                            val labelSpace=labelWidth-4*density
                            if(paint.measureText(valueLabel)<=labelSpace){
                                val baseline=if(value>=0)end-4*density else end+textPx+3*density
                                if(baseline>=top+textPx*.78f&&baseline<=bottom)
                                    text(canvas,valueLabel,center,baseline,Paint.Align.CENTER,labelSpace,p.ink)
                                else if(abs(end-base)>=textPx+8*density&&paint.measureText(valueLabel)<=sx(edges.second)-sx(edges.first)-4*density){
                                    val inside=if(value>=0)end+textPx+4*density else end-5*density
                                    text(canvas,valueLabel,center,inside,Paint.Align.CENTER,labelSpace,SparkDesignTokens.contrastInk(p.highlight))
                                }
                            }
                        }
                        if(i%step==0){
                            val widthForLabel=min(labelWidth*step,available)
                            val lo=x0+widthForLabel/2;val hi=x1-widthForLabel/2
                            val center=if(lo>=hi)(x0+x1)/2 else sx(NativeChartGeometry.barCenter(i,count)).coerceIn(lo,hi)
                            text(canvas,item.label,center,bottom+textPx*1.45f,Paint.Align.CENTER,widthForLabel-3*density)
                        }
                    }
                }
            }
        }
    }
}
