package android.util

/** Host-only logging substitute; PDFBox's real parser/stream code is unmodified. */
object Log {
    @JvmStatic fun d(tag:String,s:String)=0
    @JvmStatic fun d(tag:String,s:String,t:Throwable)=0
    @JvmStatic fun i(tag:String,s:String)=0
    @JvmStatic fun i(tag:String,s:String,t:Throwable)=0
    @JvmStatic fun w(tag:String,s:String)=0
    @JvmStatic fun w(tag:String,s:String,t:Throwable)=0
    @JvmStatic fun w(tag:String,t:Throwable)=0
    @JvmStatic fun e(tag:String,s:String)=0
    @JvmStatic fun e(tag:String,s:String,t:Throwable)=0
    @JvmStatic fun v(tag:String,s:String)=0
    @JvmStatic fun v(tag:String,s:String,t:Throwable)=0
    @JvmStatic fun isLoggable(tag:String,level:Int)=false
}
