package dev.lumen.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Local, independent appearance preference. Existing installs and unknown values
 * keep the original character. Only an explicit choice writes this setting. */
internal enum class SparkMascotVariant(val id:String){
    CLASSIC("classic"),ANIME_C("anime_c");
    companion object{
        fun stored(id:String?)=entries.firstOrNull{it.id==id}?:CLASSIC
    }
}
internal object SparkMascotPreferences{
    private const val PREFS="spark_visual"
    private const val KEY="agent_mascot"
    private fun prefs(context:Context)=context.applicationContext.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
    fun current(context:Context):SparkMascotVariant=runCatching{
        SparkMascotVariant.stored(prefs(context).getString(KEY,null))
    }.getOrDefault(SparkMascotVariant.CLASSIC)
    fun save(context:Context,variant:SparkMascotVariant):Boolean=runCatching{
        prefs(context).edit().putString(KEY,variant.id).commit()
    }.getOrDefault(false)
}

/** One exact bundled transparent artwork. No model call, URL, external file,
 * density rescaling, tint or bitmap copy. Share at most one 6 MiB decoded PNG
 * across all visible views; a missing/invalid asset falls back to Classic. */
internal object SparkAlternateMascotArtwork{
    const val ASSET="spark_mascot_alt_c.png"
    const val WIDTH=1024
    const val HEIGHT=1536
    private var attempted=false
    private var bitmap:Bitmap?=null
    @Synchronized fun load(context:Context):Bitmap?{
        if(attempted)return bitmap
        attempted=true
        bitmap=runCatching{
            val assets=context.applicationContext.assets
            val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true;inScaled=false}
            assets.open(ASSET).use{BitmapFactory.decodeStream(it,null,bounds)}
            check(bounds.outWidth==WIDTH&&bounds.outHeight==HEIGHT&&bounds.outMimeType=="image/png")
            val settings=BitmapFactory.Options().apply{inScaled=false;inPreferredConfig=Bitmap.Config.ARGB_8888}
            val image=assets.open(ASSET).use{BitmapFactory.decodeStream(it,null,settings)}
            if(image==null||image.width!=WIDTH||image.height!=HEIGHT||!image.hasAlpha()||
                image.allocationByteCount>WIDTH*HEIGHT*4){
                image?.recycle();null
            }else image
        }.getOrNull()
        return bitmap
    }
}

/** Pure native bitmap geometry. Full source rect encloses meaningful alpha from
 * head to boots; compact square source rect intentionally includes face/hair and
 * shoulders instead of miniaturising the entire character. Aspect stays exact
 * across all poses, including the playful drag; no faux eyelid or sprite frames. */
internal object SparkAlternateMascotLayout{
    data class Source(val left:Int,val top:Int,val right:Int,val bottom:Int){
        val width get()=right-left
        val height get()=bottom-top
    }
    val FULL=Source(307,18,746,1513)
    val PORTRAIT=Source(358,18,655,315)
    data class HeroSize(val widthDp:Int,val heightDp:Int)
    fun heroSize(widthDp:Int,fontScale:Float)=if(widthDp<340||fontScale>1.3f)HeroSize(100,172)else HeroSize(112,208)
    fun source(fullBody:Boolean)=if(fullBody)FULL else PORTRAIT
    const val MAX_SCALE=1.04f
    const val MAX_TILT=3f
    data class Frame(val width:Float,val height:Float)
    data class Transform(val scale:Float=1f,val tilt:Float=0f,val shift:Float=0f,val lift:Float=0f)
    fun bounds(width:Float,height:Float,density:Float)=MascotMotion.MotionBounds(
        min(5f*density,width*.075f).coerceAtLeast(0f),min(5.5f*density,height*.075f).coerceAtLeast(0f))
    fun fit(source:Source,width:Float,height:Float,bounds:MascotMotion.MotionBounds,still:Boolean):Frame{
        val slant=sin(MAX_TILT*PI/180).toFloat()
        val w=source.width.toFloat();val h=source.height.toFloat()
        // Conservative bound at any permitted rotation, plus 1px on each side.
        val reserveW=if(still)w else MAX_SCALE*(w+h*slant)
        val reserveH=if(still)h else MAX_SCALE*(h+w*slant)
        val fit=min((width-2f-(if(still)0f else 2f*bounds.horizontal))/reserveW,
            (height-2f-(if(still)0f else 2f*bounds.vertical))/reserveH).coerceAtLeast(0f)
        return Frame(w*fit,h*fit)
    }
    fun transform(pose:MascotMotion.Pose,touch:MascotMotion.DragOffset?,density:Float,
                  bounds:MascotMotion.MotionBounds,still:Boolean):Transform{
        if(still)return Transform()
        return Transform(
            scale=(1f+(pose.scale-1f)*.48f).coerceIn(.98f,MAX_SCALE),
            tilt=(pose.tiltDegrees*.33f).coerceIn(-MAX_TILT,MAX_TILT),
            shift=(touch?.let{it.x*bounds.horizontal}?:pose.shiftDp*density*.56f).coerceIn(-bounds.horizontal,bounds.horizontal),
            lift=(touch?.let{-it.y*bounds.vertical}?:pose.liftDp*density*.44f).coerceIn(-bounds.vertical,bounds.vertical))
    }
}
