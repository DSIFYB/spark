package android.graphics

import java.util.concurrent.atomic.AtomicInteger

class Rect
class Bitmap(val width:Int,val height:Int){
    enum class Config{ARGB_8888}
    val allocationByteCount:Int get()=width*height*4
    var recycled=false;private set
    fun recycle(){recycled=true}
}
object BitmapFactory{
    class Options{
        @JvmField var inSampleSize=1
        @JvmField var inScaled=true
        @JvmField var inPreferredConfig:Bitmap.Config?=null
        @JvmField var inJustDecodeBounds=false
        @JvmField var outMimeType:String?=null
        @JvmField var outWidth=0
        @JvmField var outHeight=0
    }
    val decodes=AtomicInteger()
    @JvmStatic fun decodeByteArray(bytes:ByteArray,offset:Int,length:Int,opts:Options):Bitmap?{
        check(length>24&&offset==0)
        fun dim(at:Int)=((bytes[at].toInt() and 255) shl 24) or ((bytes[at+1].toInt() and 255) shl 16) or
            ((bytes[at+2].toInt() and 255) shl 8) or (bytes[at+3].toInt() and 255)
        val w=dim(16);val h=dim(20)
        opts.outWidth=w;opts.outHeight=h;opts.outMimeType="image/png"
        if(opts.inJustDecodeBounds)return null
        decodes.incrementAndGet()
        return Bitmap((w+opts.inSampleSize-1)/opts.inSampleSize,(h+opts.inSampleSize-1)/opts.inSampleSize)
    }
}
