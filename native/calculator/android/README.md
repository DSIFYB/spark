# Android JNI calculator implementation

- `jni/spark_calculator_jni.c`: JNI entry point for `dev.lumen.chat.NativeCalculator`, byte arrays only. Copies at most 4096 input bytes immediately; strict Rust UTF-8 validation; one evaluation into fixed 512-byte output; no modified UTF-8, direct JVM-memory pin, foreign pointer retention, arbitrary evaluation, file or network access. Exceptions from JNI allocation/copy propagate rather than being swallowed.
- `kotlin/dev/lumen/chat/NativeCalculator.kt`: typed client. Strict UTF-16→UTF-8 conversion with `REPORT`, byte limits both before and after encode, strict native output decode/schema, explicit `native_unavailable`/protocol errors. Numerator and denominator remain strings; decimal preview uses `≈` only if truncated. No API key, model tool calling, chat persistence or UI.
- JNI bridge statically links the Rust core into a single `libspark_calculator_jni.so`; no `jni` crate or dependency downloads. Kotlin loads only the packaged fixed library name.

## Host smoke
Requires a Linux host JDK's official `jni.h` and platform `jni_md.h`, gcc, Rust/Cargo, Java, and pinned Kotlin compiler + org.json jar.

```sh
export SPARK_RUST_BIN=/path/to/rust/bin
export SPARK_JNI_INCLUDE=/path/to/jdk/include
export SPARK_JNI_MD_INCLUDE=/path/to/jdk/include/linux
export LUMEN_TOOLCHAIN=/path/to/pinned/kotlin/toolchain
bash android/run_host_jni_smoke.sh
```

This invokes the actual Kotlin `external` method in a real host JVM, calls Rust via JNI C, checks valid arithmetic, malformed UTF-16/UTF-8, direct JNI null/oversized bytes, explicit unavailable state, and concurrent calls. Host x86_64 `.so` is NOT an Android shared library.

## Android native build (no auto-download)
Requires official Android NDK (Linux x86_64 host by default), API 26 clang/sysroot, and installed Rust standard-library targets `aarch64-linux-android`, `x86_64-linux-android`. `rustc --print target-libdir` alone is not proof: script verifies libstd files.

```sh
export ANDROID_NDK_HOME=/path/to/ndk
export SPARK_RUST_BIN=/path/to/rust/bin
bash android/build_android_jni.sh
```

Sources output separate `target/android-jni/arm64-v8a/` and `x86_64/` libraries. See ../ANDROID-INTEGRATION.md for copying verified builds into the app. Link requests 16 KiB max page alignment; verifier checks ELF LOAD alignments and API/ABI/symbols. APK zip alignment, actual Android loader support and on-device arithmetic/latency remain distinct checks. Appropriate NDK Rust ABI targets must be provisioned explicitly; this script never downloads them.

**Current boundaries:** actual Android ARM64/x86_64 NDK builds and ELF checks pass. No Android ART/physical Samsung execution or mobile-performance measurement was performed.
