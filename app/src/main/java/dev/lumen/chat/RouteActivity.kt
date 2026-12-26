package dev.lumen.chat

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.*
import java.util.Locale

class RouteActivity:Activity(){
    private fun tr(ru:String,en:String)=SparkLocale.t(this,ru,en)

    private var geo:WeatherCall?=null
    private var route:RouteCall?=null
    private var dead=false
    private val places=arrayOfNulls<RoutePlace>(2)
    private lateinit var fields:Array<TextView>
    private lateinit var status:TextView
    private lateinit var card:LinearLayout
    private lateinit var type:Typeface
    private var ink=0xff181818.toInt();private var bg=0xfffcfcfb.toInt();private var panel=0xffeeeeec.toInt();private var muted=0xff646464.toInt()
    private var dark=false
    private fun dp(n:Int)=(n*resources.displayMetrics.density+0.5f).toInt()
    private fun round(c:Int)=GradientDrawable().apply{setColor(c);cornerRadius=dp(18).toFloat()}
    private fun label(s:String,size:Float=15f,color:Int=ink,bold:Boolean=false)=TextView(this).apply{text=s;textSize=size;setTextColor(color);typeface=if(bold)Typeface.create(type,Typeface.BOLD) else type;setLineSpacing(dp(2).toFloat(),1.08f)}
    private fun button(s:String,primary:Boolean=false,onTap:()->Unit)=label(s,15f,if(primary)bg else ink,true).apply{minHeight=dp(48);gravity=Gravity.CENTER;setPadding(dp(13),dp(10),dp(13),dp(10));background=round(if(primary)ink else panel);setOnClickListener{onTap()};isFocusable=true;layoutParams=LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8)}}
    private fun col()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun dialog()=AlertDialog.Builder(this,if(dark)android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        dark=intent.getBooleanExtra("darkMode",(resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES)
        val palette=SparkVisualStyle.palette(this,dark)
        ink=palette.ink;bg=palette.bg;panel=palette.soft;muted=palette.mutedOnSoft
        window.statusBarColor=bg;window.navigationBarColor=bg;window.decorView.systemUiVisibility=if(dark)0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        type=SparkTypography.ui(this)
        val root=col().apply{setPadding(dp(20),dp(12),dp(20),dp(36))}
        val scroll=ScrollView(this).apply{setBackgroundColor(bg);isFillViewport=true;addView(root)}
        setContentView(scroll)
        root.addView(label(tr("‹   Агент", "‹   Agent"),17f,ink,true).apply{minHeight=dp(48);gravity=Gravity.CENTER_VERTICAL;setOnClickListener{finish()};isFocusable=true})
        root.addView(label(tr("Маршрут", "Route"),31f,ink,true))
        root.addView(label(tr("Автомобильный маршрут между выбранными точками. GPS и ИИ не используются.", "Driving route between selected points. GPS and AI are not used."),14f,muted))
        fields=Array(2){i->button(if(i==0)tr("Откуда · выбрать", "From · choose") else tr("Куда · выбрать", "To · choose")){choose(i)}.also{root.addView(it)}}
        root.addView(button(tr("Рассчитать маршрут", "Calculate route"),true){confirm()})
        status=label("",14f,muted).apply{setPadding(0,dp(9),0,dp(6));accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE};root.addView(status)
        card=col().apply{setPadding(dp(18),dp(18),dp(18),dp(18));background=round(panel)};root.addView(card)
        root.addView(button("© OpenStreetMap contributors · ODbL"){open(AgentRoute.LICENSE)})
        root.addView(button(tr("Исправить карту · Fix the Map", "Fix the map")){open(AgentRoute.FIX_MAP)})
        root.addView(button(tr("FOSSGIS / OSRM · условия", "FOSSGIS / OSRM · terms")){open(AgentRoute.POLICY)})
        root.addView(label(tr("Поиск городов: Open-Meteo / GeoNames. Личное некоммерческое использование. Дороги и время поездки приблизительные, без текущих пробок. Не навигатор.", "City search: Open-Meteo / GeoNames. Personal non-commercial use. Road and travel time estimates do not include current traffic. Not navigation."),12f,muted).apply{setPadding(0,dp(14),0,0)})
        refresh(null)
    }
    private fun open(url:String){runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}.onFailure{status.text=tr("Браузер недоступен.", "Browser unavailable.")}}
    private fun busy()=geo!=null||route!=null
    private fun choose(index:Int){
        if(busy()){status.text=tr("Дождитесь текущего запроса.", "Wait for the current request.");return}
        val input=EditText(this).apply{hint=tr("Город или широта, долгота", "City or latitude, longitude");setSingleLine(true);filters=arrayOf(InputFilter.LengthFilter(100))}
        val d=dialog().setTitle(if(index==0)tr("Откуда", "From") else tr("Куда", "To")).setMessage(tr("Название города будет передано Open-Meteo. Координаты можно ввести вручную (лат., долг.) без запроса поиска.", "City name will be sent to Open-Meteo. Coordinates may be entered manually (latitude, longitude) without a search.")).setView(input).setNegativeButton(tr("Отмена", "Cancel"),null).setPositiveButton(tr("Выбрать", "Choose"),null).create()
        d.setOnShowListener{d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val q=input.text.toString().trim();val p=AgentRoute.coordinates(q)
            if(p!=null){d.dismiss();setPlace(index,RoutePlace(q,p));return@setOnClickListener}
            val city=WeatherIntent.cityParts(q)
            if(city==null){input.error=tr("Введите город (и регион, если нужен) или координаты.", "Enter a city (and region if needed) or coordinates.");return@setOnClickListener}
            d.dismiss();search(index,city)
        }}
        d.show()
    }
    private fun search(index:Int,place:Pair<String,List<String>>){
        val call=WeatherCall();geo=call;status.text=tr("Ищу город…", "Finding city…")
        Thread{
            // Same extractor/ranking as the native chat tool; administrative
            // qualifiers are checked locally, not passed as part of the name.
            val r=runCatching{WeatherCityRanking.rank(place.first,place.second,AgentWeather.parseCities(call.get(AgentWeather.searchUrl(place.first,count=20))))}
            runOnUiThread{
                if(dead||geo!==call)return@runOnUiThread
                geo=null
                r.onSuccess{ranked->
                    ranked.selected?.let{c->setPlace(index,RoutePlace(c.label,RoutePoint(c.latitude,c.longitude)));return@onSuccess}
                    val items=ranked.suggestions
                    if(items.isEmpty()){status.text=when{ranked.qualifierMismatch->tr("Город не найден в указанном регионе или стране.", "City not found in the selected region or country.");ranked.unresolvedSameLabel->tr("Уточните район или соседний город.", "Specify the district or a nearby city.");else->tr("Город не найден.", "City not found.")};return@onSuccess}
                    status.text=tr("Выберите место.", "Choose a place.")
                    dialog().setTitle(tr("Места", "Places")).setItems(items.map{it.label}.toTypedArray()){_,i->val c=items[i];setPlace(index,RoutePlace(c.label,RoutePoint(c.latitude,c.longitude)))}.setNegativeButton(tr("Отмена", "Cancel"),null).show()
                }.onFailure{status.text=tr("Поиск недоступен.", "Search unavailable.")}
            }
        }.start()
    }
    private fun setPlace(i:Int,p:RoutePlace){places[i]=p;status.text="";fields[i].text=(if(i==0)tr("Откуда · ", "From · ") else tr("Куда · ", "To · "))+p.title;refresh(null)}
    private fun confirm(){
        if(busy()){status.text=tr("Дождитесь текущего запроса.", "Wait for the current request.");return}
        val a=places[0];val b=places[1];if(a==null||b==null){status.text=tr("Выберите две точки.", "Choose two points.");return}
        if(a.point==b.point){status.text=tr("Выберите разные точки.", "Choose different points.");return}
        dialog().setTitle(tr("Рассчитать автомобильный маршрут?", "Calculate driving route?"))
            .setMessage(tr("${a.title} → ${b.title}\n\nКоординаты обеих точек отправляются серверу FOSSGIS, который сохраняет запросы в журналах. Личный режим, один запрос. Никаких запросов к ИИ.", "${a.title} → ${b.title}\n\nCoordinates of both points are sent to FOSSGIS, which retains request logs. Personal mode, one request. No AI calls."))
            .setNegativeButton(tr("Отмена", "Cancel"),null).setPositiveButton(tr("Рассчитать", "Calculate")){_,_->load(a,b)}.show()
    }
    private fun load(a:RoutePlace,b:RoutePlace){
        if(busy())return
        refresh(null);val call=RouteCall();route=call;status.text=tr("Рассчитываю…", "Calculating…")
        Thread{
            val r=runCatching{call.load(a.point,b.point)}
            runOnUiThread{
                if(dead||route!==call)return@runOnUiThread
                route=null
                r.onSuccess{status.text=tr("Маршрут найден", "Route found");refresh(it)}.onFailure{status.text=tr("Автомобильный маршрут недоступен. Расстояние по прямой показано отдельно.", "Driving route unavailable. Straight-line distance is shown separately.")}
            }
        }.start()
    }
    private fun refresh(result:RoadRoute?){
        card.removeAllViews()
        val a=places[0];val b=places[1]
        if(a==null||b==null){card.addView(label(tr("Выберите начальную и конечную точки.", "Choose start and destination."),15f,muted));return}
        fun km(m:Double)=String.format(Locale.getDefault(),tr("%.1f км", "%.1f km"),m/1000)
        card.addView(label(tr("По прямой  ", "Straight line  ")+km(AgentRoute.distance(a.point,b.point)),14f,muted))
        if(result==null){card.addView(label(tr("По дорогам — не рассчитано", "By road — not calculated"),17f,ink,true));return}
        card.addView(label(km(result.meters),36f,ink,true))
        val mins=(result.seconds/60).roundToLong()
        card.addView(label(tr("≈ ${mins/60} ч ${mins%60} мин · автомобиль", "≈ ${mins/60} h ${mins%60} min · car"),16f,ink))
        card.addView(label(tr("Схема маршрута", "Route sketch"),14f,ink,true).apply{setPadding(0,dp(18),0,dp(8))})
        card.addView(RouteGeometryView(this,result.points,ink,muted),LinearLayout.LayoutParams(-1,dp(210)))
        card.addView(label(tr("А — начало  ·  Б — конец\nБез подложки карты. Не для навигации.\n", "A — start  ·  B — end\nNo basemap. Not for navigation.\n")+AgentRoute.ATTRIBUTION,12f,muted))
    }
    override fun onDestroy(){dead=true;geo?.cancel();route?.cancel();geo=null;route=null;super.onDestroy()}
}
internal class RouteGeometryView(context:Context,private val points:List<RoutePoint>,private val ink:Int,private val muted:Int):View(context){
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        if(width<40||height<40||points.size<2)return
        val scaleLon=cos(Math.toRadians(points.map{it.lat}.average())).coerceAtLeast(.02)
        val longitudes=ArrayList<Double>();var prev=points.first().lon
        for(p in points){var x=p.lon;while(x-prev>180)x-=360;while(x-prev< -180)x+=360;longitudes.add(x*scaleLon);prev=x}
        val mins=longitudes.minOrNull()!!;val maxs=longitudes.maxOrNull()!!;val minY=points.minOf{it.lat};val maxY=points.maxOf{it.lat}
        val density=resources.displayMetrics.density
        val textSize=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,13f,resources.displayMetrics)
        // Keep endpoint labels within the measured diagram even at large font
        // scale. The route itself is still transformed uniformly.
        val pad=max(24f*density,textSize*1.35f+9f*density).coerceAtMost(min(width,height)*.42f)
        val sx=((width-2*pad).coerceAtLeast(1f)/(maxs-mins).coerceAtLeast(.000001));val sy=((height-2*pad).coerceAtLeast(1f)/(maxY-minY).coerceAtLeast(.000001))
        val scale=min(sx,sy)
        fun x(i:Int)=(width/2+(longitudes[i]-(mins+maxs)/2)*scale).toFloat()
        fun y(i:Int)=(height/2- (points[i].lat-(minY+maxY)/2)*scale).toFloat()
        val path=Path();path.moveTo(x(0),y(0));for(i in 1 until points.size)path.lineTo(x(i),y(i))
        paint.style=Paint.Style.STROKE;paint.strokeWidth=3f*resources.displayMetrics.density;paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND;paint.color=ink;canvas.drawPath(path,paint)
        paint.style=Paint.Style.FILL
        for((i,letter) in listOf(0 to SparkLocale.t(context,"А", "A"),points.lastIndex to SparkLocale.t(context,"Б", "B"))){paint.color=muted;canvas.drawCircle(x(i),y(i),5f*density,paint);paint.color=ink;paint.textSize=textSize;paint.textAlign=Paint.Align.CENTER
            val half=paint.measureText(letter)/2f
            val tx=x(i).coerceIn(half.coerceAtMost(width/2f),(width-half).coerceAtLeast(width/2f))
            val baseline=(y(i)-9f*density).coerceIn((-paint.ascent()).coerceAtMost(height.toFloat()),(height-paint.descent()).coerceAtLeast((-paint.ascent()).coerceAtMost(height.toFloat())))
            canvas.drawText(letter,tx,baseline,paint)
        }
    }
}
