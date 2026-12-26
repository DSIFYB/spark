#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"; C="$TC/compiler"; O=qa/.tmp/nav200
mkdir -p "$O"
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$C/stdlib.jar" app/src/main/java/dev/lumen/chat/SparkNavigation.kt app/src/main/java/dev/lumen/chat/DrawerSwipe.kt qa/jvm/SparkNavigationChecks.kt -d "$O/checks.jar"
java -cp "$O/checks.jar:$C/stdlib.jar" dev.lumen.chat.SparkNavigationChecksKt
python3 - <<'PY'
from pathlib import Path
p=Path('app/src/main/java/dev/lumen/chat')
m=(p/'MainActivity.kt').read_text();w=(p/'WorkActivity.kt').read_text();service=(p/'WorkService.kt').read_text()
assert 'work().show(carrier,state,currentSettings=settings)' in m and 'startActivity(WorkActivity.intent' not in m
assert 'private fun attachWorkContent' in m and 'if(page!="work")return' in m and 'host.addView(view,0' in m
assert 'if(drawer!=null){ closeDrawer();return }' in m
assert 'DrawerSwipe.Action.OPEN_START' in m and 'DrawerSwipe.Action.CLOSE_FILES' in m
assert 'workController?.historyChanged()' in m and 'workController?.activityResult' in m
assert 'spark_host_chat_id' in m and 'restoredPage!=null' in m
assert 'settingsReturnWork=restoredSettingsOwner' in m and 'returnFromSettings()' in m
assert 'class WorkController' in w and 'if(isVisible)attachContent(content)' in w
assert 'fun historyChanged()' in w and 'fun filesPane(' in w
assert 'Intent(this,MainActivity::class.java)' in service and 'putExtra(MainActivity.EXTRA_MODE,"work")' in service
print('PASS single native host integration and explicit notification route; shared history and files, result/lifecycle callbacks wired (source check)')
PY
