package dev.lumen.chat

import org.json.JSONObject
import java.io.File
import java.nio.file.Files

fun main() {
    val home=Files.createTempDirectory("spark-crash-receipt-tests").toFile()
    try {
        val target=File(home,"receipt.json")
        val key="KEY_SECRET_XYZ"
        val payload="PRIVATE_PROMPT_TEXT"
        val fakeUrl="https://private.invalid"
        val filename="private_document.docx"
        val thread=Thread({}, "PRIVATE_THREAD_NAME")
        val failure=IllegalStateException("$payload $key $fakeUrl",IllegalArgumentException(key)).apply{
            stackTrace=arrayOf(
                StackTraceElement("dev.lumen.chat.MainActivity","sendDraft",filename,5530),
                StackTraceElement("android.os.Handler","dispatchMessage",fakeUrl,99),
                StackTraceElement("secret.api.$key","secret",filename,77),
                StackTraceElement("dev.lumen.chat.MainActivity",fakeUrl,filename,55),
                StackTraceElement("java.lang.Thread","run",payload,9))
        }
        // Opt-in disabled, no write or implicit diagnostic recovery.
        val recorder=CrashReceiptRecorder()
        var delegated=0
        val prior=Thread.UncaughtExceptionHandler{actualThread,actualFailure->
            check(actualThread===thread&&actualFailure===failure);delegated++
        }
        val handler=CrashReceiptHandler(prior,recorder::record)
        handler.uncaughtException(thread,failure)
        check(delegated==1&&!target.exists())
        check(recorder.arm(target,"3.5",57,thread))
        handler.uncaughtException(thread,failure)
        check(delegated==2&&!recorder.isArmed&&target.isFile)
        val raw=checkNotNull(CrashReceiptRecorder.read(target))
        check(raw.toByteArray().size<=CrashReceiptPolicy.MAX_BYTES)
        for(s in listOf(key,payload,fakeUrl,filename,thread.name,"secret.api", "PRIVATE_THREAD_NAME"))
            check(s !in raw){"Sensitive input leaked"}
        val json=JSONObject(raw)
        check(json.getString("exception")=="java.lang.IllegalStateException"&&json.getString("cause")=="java.lang.IllegalArgumentException")
        check(json.getBoolean("main_thread")&&json.getString("version")=="3.5")
        check(json.getJSONArray("frames").length()==3)
        check(json.getJSONArray("frames").getJSONObject(0).getInt("line")==5530)
        // Capture is once per explicit arm. New process reader sees prior receipt.
        handler.uncaughtException(thread,failure)
        check(delegated==3&&CrashReceiptRecorder.read(target)==raw)
        check(CrashReceiptRecorder.read(target)==raw)
        check(recorder.arm(target,"3.5",57,thread));recorder.disarm();handler.uncaughtException(thread,failure)
        check(delegated==4&&CrashReceiptRecorder.read(target)==raw)
        // Write failure / reporter fatal still call prior exactly once each.
        check(recorder.arm(File(File(home,"missing-dir"),"receipt.json"),"3.5",57,thread))
        handler.uncaughtException(thread,failure);check(delegated==5)
        CrashReceiptHandler(prior){_,_->throw AssertionError("reporter failed")}.uncaughtException(thread,failure)
        check(delegated==6)
        println("PASS 1 — off, explicit once-only arm, disarm/restart, redacted bounded receipt, original fatal always delegated including failed writer")
        // Forged storage cannot inject arbitrary fields into manual export.
        val extra=JSONObject(raw).put("prompt",payload).toString();target.writeText(extra)
        check(CrashReceiptRecorder.read(target)==null)
        target.writeText("a".repeat(CrashReceiptPolicy.MAX_BYTES+1));check(CrashReceiptRecorder.read(target)==null)
        val forged=JSONObject(raw)
        forged.getJSONArray("frames").getJSONObject(0).put("method",fakeUrl)
        target.writeText(forged.toString());check(CrashReceiptRecorder.read(target)==null)
        val dense=RuntimeException(key).apply{
            stackTrace=Array(100){StackTraceElement("dev.lumen.chat."+"X".repeat(120),"m".repeat(95),filename,it)}
        }
        val bounded=CrashReceiptPolicy.encode("3.5",57,false,dense)
        check(bounded.toByteArray().size<=CrashReceiptPolicy.MAX_BYTES&&CrashReceiptPolicy.validated(bounded)!=null)
        check(JSONObject(bounded).getJSONArray("frames").length() in 1..18)
        println("PASS 2 — unknown fields, malformed symbols and oversize rejected, dense trace bounded")
    }finally{home.deleteRecursively()}
}
