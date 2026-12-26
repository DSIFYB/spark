#!/usr/bin/env bash
# Small end-to-end gates against the exact compiled app.jar, no live API, no phone claim.
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
APP="$(realpath "$1")";JSON="$TC/api-test-json.jar"; CP="$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar"
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark140-final.XXXXXX")";trap 'rm -rf "$TEMP"' EXIT
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" \
 jvm/android/{Context,Cursor,Uri,AtomicFile}.kt jvm/{WorkCoding140Checks,WeatherCompound131Checks,CodingPreview140Checks,Acceptance130ChatChecks}.kt \
 -d "$TEMP/checks.jar"
for suite in WorkCoding140Checks WeatherCompound131Checks CodingPreview140Checks Acceptance130ChatChecks; do
  java -cp "$TEMP/checks.jar:$APP:$CP" "dev.lumen.chat.${suite}Kt"
done
