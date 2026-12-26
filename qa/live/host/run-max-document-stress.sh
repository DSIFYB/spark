#!/usr/bin/env bash
set -euo pipefail
H="$(cd "$(dirname "$0")" && pwd)"
P="$(cd "$H/../../.." && pwd)"
T="$(realpath "${LUMEN_TOOLCHAIN:-$P/../spark-toolchain}")"
APP="$(realpath "${1:?exact app.jar}")"
SCENARIO="${2:---compile-only}"
OUT="${3:-$(mktemp -d)}"
mkdir -p "$OUT"
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:$(printf '%s:' "$P"/vendor/*.jar)"
overlay=()
if [[ "${SPARK_STRESS_OVERLAY:-0}" == 1 ]]; then
    # Compile exact changed sources against the supplied production base.
    for f in "$P"/app/src/main/java/dev/lumen/chat/*.kt; do
        original="$P/../spark_302/app/src/main/java/dev/lumen/chat/$(basename "$f")"
        if ! cmp -s "$f" "$original"; then overlay+=("$f"); fi
    done
fi
sha256sum "$APP" "${overlay[@]}"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
"$P"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$H"/{HostXml,SmokeAdapters,MaxDocumentStress}.kt "${overlay[@]}" -d "$OUT/max-doc-stress.jar"
echo "COMPILE_OK output=$OUT/max-doc-stress.jar"
if [[ "$SCENARIO" == "--compile-only" ]]; then exit 0; fi
if [[ "$SCENARIO" == "--preflight" ]]; then
    exec java -Xmx192m -cp "$OUT/max-doc-stress.jar:$CP" dev.lumen.chat.MaxDocumentStressKt "$SCENARIO"
fi
case "$SCENARIO" in pdf|slides);; *) exit 2;; esac
# Only Java reads credential on stdin. The resulting app receipt or host
# fallback draft never contains synthetic input secrets/private reasoning.
java -Xmx192m -cp "$OUT/max-doc-stress.jar:$CP" dev.lumen.chat.MaxDocumentStressKt "$SCENARIO" "$OUT"
if [[ "$SCENARIO" == pdf ]]; then
    python3 "$H/render-max-document-stress.py" "$OUT"
fi
