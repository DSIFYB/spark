#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${SPARK_UI_APP_JAR:-${SPARK_UI_BASELINE_JAR:-../spark_micro_ui/out/work/app.jar}}")"
S=app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-refactor-ui.XXXXXX")"; trap 'rm -rf "$OUT"' EXIT
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$APP"
compile(){ java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" "$@"; }
run(){ local jar="$1" test="$2"; java -cp "$jar:$CP" "dev.lumen.chat.${test}Kt"; }
cat > "$OUT/android.kt" <<'KOTLIN'
package android.content

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class Context(private val app:Context?=null) { val applicationContext get():Context=app?:this }
class Intent(val action:String?,val dataString:String?=null,private val extras:Map<String,Any> = emptyMap()){
    fun getStringExtra(name:String)=extras[name] as? String
    fun getLongExtra(name:String,default:Long)=extras[name] as? Long?:default
    fun getIntExtra(name:String,default:Int)=extras[name] as? Int?:default
    companion object{
        const val ACTION_BOOT_COMPLETED="android.intent.action.BOOT_COMPLETED"
        const val ACTION_MY_PACKAGE_REPLACED="android.intent.action.MY_PACKAGE_REPLACED"
    }
}
abstract class BroadcastReceiver{
    class PendingResult{
        val done=CountDownLatch(1)
        val finishCount=AtomicInteger()
        fun finish(){finishCount.incrementAndGet();done.countDown()}
    }
    val pending=CopyOnWriteArrayList<PendingResult>()
    fun goAsync()=PendingResult().also{pending.add(it)}
    abstract fun onReceive(context:Context,intent:Intent)
}
KOTLIN

if [[ "${1:-}" == "--baseline" ]]; then
    BASELINE_SRC="$(realpath ../spark_micro_ui/app/src/main/java/dev/lumen/chat)"
    compile qa/refactor_ui_{alarm,timer_receiver}.kt "$OUT/android.kt" "$BASELINE_SRC/SparkTimerReceiver.kt" -d "$OUT/baseline.jar"
    expect_failure(){
        local expected="$1"
        shift
        if "$@" >"$OUT/failure" 2>&1 || ! grep -F "$expected" "$OUT/failure"; then
            cat "$OUT/failure"; exit 1
        fi
    }
    expect_failure "Lost the next confirmed recurrence" run "$OUT/baseline.jar" Refactor_ui_alarm
    expect_failure "Receiver blocked its caller" run "$OUT/baseline.jar" Refactor_ui_timer_receiver
    exit 0
fi

OVERLAY=("$S"/{AlarmLedger,SparkTimerReceiver,SparkTimerOperations,SparkStartupRoutes}.kt)
if [[ "${1:-}" == "--jar" ]]; then OVERLAY=(); fi
compile qa/refactor_ui_{alarm,timer_receiver,startup}.kt "$OUT/android.kt" "${OVERLAY[@]}" -d "$OUT/checks.jar"
run "$OUT/checks.jar" Refactor_ui_alarm
run "$OUT/checks.jar" Refactor_ui_timer_receiver
run "$OUT/checks.jar" Refactor_ui_startup
python3 - <<'PY'
from pathlib import Path
m=Path('app/src/main/java/dev/lumen/chat/MainActivity.kt').read_text()
create=m.split('override fun onCreate(savedInstanceState:Bundle?)',1)[1].split('override fun onSaveInstanceState',1)[0]
save=m.split('override fun onSaveInstanceState',1)[1].split('override fun onResume',1)[0]
assert create.index('val initialRoute=readLaunchRoute(intent)') < create.index('store=ChatStore(applicationContext)')
assert create.index('SparkTimerOperations.restoreOnAppEntry') < create.index('store=ChatStore(applicationContext)')
assert 'val newerRoute=startupRoutes.finish()' in create and 'openExternalRoute(newerRoute)' in create
assert 'startupRoutes.arrive(readLaunchRoute(intent))' in m
assert 'GenerationCoordinator.snapshot(id)?.thread?.temporary==true' in save
assert 'outState.putString("launch_chat",savedChatId)' in save
print('PASS Activity source wiring: route handoff after initialization and pending temporary chat excluded from saved state')
PY
