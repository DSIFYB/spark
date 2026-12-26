@file:Suppress("UNUSED_PARAMETER")
package android.util
object Log {
    @JvmStatic fun d(a:String,b:String)=0
    @JvmStatic fun d(a:String,b:String,t:Throwable)=0
    @JvmStatic fun i(a:String,b:String)=0
    @JvmStatic fun i(a:String,b:String,t:Throwable)=0
    @JvmStatic fun v(a:String,b:String)=0
    @JvmStatic fun v(a:String,b:String,t:Throwable)=0
    @JvmStatic fun w(a:String,b:String)=0
    @JvmStatic fun w(a:String,b:String,t:Throwable)=0
    @JvmStatic fun w(a:String,t:Throwable)=0
    @JvmStatic fun e(a:String,b:String)=0
    @JvmStatic fun e(a:String,b:String,t:Throwable)=0
    @JvmStatic fun isLoggable(tag:String,level:Int)=false
}
