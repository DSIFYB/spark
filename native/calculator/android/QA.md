# Host JNI verification (earlier foundation)

Completed on Linux x86_64 using OpenJDK runtime 21, gcc, pinned Rust/Cargo 1.85.1, and the project's pinned Kotlin compiler/JSON jar. The official OpenJDK JNI headers were fetched only for local testing, not packaged in this source archive (tag `jdk-21+35`):

- `https://raw.githubusercontent.com/openjdk/jdk/jdk-21%2B35/src/java.base/share/native/include/jni.h` — SHA-256 `99e64ebbe749e6df284f852f11b3c73f6ea97baf15120428f40f887fe0616e61`
- `https://raw.githubusercontent.com/openjdk/jdk/jdk-21%2B35/src/java.base/unix/native/include/jni_md.h` — SHA-256 `88cb5c33e306900dd35a78d5a439087123b8e91b0986bb5acb42cc9bd2fcc42e`

`android/run_host_jni_smoke.sh`: **PASS**. Real host C JNI shim linked the Rust static library and exported `JNI_OnLoad` and `Java_dev_lumen_chat_NativeCalculator_nativeEvaluate`. Kotlin's external method executed the actual Rust implementation. Test verifies exact rational/decimal outcomes, Unicode operators and decimal comma, domain/overflow/syntax/empty errors, invalid UTF-16 and >4096-byte UTF-8 in the Kotlin wrapper, direct JNI malformed UTF-8, oversized bytes and NULL, 400 parallel test jobs, and a separate process with the native library absent (explicit unavailable; no fake fallback).

Host library SHA-256: `1717e52dadc54a6d9559bc27a816ab5688251bd02f99c783e8debb06e99e47be` (Linux x86_64 ELF, not included in source archive, not deployable to Android).

At that earlier stage the Android NDK was absent. The subsequent Spark Android build provisioned pinned official NDK r30 and official Rust 1.85.1 Android targets. Actual cross-link and ELF validation passed for both supported Android ABIs; see ../ANDROID-INTEGRATION.md. Android ART/physical Samsung execution remains unverified. Host JVM results do not prove Android runtime or performance.
