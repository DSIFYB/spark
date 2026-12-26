#!/usr/bin/env bash
# Builds independent Android shared libraries only. Never fetches an SDK/NDK/Rust target.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.."; pwd)"
if [[ -n "${SPARK_RUST_BIN:-}" ]]; then export PATH="$SPARK_RUST_BIN:$PATH"; fi
command -v cargo >/dev/null || { echo 'Rust/Cargo must already be installed'; exit 2; }
command -v rustc >/dev/null
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
[[ -n "$NDK" && -f "$NDK/source.properties" ]] || { echo 'Android NDK not installed/configured; set ANDROID_NDK_HOME. No automatic download.'; exit 2; }
LLVM="$NDK/toolchains/llvm/prebuilt/${SPARK_NDK_HOST_TAG:-linux-x86_64}"
[[ -f "$LLVM/sysroot/usr/include/jni.h" ]] || { echo 'NDK JNI sysroot not found'; exit 2; }
# Fail before any partial Android build if either ABI is absent.
for target in aarch64-linux-android x86_64-linux-android; do
  std="$(rustc --print target-libdir --target "$target")"
  compgen -G "$std/libstd-*.rlib" >/dev/null || { echo "Missing official Rust target $target; install explicitly first"; exit 2; }
  [[ -x "$LLVM/bin/${target}26-clang" ]] || { echo "Missing NDK API26 clang for $target"; exit 2; }
done
export CARGO_HOME="${CARGO_HOME:-$ROOT/target/cargo-home}"
cd "$ROOT"
for target in aarch64-linux-android x86_64-linux-android; do
  case "$target" in
    aarch64-linux-android) abi=arm64-v8a; linker_env=CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER ;;
    x86_64-linux-android) abi=x86_64; linker_env=CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER ;;
  esac
  clang="$LLVM/bin/${target}26-clang"
  env "$linker_env=$clang" cargo build --target "$target" --release --locked --offline
  out="$ROOT/target/android-jni/$abi"; mkdir -p "$out"
  "$clang" -shared -fPIC -O2 -Wall -Wextra -Werror -fvisibility=hidden \
    -I "$LLVM/sysroot/usr/include" -I "$ROOT/include" "$ROOT/android/jni/spark_calculator_jni.c" \
    "$ROOT/target/$target/release/libspark_calculator.a" -llog -landroid -ldl -lm \
    -Wl,--no-undefined,--exclude-libs,ALL,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384,-soname,libspark_calculator_jni.so \
    -o "$out/libspark_calculator_jni.so"
  # Keep the deployable binary small; only unneeded/debug symbols are stripped.
  "$LLVM/bin/llvm-strip" --strip-unneeded "$out/libspark_calculator_jni.so"
  "$LLVM/bin/llvm-readelf" -h -l "$out/libspark_calculator_jni.so"
  "$LLVM/bin/llvm-nm" --dynamic --defined-only "$out/libspark_calculator_jni.so" | grep ' Java_dev_lumen_chat_NativeCalculator_nativeEvaluate$'
  "$LLVM/bin/llvm-nm" --dynamic --defined-only "$out/libspark_calculator_jni.so" | grep ' JNI_OnLoad$'
  sha256sum "$out/libspark_calculator_jni.so"
done

python3 "$ROOT/android/verify_android_libs.py" "$ROOT/target/android-jni" "$LLVM/bin"
