#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
lld="$(rustc --print sysroot)/lib/rustlib/$(rustc -vV | sed -n 's/^host: //p')/bin/rust-lld"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
build(){
  rustc --edition 2021 --target "$1" --crate-type lib --emit=obj -C panic=abort -C opt-level=3 -C relocation-model=pic native/size/lib.rs -o "$tmp/size.o"
  "$lld" -flavor gnu -shared --no-undefined -z noexecstack -z max-page-size=16384 -soname libmonolith_size.so -s "$tmp/size.o" -o "$2/libmonolith_size.so"
}
if [[ -n ${1:-} ]]; then build x86_64-unknown-linux-gnu "$1"; exit; fi
build aarch64-linux-android app/src/main/jniLibs/arm64-v8a
build x86_64-linux-android app/src/main/jniLibs/x86_64
sha256sum app/src/main/jniLibs/{arm64-v8a,x86_64}/libmonolith_size.so >native-size-sha256.txt
