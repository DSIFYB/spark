#!/usr/bin/env bash
# Production pure encoders + text selection helpers, not native Android PDF/UI.
set -euo pipefail
cd "$(dirname "$0")"
TOOLCHAIN="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
K="$TOOLCHAIN/compiler"
SDK="$TOOLCHAIN/sdk/android-35/android.jar"
mkdir -p .tmp/artifact
java -cp "$K/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 \
  -classpath "$K/stdlib.jar:$SDK" \
  jvm/ArtifactChecks.kt ../app/src/main/java/dev/lumen/chat/ArtifactStore.kt ../app/src/main/java/dev/lumen/chat/DocumentStructure.kt -d .tmp/artifact.jar
java -cp ".tmp/artifact.jar:$K/stdlib.jar:$SDK" dev.lumen.chat.ArtifactChecksKt .tmp/artifact
python3 check_docx.py .tmp/artifact/qa-unicode.docx
