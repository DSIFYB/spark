#!/usr/bin/env bash
# Exact app JARs only; synthetic disk fixtures and provider replies. No Samsung/API claim.
set -euo pipefail
qa="$(cd -- "$(dirname -- "$0")"&&pwd)"
project="$(cd -- "$qa/../.."&&pwd)"
baseline="$(realpath "${1:?released 3.0 beta1 JAR}")"
candidate="$(realpath "${2:?exact candidate JAR}")"
tc="$(realpath "${LUMEN_TOOLCHAIN:-$project/../spark-toolchain}")"
work="${CRITIC_OUTPUT_DIR:-$(mktemp -d)}"; mkdir -p "$work"
if [[ -z "${CRITIC_OUTPUT_DIR:-}" ]];then trap 'rm -rf "$work"' EXIT;fi
sha256sum "$baseline" "$candidate"
printf '%s  %s\n' b5d382f5bee5361a0a52154fcd40c31ebfed904cb7793b029ed8c7f366993a18 "$baseline" | sha256sum -c
deps="$tc/compiler/stdlib.jar:$tc/api-test-json.jar:$tc/sdk/android-35/android.jar:$tc/pdf/extracted/classes.jar:$tc/pdf/bcprov.jar:$tc/pdf/bcpkix.jar:$tc/pdf/bcutil.jar"
compile() {
    local app="$1" out="$2"
    shift 2
    java -Xmx1g -cp "$tc/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
        -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$app" -classpath "$app:$deps" \
        "$project"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$project/qa/unified-critic/LegacyFixture.kt" "$@" -d "$out"
}
compile "$baseline" "$work/baseline-seed.jar"
mkdir -p "$work/beta1-state"
java -Xmx96m -cp "$work/baseline-seed.jar:$baseline:$deps" dev.lumen.chat.LegacyFixtureKt seed "$work/beta1-state" standalone
rm -r "$work/beta1-state/picked"
compile "$candidate" "$work/candidate-probe.jar" "$qa/SingleChat301Probe.kt"
classpath="$work/candidate-probe.jar:$candidate:$deps"
java -Xmx96m -cp "$classpath" dev.lumen.chat.SingleChat301ProbeKt send "$work/beta1-state"
java -Xmx96m -cp "$classpath" dev.lumen.chat.SingleChat301ProbeKt restart "$work/beta1-state"
