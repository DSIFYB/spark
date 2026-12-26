#!/usr/bin/env bash
# Offline only. Fresh output folder per run; no source overlays.
set -euo pipefail
cd "$(dirname "$0")/../.."
base=$(realpath "${1:?exact 4.0.8 JAR}")
app=$(realpath "${2:?exact candidate JAR}")
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
mkdir -p out/qa; R=$(mktemp -d "$PWD/out/qa/layout410.XXXXXXXX"); echo "Output: $R"
P="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for j in vendor/*.jar; do P+=":$PWD/$j"; done
sha256sum "$base" "$app"
python3 qa/complex401/course.py "$R"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$app" -classpath "$app:$P" qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/live/host/{HostXml,SmokeAdapters}.kt qa/layout410/Checks.kt -d "$R/tests.jar"
java -Xmx256m -cp "$R/tests.jar:$base:$P" dev.lumen.chat.ChecksKt "$R" base
java -Xmx256m -cp "$R/tests.jar:$app:$P" dev.lumen.chat.ChecksKt "$R" current
soffice -env:UserInstallation="file://$R/office-profile" --headless --convert-to pdf --outdir "$R" "$R/course.docx" "$R/letter.docx" "$R/flow.docx"
python3 qa/layout410/inspect_layout.py "$R"
