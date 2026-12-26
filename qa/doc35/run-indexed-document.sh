#!/usr/bin/env bash
set -euo pipefail
A=$(realpath "${1:?pass 3.4 baseline app.jar}")
D=$(realpath "${2:?pass frozen benchmark root}")
cd "$(dirname "$0")/../.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
TMP=$(mktemp -d);trap 'rm -rf "$TMP"' EXIT
LIB="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar;do LIB+=":$PWD/$jar";done
CP="$A:$LIB"
if [[ "${3:-}" == "--exact" ]];then B="$A";FRIEND="$A"
else
 java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$A" -classpath "$CP" app/src/main/java/dev/lumen/chat/{ChatArtifact,WorkRunner,WorkDocumentTools,IndexedDocumentSections}.kt -d "$TMP/overlay.jar"
 B="$TMP/overlay.jar:$A";FRIEND="$TMP/overlay.jar,$A"
 sha256sum "$TMP/overlay.jar"
fi
H=qa/live/host
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$FRIEND" -classpath "$B:$LIB" qa/doc35/IndexedDocumentChecks.kt qa/jvm/WorkFastDocumentChecks.kt qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$H"/{HostXml,SmokeAdapters}.kt qa/live/stress/HostSystemClock.kt -d "$TMP/test.jar"
sha256sum "$A"
java -Xmx384m -cp "$TMP/test.jar:$B:$LIB" dev.lumen.chat.IndexedDocumentChecksKt "$D" "$PWD/qa/doc35"
java -Xmx384m -cp "$TMP/test.jar:$B:$LIB" dev.lumen.chat.WorkFastDocumentChecksKt
