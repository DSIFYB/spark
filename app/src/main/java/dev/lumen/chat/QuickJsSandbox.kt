package dev.lumen.chat

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private const val RUN_SCRIPT = 1
private const val SCRIPT_RESULT = 2
private const val CLIENT_DEADLINE_MS = 4_000L
private const val WORKER_WATCHDOG_MS = 1_300L

/** Only a script and a bounded receipt cross Binder. No path, contents of
 * other files, network request, Android interface, or provider key is sent.
 * No untrusted source runs in the main Spark process. */
internal object QuickJsSandbox {
    private val singleWorker = Semaphore(1)

    fun run(context: Context, source: String, check: () -> Unit): CodingTerminal.Result {
        check()
        if (source.toByteArray(Charsets.UTF_8).size > NativeQuickJs.MAX_SOURCE_BYTES) {
            return failure("Script exceeds 24 KiB.", 2)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return failure("QuickJS must run on a background worker.")
        }
        if (!singleWorker.tryAcquire()) return failure("QuickJS is busy. Try again after the other script finishes.")
        val app = context.applicationContext
        val done = CountDownLatch(1)
        val active = AtomicBoolean(true)
        val result = AtomicReference<CodingTerminal.Result>()
        val started = AtomicBoolean(false)
        fun finish(value: CodingTerminal.Result) {
            if (active.get() && result.compareAndSet(null, value)) done.countDown()
        }
        val reply = Messenger(Handler(Looper.getMainLooper()) { message ->
            if (message.what != SCRIPT_RESULT) return@Handler false
            val data = message.data
            val stdout = data.getString("stdout").orEmpty()
            val stderr = data.getString("stderr").orEmpty()
            val code = data.getInt("code", -1)
            if (stdout.length.toLong() + stderr.length > CodingTerminal.MAX_OUTPUT_CHARS ||
                code !in setOf(0, 1, 2, 124, 125)
            ) {
                finish(failure("QuickJS returned an invalid receipt."))
            } else {
                finish(CodingTerminal.Result(stdout, stderr, code, data.getBoolean("truncated")))
            }
            true
        })
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if (!active.get() || !started.compareAndSet(false, true)) return
                try {
                    Messenger(binder).send(Message.obtain(null, RUN_SCRIPT).apply {
                        replyTo = reply
                        data = Bundle().apply { putString("source", source) }
                    })
                } catch (_: RemoteException) {
                    finish(failure("QuickJS worker disconnected."))
                }
            }

            override fun onServiceDisconnected(name: ComponentName) =
                finish(failure("QuickJS worker stopped before returning a result."))
            override fun onBindingDied(name: ComponentName) =
                finish(failure("QuickJS worker stopped before returning a result."))
            override fun onNullBinding(name: ComponentName) =
                finish(failure("QuickJS worker did not start."))
        }
        var bound = false
        try {
            val stopAt = SystemClock.elapsedRealtime() + CLIENT_DEADLINE_MS
            bound = app.bindService(Intent(app, QuickJsSandboxService::class.java), connection, Context.BIND_AUTO_CREATE)
            if (!bound) return failure("QuickJS worker did not start.")
            while (true) {
                check()
                val remaining = stopAt - SystemClock.elapsedRealtime()
                if (remaining <= 0) return failure("QuickJS worker did not respond before its deadline.", 124)
                if (done.await(minOf(remaining, 40L), TimeUnit.MILLISECONDS)) {
                    check()
                    return result.get() ?: failure("QuickJS returned no result.")
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CancellationException("QuickJS wait cancelled.")
        } catch (_: SecurityException) {
            return failure("Android did not allow the isolated QuickJS worker to start.")
        } finally {
            active.set(false)
            if (bound) runCatching { app.unbindService(connection) }
            singleWorker.release()
        }
    }

    private fun failure(reason: String, code: Int = 125) =
        CodingTerminal.Result(stderr = "$reason\n", exitCode = code)
}

/** Android manifest makes this a nonexported, isolated UID without the app's
 * permissions. The independent watchdog handles native work that stops
 * yielding to QuickJS's cooperative interrupt handler. */
internal class QuickJsSandboxService : Service() {
    private val watchdog = Executors.newSingleThreadScheduledExecutor()
    private val messenger by lazy {
        Messenger(Handler(Looper.getMainLooper()) { message ->
            if (message.what != RUN_SCRIPT) return@Handler false
            val client = message.replyTo ?: return@Handler true
            val source = message.data.getString("source") ?: return@Handler true
            val running = AtomicBoolean(true)
            val deadline = watchdog.schedule({
                if (running.compareAndSet(true, false)) Process.killProcess(Process.myPid())
            }, WORKER_WATCHDOG_MS, TimeUnit.MILLISECONDS)
            val result = try {
                NativeQuickJs.run(source)
            } finally {
                running.set(false)
                deadline.cancel(false)
            }
            try {
                client.send(Message.obtain(null, SCRIPT_RESULT).apply {
                    data = Bundle().apply {
                        putString("stdout", result.stdout)
                        putString("stderr", result.stderr)
                        putInt("code", result.exitCode)
                        putBoolean("truncated", result.truncated)
                    }
                })
            } catch (_: RemoteException) {
                // Caller stopped waiting; never log source, output, or replay.
            }
            true
        })
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        watchdog.shutdownNow()
        super.onDestroy()
    }
}
