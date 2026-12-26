#!/usr/bin/env bash
# Exact previous release ContextBuilder comparison and bounded production SSE reader.
# Pass the compiled release jar and prior release Data.kt (from 2.1.3 source archive).
set -euo pipefail
APP="$(realpath "${1:?compiled release app.jar required}")"
BASE="$(realpath "${2:?previous 2.1.3 Data.kt required}")"
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-../../spark-toolchain}")"
TEMP="$(mktemp -d)";trap 'rm -rf "$TEMP"' EXIT
python3 - "$BASE" "$TEMP" <<'PY'
from pathlib import Path
import sys
src=Path(sys.argv[1]).read_text()
obj=src[src.index("object ContextBuilder {"):]
assert obj.rstrip().endswith("}")
Path(sys.argv[2],"ContextBuilderBaseline.kt").write_text("package dev.lumen.chat\n\n"+obj.replace("object ContextBuilder {","object ContextBuilderBaseline {",1))
PY
CP="$APP:$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
jvm/ChatSpeed220Checks.kt jvm/ContextChecks.kt "$TEMP/ContextBuilderBaseline.kt" -d "$TEMP/checks.jar"
java -Xmx768m -cp "$TEMP/checks.jar:$CP" dev.lumen.chat.ChatSpeed220ChecksKt
java -cp "$TEMP/checks.jar:$CP" dev.lumen.chat.ContextChecksKt
