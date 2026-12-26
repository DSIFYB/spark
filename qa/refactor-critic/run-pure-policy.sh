#!/usr/bin/env bash
# Compile production policies as a physically isolated host unit, with only
# Kotlin stdlib; neither Android SDK jar nor any app classes on classpath.
set -euo pipefail
qa="$(cd -- "$(dirname -- "$0")"&&pwd)"
project="$(cd -- "$qa/../.."&&pwd)"
toolchain="$(realpath "${LUMEN_TOOLCHAIN:-$project/../spark-toolchain}")"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
src="$project/app/src/main/java/dev/lumen/chat"
kotlin="$toolchain/compiler"
stdlib="$kotlin/stdlib.jar"
compile(){ java -Xmx1g -cp "$kotlin/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 "$@" ;}
compile -classpath "$stdlib" \
    "$src"/{SparkNavigation,DrawerSwipe,ChatChromeSizing,SmoothReplyReveal}.kt -d "$work/policy.jar"
compile -classpath "$work/policy.jar:$stdlib" -Xfriend-paths="$work/policy.jar" \
    "$qa/PurePolicyCritic.kt" -d "$work/test.jar"
java -cp "$work/test.jar:$work/policy.jar:$stdlib" dev.lumen.chat.PurePolicyCriticKt
# No fake Android classes either. Separately check against final app bytecode.
if [[ $# -ge 1 ]]; then
    jar="$(realpath "$1")"
    expected="$(sha256sum "$jar"|cut -d' ' -f1)"
    printf '%s  %s\n' "$expected" "$jar" | sha256sum -c
    compile -classpath "$jar:$stdlib" -Xfriend-paths="$jar" "$qa/PurePolicyCritic.kt" -d "$work/final-check.jar"
    java -cp "$work/final-check.jar:$jar:$stdlib" dev.lumen.chat.PurePolicyCriticKt
    printf '%s  %s\n' "$expected" "$jar" | sha256sum -c
fi
