package android.util

/** Host-only no-op logger, not an Android/PDF document simulator. */
object Log {
    @JvmStatic fun v(tag:String,msg:String)=0
    @JvmStatic fun v(tag:String,msg:String,t:Throwable)=0
    @JvmStatic fun d(tag:String,msg:String)=0
    @JvmStatic fun d(tag:String,msg:String,t:Throwable)=0
    @JvmStatic fun i(tag:String,msg:String)=0
    @JvmStatic fun i(tag:String,msg:String,t:Throwable)=0
    @JvmStatic fun w(tag:String,msg:String)=0
    @JvmStatic fun w(tag:String,msg:String,t:Throwable)=0
    @JvmStatic fun w(tag:String,t:Throwable)=0
    @JvmStatic fun e(tag:String,msg:String)=0
    @JvmStatic fun e(tag:String,msg:String,t:Throwable)=0
    @JvmStatic fun isLoggable(tag:String,level:Int)=false
}
