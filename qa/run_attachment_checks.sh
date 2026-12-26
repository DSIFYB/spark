#!/usr/bin/env bash
# Production document parser on JVM, with fixture URI/SAF shims and KXml parser.
set -euo pipefail
cd "$(dirname "$0")"
TOOLCHAIN="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
KOTLIN="$TOOLCHAIN/compiler"
SDK="$TOOLCHAIN/sdk"
JSON="${LUMEN_ORG_JSON_JAR:-$PWD/.tmp/org.json-20250107.jar}"
KXML="${LUMEN_KXML_JAR:-$PWD/.tmp/kxml2-2.3.0.jar}"
mkdir -p .tmp
if [[ ! -s "$JSON" ]]; then
  curl -fsSLo "$JSON" https://repo.maven.apache.org/maven2/org/json/json/20250107/json-20250107.jar
fi
if [[ ! -s "$KXML" ]]; then
  curl -fsSLo "$KXML" https://repo.maven.apache.org/maven2/net/sf/kxml/kxml2/2.3.0/kxml2-2.3.0.jar
fi
SRC=../app/src/main/java/dev/lumen/chat
java -cp "$KOTLIN/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 1.8 \
  -classpath "$KOTLIN/stdlib.jar:$JSON:$KXML:$SDK/android-35/android.jar" \
  jvm/android/*.kt jvm/AttachmentChecks.kt "$SRC/Data.kt" "$SRC/PartialGenerationJournal.kt" "$SRC/ChatStatePolicy.kt" "$SRC/ConfirmedFileCommit.kt" "$SRC/Attachment.kt" -d .tmp/attachment.jar
python3 make_fixtures.py .tmp/fixtures
mkdir -p .tmp/java
java -Djava.io.tmpdir="$PWD/.tmp/java" -cp ".tmp/attachment.jar:$KOTLIN/stdlib.jar:$JSON:$KXML:$SDK/android-35/android.jar" \
  dev.lumen.chat.AttachmentChecksKt .tmp/fixtures
