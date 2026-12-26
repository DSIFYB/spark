package android.graphics

import java.io.InputStream
import javax.imageio.ImageIO

/** Host PNG decoder adapter, only to check exact caller bounds, failure and cache.
 * It does not measure Android BitmapFactory or Canvas. */
class Bitmap(val width:Int,val height:Int,private val alpha:Boolean){
    enum class Config{ARGB_8888}
    val allocationByteCount:Int get()=width*height*4
    fun hasAlpha()=alpha
    fun recycle()=Unit
}
class BitmapFactory{
    class Options{
        @JvmField var inJustDecodeBounds=false
        @JvmField var inScaled=true
        @JvmField var inPreferredConfig:Bitmap.Config?=null
        @JvmField var outWidth=0
        @JvmField var outHeight=0
        @JvmField var outMimeType:String?=null
    }
    companion object{
        @JvmStatic fun decodeStream(input:InputStream,rect:Rect?,options:Options):Bitmap?{
            check(!options.inScaled&&rect==null)
            val image=ImageIO.read(input)?:return null
            options.outWidth=image.width;options.outHeight=image.height;options.outMimeType="image/png"
            if(options.inJustDecodeBounds)return null
            check(options.inPreferredConfig==Bitmap.Config.ARGB_8888)
            return Bitmap(image.width,image.height,image.colorModel.hasAlpha())
        }
    }
}
