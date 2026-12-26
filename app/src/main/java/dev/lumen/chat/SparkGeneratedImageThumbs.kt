package dev.lumen.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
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

/** Retain a drawable only while its card intersects the viewport. The cache
 * remains the bounded reuse owner; a long ScrollView must not retain every
 * formerly visible bitmap after a cache eviction. No global bitmap.recycle():
 * another visible view may be sharing the same cached image. */
internal class SparkGeneratedImageThumb(
    context:Context,private val receipt:GeneratedChatImage,private val target:Int,
    private val loader:SparkGeneratedImageThumbs,private val onFailure:()->Unit
):ImageView(context) {
    private var cancel:(()->Unit)?=null
    private var loaded=false
    private var failed=false
    private val bounds=Rect()
    private fun visible()=isAttachedToWindow&&isShown&&windowVisibility==View.VISIBLE&&getGlobalVisibleRect(bounds)
    private val afterCapacity=Runnable { if(visible()&&!failed&&!loaded&&cancel==null)invalidate() }
    private val ready=ViewTreeObserver.OnPreDrawListener {
        if(!visible())release()
        else if(!failed&&!loaded&&cancel==null) {
            val stop=loader.request(receipt,target){bmp->
                // Recheck, since a queued decode can finish after a scroll.
                cancel=null
                if(visible()){
                    if(bmp!=null){loaded=true;setImageBitmap(bmp)}
                    else{failed=true;onFailure()}
                }
            }
            // A cache hit calls back synchronously and already set loaded.
            if(!failed&&!loaded){
                cancel=stop
                if(stop==null){removeCallbacks(afterCapacity);postDelayed(afterCapacity,125L)}
            }
        }
        true
    }
    private fun release(){
        removeCallbacks(afterCapacity)
        cancel?.invoke();cancel=null
        if(loaded){loaded=false;setImageDrawable(null)}
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if(!failed)viewTreeObserver.addOnPreDrawListener(ready)
    }
    override fun onWindowVisibilityChanged(visibility:Int){
        super.onWindowVisibilityChanged(visibility)
        if(isAttachedToWindow&&visibility!=View.VISIBLE)release()
    }
    override fun onDetachedFromWindow() {
        if(viewTreeObserver.isAlive)viewTreeObserver.removeOnPreDrawListener(ready)
        release()
        super.onDetachedFromWindow()
    }
}
