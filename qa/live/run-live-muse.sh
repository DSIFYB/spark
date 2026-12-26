#!/usr/bin/env bash
# Real test only, strictly fixed Lachuga endpoint and explicit allowlisted test model. Credential from stdin.
set -euo pipefail
umask 077
cd "$(dirname "$0")/../.."
BASE="$(realpath "${1:?exact 3.0.2 app.jar}")"; shift
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
CP="$BASE:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:vendor/okhttp-4.12.0.jar:vendor/okio-jvm-3.6.0.jar:vendor/jsoup-1.24.1.jar"
sha256sum "$BASE"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$BASE" -classpath "$CP" qa/live/LiveMuseChecks.kt app/src/main/java/dev/lumen/chat/{GenerationState,ModelToolProtocol,SparkHarnessInstructions,RouteIntent,WeatherCityRanking,ChatArtifact,CodingToolProtocol,WidgetProtocol,StreamPresentation}.kt -d "$OUT/check.jar"
java -Xmx192m -cp "$OUT/check.jar:$CP" dev.lumen.chat.LiveMuseChecksKt "$@"
