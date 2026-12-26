#!/usr/bin/env bash
set -euo pipefail
H="$(cd "$(dirname "$0")" && pwd)"
P="$(cd "$H/../../.." && pwd)"
T="$(realpath "${LUMEN_TOOLCHAIN:-$P/../spark-toolchain}")"
APP="$(realpath "${1:?exact app.jar}")"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:$(printf '%s:' "$P"/vendor/*.jar)"
src="$P/app/src/main/java/dev/lumen/chat"
changed=("$src"/{CodingToolProtocol,SparkHarnessInstructions}.kt)
sha256sum "$APP" "${changed[@]}"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
"$P"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$H"/{HostXml,SmokeAdapters,WorkReceiptPromptChecks}.kt "${changed[@]}" -d "$OUT/check.jar"
java -Xmx192m -cp "$OUT/check.jar:$CP" dev.lumen.chat.WorkReceiptPromptChecksKt
