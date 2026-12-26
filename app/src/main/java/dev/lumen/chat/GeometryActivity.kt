package dev.lumen.chat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

internal object CircleGeometry {
    fun circumference(radius: Int): Double = 2 * PI * radius
    fun area(radius: Int): Double = PI * radius * radius
    fun offset(radius: Int, percent: Int): Double = radius * abs(percent.coerceIn(-90, 90)) / 100.0
    fun chord(radius: Int, percent: Int): Double {
        val d = offset(radius, percent)
        return 2 * sqrt((radius.toDouble() * radius - d * d).coerceAtLeast(0.0))
    }
    fun diagramHeight(widthDp:Int,fontScale:Float):Int =
        ((widthDp-32)*.68f).toInt().coerceIn(if(fontScale>1.3f)220 else 190,280)
}

/** Interactive local geometry figure, not an image or a WebView. */
@Suppress("DEPRECATION")
class GeometryActivity : Activity() {
    private fun tr(ru:String,en:String)=SparkLocale.t(this,ru,en)

    companion object {
        private const val DARK = "dev.lumen.chat.geometry.DARK"
        fun intent(context: Context, dark: Boolean): Intent =
            Intent(context, GeometryActivity::class.java).putExtra(DARK, dark)
    }
    private var radius = 6
    private var secantOffset = 42
    private var tangent = true
    private var secant = false
    private var dark = false
    private var editorInk = Color.BLACK
    private var muted = Color.DKGRAY
    private var panel = Color.WHITE
    private var bg = Color.WHITE
    private var accent = Color.BLACK
    private var secondary = Color.BLACK
    private var gridColor = Color.LTGRAY
    private lateinit var diagram: Diagram
    private lateinit var valueLabel: TextView
    private lateinit var resultLabel: TextView
    private lateinit var offsetBox: LinearLayout
    private lateinit var offsetLabel: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = intent.getBooleanExtra(DARK, false)
        radius = savedInstanceState?.getInt("r", 6)?.coerceIn(2, 10) ?: 6
        secantOffset = savedInstanceState?.getInt("d", 42)?.coerceIn(-90, 90) ?: 42
        tangent = savedInstanceState?.getBoolean("t", true) ?: true
        secant = savedInstanceState?.getBoolean("s", false) ?: false
        val palette = SparkVisualStyle.palette(this,dark)
        bg = palette.bg
        panel = palette.soft
        editorInk = palette.ink
        muted = palette.mutedOnSoft
        accent = editorInk
        secondary = muted
        gridColor = palette.line
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = if (dark) 0 else
            (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)

        val root = column().apply { setBackgroundColor(bg) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(18), 0)
        }
        val back = object : View(this) {
            private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = editorInk; style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat(); strokeCap = Paint.Cap.ROUND
            }
            override fun onDraw(canvas: Canvas) {
                val x = width / 2f
                val y = height / 2f
                canvas.drawLine(x-dp(6), y, x+dp(7), y, stroke)
                canvas.drawLine(x-dp(6), y, x, y-dp(6), stroke)
                canvas.drawLine(x-dp(6), y, x, y+dp(6), stroke)
            }
        }.apply {
            contentDescription = tr("Назад", "Back")
            isFocusable = true
            setOnClickListener { finish() }
            val typed = TypedValue()
            if (theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, typed, true))
                setBackgroundResource(typed.resourceId)
        }
        header.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(label(tr("Окружность", "Circle"), 19f, editorInk, true), LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header, LinearLayout.LayoutParams(-1, dp(48)))

        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val cfg=resources.configuration
        val gutter=if(cfg.screenWidthDp<320)12 else 16
        val body = column().apply { setPadding(dp(gutter), dp(5), dp(gutter), dp(14)) }
        diagram = Diagram()
        body.addView(diagram, LinearLayout.LayoutParams(-1, dp(CircleGeometry.diagramHeight(cfg.screenWidthDp,cfg.fontScale))))
        space(body, 8)

        val controls = column().apply {
            setBackground(shape(panel, 16f))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        valueLabel = label("", 15f, editorInk, true)
        controls.addView(valueLabel, LinearLayout.LayoutParams(-1, -2))
        controls.addView(seek(tr("Радиус окружности", "Circle radius"), 2, 10, radius, accent) { radius = it; refresh() },
            LinearLayout.LayoutParams(-1, dp(48)))
        divider(controls)
        val toggles=LinearLayout(this).apply{
            orientation=if(cfg.screenWidthDp>=400&&cfg.fontScale<=1.1f)LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            val tangentSwitch=toggle(tr("Касательная", "Tangent"), tangent) { tangent = it; refresh() }
            val secantSwitch=toggle(tr("Секущая", "Secant"), secant) { secant = it; refresh() }
            if(orientation==LinearLayout.HORIZONTAL){addView(tangentSwitch,LinearLayout.LayoutParams(0,-2,1f));addView(secantSwitch,LinearLayout.LayoutParams(0,-2,1f).apply{leftMargin=dp(12)})}
            else{addView(tangentSwitch,LinearLayout.LayoutParams(-1,-2));addView(secantSwitch,LinearLayout.LayoutParams(-1,-2))}
        }
        controls.addView(toggles,LinearLayout.LayoutParams(-1,-2))
        offsetBox = column()
        divider(offsetBox)
        offsetLabel = label("", 15f, editorInk, true)
        space(offsetBox, 6)
        offsetBox.addView(offsetLabel)
        offsetBox.addView(seek(tr("Смещение секущей вверх или вниз", "Move secant up or down"), -90, 90, secantOffset, secondary) {
            secantOffset = it
            refresh()
        }, LinearLayout.LayoutParams(-1, dp(48)))
        controls.addView(offsetBox)
        body.addView(controls, LinearLayout.LayoutParams(-1, -2))
        space(body, 8)
        resultLabel = label("", 15f, editorInk).apply {
            setPadding(dp(2), dp(4), dp(2), dp(4))
            setLineSpacing(dp(2).toFloat(), 1.15f)
        }
        body.addView(resultLabel, LinearLayout.LayoutParams(-1, -2))
        scroll.addView(body, android.widget.FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("r", radius); outState.putInt("d", secantOffset)
        outState.putBoolean("t", tangent); outState.putBoolean("s", secant)
        super.onSaveInstanceState(outState)
    }

    private fun refresh() {
        valueLabel.text = tr("Радиус: $radius ед.", "Radius: $radius units")
        offsetBox.visibility = if (secant) View.VISIBLE else View.GONE
        val d = CircleGeometry.offset(radius, secantOffset)
        offsetLabel.text = tr("Расстояние от центра: ${format(d)} ед.", "Distance from center: ${format(d)} units")
        resultLabel.text = buildString {
            append(tr("Длина окружности: ", "Circumference: ")).append(format(CircleGeometry.circumference(radius))).append(tr(" ед.\n", " units\n"))
            append(tr("Площадь круга: ", "Circle area: ")).append(format(CircleGeometry.area(radius))).append(tr(" ед.²", " units²"))
            if (tangent) append(tr("\nУгол между радиусом и касательной: 90°", "\nAngle between radius and tangent: 90°"))
            if (secant) append(tr("\nДлина отрезка AB: ", "\nLength of segment AB: ")).append(format(CircleGeometry.chord(radius, secantOffset))).append(tr(" ед.", " units"))
        }
        diagram.contentDescription = buildString {
            append(tr("Окружность с центром O, радиус ", "Circle centered at O, radius ")).append(radius)
            if (tangent) append(tr(". Касательная в точке T перпендикулярна радиусу", ". Tangent at T is perpendicular to the radius"))
            if (secant) append(tr(". Секущая пересекает окружность в A и B", ". Secant intersects the circle at A and B"))
        }
        diagram.invalidate()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun color(value: String): Int = Color.parseColor(value)
    private fun format(value: Double): String = String.format(Locale.forLanguageTag("ru-RU"), "%.2f", value)
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun shape(tint: Int, radiusDp: Float) = GradientDrawable().apply {
        setColor(tint); cornerRadius = radiusDp * resources.displayMetrics.density
    }
    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private fun space(container: LinearLayout, height: Int) = container.addView(View(this), LinearLayout.LayoutParams(1, dp(height)))
    private fun divider(container: LinearLayout) = container.addView(View(this).apply { setBackgroundColor(gridColor) },
        LinearLayout.LayoutParams(-1, dp(1)))
    private fun seek(label: String, start: Int, end: Int, chosen: Int, tint: Int, onValue: (Int) -> Unit): SeekBar =
        SeekBar(this).apply {
            min = start; max = end; progress = chosen.clip(start, end)
            contentDescription = label
            progressTintList = ColorStateList.valueOf(tint)
            progressBackgroundTintList = ColorStateList.valueOf(gridColor)
            thumbTintList = ColorStateList.valueOf(tint)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(view: SeekBar, progress: Int, fromUser: Boolean) { if (fromUser) onValue(progress) }
                override fun onStartTrackingTouch(view: SeekBar) = Unit
                override fun onStopTrackingTouch(view: SeekBar) = Unit
            })
        }
    private fun Int.clip(start: Int, end: Int): Int = coerceIn(start, end)
    private fun toggle(title: String, on: Boolean, change: (Boolean) -> Unit): Switch = Switch(this).apply {
        text = title
        textSize = 15f
        setTextColor(editorInk)
        minHeight = dp(49)
        gravity = Gravity.CENTER_VERTICAL
        switchPadding = dp(12)
        isChecked = on
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(accent, muted))
        trackTintList = ColorStateList(states, intArrayOf(gridColor, gridColor))
        setOnCheckedChangeListener { _, checked -> change(checked) }
    }

    private inner class Diagram : View(this@GeometryActivity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        init {
            background = shape(panel, 16f)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            isFocusable = true
        }
        private fun line(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int, weight: Float = 1.55f, dashed:Boolean=false) {
            paint.style = Paint.Style.STROKE; paint.color = color
            paint.strokeWidth = weight * resources.displayMetrics.density; paint.strokeCap = Paint.Cap.ROUND
            if(dashed)paint.pathEffect=android.graphics.DashPathEffect(floatArrayOf(dp(6).toFloat(),dp(4).toFloat()),0f)
            c.drawLine(x1, y1, x2, y2, paint);paint.pathEffect=null
        }
        private fun dot(c: Canvas, x: Float, y: Float, color: Int) {
            paint.style = Paint.Style.FILL; paint.color = color
            c.drawCircle(x, y, dp(3).toFloat(), paint)
        }
        private fun name(c: Canvas, text: String, x: Float, y: Float, color: Int) {
            paint.style = Paint.Style.FILL; paint.color = color
            paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
            paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            paint.textAlign = Paint.Align.CENTER
            c.drawText(text, x, y, paint)
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val pad = dp(18).toFloat()
            val cx = width / 2f
            val cy = height / 2f + dp(5)
            val maxR = (min(cx, height/2f) - dp(46)).coerceAtLeast(dp(10).toFloat())
            val r = maxR * (0.32f + 0.68f * ((radius-2)/8f))
            val top = cy-r
            val step = dp(20).toFloat().coerceAtLeast(1f)
            var x = cx
            while (x <= width-pad) { line(canvas,x,pad,x,height-pad,gridColor,.55f); x+=step }
            x = cx-step
            while (x >= pad) { line(canvas,x,pad,x,height-pad,gridColor,.55f); x-=step }
            var y = cy
            while (y <= height-pad) { line(canvas,pad,y,width-pad,y,gridColor,.55f); y+=step }
            y = cy-step
            while (y >= pad) { line(canvas,pad,y,width-pad,y,gridColor,.55f); y-=step }
            paint.style = Paint.Style.STROKE; paint.color = editorInk; paint.strokeWidth = dp(2).toFloat()
            canvas.drawCircle(cx, cy, r, paint)
            if (secant) {
                val dy = r * secantOffset / 100f
                val dx = sqrt((r*r-dy*dy).coerceAtLeast(0f))
                val sy = cy+dy
                line(canvas,pad,sy,width-pad,sy,secondary,1.8f,dashed=true)
                dot(canvas,cx-dx,sy,secondary); dot(canvas,cx+dx,sy,secondary)
                name(canvas,"A",cx-dx-dp(9),sy-dp(8),secondary)
                name(canvas,"B",cx+dx+dp(9),sy-dp(8),secondary)
            }
            line(canvas,cx,cy,cx,top,accent,2.0f)
            name(canvas,"r",cx-dp(10),(cy+top)/2+dp(4),accent)
            if (tangent) {
                line(canvas,pad,top,width-pad,top,accent,2.1f)
                val corner = dp(10).toFloat()
                line(canvas,cx+corner,top,cx+corner,top+corner,accent)
                line(canvas,cx+corner,top+corner,cx,top+corner,accent)
                name(canvas,"90°",cx+dp(32),top+dp(19),accent)
                dot(canvas,cx,top,accent)
                name(canvas,"T",cx,top-dp(9),editorInk)
            } else {
                dot(canvas,cx,top,accent)
            }
            dot(canvas,cx,cy,editorInk)
            name(canvas,"O",cx+dp(9),cy+dp(15),editorInk)
        }
    }
}
