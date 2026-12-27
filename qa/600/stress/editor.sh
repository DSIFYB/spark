#!/bin/bash
set -eu
cd "$(dirname "$0")/../../.."
c="${LUMEN_TOOLCHAIN:?}/compiler"
jar=$(realpath "${1:-out/work/app.jar}")
tmp=$(mktemp -d)
trap 'rm -f "$tmp/test.jar"; rmdir "$tmp"' EXIT
java -Xmx320m -cp "$c/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath "$jar:$c/stdlib.jar" -Xfriend-paths="$jar" qa/600/stress/EditorStress.kt -d "$tmp/test.jar"
status=0
for item in limits:32 mixed:32 parallel:32 lines:32 lines:12 lines:8 normalize:8 normalize:6 interrupt:32 find:32 cr:32; do
    echo "$item"
    flags=()
    if [[ "$item" == lines:8 ]]; then flags=(-Xlog:exceptions=info); fi
    timeout 15 java "${flags[@]}" -XX:+UseSerialGC -Xmx"${item#*:}m" -cp "$tmp/test.jar:$jar:$c/stdlib.jar" dev.lumen.chat.EditorStressKt "${item%:*}" || status=1
done
exit "$status"
