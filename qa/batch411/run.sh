#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
base=$(realpath "${1:?base exact JAR}")
app=$(realpath "${2:?candidate exact JAR}")
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
mkdir -p out/qa; R=$(mktemp -d "$PWD/out/qa/batch411.XXXXXXXX"); echo "Output: $R"
P="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for j in vendor/*.jar; do P+=":$PWD/$j"; done
sha256sum "$base" "$app"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$app" -classpath "$app:$P" qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/live/host/{HostXml,SmokeAdapters}.kt qa/batch411/Checks.kt -d "$R/tests.jar"
java -Xmx256m -cp "$R/tests.jar:$base:$P" dev.lumen.chat.ChecksKt "$R" base
java -Xmx256m -cp "$R/tests.jar:$app:$P" dev.lumen.chat.ChecksKt "$R" current
