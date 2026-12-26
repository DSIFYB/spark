#!/usr/bin/env bash
# Real Kotlin context and Android PDFBox on JVM. Android SAF, assets and graphics are fixture shims.
set -euo pipefail
cd "$(dirname "$0")"
tc="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
c="$tc/compiler"; a="$tc/sdk/android-35/android.jar"; p="$tc/pdf"
src="../../app/src/main/java/dev/lumen/chat"
cp="$a:$c/stdlib.jar:$p/extracted/classes.jar"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
java -cp "$c/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 1.8 -classpath "$cp" -d "$out" \
    "$src/Data.kt" "$src/Attachment.kt" ./ContextSmoke.kt ./pdf-jvm/*.kt
java -cp "$out:$c/stdlib.jar" dev.lumen.chat.ContextSmokeKt
java -cp "$out:$cp:$p/bcprov.jar:$p/bcpkix.jar:$p/bcutil.jar" \
    dev.lumen.chat.PdfSmokeKt "$p/extracted/assets"
