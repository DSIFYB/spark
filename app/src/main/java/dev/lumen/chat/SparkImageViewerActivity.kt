package dev.lumen.chat

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Private full-screen viewer for durable, verified generated PNGs. */
class SparkImageViewerActivity:Activity() {
    private val io=Executors.newSingleThreadExecutor()
    private lateinit var image:ZoomableImage
    private lateinit var status:TextView
    private lateinit var save:TextView
    private lateinit var share:TextView
    private lateinit var zoom:TextView
    private var target:SparkImageTarget?=null
    private var verified:GeneratedChatImage?=null
    private var pickerPending=false
    private var saving=false
    private var sharing=false
    private var motion=false

    private fun tr(ru:String,en:String)=if(SparkLocale.isEnglish(this))en else ru
    private fun dp(value:Int)=(value*resources.displayMetrics.density).roundToInt()
    private fun line()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun action(text:String,onClick:()->Unit)=TextView(this).apply {
        this.text=text;setTextColor(Color.WHITE);textSize=14f
        typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        setPadding(dp(6),dp(8),dp(6),dp(8));gravity=Gravity.CENTER
        minHeight=dp(48);minWidth=dp(48);isFocusable=true
        background=RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),null,
            android.graphics.drawable.ColorDrawable(Color.WHITE))
        setOnClickListener{onClick()}
    }
    private fun controls(){
        save.isEnabled=verified!=null&&!pickerPending&&!saving
        share.isEnabled=verified!=null&&!sharing
        zoom.isEnabled=verified!=null
        for(button in listOf(save,share,zoom))button.alpha=if(button.isEnabled)1f else .45f
    }

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        target=SparkImageTarget.parse(intent.getStringArrayExtra(TARGET))
        val exact=target?:run{finish();return}
        motion=intent.getBooleanExtra(MOTION,false)&&ValueAnimator.areAnimatorsEnabled()
        pickerPending=savedInstanceState?.getBoolean("picker")==true
        window.statusBarColor=Color.BLACK
        window.navigationBarColor=Color.BLACK
        val body=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val head=line().apply{setPaddingRelative(dp(4),0,dp(9),0)}
        head.addView(action(tr("Закрыть","Close"),::finish),LinearLayout.LayoutParams(-2,-2))
        status=TextView(this).apply {
            text=tr("Открываю изображение…","Opening image…")
            textSize=13f;setTextColor(0xFFBEC1C8.toInt())
            gravity=Gravity.END or Gravity.CENTER_VERTICAL
            accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        head.addView(status,LinearLayout.LayoutParams(0,-2,1f))
        body.addView(head,LinearLayout.LayoutParams(-1,-2))
        image=ZoomableImage(this){scale->
            val magnified=scale>1.01f
            zoom.text=if(magnified)tr("Сбросить зум","Reset zoom")else tr("Увеличить","Zoom in")
        }.apply {
            contentDescription=tr("Созданное изображение. Щипок или двойное касание меняет масштаб.",
                "Generated image. Pinch or double tap to zoom.")
        }
        body.addView(image,LinearLayout.LayoutParams(-1,0,1f))
        val actions=line().apply{setPaddingRelative(dp(4),0,dp(4),0)}
        zoom=action(tr("Увеличить","Zoom in")){image.toggleZoom()}
        save=action(tr("Сохранить PNG","Save PNG"),::pickDestination)
        share=action(tr("Поделиться","Share"),::share)
        for(button in listOf(zoom,save,share))actions.addView(button,LinearLayout.LayoutParams(0,-2,1f))
        body.addView(actions,LinearLayout.LayoutParams(-1,-2))
        controls();setContentView(body)
        val app=applicationContext
        io.execute {
            val result=runCatching{
                val receipt=checkNotNull(SparkGeneratedImageActions.storedReceipt(app,exact))
                receipt to decodeSparkGeneratedImage(app,receipt)
            }.getOrNull()
            runOnUiThread {
                if(isDestroyed||isFinishing){result?.second?.recycle();return@runOnUiThread}
                if(result==null)status.text=tr("Изображение недоступно","Image unavailable")
                else{
                    verified=result.first
                    status.text="${result.first.width} × ${result.first.height} · PNG"
                    image.showImage(result.second)
                }
                controls()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus:Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if(!hasFocus)return
        if(Build.VERSION.SDK_INT>=30)window.insetsController?.apply{
            systemBarsBehavior=WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }else @Suppress("DEPRECATION") run{
            window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }
    @Suppress("DEPRECATION")
    private fun pickDestination() {
        if(verified==null||saving||pickerPending)return
        pickerPending=true;controls()
        try{startActivityForResult(SparkGeneratedImageActions.saveIntent(),SAVE)}
        catch(_:Exception){pickerPending=false;controls();toast(tr("Не удалось открыть сохранение","Could not open save picker"))}
    }
    @Deprecated("Compatibility with Framework document picker")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=SAVE||!pickerPending)return
        pickerPending=false
        val exact=target
        val destination=data?.data
        if(resultCode!=RESULT_OK||exact==null||destination?.scheme!="content"){
            saving=false;controls();return
        }
        saving=true;controls()
        val app=applicationContext
        io.execute{
            val ok=runCatching{SparkGeneratedImageActions.save(app,exact,destination)}.isSuccess
            runOnUiThread {
                if(isDestroyed||isFinishing)return@runOnUiThread
                saving=false;controls()
                toast(if(ok)tr("Изображение сохранено","Image saved")else tr("Не удалось сохранить изображение","Could not save image"))
            }
        }
    }
    private fun share() {
        val exact=target?:return
        val shown=verified?:return
        if(sharing)return
        sharing=true;controls()
        val app=applicationContext
        io.execute {
            // The recipient-open path rechecks the exact stored original again.
            val same=runCatching{SparkGeneratedImageActions.storedReceipt(app,exact)==shown}.getOrDefault(false)
            runOnUiThread {
                if(isDestroyed||isFinishing)return@runOnUiThread
                sharing=false;controls()
                if(!hasWindowFocus())return@runOnUiThread
                if(same){
                    try{
                        val send=SparkGeneratedImageActions.shareIntent(this,exact,shown)
                        startActivity(Intent.createChooser(send,tr("Поделиться изображением","Share image")))
                    }catch(_:Exception){toast(tr("Не удалось открыть отправку","Could not open sharing"))}
                }else toast(tr("Изображение недоступно","Image unavailable"))
            }
        }
    }
    private fun toast(text:String)=Toast.makeText(this,text,Toast.LENGTH_SHORT).show()
    override fun onSaveInstanceState(outState:Bundle) {
        outState.putBoolean("picker",pickerPending)
        super.onSaveInstanceState(outState)
    }
    @Suppress("DEPRECATION")
    override fun finish(){
        super.finish()
        if(motion)overridePendingTransition(android.R.anim.fade_in,android.R.anim.fade_out)
        else overridePendingTransition(0,0)
    }
    override fun onDestroy(){
        // Let an already confirmed SAF write finish across rotation.
        io.shutdown()
        if(::image.isInitialized)image.clearImage()
        super.onDestroy()
    }

    companion object {
        private const val TARGET="spark.generated.target"
        private const val MOTION="spark.generated.motion"
        private const val SAVE=710
        @Suppress("DEPRECATION")
        internal fun launch(activity:Activity,target:SparkImageTarget,motion:Boolean) {
            activity.startActivity(Intent(activity,SparkImageViewerActivity::class.java).apply {
                putExtra(TARGET,target.values());putExtra(MOTION,motion)
            })
            if(motion)activity.overridePendingTransition(android.R.anim.fade_in,android.R.anim.fade_out)
            else activity.overridePendingTransition(0,0)
        }
    }
}

/** Gesture point is relative to the center of the image area. Pinch owns the
 * entire multi-pointer gesture; scroll never runs for its pointer-up tail. */
private class ZoomableImage(context:Context,private val changed:(Float)->Unit):View(context) {
    private var bitmap:Bitmap?=null
    private var viewport=SparkImageViewport()
    private val paint=Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val destination=RectF()
    private var multiTouch=false
    private var previousX=0f
    private var previousY=0f
    private var screen=SparkImagePresentation.Size(1,1)
    private var fitted=SparkImagePresentation.Size(1,1)
    private val pinch=ScaleGestureDetector(context,object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
        override fun onScaleBegin(detector:ScaleGestureDetector):Boolean {
            previousX=detector.focusX;previousY=detector.focusY
            return bitmap!=null
        }
        override fun onScale(detector:ScaleGestureDetector):Boolean {
            val x=detector.focusX;val y=detector.focusY
            update(viewport.pinch(detector.scaleFactor,previousX-width/2f,previousY-height/2f,
                x-previousX,y-previousY,fitted,screen))
            previousX=x;previousY=y
            return true
        }
    }).apply{isQuickScaleEnabled=false;isStylusScaleEnabled=false}
    private val tapAndPan=GestureDetector(context,object:GestureDetector.SimpleOnGestureListener(){
        override fun onDown(event:MotionEvent)=true
        override fun onDoubleTap(event:MotionEvent):Boolean {
            if(!multiTouch)toggleZoom(event.x-width/2f,event.y-height/2f)
            return true
        }
        override fun onScroll(first:MotionEvent?,now:MotionEvent,distanceX:Float,distanceY:Float):Boolean{
            if(!multiTouch&&!pinch.isInProgress&&now.pointerCount==1)
                update(viewport.pan(-distanceX,-distanceY,fitted,screen))
            return true
        }
    })
    fun showImage(value:Bitmap){bitmap=value;fit();invalidate()}
    fun clearImage(){bitmap=null;invalidate()}
    fun toggleZoom(x:Float=0f,y:Float=0f) {
        if(bitmap==null)return
        update(if(viewport.scale>1.01f)SparkImageViewport()else viewport.pinch(2.5f,x,y,0f,0f,fitted,screen))
    }
    private fun update(value:SparkImageViewport) {
        if(value==viewport)return
        val toggled=(value.scale>1.01f)!=(viewport.scale>1.01f)
        viewport=value;invalidate()
        if(toggled)changed(value.scale)
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){super.onSizeChanged(w,h,oldw,oldh);fit()}
    private fun fit(){
        screen=SparkImagePresentation.Size(width.coerceAtLeast(1),height.coerceAtLeast(1))
        bitmap?.let{fitted=SparkImagePresentation.fit(it.width,it.height,screen.width,screen.height)}
        update(viewport.contained(fitted,screen))
    }
    override fun onDraw(canvas:Canvas){
        val value=bitmap?:return
        val halfW=fitted.width*viewport.scale/2f;val halfH=fitted.height*viewport.scale/2f
        val x=width/2f+viewport.x;val y=height/2f+viewport.y
        destination.set(x-halfW,y-halfH,x+halfW,y+halfH)
        canvas.drawBitmap(value,null,destination,paint)
    }
    override fun onTouchEvent(event:MotionEvent):Boolean {
        if(bitmap==null)return false
        if(event.actionMasked==MotionEvent.ACTION_DOWN)multiTouch=false
        if(event.pointerCount>1)multiTouch=true
        pinch.onTouchEvent(event)
        tapAndPan.onTouchEvent(event)
        return true
    }
}
