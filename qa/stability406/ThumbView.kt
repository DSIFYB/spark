package android.view

import android.graphics.Rect
open class ViewTreeObserver{
    fun interface OnPreDrawListener{fun onPreDraw():Boolean}
    val isAlive=true
    private val listeners=mutableListOf<OnPreDrawListener>()
    fun addOnPreDrawListener(listener:OnPreDrawListener){listeners.add(listener)}
    fun removeOnPreDrawListener(listener:OnPreDrawListener){listeners.remove(listener)}
    fun frame(){listeners.toList().forEach{check(it.onPreDraw())}}
}
open class View{
    companion object{const val VISIBLE=0;const val INVISIBLE=4}
    var isAttachedToWindow=false;private set
    val isShown:Boolean get()=windowVisibility==VISIBLE
    var windowVisibility=VISIBLE;private set
    val viewTreeObserver=ViewTreeObserver()
    var viewport=false
    fun getGlobalVisibleRect(rect:Rect)=viewport
    fun removeCallbacks(task:Runnable):Boolean=true
    fun postDelayed(task:Runnable,delay:Long):Boolean=true
    fun invalidate(){}
    protected open fun onAttachedToWindow(){}
    protected open fun onDetachedFromWindow(){}
    protected open fun onWindowVisibilityChanged(visibility:Int){}
    fun attach(){isAttachedToWindow=true;onAttachedToWindow()}
    fun detach(){onDetachedFromWindow();isAttachedToWindow=false}
    fun window(visibility:Int){windowVisibility=visibility;onWindowVisibilityChanged(visibility)}
    fun frame(){viewTreeObserver.frame()}
}
