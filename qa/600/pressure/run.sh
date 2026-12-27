#!/usr/bin/env bash
set -euo pipefail
T=${LUMEN_TOOLCHAIN:?}
jar=$(realpath "${1:?app.jar}")
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cp="$jar:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
java -Xmx512m -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$jar" -classpath "$cp" qa/501/Stress.kt qa/600/pressure/Storage.kt -d "$tmp/tests.jar"
run(){ timeout 75 java -XX:-UsePerfData -Xmx"$1" -cp "$tmp/tests.jar:$cp" "dev.lumen.chat.$2Kt" "$3"; }
sha256sum "$jar"
run 32m Storage quota
( trap '' XFSZ; ulimit -f 4; run 32m Storage short )
run 128m Stress new
run 64m Stress upload
