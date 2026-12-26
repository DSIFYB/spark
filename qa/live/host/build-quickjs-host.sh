#!/usr/bin/env bash
# Build the app's *unchanged* QuickJS sandbox core, minus JNI marshaling,
# in a private host process. No os/std bindings, no shell execution of scripts.
set -euo pipefail
H="$(cd "$(dirname "$0")" && pwd)"
N="$(realpath "$H/../../../native/quickjs")"
OUT="$(realpath -m "${1:?provide host output path}")"
mkdir -p "$(dirname "$OUT")"
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
(cd "$N/vendor"; printf '%s  %s\n' b376e839b322978313d929fd20663b11ba58b75df5a46c126dd19ea2fa70ad2a quickjs-2026-06-04.tar.xz | sha256sum -c; tar -xJ -C "$T" -f quickjs-2026-06-04.tar.xz)
Q="$T/quickjs-2026-06-04"
patch --batch --forward -d "$Q" -p1 < "$N/vendor/0001-unsigned-opcode-pack.patch"
sed -e '/^#include <jni.h>$/d' -e '/^static int set_bytes(/,$d' "$N/spark_quickjs.c" > "$T/host.c"
cat >> "$T/host.c" <<'C'
#include <stdio.h>
int main(void) {
    char script[MAX_SOURCE+1];
    size_t n=fread(script,1,sizeof(script),stdin);
    if(ferror(stdin)||n>MAX_SOURCE)return 2;
    script[n]=0;
    SparkRun run={0};
    const int64_t now=mono_ms();
    run.deadline=now<0?0:now+DEADLINE_MS;
    const int code=now<0?125:evaluate(&run,script,n);
    uint8_t header[]={code,run.truncated,(uint8_t)(run.out.length>>8),(uint8_t)run.out.length,
            (uint8_t)(run.err.length>>8),(uint8_t)run.err.length};
    fwrite(header,1,sizeof(header),stdout);
    fwrite(run.out.bytes,1,run.out.length,stdout);
    fwrite(run.err.bytes,1,run.err.length,stdout);
    return ferror(stdout)?3:0;
}
C
"${CC:-cc}" -O2 -D_GNU_SOURCE -DCONFIG_VERSION=\"2026-06-04\" -I "$Q" "$T/host.c" "$Q"/{quickjs,dtoa,libregexp,libunicode,cutils}.c -lm -pthread -o "$OUT"
