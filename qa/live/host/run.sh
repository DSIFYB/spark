#!/usr/bin/env bash
# Exact app JAR, controlled host platform adapter, no API or network.
set -euo pipefail
H="$(cd "$(dirname "$0")" && pwd)"
P="$(cd "$H/../../.." && pwd)"
T="$(realpath "${LUMEN_TOOLCHAIN:-$P/../spark-toolchain}")"
APP="$(realpath "${1:-$P/out/work/app.jar}")"
OUT="$(mktemp -d)";trap 'rm -rf "$OUT"' EXIT
QJS="${SPARK_QJS_HOST:-$OUT/qjs}"
[[ -x "$QJS" ]] || bash "$H/build-quickjs-host.sh" "$QJS"
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:$(printf '%s:' "$P"/vendor/*.jar)"
sha256sum "$APP"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
"$P"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$H"/{HostXml,SmokeAdapters,HostSmokeSelfTest}.kt -d "$OUT/check.jar"
java -Xmx128m -cp "$OUT/check.jar:$CP" dev.lumen.chat.HostSmokeSelfTestKt "$QJS"
