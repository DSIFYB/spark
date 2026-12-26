#!/usr/bin/env bash
set -euo pipefail
qa="$(cd -- "$(dirname -- "$0")"&&pwd)"
project="$(cd -- "$qa/../.."&&pwd)"
baseline="$(realpath "${1:?exact 2.8.2 JAR required}")"
candidate="$(realpath "${2:?exact candidate JAR required}")"
tc="$(realpath "${LUMEN_TOOLCHAIN:-$project/../spark-toolchain}")"
work="${CRITIC_OUTPUT_DIR:-$(mktemp -d)}"; mkdir -p "$work"
if [[ -z "${CRITIC_OUTPUT_DIR:-}" ]];then trap 'rm -rf "$work"' EXIT;fi
sha256sum "$baseline" "$candidate"
printf '%s  %s\n' d568bf4f666edfcdbd0a05b2fa814037dce224b43abd328345dbd424ff52de8c "$baseline" | sha256sum -c
deps="$tc/compiler/stdlib.jar:$tc/api-test-json.jar:$tc/sdk/android-35/android.jar:$tc/pdf/extracted/classes.jar:$tc/pdf/bcprov.jar:$tc/pdf/bcpkix.jar:$tc/pdf/bcutil.jar"
compile() {
  local lib="$1" out="$2"
  shift 2
  java -Xmx1g -cp "$tc/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$lib" -classpath "$lib:$deps" \
    "$project"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$qa/LegacyFixture.kt" "$@" -d "$out"
}
compile "$baseline" "$work/seed.jar"
for kind in linked standalone ; do
  mkdir -p "$work/$kind"
  java -Xmx96m -cp "$work/seed.jar:$baseline:$deps" dev.lumen.chat.LegacyFixtureKt seed "$work/$kind" "$kind"
  # The candidate process uses its own exact JAR and local shims only.
  rm -r "$work/$kind/picked"
done
compile "$candidate" "$work/candidate-probe.jar" "$qa/UnifiedProbe.kt"
classpath="$work/candidate-probe.jar:$candidate:$deps"
for kind in linked standalone ; do
  java -Xmx96m -cp "$classpath" dev.lumen.chat.UnifiedProbeKt check "$work/$kind"
done
java -Xmx96m -cp "$classpath" dev.lumen.chat.UnifiedProbeKt send "$work/linked"
java -Xmx96m -cp "$classpath" dev.lumen.chat.UnifiedProbeKt restart "$work/linked"
