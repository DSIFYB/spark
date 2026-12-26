#!/usr/bin/env bash
# Exact offline export regression. Usage: base.jar v4-overlay.jar final-overlay.jar empty-output-dir
set -euo pipefail
H="$(cd "$(dirname "$0")"&&pwd)"
APP="$(cd "$H/../../.."&&pwd)"
T="$(realpath "${LUMEN_TOOLCHAIN:-$APP/../spark-toolchain}")"
BASE="$(realpath "${1:?base JAR}")"; V4="$(realpath "${2:?v4 overlay}")"; FINAL="$(realpath "${3:?final overlay}")"
OUT="$(realpath -m "${4:?empty output directory}")"
mkdir -p "$OUT"
[[ -z "$(ls -A "$OUT")" ]]
P="$APP/app/src/main/java/dev/lumen/chat"
CP="$FINAL:$V4:$BASE:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:$(printf '%s:' "$APP"/vendor/*.jar)"
sha256sum "$BASE" "$V4" "$FINAL"
FIXTURE="$APP/qa/live/format_docs/fixtures/source.txt"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$BASE,$V4,$FINAL" -classpath "$CP" \
"$APP"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$P"/{DocumentStructure,ArtifactStore,ChatArtifact}.kt \
"$H"/{HostXml,SmokeAdapters,DocxLayoutChecks}.kt -d "$OUT/check.jar"
BASE_CP="$BASE:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$BASE" -classpath "$BASE_CP" "$H/DocxLayoutBaseline.kt" -d "$OUT/baseline.jar"
java -cp "$OUT/baseline.jar:$BASE_CP" dev.lumen.chat.DocxLayoutBaselineKt "$FIXTURE" "$OUT/baseline-default.docx"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.DocxLayoutChecksKt "$OUT" "$FIXTURE"
# The scorer intentionally exits nonzero because this is not a real API turn.
python "$APP/qa/live/format_docs/score.py" "$OUT" >"$OUT/scorer.log" || true
python - "$OUT/score.json" <<'PY'
import json,sys
x=json.load(open(sys.argv[1]));checks=x['supported_requirements'];style=x['unsupported_by_current_fixed_exporter']
export={k:v for k,v in checks.items() if k not in ('committed_runtime','both_attachments_actually_read_or_searched')}
assert all(export.values()) and len(style)==3 and all(style.values()),(export,style)
print(f"PASS {sum(export.values())}/{len(export)} controlled export checks, {sum(style.values())}/3 layout controls. No model/runtime claims.")
PY
