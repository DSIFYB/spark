package dev.lumen.chat

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicReference

/** One manually armed, bounded fatal Java receipt in private no-backup
 * storage. No Throwable message/toString, names of threads/files, request
 * payload, URL, credentials, IDs or arbitrary metadata. */
internal object CrashReceiptPolicy {
    const val MAX_BYTES=4096
    private const val SCHEMA="spark-crash-receipt-v1"
    private const val MAX_FRAMES=18
    private fun symbol(c:Char)=c in 'A'..'Z'||c in 'a'..'z'||c in '0'..'9'||c=='_'||c=='$'
    private fun allowedClass(s:String):Boolean=s.length in 3..152&&s.all{symbol(it)||it=='.'}&&
        listOf("dev.lumen.chat.","android.","com.android.","java.","javax.","kotlin.","kotlinx.","dalvik.").any(s::startsWith)
    private fun allowedMethod(s:String)=s=="<init>"||s=="<clinit>"||s.length in 1..96&&s.all(::symbol)
    private fun allowedVersion(s:String)=s.length in 1..48&&s.all{symbol(it)||it=='.'||it=='-'}
    private fun exceptionName(t:Throwable)=t.javaClass.name.takeIf(::allowedClass)?:"OTHER"

    fun encode(version:String,code:Long,main:Boolean,failure:Throwable):String{
        val frames=JSONArray()
        val out=JSONObject().put("schema",SCHEMA).put("version",version.takeIf(::allowedVersion)?:"unknown")
            .put("version_code",code.coerceAtLeast(0)).put("main_thread",main)
            .put("exception",exceptionName(failure)).put("frames",frames)
        failure.cause?.takeUnless{it===failure}?.let{out.put("cause",exceptionName(it))}
        // The JVM exposes a copied trace array. Inspect at most 64 entries,
        // never the raw formatted trace, and store at most 18 safe symbols.
        for(frame in failure.stackTrace.take(64)){
            if(frames.length()>=MAX_FRAMES)break
            if(!allowedClass(frame.className)||!allowedMethod(frame.methodName))continue
            val row=JSONObject().put("class",frame.className).put("method",frame.methodName)
                .put("line",frame.lineNumber.takeIf{it in 0..1_000_000}?:-1)
            frames.put(row)
            if(out.toString().length>MAX_BYTES){frames.remove(frames.length()-1);break}
        }
        return out.toString().also{check(it.toByteArray(Charsets.UTF_8).size<=MAX_BYTES)}
    }
    data class Version(val name:String,val code:Long)
    fun version(raw:String):Version?=runCatching{
        val valid=validated(raw)?:return null
        val obj=JSONObject(valid)
        Version(obj.getString("version"),obj.getLong("version_code"))
    }.getOrNull()

    /** Re-validate private bytes before manual export. Unknown fields or
     * malformed receipts are rejected rather than echoed verbatim. */
    fun validated(raw:String):String?=runCatching{
        if(raw.toByteArray(Charsets.UTF_8).size>MAX_BYTES)return null
        val obj=JSONObject(raw)
        val fields=setOf("schema","version","version_code","main_thread","exception","frames")
        require(obj.keys().asSequence().toSet() in setOf(fields,fields+"cause"))
        require(obj.opt("schema")==SCHEMA&&allowedVersion(obj.get("version") as String))
        val versionCode=obj.get("version_code")
        require((versionCode is Int&&versionCode>=0)||(versionCode is Long&&versionCode>=0))
        require(obj.opt("main_thread") is Boolean)
        fun cause(key:String){val s=obj.get(key) as String;require(s=="OTHER"||allowedClass(s))}
        cause("exception");if(obj.has("cause"))cause("cause")
        val frames=obj.getJSONArray("frames");require(frames.length()<=MAX_FRAMES)
        for(i in 0 until frames.length()){
            val f=frames.getJSONObject(i)
            require(f.keys().asSequence().toSet()==setOf("class","method","line"))
            require(allowedClass(f.get("class") as String)&&allowedMethod(f.get("method") as String))
            val line=f.get("line");require(line is Int&&line in -1..1_000_000)
        }
        // Canonical output ensures trailing text / hidden fields never escape.
        obj.toString()
    }.getOrNull()
}

/** Capture cannot keep an exception from reaching Android's original fatal
 * handler. Even receipt allocation or disk failure still delegates. */
internal class CrashReceiptHandler(private val prior:Thread.UncaughtExceptionHandler,
                                   private val capture:(Thread,Throwable)->Unit):Thread.UncaughtExceptionHandler{
    override fun uncaughtException(thread:Thread,failure:Throwable){
        try{capture(thread,failure)}catch(_:Throwable){/* diagnostics is strictly best effort */}
        finally{prior.uncaughtException(thread,failure)}
    }
}

internal class CrashReceiptRecorder {
    private data class Session(val target:File,val version:String,val code:Long,val main:Thread)
    private val armed=AtomicReference<Session?>()
    val isArmed:Boolean get()=armed.get()!=null
    fun arm(target:File,version:String,code:Long,main:Thread):Boolean=
        armed.compareAndSet(null,Session(target,version,code,main))
    fun disarm(){armed.set(null)}
    fun record(thread:Thread,failure:Throwable){
        val s=armed.getAndSet(null)?:return
        val json=CrashReceiptPolicy.encode(s.version,s.code,thread===s.main,failure)
        val temp=File(s.target.parentFile,s.target.name+".new")
        try{
            FileOutputStream(temp).use{it.write(json.toByteArray(Charsets.UTF_8));it.fd.sync()}
            // Same app-private directory: rename publishes a whole receipt.
            // If publication fails, the previous receipt stays usable.
            check(temp.renameTo(s.target))
        }finally{if(temp.exists())temp.delete()}
    }
    companion object{
        fun read(file:File):String?=runCatching{
            if(!file.isFile||file.length() !in 1..CrashReceiptPolicy.MAX_BYTES.toLong())return null
            val bytes=ByteArray(CrashReceiptPolicy.MAX_BYTES+1)
            var size=0
            file.inputStream().use{input->
                while(size<bytes.size){val n=input.read(bytes,size,bytes.size-size);if(n<0)break;if(n==0)break;size+=n}
            }
            if(size !in 1..CrashReceiptPolicy.MAX_BYTES)return null
            CrashReceiptPolicy.validated(String(bytes,0,size,Charsets.UTF_8))
        }.getOrNull()
    }
}

/** Main Activity explicitly arms this; no startup opt-in or crash replay. */
internal object SparkCrashReceipt {
    private val recorder=CrashReceiptRecorder()
    private var installed:CrashReceiptHandler?=null
    val isArmed:Boolean get()=recorder.isArmed
    private fun target(context:Context)=File(context.noBackupFilesDir,"spark-crash-receipt.json")
    fun currentVersion(context:Context):CrashReceiptPolicy.Version?=runCatching{
        val app=context.applicationContext
        val pkg=app.packageManager.getPackageInfo(app.packageName,0)
        val code=if(android.os.Build.VERSION.SDK_INT>=28)pkg.longVersionCode else @Suppress("DEPRECATION") pkg.versionCode.toLong()
        CrashReceiptPolicy.Version(pkg.versionName.orEmpty(),code)
    }.getOrNull()
    @Synchronized fun arm(context:Context):Boolean=runCatching{
        val app=context.applicationContext
        val version=currentVersion(app)?:return false
        val previous=Thread.getDefaultUncaughtExceptionHandler()?:return false
        if(installed==null){
            val handler=CrashReceiptHandler(previous,recorder::record)
            Thread.setDefaultUncaughtExceptionHandler(handler)
            installed=handler
        }else if(previous!==installed)return false
        recorder.arm(target(app),version.name,version.code,android.os.Looper.getMainLooper().thread)
    }.getOrDefault(false)
    fun disarm()=recorder.disarm()
    fun read(context:Context):String?=CrashReceiptRecorder.read(target(context))
    fun remove(context:Context):Boolean=runCatching{
        val f=target(context);!f.exists()||f.delete()
    }.getOrDefault(false)
}
