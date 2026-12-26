#!/usr/bin/env bash
set -euo pipefail
qa="$(cd -- "$(dirname -- "$0")"&&pwd)"
project="$(cd -- "$qa/../.."&&pwd)"
jar="$(realpath "${1:?exact JAR required}")"
toolchain="$(realpath "${LUMEN_TOOLCHAIN:-$project/../spark-toolchain}")"
kxml="${LUMEN_KXML_JAR:-/tmp/spark-refactor-kxml2-2.3.0.jar}"
work="${CRITIC_OUTPUT_DIR:-$(mktemp -d)}";mkdir -p "$work"
if [[ -z "${CRITIC_OUTPUT_DIR:-}" ]];then trap 'rm -rf "$work"' EXIT;fi
sha256sum "$jar"
python3 "$qa/make-282-fixture.py" "$work/sources"
cp="$jar:$toolchain/compiler/stdlib.jar:$toolchain/api-test-json.jar:$kxml:$toolchain/sdk/android-35/android.jar:$toolchain/pdf/extracted/classes.jar:$toolchain/pdf/bcprov.jar:$toolchain/pdf/bcpkix.jar:$toolchain/pdf/bcutil.jar"
java -Xmx1g -cp "$toolchain/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$jar" -classpath "$cp" \
 "$project"/qa/jvm/android/{Context,Cursor,Uri,Xml,AtomicFile}.kt \
 "$qa"/{PdfLogStub,PdfAssetLoaderCritic,PdfGeometryCritic,LongDocumentCritic,Document282Critic}.kt -d "$work/checks.jar"
status=0
java -Xmx96m -Dcritic.pdfassets="$toolchain/pdf/extracted/assets" -cp "$work/checks.jar:$cp" dev.lumen.chat.Document282CriticKt "$work/sources" || status=1
if [[ -f "$work/sources/scientific-table.docx" ]];then
 SOFFICE="${SOFFICE:-/opt/codex/runtimes/codex-primary-runtime/dependencies/bin/override/soffice}"
 mkdir -p "$work/cache"; XDG_CACHE_HOME="$work/cache" "$SOFFICE" -env:UserInstallation=file://"$work/lo" --headless --convert-to pdf --outdir "$work/sources" "$work/sources/scientific-table.docx"
 python3 "$qa/check-282-table.py" "$work/sources" || status=1
else status=1;fi
exit "$status"
