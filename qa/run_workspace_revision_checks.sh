#!/usr/bin/env bash
# Production workspace state machine on JVM; only synthetic results, no Android view or provider.
set -euo pipefail
cd "$(dirname "$0")"
TOOLCHAIN="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SPARK_QA_PDF_CP="${TOOLCHAIN}/pdf/extracted/classes.jar:${TOOLCHAIN}/pdf/bcprov.jar:${TOOLCHAIN}/pdf/bcpkix.jar:${TOOLCHAIN}/pdf/bcutil.jar"
K="$TOOLCHAIN/compiler"
SDK="$TOOLCHAIN/sdk/android-35/android.jar"
JSON="${LUMEN_ORG_JSON_JAR:-$PWD/.tmp/org.json-20250107.jar}"
mkdir -p .tmp
if [[ ! -s "$JSON" ]]; then
  curl -fsSLo "$JSON" https://repo.maven.apache.org/maven2/org/json/json/20250107/json-20250107.jar
fi
SRC=../app/src/main/java/dev/lumen/chat
java -cp "$K/*:$SPARK_QA_PDF_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 \
  -classpath "$K/stdlib.jar:$SDK:$JSON:$SPARK_QA_PDF_CP" \
  jvm/WorkspaceRevisionChecks.kt "$SRC"/{WorkspaceActivity,ArtifactStore,DocumentStructure,Data,Attachment,Api,Reasoning,ConfirmedFileCommit,ApiWireJson,NativeToolContract,DocumentExportVerification,ChatStatePolicy,PartialGenerationJournal,ApiCall,ApiDeadline,ApiDiagnostics,PdfReadback,ExportStaging}.kt \
  -d .tmp/workspace.jar
java -cp ".tmp/workspace.jar:$K/stdlib.jar:$SDK:$JSON:$SPARK_QA_PDF_CP" dev.lumen.chat.WorkspaceRevisionChecksKt
