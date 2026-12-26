#!/usr/bin/env bash
# Exact app JARs, unchanged synthetic fixtures, no network/credentials.
set -euo pipefail
A=$(realpath "${1:?pass exact 3.6.0 baseline app.jar}")
B=$(realpath "${2:?pass exact 3.6.2 baseline app.jar}")
C=$(realpath "${3:?pass exact candidate app.jar}")
R=$(realpath -m "${4:?pass local output directory}")
cd "$(dirname "$0")/.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
mkdir -p "$R"
LIB="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar; do LIB+=":$PWD/$jar"; done
sha256sum "$A" "$B" "$C" >"$R/jars.sha256"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$A" -classpath "$A:$LIB" \
  qa/jvm/ContextSpeed370Probe.kt -d "$R/probe.jar"
# Three JVM forks per version, with rotated order to reduce drift.
runner=(java)
if [[ -n ${SPARK_QA_CPU:-} ]]; then runner=(taskset -c "$SPARK_QA_CPU" java); fi
probe(){ "${runner[@]}" -XX:ActiveProcessorCount=2 -Xms192m -Xmx192m -cp "$R/probe.jar:$1:$LIB" dev.lumen.chat.ContextSpeed370ProbeKt >"$R/$2.json"; }
probe "$A" v360-1; probe "$B" v362-1; probe "$C" v370-1
probe "$B" v362-2; probe "$C" v370-2; probe "$A" v360-2
probe "$C" v370-3; probe "$A" v360-3; probe "$B" v362-3
python3 - "$R" <<'PYBENCH'
import json,pathlib,statistics,sys
r=pathlib.Path(sys.argv[1])
versions=[[json.loads((r/f"{v}-{i}.json").read_text()) for i in range(1,4)] for v in ('v360','v362','v370')]
all_runs=[run for forks in versions for run in forks]
assert len({v['corpus_sha256'] for v in all_runs})==1, 'context corpus semantics changed'
phase_keys=('context_build','context_thread_cpu','to_transport','first_visible','total')
for same_case in zip(*(v['rows'] for v in all_runs),strict=True):
    invariant=lambda row:{k:v for k,v in row.items() if k not in phase_keys}
    a=same_case[0]
    assert all(invariant(a)==invariant(o) for o in same_case[1:]), ('phase invariant changed',a['case'])
    print(a['case'],f"context={a['estimated_tokens']}, dropped={a['dropped_count']}, wire={a['wire']}")
    for phase in phase_keys:
        if phase in a:
            stats=[tuple(statistics.median(row[phase][k] for row in same_case[i:i+3])
                         for k in ('p50_us','p95_us')) for i in range(0,9,3)]
            print(phase,' / '.join(f"{p50:.2f} {p95:.2f}" for p50,p95 in stats),
                  'µs (median fork P50 P95; 3.6.0 / 3.6.2 / 3.7.0)')
print('PASS: identical projected context corpus, request bytes/effort, visible answer, request count and save count')
PYBENCH
