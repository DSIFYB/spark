package dev.lumen.chat

import java.util.regex.PatternSyntaxException

/** Cheap gate before loading the optional chart protocol. Ordinary Chat
 * (including its streamed and stored answers) never initializes chart regexps.
 * A missing/incompatible optional module falls back to the existing renderer;
 * fatal unrelated errors and invariant violations are not swallowed. */
internal object OptionalNativeChart {
    internal fun mayRequest(messages:List<ChatMessage>):Boolean{
        val user=messages.lastOrNull()?.takeIf{it.role=="user"}?:return false
        if(user.attachments.isNotEmpty()||user.text.length !in 1..1600||'\u0060' in user.text)return false
        val s=user.text
        // Every supported NativeChartProtocol chart noun contains one of
        // these complete stems. No regex compilation or module access here.
        return s.contains("график",true)||s.contains("диаграмм",true)||
            s.contains("chart",true)||s.contains("graph",true)||s.contains("plot",true)
    }

    internal inline fun <T> safely(block:()->T):T?=try{block()}
        catch(_:LinkageError){null} // includes failed optional class initialization
        catch(_:PatternSyntaxException){null} // platform regex incompatibility

    internal inline fun <T> onRequest(messages:List<ChatMessage>,block:()->T):T?=
        if(mayRequest(messages))safely(block) else null

    fun requested(messages:List<ChatMessage>):Boolean=
        onRequest(messages){NativeChartProtocol.requested(messages)}==true

    fun preparedOrNull(messages:List<ChatMessage>):List<ChatMessage>?=
        onRequest(messages){
            if(NativeChartProtocol.requested(messages))NativeChartProtocol.prepare(messages) else null
        }

    // Checking a fence must not initialize the optional parser either.
    fun isFence(header:String):Boolean=header.trim().equals("spark-chart",true)
}
