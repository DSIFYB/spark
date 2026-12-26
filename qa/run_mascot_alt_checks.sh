#!/usr/bin/env bash
# Exact production JAR: pure geometry and preference/asset entry points using
# isolated host-only Android test doubles, never the Android UI runtime.
set -euo pipefail
cd "$(dirname "$0")/.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
APP=$(realpath "${1:-out/work/app.jar}")
mkdir -p out/qa
R=$(mktemp -d "$PWD/out/qa/mascot-alt.XXXXXXXX")
CP="$APP:$T/compiler/stdlib.jar:$T/sdk/android-35/android.jar"
sha256sum "$APP"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$APP" -classpath "$CP" \
    qa/mascot-alt/android/*.kt qa/mascot-alt/SparkMascotChoiceChecks.kt qa/jvm/SparkAlternateMascotChecks.kt -d "$R/checks.jar"
java -cp "$R/checks.jar:$CP" dev.lumen.chat.SparkAlternateMascotChecksKt
for step in write restore classic; do
    java -cp "$R/checks.jar:$CP" dev.lumen.chat.SparkMascotChoiceChecksKt "$R/prefs" "$PWD/app/src/main/assets" "$step"
done
java -cp "$R/checks.jar:$CP" dev.lumen.chat.SparkMascotChoiceChecksKt "$R/prefs" "$R/missing" missing
python3 qa/mascot_alt_source_checks.py "${2:-}"
