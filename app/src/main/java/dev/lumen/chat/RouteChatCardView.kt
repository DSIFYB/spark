package dev.lumen.chat

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.LinearLayout
import android.widget.TextView
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import kotlin.math.roundToLong

/** Actual recorded OSRM route geometry. No tiles, geocoding, WebView, or network in this renderer. */
internal object RouteChatCardView{
    internal fun diagramHeight(widthDp:Int,fontScale:Float):Int =
        ((widthDp-48)*.42f).toInt().coerceIn(if(fontScale>1.3f)140 else 112,160)
    fun make(context:Context,card:RouteChatCard,darkMode:Boolean,typeface:Typeface):LinearLayout{
        fun tr(ru:String,en:String)=SparkLocale.t(context,ru,en)
        val density=context.resources.displayMetrics.density
        fun dp(n:Int)=(n*density+.5f).toInt()
        val palette=SparkVisualStyle.palette(context,darkMode)
        val ink=palette.ink
        val muted=palette.muted
        val actionInk=SparkAccent.color(context,darkMode,palette.accent)
        val headline=if(SparkVisualStyle.isSignal(context))SparkTypography.ui(context,SparkDesignTokens.Type.SIGNAL_HEADING)
        else runCatching{Typeface.Builder(context.assets,SparkDesignTokens.Type.UI_FONT)
            .setFontVariationSettings("'wght' ${SparkDesignTokens.Type.HEADING}").build()}.getOrElse{Typeface.create(typeface,Typeface.BOLD)}
        val box=LinearLayout(context).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(10),dp(12),dp(10))
            background=GradientDrawable().apply{
                setColor(palette.surface);cornerRadius=dp(12).toFloat();setStroke(dp(1),palette.line)
            }
        }
        fun label(t:String,sp:Float,color:Int=ink,bold:Boolean=false)=TextView(context).apply{text=t;textSize=sp;setTextColor(color);this.typeface=if(bold)headline else typeface;setLineSpacing(dp(1).toFloat(),1.07f);includeFontPadding=false}
        fun add(t:String,sp:Float,color:Int=ink,bold:Boolean=false,gap:Int=0):TextView=label(t,sp,color,bold).apply{setPadding(0,dp(gap),0,0)}.also{box.addView(it,LinearLayout.LayoutParams(-1,-2))}
        fun km(m:Double)=String.format(java.util.Locale.getDefault(),tr("%.1f км","%.1f km"),m/1000)
        val mins=(card.durationSeconds/60).roundToLong()
        add(card.from+" → "+card.to,16f,ink,true)
        val duration=if(mins>=60)tr("${mins/60} ч ${mins%60} мин","${mins/60} h ${mins%60} min") else tr("$mins мин","$mins min")
        add(km(card.distanceMeters)+" · ≈ "+duration,22f,ink,true,5)
        add(tr("Автомобиль · без текущих пробок\nПо прямой ","Driving · no live traffic\nStraight line ")+km(card.straightMeters),13f,muted,false,5)
        val points=card.points.take(256).mapNotNull{runCatching{RoutePoint(it.lat,it.lon)}.getOrNull()}
        if(points.size>=2)box.addView(RouteGeometryView(context,points,ink,muted).apply{
            contentDescription=tr("Схема реального маршрута. А — начало, Б — конец. Без карты и навигации.","Actual route outline. A is the start, B is the destination. No map or navigation.")
        },LinearLayout.LayoutParams(-1,dp(diagramHeight(context.resources.configuration.screenWidthDp,context.resources.configuration.fontScale))))
        else add(tr("Схема недоступна","Route sketch unavailable"),13f,muted)
        add(tr("А — начало · Б — конец\nСхема, без карты и навигации.","A — start · B — end\nSketch, not a map or navigation."),12f,muted)
        // Fixed provider links: open only on an explicit tap.
        box.addView(android.view.View(context).apply{setBackgroundColor(palette.line)},
            LinearLayout.LayoutParams(-1,dp(1)).apply{topMargin=dp(6)})
        val links=LinearLayout(context).apply{
            val cfg=context.resources.configuration
            orientation=if(cfg.screenWidthDp>=360&&cfg.fontScale<=1.2f)LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity=Gravity.CENTER_VERTICAL
            fun link(t:String,url:String):TextView=label(t,12f,actionInk).apply{
                minHeight=dp(48);gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(4),dp(5),dp(4))
                setOnClickListener{runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}};isFocusable=true
            }
            val attribution=link(AgentRoute.ATTRIBUTION+" · ODbL",AgentRoute.LICENSE)
            val corrections=link(tr("Исправить карту · Fix the Map","Fix the map"),AgentRoute.FIX_MAP)
            if(orientation==LinearLayout.HORIZONTAL){addView(attribution,LinearLayout.LayoutParams(0,-2,1.3f));addView(corrections,LinearLayout.LayoutParams(0,-2,1f))}
            else{addView(attribution,LinearLayout.LayoutParams(-1,-2));addView(corrections,LinearLayout.LayoutParams(-1,-2))}
        }
        box.addView(links,LinearLayout.LayoutParams(-1,-2))
        return box
    }
}
