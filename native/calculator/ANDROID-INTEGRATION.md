# Spark 1.0: local Rust calculator Android build
This crate is built into two genuine Android JNI libraries. It does not call an API or evaluate arbitrary code. It accepts a bounded arithmetic expression and returns exact reduced rational values in the signed i128 range, or a typed error. Decimal previews are exact where terminating or truncated toward zero at 24 digits with an accuracy flag. No symbolic math, trigonometric functions, variables or arbitrary precision. No dead code or Kotlin/emulated fallback is used for calculation.

## Pinned toolchain and official provenance
- Rust/Cargo 1.85.1, official rustc/rust-std/cargo host components (hashes in toolchain-sha256.txt).
- Rust official Android std targets 1.85.1:
  - https://static.rust-lang.org/dist/rust-std-1.85.1-aarch64-linux-android.tar.xz — SHA-256 3a165858f18b13d5eeed93a57c7c658f4a7ab03ce3e47239e932a59d1b2b454f
  - https://static.rust-lang.org/dist/rust-std-1.85.1-x86_64-linux-android.tar.xz — SHA-256 f0f26eedc4b3f8634eb6fc17b1cf7444448cbe2de95c1bd6149a0576b218b9aa
- Android NDK r30 LTS Linux x86_64, revision 30.0.16248370, clang 21.0.0:
  - https://developer.android.com/ndk/downloads
  - https://dl.google.com/android/repository/android-ndk-r30-linux.zip
  - Official byte count 738633529, published SHA-1 5107f898313790e449e87eee2183d9a20602dee9. Both confirmed on actual downloaded archive.
- Rust and Android NDK notices are included in third-party/ and the APK assets. No toolchain or its archives are distributed.

## Rebuild
Install checked official toolchain locally, including Android std targets. Run from this directory:
```sh
export SPARK_RUST_BIN=/path/to/rust-1.85.1/bin
export ANDROID_NDK_HOME=/path/to/android-ndk-r30
bash android/build_android_jni.sh
```
The build is locked/offline after toolchain installation, targets Android API 26, links the Rust staticlib with the bounded C JNI shim, sets 16KiB page alignment, RELRO/NX/BIND_NOW, SONAME, and strips unneeded symbols. The verifier checks Android API note, ABI, ELF program headers, only Android system dependencies, exactly the two JNI exports. No third-party Rust crates.

After passing, copy `target/android-jni/{arm64-v8a,x86_64}/libspark_calculator_jni.so` to the corresponding `app/src/main/jniLibs/{ABI}/`. The app wrapper is `app/src/main/java/dev/lumen/chat/NativeCalculator.kt`; source copy `android/kotlin/dev/lumen/chat/NativeCalculator.kt` must stay identical. APK packager must use uncompressed ZIP_STORED lib entries and `zipalign -P 16 -f 4`, verify signed APK and native entry alignment. Android minimum is API 26.

## Validated actual native libraries
- arm64-v8a: 995992 bytes, SHA-256 c792595cd14a680315597b83ecae0d5a8afca76887d4b5a3786b2f249f50def3.
- x86_64: 1041928 bytes, SHA-256 4873a0b9dcc2822b61dd3e027cadb4e9685b9f49f77f70276fb83fa81c28334e.

Both linked against official NDK API 26 and independently verified 16KiB PT_LOAD, ELF64 AArch64/x86_64 as appropriate, non-executable stack, GNU_RELRO, BIND_NOW, exactly JNI_OnLoad and Java_dev_lumen_chat_NativeCalculator_nativeEvaluate, only Android public shared system libraries.

The Rust host unit/FFI and actual host JVM JNI checks are distinct from Android ART. No Android emulator or physical Samsung was available in this build environment. Android runtime loading/execution and real-device performance remain unverified; UI must honor isAvailable() and surface meaningful typed failures, never substitute invented calculation.

Local SHA-256 (additional checksum of pinned official archive): 753611f410d002cfcd3f3dc2ef49aad532089d3180b436c060a90bf0fcb64df2

Independent rebuild from a copied clean source tree in a different directory produced byte-identical hashes for both Android libraries. Actual host Rust release unit tests 8/8 passed (including 5,100 deterministic small fraction examples and 3,000 malformed Unicode inputs); host C ABI ~2,000 Fraction cross-checks passed, and real host Kotlin/JVM JNI smoke passed 400 concurrent invocations, strict Unicode/buffer errors and missing-library behavior. These are not Android ART results.
