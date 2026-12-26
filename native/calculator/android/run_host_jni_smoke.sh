#!/usr/bin/env bash
# Real Linux host JNI smoke. It never uses an Android device, API, or network.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.."; pwd)"
if [[ -n "${SPARK_RUST_BIN:-}" ]]; then export PATH="$SPARK_RUST_BIN:$PATH"; fi
command -v cargo >/dev/null
command -v rustc >/dev/null
command -v gcc >/dev/null
command -v java >/dev/null
export CARGO_HOME="${CARGO_HOME:-$ROOT/target/cargo-home}"
JNI="${SPARK_JNI_INCLUDE:-${JAVA_HOME:-}/include}"
MD="${SPARK_JNI_MD_INCLUDE:-$JNI/linux}"
[[ -f "$JNI/jni.h" ]] || { echo 'Set SPARK_JNI_INCLUDE to an official JDK JNI include directory.'; exit 2; }
[[ -f "$MD/jni_md.h" ]] || { echo 'Set SPARK_JNI_MD_INCLUDE to the platform JNI header directory.'; exit 2; }
TC="${LUMEN_TOOLCHAIN:?Set LUMEN_TOOLCHAIN to the pinned Kotlin compiler folder}"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
[[ -s "$JSON" && -s "$TC/compiler/stdlib.jar" ]] || { echo 'Pinned Kotlin/JSON tooling unavailable'; exit 2; }
OUT="$ROOT/target/host-jni"; mkdir -p "$OUT/missing"
cd "$ROOT"
cargo build --release --locked --offline
gcc -shared -fPIC -O2 -Wall -Wextra -Werror -fvisibility=hidden \
 -I "$JNI" -I "$MD" -I "$ROOT/include" "$ROOT/android/jni/spark_calculator_jni.c" \
 "$ROOT/target/release/libspark_calculator.a" -ldl -lpthread -lm \
 -Wl,--no-undefined,--exclude-libs,ALL,-z,relro,-z,now,-z,noexecstack \
 -o "$OUT/libspark_calculator_jni.so"
nm -D --defined-only "$OUT/libspark_calculator_jni.so" | grep ' Java_dev_lumen_chat_NativeCalculator_nativeEvaluate$'
nm -D --defined-only "$OUT/libspark_calculator_jni.so" | grep ' JNI_OnLoad$'
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 -classpath "$TC/compiler/stdlib.jar:$JSON" \
 "$ROOT/android/kotlin/dev/lumen/chat/NativeCalculator.kt" "$ROOT/android/tests/NativeCalculatorSmoke.kt" -d "$OUT/smoke.jar"
CP="$OUT/smoke.jar:$TC/compiler/stdlib.jar:$JSON"
java -Djava.library.path="$OUT" -cp "$CP" dev.lumen.chat.NativeCalculatorSmokeKt
java -Djava.library.path="$OUT/missing" -cp "$CP" dev.lumen.chat.NativeCalculatorSmokeKt --missing
sha256sum "$OUT/libspark_calculator_jni.so"
file "$OUT/libspark_calculator_jni.so"
