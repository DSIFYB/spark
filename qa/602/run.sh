#!/usr/bin/env bash
set -euo pipefail
T=${LUMEN_TOOLCHAIN:?}
jar=$(realpath "${1:-out/work/app.jar}")
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cp="$jar:$T/compiler/stdlib.jar:$tmp"
java -Xmx400m -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 "-Xfriend-paths=$jar" -classpath "$cp" qa/602/SizeCheck.kt -d "$tmp"
for backend in false true; do
  path=$tmp
  if [[ $backend == true ]]; then path=$PWD/app/src/main/jniLibs/x86_64; fi
  java -Xcheck:jni -Xmx32m -Djava.library.path="$path" -cp "$cp" dev.lumen.chat.SizeCheckKt "$backend"
done
