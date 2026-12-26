#!/usr/bin/env bash
# Compile-only unless a case is explicitly provided. Key read solely from stdin.
set -euo pipefail
H="$(cd "$(dirname "$0")" && pwd)"
P="$(cd "$H/../../.." && pwd)"
T="$(realpath "${LUMEN_TOOLCHAIN:-$P/../spark-toolchain}")"
APP="$(realpath "${1:?exact app.jar}")"
SCENARIO="${2:---compile-only}"
OUT="${SPARK_LIVE_OUT:-$(mktemp -d)}"
mkdir -p "$OUT"
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:$(printf '%s:' "$P"/vendor/*.jar)"
sha256sum "$APP"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
"$P"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$H"/{HostXml,SmokeAdapters,LiveFileWorkspaceChecks}.kt -d "$OUT/live.jar"
echo "COMPILE_OK output=$OUT/live.jar"
if [[ "$SCENARIO" == "--compile-only" ]]; then exit 0;fi
case "$SCENARIO" in files|document|workspace);; *) exit 2;; esac
QJS="${SPARK_QJS_HOST:-$OUT/qjs}"
if [[ "$SCENARIO" == workspace && ! -x "$QJS" ]]; then bash "$H/build-quickjs-host.sh" "$QJS"; fi
# Use already open stdin in Java. No shell echo/read, no arguments or env with key.
exec java -Xmx128m -cp "$OUT/live.jar:$CP" dev.lumen.chat.LiveFileWorkspaceChecksKt "$SCENARIO" "$QJS" "${@:3}"
