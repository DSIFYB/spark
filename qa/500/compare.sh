#!/usr/bin/env bash
set -euo pipefail
lib="${LUMEN_TOOLCHAIN:?}/compiler/stdlib.jar"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
java com.sun.tools.javac.Main -cp "$1:$lib" -d "$tmp" qa/500/Compare.java
for jar in "$@"; do
 sha256sum "$jar"
 java -Xmx128m -cp "$tmp:$jar:$lib" dev.lumen.chat.Compare
done
T=$LUMEN_TOOLCHAIN
base=$(realpath "$1")
java -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$base" -classpath "$base:$lib" qa/500/Regression.kt -d "$tmp/regression.jar"
java -cp "$tmp/regression.jar:$base:$lib" dev.lumen.chat.RegressionKt baseline
if [[ $# == 2 ]]; then
 java -cp "$tmp/regression.jar:$2:$lib" dev.lumen.chat.RegressionKt fixed
fi
