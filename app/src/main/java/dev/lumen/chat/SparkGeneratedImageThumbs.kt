package dev.lumen.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.ViewTreeObserver
import android.widget.ImageView
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Bounded and independent of the chat persistence executor. All bookkeeping is
 * UI-only; every uncached SHA check and bitmap decode runs on one worker. */
internal class SparkGeneratedImageThumbs(context:Context) {
    private val app=context.applicationContext
    private val ui=Handler(Looper.getMainLooper())
    private val worker=ThreadPoolExecutor(1,1,20L,TimeUnit.SECONDS,ArrayBlockingQueue(8)).apply {
        allowCoreThreadTimeOut(true)
    }
    private data class Key(val receipt:GeneratedChatImage,val sample:Int)
    private val pending=HashMap<Key,MutableList<(Bitmap?)->Unit>>()
    private val cache=object:LruCache<Key,Bitmap>(6*1024*1024) {
        override fun sizeOf(key:Key,value:Bitmap)=value.allocationByteCount
    }

    /** null means saturated, not unreadable; visible views can retry after pre-draw. */
    fun request(receipt:GeneratedChatImage,target:Int,done:(Bitmap?)->Unit): (()->Unit)? {
        val key=Key(receipt,SparkImagePresentation.thumbnailSample(receipt.width,receipt.height,target))
        cache.get(key)?.let{done(it);return {}}
        val waiting=pending[key]
        if(waiting!=null) {
            waiting.add(done)
            return {waiting.remove(done)}
        }
        val listeners=mutableListOf(done)
        pending[key]=listeners
        try {
            worker.execute {
                val bmp=runCatching{decodeSparkGeneratedImage(app,receipt,key.sample)}.getOrNull()
                ui.post {
                    val callbacks=pending.remove(key)
                    if(callbacks!=null) {
                        if(bmp!=null)cache.put(key,bmp)
                        callbacks.toList().forEach{it(bmp)}
                    }
                }
            }
        }catch(_:RejectedExecutionException) {
            pending.remove(key)
            return null
        }
        return {listeners.remove(done)}
    }

    fun close() {
        pending.clear();cache.evictAll();worker.shutdownNow();ui.removeCallbacksAndMessages(null)
    }
}

internal fun decodeSparkGeneratedImage(app:Context,receipt:GeneratedChatImage,sample:Int=1):Bitmap {
    val bytes=GeneratedImageStore(app).load(receipt)
    val opts=BitmapFactory.Options().apply{
        inSampleSize=sample
        inScaled=false
        inPreferredConfig=Bitmap.Config.ARGB_8888
    }
    val bitmap=checkNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts))
    if(sample==1&&(bitmap.width!=receipt.width||bitmap.height!=receipt.height)) {
        bitmap.recycle()
        error("Image dimensions changed")
    }
    return bitmap
}

/** Ask for a thumbnail only once the card intersects the viewport. Detach
 * unsubscribes; a previously drawn chat never receives a later completion. */
internal class SparkGeneratedImageThumb(
    context:Context,private val receipt:GeneratedChatImage,private val target:Int,
    private val loader:SparkGeneratedImageThumbs,private val onFailure:()->Unit
):ImageView(context) {
    private var cancel:(()->Unit)?=null
    private var terminal=false
    private val bounds=Rect()
    private val afterCapacity=Runnable { if(isAttachedToWindow&&!terminal&&cancel==null)invalidate() }
    private val ready=ViewTreeObserver.OnPreDrawListener {
        if(!terminal&&cancel==null&&isAttachedToWindow&&isShown&&getGlobalVisibleRect(bounds)) {
            val stop=loader.request(receipt,target){bmp->
                if(isAttachedToWindow) {
                    terminal=true
                    if(bmp!=null)setImageBitmap(bmp) else onFailure()
                    unsubscribe()
                }
            }
            if(!terminal){
                cancel=stop
                if(stop==null){removeCallbacks(afterCapacity);postDelayed(afterCapacity,125L)}
            }
        }
        true
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if(!terminal)viewTreeObserver.addOnPreDrawListener(ready)
    }
    private fun unsubscribe(){
        if(viewTreeObserver.isAlive)viewTreeObserver.removeOnPreDrawListener(ready)
        removeCallbacks(afterCapacity)
        cancel?.invoke();cancel=null
    }
    override fun onDetachedFromWindow() {
        unsubscribe()
        super.onDetachedFromWindow()
    }
}
