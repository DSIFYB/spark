#!/usr/bin/env bash
# Exact app JAR only: compile independent fixtures/stubs, never app production sources.
set -euo pipefail
crit="$(realpath "$(dirname "$0")")/jvm"
cd "$crit/../.."
app="$(realpath "$1")"
expected="$2"
tc="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
c="$tc/compiler"
cp="$app:$c/stdlib.jar:$tc/api-test-json.jar:$tc/sdk/android-35/android.jar"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
printf '%s  %s\n' "$expected" "$app" | sha256sum -c
unzip -tq "$app"
java -Xmx1g -cp "$c/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$cp" -Xfriend-paths="$app" \
  qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$crit/BatchWebAcceptance.kt" "$crit/SettingsResponsiveAcceptance.kt" \
  qa/jvm/{Spark230DocumentSelectionChecks,WeatherCancellationChecks,WorkTeam230Checks,WorkHelperCardProjectionChecks,InlineWidgetPresentation221Checks,InlineWidgetChecks}.kt \
  -d "$out/check.jar"
jcp="$out/check.jar:$cp"
java -cp "$jcp" dev.lumen.chat.BatchWebAcceptanceKt
java -cp "$jcp" dev.lumen.chat.Spark230DocumentSelectionChecksKt "$out"
if command -v pandoc >/dev/null 2>&1; then
  for v in 1 2; do
    pandoc -f docx -t html --mathml "$out/prompt-analysis-v$v.docx" > "$out/doc$v.html"
    grep -q '11. Передача результата' "$out/doc$v.html"
  done
  echo 'PASS independent Pandoc reader opens both exact built DOCX versions through the last chapter'
fi
java -cp "$jcp" dev.lumen.chat.WeatherCancellationChecksKt
java -cp "$jcp" dev.lumen.chat.WorkTeam230ChecksKt
java -cp "$jcp" dev.lumen.chat.WorkHelperCardProjectionChecksKt
java -cp "$jcp" dev.lumen.chat.SettingsResponsiveAcceptanceKt
java -cp "$jcp" dev.lumen.chat.InlineWidgetPresentation221ChecksKt
java -cp "$jcp" dev.lumen.chat.InlineWidgetChecksKt "$out"
node qa/inline_widget_vm_checks.cjs "$out/overlap.html" "$out/quotes.html" app/src/main/java/dev/lumen/chat/InlineWidgets.kt
printf '%s  %s\n' "$expected" "$app" | sha256sum -c
