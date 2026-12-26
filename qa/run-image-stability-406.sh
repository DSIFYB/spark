#!/usr/bin/env bash
# Real production image boundary and Chat/Agent worker, mocked file-backed HTTP only.
set -euo pipefail
A=$(realpath "${1:?exact 4.0.4 baseline JAR}")
B=$(realpath "${2:?exact candidate JAR}")
R=$(realpath -m "${3:?output directory}")
cd "$(dirname "$0")/.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
mkdir -p "$R"
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar; do CP+=":$PWD/$jar"; done
compile(){
 local app=$1 target=$2; shift 2
 java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
   -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$app" -classpath "$app:$CP" \
   qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$@" -d "$target"
}
# Valid incompressible synthetic 1800x1100 RGBA PNG; never user data.
python3 - "$R" <<'PY'
import zlib,struct,random,base64,json,pathlib,sys
root=pathlib.Path(sys.argv[1]);w,h=1800,1100
r=random.Random(3104);raw=b''.join(b'\x00'+r.randbytes(w*4) for _ in range(h))
def chunk(t,b):return struct.pack('>I',len(b))+t+b+struct.pack('>I',zlib.crc32(t+b))
png=b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',w,h,8,6,0,0,0))+chunk(b'IDAT',zlib.compress(raw))+chunk(b'IEND',b'')
assert 7_900_000<len(png)<8*1024*1024
(root/'response.json').write_bytes(json.dumps({'data':[{'b64_json':base64.b64encode(png).decode('ascii')}]}).encode());(root/'fixture.png').write_bytes(png)
PY
HASH=$(sha256sum "$R/fixture.png"|cut -d' ' -f1)
sha256sum "$A" "$B" "$R/fixture.png"
compile "$A" "$R/base.jar" qa/jvm/ImageResponseHeap406Probe.kt
# UTF-16 heap pressure probe is not a Samsung heap measurement. Assert the
# historical client actually raises OutOfMemoryError, not an unrelated failure.
set +e
java -Xmx64m -XX:-CompactStrings -cp "$R/base.jar:$A:$CP" dev.lumen.chat.ImageResponseHeap406ProbeKt "$R/response.json" "$HASH" >"$R/baseline-heap.log" 2>&1
status=$?
set -e
[[ "$status" != 0 ]]
grep -q 'java.lang.OutOfMemoryError: Java heap space' "$R/baseline-heap.log"
echo "REPRO 4.0.4 historical response failed with heap OOM at 64 MiB"
compile "$B" "$R/candidate.jar" qa/jvm/{ImageResponseHeap406Probe,ImageStability406Checks}.kt
for heap in 48 64 96; do
 for mode in fixed chunked; do
  echo "Candidate JVM heap=${heap}MiB $mode"
  java -Xmx"${heap}"m -XX:-CompactStrings -cp "$R/candidate.jar:$B:$CP" dev.lumen.chat.ImageResponseHeap406ProbeKt "$R/response.json" "$HASH" "$mode"
 done
done
java -Xmx24m -XX:-CompactStrings -cp "$R/candidate.jar:$B:$CP" dev.lumen.chat.ImageResponseHeap406ProbeKt "$R/response.json" "$HASH" fixed memory-fail
java -Xmx56m -XX:-CompactStrings -cp "$R/candidate.jar:$B:$CP" dev.lumen.chat.ImageStability406ChecksKt "$R/response.json" "$R/fixture.png" "$HASH" edit-heap
java -Xmx192m -XX:-CompactStrings -cp "$R/candidate.jar:$B:$CP" dev.lumen.chat.ImageStability406ChecksKt "$R/response.json" "$R/fixture.png" "$HASH"

compile "$B" "$R/thumb.jar" qa/stability406/*.kt
java -Xmx192m -cp "$R/thumb.jar:$B:$CP" dev.lumen.chat.ThumbLifetimeChecksKt "$R/fixture.png"
java -cp "$R/thumb.jar:$B:$CP" dev.lumen.chat.IntentRegexFieldsKt >"$R/regex-fields.tsv"
python3 qa/stability406/icu_runtime_fields.py "$R/regex-fields.tsv"
python3 qa/android-regex-icu-audit.py
