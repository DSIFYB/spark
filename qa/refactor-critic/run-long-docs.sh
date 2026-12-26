#!/usr/bin/env bash
set -euo pipefail
qa="$(cd -- "$(dirname -- "$0")"&&pwd)"
project="$(cd -- "$qa/../.."&&pwd)"
jar="$(realpath "${1:?exact JAR required}")"
mode="${2:-candidate}"
toolchain="$(realpath "${LUMEN_TOOLCHAIN:-$project/../spark-toolchain}")"
kxml="${LUMEN_KXML_JAR:-/tmp/spark-refactor-kxml2-2.3.0.jar}"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
expected="$(sha256sum "$jar"|cut -d' ' -f1)"
printf '%s  %s\n' "$expected" "$jar" | sha256sum -c
python3 "$qa/make-long-doc-fixtures.py" "$work/sources"
cp="$jar:$toolchain/compiler/stdlib.jar:$toolchain/api-test-json.jar:$kxml:$toolchain/sdk/android-35/android.jar"
cp="$cp:$toolchain/pdf/extracted/classes.jar:$toolchain/pdf/bcprov.jar:$toolchain/pdf/bcpkix.jar:$toolchain/pdf/bcutil.jar"
candidate=()
if [[ "${CRITIC_ARTIFACT_OVERLAY:-0}" == 1 ]]; then
    echo "Diagnostic: ChatArtifact.kt source overlay (not exact combined candidate)"
    candidate+=("$project/app/src/main/java/dev/lumen/chat/ChatArtifact.kt")
fi
entry=LongDocumentCriticKt
if [[ "$mode" != baseline ]]; then candidate+=("$qa/LongDocumentCandidate.kt" "$qa/LongWorkCandidate.kt" "$qa/DocumentPrivacyCritic.kt");entry=LongDocumentCandidateKt;fi
java -Xmx1g -cp "$toolchain/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$jar" -classpath "$cp" \
 "$project"/qa/jvm/android/{Context,Cursor,Uri,Xml,AtomicFile}.kt \
 "$qa"/{PdfLogStub,PdfAssetLoaderCritic,PdfGeometryCritic,LongDocumentCritic}.kt "${candidate[@]}" -d "$work/checks.jar"
status=0
java -Xmx96m -Dcritic.pdfassets="$toolchain/pdf/extracted/assets" -cp "$work/checks.jar:$cp" "dev.lumen.chat.$entry" "$work/sources" "$mode" || status=1
if [[ "$mode" != baseline ]]; then
    java -Xmx96m -Dcritic.pdfassets="$toolchain/pdf/extracted/assets" -cp "$work/checks.jar:$cp" dev.lumen.chat.LongWorkCandidateKt "$work/sources" || status=1
    java -Xmx96m -cp "$work/checks.jar:$cp" dev.lumen.chat.DocumentPrivacyCriticKt candidate || status=1
fi
printf '%s  %s\n' "$expected" "$jar" | sha256sum -c
exit "$status"
