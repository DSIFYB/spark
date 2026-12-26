#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; C="$T/compiler"
APP="$(realpath "${1:?Usage: qa/chat_document_run.sh app.jar [--overlay|--baseline]}")"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:${LUMEN_KXML_JAR:-/tmp/spark-refactor-kxml2-2.3.0.jar}:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$(printf '%s:' "$PWD"/vendor/*.jar)"
sources=()
test=chat_document_checks
if [[ "${2:-}" == "--baseline" ]];then
  test=chat_document_baseline
elif [[ "${2:-}" == "--overlay" ]];then
  sources+=(app/src/main/java/dev/lumen/chat/{Attachment,DocumentAccess,DocumentToolProtocol,DocumentTurnScope,ModelToolProtocol,NativeToolContract,GenerationState,ApiDiagnostics,SparkActivityTrail}.kt)
elif [[ -n "${2:-}" ]];then exit 2;fi
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
  qa/jvm/android/{Context,Cursor,Uri,Xml,AtomicFile}.kt "qa/jvm/$test.kt" "${sources[@]}" -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" "dev.lumen.chat.${test^}Kt"
