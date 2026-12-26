package android.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.View
open class ImageView(context:Context):View(){
    var displayed:Bitmap?=null;private set
    fun setImageBitmap(bitmap:Bitmap?){displayed=bitmap}
    fun setImageDrawable(drawable:Drawable?){check(drawable==null);displayed=null}
}
