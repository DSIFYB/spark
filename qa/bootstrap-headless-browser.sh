#!/usr/bin/env bash
# Optional host-only visual QA dependency for Linux x86_64.
# This is an independently packaged Chromium, not an Android WebView or the
# Playwright-supplied browser. No npm lifecycle scripts are executed.
set -euo pipefail
cd "$(dirname "$0")/.."
[[ "$(uname -s)" == Linux && "$(uname -m)" == x86_64 ]] || { echo "Unsupported host" >&2; exit 2; }
OUT="$(realpath -m "${SPARK_BROWSER_OUT:-out/browser-toolchain}")"
mkdir -p "$OUT"
PKG='@sparticuz/chromium@158.0.1'
ARCHIVE='sparticuz-chromium-158.0.1.tgz'
INTEGRITY='sha512-Dke+49EVhHZTFiaNV65V7+U0WCQMvQp1cDSs14zy5lSPu5hQgkv0Z13L9JOCfTKMGImHEhN9R/BlOugLE+G5Vw=='
BINARY_SHA='78af8b346e62fd075f14f898754c867a217302095cac0efb5560f9307aff3121'
BIN="$OUT/chromium"
if [[ -x "$BIN" ]] && printf '%s  %s\n' "$BINARY_SHA" "$BIN" | sha256sum --quiet -c -; then
  "$BIN" --version >&2
  printf '%s\n' "$BIN"
  exit 0
fi
# Explicitly provided archive may already exist in a local authorized toolchain.
if [[ $# -gt 1 ]]; then echo "Usage: $0 [local-pinned-archive]" >&2;exit 2; fi
if [[ $# -eq 1 ]]; then
  SRC="$(realpath "$1")"
else
  SRC="$OUT/$ARCHIVE"
  if [[ ! -f "$SRC" ]]; then
    (cd "$OUT" && npm --cache "$OUT/npm-cache" pack "$PKG" --ignore-scripts --fetch-timeout=20000 --fetch-retries=0 >&2)
  fi
fi
python3 - "$SRC" "$INTEGRITY" <<'PY'
import base64, hashlib, sys
with open(sys.argv[1], 'rb') as f:
    got='sha512-'+base64.b64encode(hashlib.file_digest(f,'sha512').digest()).decode()
if got!=sys.argv[2]:
    raise SystemExit('Pinned browser package integrity mismatch')
PY
NEW="$(mktemp "$OUT/chromium.XXXXXXXX")"
tar -xOzf "$SRC" package/bin/chromium.br | node -e 'const z=require("zlib");const{pipeline}=require("stream/promises");pipeline(process.stdin,z.createBrotliDecompress(),process.stdout).catch(e=>{console.error(e);process.exit(1)})' > "$NEW"
printf '%s  %s\n' "$BINARY_SHA" "$NEW" | sha256sum --quiet -c -
chmod 700 "$NEW"
mv -T "$NEW" "$BIN"
"$BIN" --version >&2
printf '%s\n' "$BIN"
