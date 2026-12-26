#!/usr/bin/env bash
# Exact app JAR when supplied; helper-only overlay uses released 3.0 baseline.
set -euo pipefail
cd "$(dirname "$0")/../.."
app="$(realpath "${1:?expected app JAR}")"
mode="${2:-candidate}"
tc="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
cp="$app:$tc/compiler/stdlib.jar:$tc/api-test-json.jar:$tc/sdk/android-35/android.jar"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
base=qa/quality-critic
sources=()
case "$mode" in
  baseline) sources+=("$base/WorkContextRunner301.kt"); cls=WorkContextRunner301 ;;
  overlay) sources+=("$base/WorkContextSupplement301.kt" app/src/main/java/dev/lumen/chat/WorkContextSupplement.kt); cls=WorkContextSupplement301 ;;
  candidate) sources+=("$base/WorkContextRunner301.kt" "$base/WorkContextSupplement301.kt"); cls=WorkContextRunner301 ;;
  *) exit 2 ;;
esac
java -Xmx1g -cp "$tc/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$app" -classpath "$cp" \
  qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "${sources[@]}" -d "$tmp/check.jar"
java -Xmx192m -cp "$tmp/check.jar:$cp" "dev.lumen.chat.${cls}Kt" "$mode"
if [[ "$mode" == candidate ]]; then
  java -Xmx192m -cp "$tmp/check.jar:$cp" dev.lumen.chat.WorkContextSupplement301Kt
fi
