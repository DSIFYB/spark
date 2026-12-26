#!/usr/bin/env bash
# Additional offline checks, outside the 13 original scenarios.
set -euo pipefail
umask 077
R=$(realpath "${1:?pass gate preflight run directory}")
T=${LUMEN_TOOLCHAIN:?}
cd "$(dirname "$0")/../.."
sha256sum --quiet -c "$R/frozen.sha256"
CP=$(cat "$R/classpath")
O=$(mktemp -d "$R/complex.XXXXXXXX")
echo "Output: $O"
python3 -B qa/complex401/test_metrics.py
python3 qa/complex401/course.py "$O"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$R/app.jar,$R/tests.jar" -classpath "$CP" qa/complex401/Checks.kt -d "$O/test.jar"
java -cp "$O/test.jar:$CP" dev.lumen.chat.ChecksKt "$O"
cp qa/live/acceptance/replay/V03.widget.txt "$O"
java -cp "$CP" dev.lumen.chat.VisualWrapKt "$O"
bash qa/complex401/doc.sh "$O"
python3 -Bu qa/complex401/visual.py "$O"
bash qa/complex401/game.sh "$O"
(cd "$O" && sha256sum Orbit.zip Orbit-test.apk Pendulum.docx Pendulum.pdf V02*.png V03*.png > SHA256SUMS)
sha256sum --quiet -c "$R/frozen.sha256"
echo "PASS additional offline checks"
