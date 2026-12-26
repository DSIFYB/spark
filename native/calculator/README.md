# Spark native calculator

Dependency-free Rust arithmetic core built into Spark's Android JNI libraries. See ANDROID-INTEGRATION.md for the pinned toolchain and verified Android ELF builds. No interpreter, variables, arbitrary code execution, filesystem or network access.

## Arithmetic
- Explicit operators `+`, `-`, `*`, `/`, `^`, `**`, Unicode `− × ÷`, parentheses; decimal point or decimal comma and scientific notation.
- Checked exact reduced fractions using signed `i128` numerator and positive `i128` denominator. This is bounded exact arithmetic, not BigInt/unlimited precision or floating-point. Explicit overflow may also reject an expression when an intermediate exceeds the bound even if a symbolic simplifier could reduce it.
- Right-associative powers (`2^3^2 = 512`), precedence `-2^2 = -4`, `(-2)^2 = 4`, negative integer powers permitted. Noninteger exponent, division by zero, and `0^0` rejected. Max power magnitude 256.
- 4096 UTF-8 input bytes; 512 syntax tokens; nesting 64; scientific exponent magnitude 128. No implicit multiplication (`2(3)` is invalid). Decimal comma is decimal, never grouping separator.

## Rust / C ABI
Rust `calculate(&str) -> Result<Rational, CalcError>`; `calculate_json(&str) -> String`. Success JSON:

```json
{"ok":true,"numerator":"1","denominator":"3","decimal":"0.333333333333333333333333","decimal_exact":false,"arithmetic":"bounded_exact_rational"}
```

Exact integer components are strings (no JSON floating-point conversion). `decimal_exact=false` means the decimal was truncated toward zero to 24 decimal places; UI should display an approximation marker, retaining the exact fraction. Error JSON has a stable error code and optional UTF-8 byte offset, never the input text.

`spark_calc_json_utf8` (header in `include/`) takes caller-owned UTF-8 input and output buffers. Returns required bytes, **without NUL**. NULL or too-small output is a size query and no bytes are written. No Rust allocated pointer crosses the ABI; callers must provide valid memory.

Android integration uses the narrowly scoped JNI C shim, compiled with the official NDK for aarch64-linux-android and x86_64-linux-android. The typed Kotlin wrapper loads the packaged fixed library and returns explicit errors for unavailable/invalid results. Invoke only from the local calculator or controlled typed-workflow tool, not arbitrary native functions. Physical Android execution and mobile performance are separate unverified checks.

## Build and verification
`cargo generate-lockfile --offline`, `cargo test --locked --offline`, `cargo build --release --locked --offline`. No dependency downloads. Source QA includes valid expressions, exact arithmetic, overflow, malformed inputs and limits, cancellation-free bounded work, 5,100 deterministic small fractions, and caller-owned C ABI buffer behavior. Android NDK linkage and ELF validation passed; actual Android ART/device testing is still separate.
