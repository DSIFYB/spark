#!/usr/bin/env bash
# Produce host QA and/or Android worker libraries without fetching dependencies.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
OUTPUT="${2:?destination required}"
mkdir -p "$OUTPUT"
OUTPUT="$(realpath "$OUTPUT")"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
cd "$ROOT/vendor"
printf '%s  %s\n' b376e839b322978313d929fd20663b11ba58b75df5a46c126dd19ea2fa70ad2a quickjs-2026-06-04.tar.xz | sha256sum -c
tar -xJ -C "$TMP" -f quickjs-2026-06-04.tar.xz
Q="$TMP/quickjs-2026-06-04"
patch --batch --forward -d "$Q" -p1 < "$ROOT/vendor/0001-unsigned-opcode-pack.patch"
SOURCES=("$Q"/{quickjs,dtoa,libregexp,libunicode,cutils}.c)
FLAGS=(-shared -fPIC -O2 -D_GNU_SOURCE -DCONFIG_VERSION=\"2026-06-04\" -fvisibility=hidden -I "$Q")
SONAME=libspark_quickjs_jni.so
case "${1:?--host or --android required}" in
  --host)
    J="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")}"
    if [[ -f "$J/include/jni.h" ]]; then
      JNI=(-I "$J/include" -I "$J/include/linux")
    elif [[ -f "${SPARK_JNI_HEADER:-}" ]]; then
      # JNI ABI header from a modern NDK works with host HotSpot. Copy just
      # this VM-neutral header; NEVER give host GCC the Android sysroot.
      mkdir -p "$TMP/jni"
      cp "$SPARK_JNI_HEADER" "$TMP/jni/jni.h"
      JNI=(-I "$TMP/jni")
    else
      echo 'Host QA requires JDK headers or SPARK_JNI_HEADER=<NDK jni.h>.' >&2; exit 2
    fi
    "${CC:-cc}" "${FLAGS[@]}" "${JNI[@]}" \
      "$ROOT/spark_quickjs.c" "${SOURCES[@]}" \
      -Wl,--no-undefined,-z,relro,-z,now,-z,noexecstack,-soname,"$SONAME" -lm -pthread -o "$OUTPUT/$SONAME"
    ;;
  --android)
    NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
    [[ -n "$NDK" && -f "$NDK/source.properties" ]] || { echo 'Set ANDROID_NDK_HOME to an installed official NDK (tested r30).' >&2; exit 2; }
    LLVM="$NDK/toolchains/llvm/prebuilt/${SPARK_NDK_HOST_TAG:-linux-x86_64}"
    for target in aarch64-linux-android x86_64-linux-android; do
      case "$target" in
        aarch64-linux-android) abi=arm64-v8a ;;
        x86_64-linux-android) abi=x86_64 ;;
      esac
      mkdir -p "$OUTPUT/$abi"
      "$LLVM/bin/${target}26-clang" "${FLAGS[@]}" \
        "$ROOT/spark_quickjs.c" "${SOURCES[@]}" \
        -Wl,--no-undefined,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384,-soname,"$SONAME" -lm -o "$OUTPUT/$abi/$SONAME"
      "$LLVM/bin/llvm-strip" --strip-unneeded "$OUTPUT/$abi/$SONAME"
      "$LLVM/bin/llvm-nm" --dynamic --defined-only "$OUTPUT/$abi/$SONAME" | grep ' Java_dev_lumen_chat_NativeQuickJs_evalRaw$'
      "$LLVM/bin/llvm-readelf" -d "$OUTPUT/$abi/$SONAME" | grep NEEDED
      sha256sum "$OUTPUT/$abi/$SONAME"
    done
    ;;
  *) exit 2 ;;
esac
