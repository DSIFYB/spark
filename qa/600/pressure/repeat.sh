#!/usr/bin/env bash
# Use the existing offline fixture with two independently allocated 6 MiB buffers.
set -euo pipefail
T=${LUMEN_TOOLCHAIN:?}
jar=$(realpath "${1:?app.jar}")
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cp="$jar:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
sed -e 's/listOf(image,image)/listOf(image,ApiImage("image\/png",image.bytes.copyOf()))/' \
    -e 's/{upload();return}/{repeat(16){upload()};return}/' qa/501/Stress.kt > "$tmp/Repeated.kt"
grep -q 'image.bytes.copyOf()' "$tmp/Repeated.kt"
grep -q 'repeat(16){upload()}' "$tmp/Repeated.kt"
java -Xmx512m -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$jar" -classpath "$cp" "$tmp/Repeated.kt" -d "$tmp/tests.jar"
timeout 90 java -XX:+UseSerialGC -Xmx48m -cp "$tmp/tests.jar:$cp" dev.lumen.chat.RepeatedKt upload
