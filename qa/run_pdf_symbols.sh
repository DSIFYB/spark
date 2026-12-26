#!/usr/bin/env bash
# Check linker surface; actual Android PDF extraction is a separate test.
set -euo pipefail
cd "$(dirname "$0")"
TOOLCHAIN="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
K="$TOOLCHAIN/compiler"
SDK="$TOOLCHAIN/sdk/android-35/android.jar"
P="$TOOLCHAIN/pdf"
mkdir -p .tmp
java -cp "$K/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 1.8 \
  -cp "$K/stdlib.jar:$SDK" jvm/PdfIntegration.kt -d .tmp/pdf-api.jar
java -cp ".tmp/pdf-api.jar:$K/stdlib.jar:$SDK:$P/extracted/classes.jar:$P/bcprov.jar:$P/bcpkix.jar:$P/bcutil.jar" \
  dev.lumen.chat.PdfIntegrationKt
