#!/usr/bin/env bash
set -euo pipefail
A=$(realpath "${1:?pass delivered 3.5 app.jar}")
D=$(realpath "${2:?frozen benchmark root}")
O="${3:---exact}"
cd "$(dirname "$0")/../.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
TMP=$(mktemp -d);trap 'rm -rf "$TMP"' EXIT
LIB="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar;do LIB+=":$PWD/$jar";done
if [[ "$O" == "--exact" ]];then B="$A";FRIEND="$A"
else O=$(realpath "$O");B="$O:$A";FRIEND="$O,$A";sha256sum "$O";fi
H=qa/live/host
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$FRIEND" -classpath "$B:$LIB" qa/doc35-repair/ReadExampleChecks.kt qa/doc35/ToolCallsWrapperChecks.kt qa/micro-critic/{WrapperProgressChecks,DocumentSchemaChecks,DsmlBarsChecks,DsmlRepromptChecks}.kt qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$H"/{HostXml,SmokeAdapters}.kt qa/live/stress/HostSystemClock.kt -d "$TMP/test.jar"
sha256sum "$A"
if [[ "$O" != "--exact" ]];then
  java -Xmx384m -cp "$TMP/test.jar:$A:$LIB" dev.lumen.chat.ReadExampleChecksKt "$D" --baseline
fi
run(){ java -Xmx384m -cp "$TMP/test.jar:$B:$LIB" "dev.lumen.chat.$1" "${@:2}"; }
run ReadExampleChecksKt "$D"
run ToolCallsWrapperChecksKt "$D/fixtures/D01" "$D/results/baseline/D01-solo/visible-frames.jsonl" "$D/cases.json"
L=qa/live
run wrapper.WrapperProgressChecksKt "$L/format_docs/fixtures" --final
run schema.DocumentSchemaChecksKt "$L/retrieval_docs/fixtures"
run bars.DsmlBarsChecksKt "$L/blind_docs/fixtures"
run reprompt.DsmlRepromptChecksKt "$L/format_docs/fixtures" "$L/acceptance/replay/gate02-format.jsonl"
