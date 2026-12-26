#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mode="${1:-overlay}"
TC="${LUMEN_TOOLCHAIN:-../spark-toolchain}"
BASE="$(realpath "${2:-../spark_docs_base/out/work/app.jar}")"
SRC=app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
DEPS="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:/tmp/spark-refactor-kxml2-2.3.0.jar:$TC/pdf/extracted/classes.jar:$TC/sdk/android-35/android.jar"
CP="$BASE:$DEPS";FRIEND="$BASE"
if [[ "$mode" == overlay ]]; then
    java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
        -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$FRIEND" -classpath "$CP" \
        "$SRC"/{Data,WorkspaceRepository,WorkInputSources,WorkFollowupContext,Attachment,DocumentAccess,DocumentToolProtocol,WorkDocumentTools}.kt -d "$OUT/patch.jar"
    CP="$OUT/patch.jar:$CP";FRIEND="$OUT/patch.jar,$FRIEND"
elif [[ "$mode" != exact ]]; then echo "overlay or exact <app.jar>";exit 2;fi
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$FRIEND" -classpath "$CP" \
    qa/jvm/android/{Context,Cursor,Uri,Xml}.kt qa/jvm/refactor_state_atomic_file.kt qa/jvm/longdoc_state_sources.kt -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.Longdoc_state_sourcesKt
