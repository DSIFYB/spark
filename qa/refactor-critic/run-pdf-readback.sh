#!/usr/bin/env bash
set -euo pipefail
qa="$(cd -- "$(dirname -- "$0")"&&pwd)"
project="$(cd -- "$qa/../.."&&pwd)"
jar="$(realpath "${1:?exact JAR required}")"
mode="${2:-candidate}"
toolchain="$(realpath "${LUMEN_TOOLCHAIN:-$project/../spark-toolchain}")"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
expected="$(sha256sum "$jar"|cut -d' ' -f1)"
printf '%s  %s\n' "$expected" "$jar" | sha256sum -c
cp="$jar:$toolchain/compiler/stdlib.jar:$toolchain/api-test-json.jar:$toolchain/sdk/android-35/android.jar"
cp="$cp:$toolchain/pdf/extracted/classes.jar:$toolchain/pdf/bcprov.jar:$toolchain/pdf/bcpkix.jar:$toolchain/pdf/bcutil.jar"
if [[ "$mode" == baseline ]]; then
    cp "$qa/PdfReadbackCritic.kt" "$work/"
else
    sed 's@/\* PAGE_COUNT \*/@,1@' "$qa/PdfReadbackCritic.kt" > "$work/PdfReadbackCritic.kt"
fi
# Android logging is not a PDF parsing substitute. Its host-only stub returns
# normally so the exact PDFBox-Android parser can run outside Android.
java -Xmx1g -cp "$toolchain/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$jar" -classpath "$cp" \
    "$qa/PdfLogStub.kt" "$work/PdfReadbackCritic.kt" -d "$work/checks.jar"
java -cp "$work/checks.jar:$cp" dev.lumen.chat.PdfReadbackCriticKt "$mode"
printf '%s  %s\n' "$expected" "$jar" | sha256sum -c
