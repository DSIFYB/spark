#!/usr/bin/env bash
# Exact app JAR acceptance; add --source to exercise just the changed Work core on the base JAR.
set -euo pipefail
cd "$(dirname "$0")/.."
TC="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
APP="$(realpath "${1:-out/work/app.jar}")"
JSON="$TC/api-test-json.jar"
SRC=app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-team230.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$APP:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar"
PATCH=()
if [[ "${2:-}" == --source ]]; then
    PATCH=("$SRC"/{WorkRunner,WorkHelperCardProjection,WorkCodingPolicy,WorkCodingJournal,WorkDocumentTools,DocumentToolProtocol,WorkInputSources,DocumentAccess,Attachment}.kt)
fi
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP:$SPARK_QA_PDF_CP" -Xfriend-paths="$APP" \
 qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/{WorkTeam230Checks,WorkHelperCardProjectionChecks}.kt \
 "${PATCH[@]}" -d "$OUT/team.jar"
java -cp "$OUT/team.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.WorkTeam230ChecksKt
java -cp "$OUT/team.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.WorkHelperCardProjectionChecksKt
