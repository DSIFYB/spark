#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
R=$(realpath "${1:?gate run directory}")
T=${LUMEN_TOOLCHAIN:?}
O=$(mktemp -d "$R/files.XXXXXXXX")
echo "Output: $O"
CP=$(cat "$R/classpath")
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$R/app.jar,$R/tests.jar" -classpath "$CP" qa/410/Files41.kt -d "$O/verify.jar"
python3 qa/complex401/course.py "$O"
java -cp "$O/verify.jar:$CP" dev.lumen.chat.Files41Kt "$O" "${SPARK_QJS_HOST:-$R/qjs}"
XDG_CACHE_HOME="$O/cache" soffice -env:UserInstallation="file://$O/office" --headless --convert-to pdf --outdir "$O" "$O"/*.docx
python3 -Bu qa/410/verify.py "$O"
(cd "$O" && sha256sum *.docx *.pdf Game.html Game.zip > SHA256SUMS)
