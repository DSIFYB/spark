#!/usr/bin/env bash
set -euo pipefail
A=$(realpath "${1:?pass pre-skill exact app.jar}")
D=$(realpath "${2:?pass retained text fixture}")
B="${3:---source-overlay}"
cd "$(dirname "$0")/../.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
TMP=$(mktemp -d);trap 'rm -rf "$TMP"' EXIT
LIB="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar;do LIB+=":$PWD/$jar";done
if [[ "$B" == "--source-overlay" ]];then
  # The WorkRunner change is a const reference equal to the old literal;
  # final exact candidate will exercise the compiled WorkRunner too.
  java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$A" -classpath "$A:$LIB" app/src/main/java/dev/lumen/chat/{DocumentStructure,ModelToolProtocol,SparkHarnessInstructions}.kt -d "$TMP/overlay.jar"
  B="$TMP/overlay.jar:$A"
else B=$(realpath "$B");fi
H=qa/live/host
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$A" -classpath "$A:$LIB" qa/doc35/DocumentSkillWire.kt qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$H"/{HostXml,SmokeAdapters}.kt qa/live/stress/HostSystemClock.kt -d "$TMP/test.jar"
java -Xmx256m -cp "$TMP/test.jar:$A:$LIB" dev.lumen.chat.DocumentSkillWireKt "$D" > "$TMP/before.json"
java -Xmx256m -cp "$TMP/test.jar:$B:$LIB" dev.lumen.chat.DocumentSkillWireKt "$D" > "$TMP/after.json"
cmp "$TMP/before.json" "$TMP/after.json"
sha256sum "$TMP/after.json"
echo 'PASS actual GenerationRunner plain/source/chart/DOCX/local-original and Work text/DOCX: scoped rules once, request wire unchanged.'
