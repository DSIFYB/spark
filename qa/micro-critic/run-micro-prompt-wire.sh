#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
base="$(realpath "${1:?exact base app.jar required}")"
t="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
qa=qa/micro-critic
src=app/src/main/java/dev/lumen/chat
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
cp="$base:$t/compiler/stdlib.jar:$t/api-test-json.jar:$t/sdk/android-35/android.jar:$t/pdf/extracted/classes.jar:$t/pdf/bcprov.jar:$t/pdf/bcpkix.jar:$t/pdf/bcutil.jar"
compile() {
    java -Xmx1g -cp "$t/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
        -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$base" -classpath "$cp" "$@"
}
sha256sum "$base"
compile "$qa/MicroPromptWire.kt" -d "$out/check-base.jar"
java -Xmx192m -cp "$out/check-base.jar:$cp" dev.lumen.chat.MicroPromptWireKt base | tee "$out/base.log"
changed=()
for f in ModelToolProtocol.kt SparkHarnessInstructions.kt GenerationState.kt; do
    if ! cmp -s "$src/$f" "../spark_302/$src/$f"; then changed+=("$src/$f"); fi
done
(("${#changed[@]}")) || { echo "No changed source overlay" >&2; exit 1; }
sha256sum "${changed[@]}"
compile "$qa/MicroPromptWire.kt" "${changed[@]}" -d "$out/check-overlay.jar"
java -Xmx192m -cp "$out/check-overlay.jar:$cp" dev.lumen.chat.MicroPromptWireKt candidate | tee "$out/candidate.log"
python3 - "$out/base.log" "$out/candidate.log" <<'PY'
import re,sys
def wire(path):
    return {k: (list(map(int,n.split(','))),h) for k,n,h in re.findall(r'WIRE (\w+) system_utf8=([0-9,]+) nonsystem_sha256=([a-f0-9,]+)',open(path).read())}
base, cand = map(wire,sys.argv[1:])
assert base.keys() == cand.keys() and base
for k in base:
    old,oh=base[k]; new,nh=cand[k]
    assert oh==nh, f"{k}: writes differ apart from system text"
    assert len(old)==len(new) and all(a>=b for a,b in zip(old,new)), f"{k}: increased context"
    print(f"DIFF {k}: system UTF-8 bytes {old} -> {new}; identical remaining wire payloads")
PY
