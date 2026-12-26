#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "$1")"
CP="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark240-work.XXXXXX")"; trap 'rm -rf "$TEMP"' EXIT
sources=(jvm/WorkTurn240Checks.kt)
if [[ "${WORK_UI_SOURCE_CHECK:-0}" == 1 ]]; then
  sources+=(../app/src/main/java/dev/lumen/chat/WorkTurnPresentation.kt)
fi
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" "${sources[@]}" -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$APP:$CP" dev.lumen.chat.WorkTurn240ChecksKt
python ui_work_transcript_240_checks.py
