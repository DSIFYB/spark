# Actual native QA

Host Linux x86_64, official Rust 1.85.1 / Cargo 1.85.1 components downloaded with matching official SHA-256 files (`toolchain-sha256.txt`). Build is dependency-free and all cargo commands use --offline/--locked; no provider credentials or API requests.

- `cargo test --locked --offline`: 8/8 integration tests passed; includes 5,100 small fraction expressions and 3,000 deterministic malformed UTF-8/Unicode input cases without panic.
- `cargo test --release --locked --offline`: 8/8 passed.
- `cargo build --release --locked --offline`: succeeded.
- `python3 tests/ffi_smoke.py target/release/libspark_calculator.so`: passed actual exported C ABI, JSON parsing, ~2,000 cross-checks against Python exact `Fraction`, buffer sizing/no partial writes, UTF-8 validation and stable errors.
- Library is **host x86_64 ELF**, not Android. `nm -D` confirms exported `spark_calc_json_utf8`. Host .so SHA-256: `d0e21aa0d2eccd8b2aa116a93d834d30ff03509974ee53392d2e3d2e3254a9fa`.

This confirms the standalone arithmetic core and host ABI. Android JNI bridge, NDK ABI builds, model tool routing, physical S25 FE, and latency/battery measurements remain future integration work. No APK updated/delivered.
