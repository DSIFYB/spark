#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; C="$T/compiler"
APP="$(realpath "${1:?Usage: arch_network_checks.sh app.jar [--baseline|--overlay]}")"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$(printf '%s:' "$PWD"/vendor/*.jar)"
sources=()
test=arch_network_checks
case "${2:-}" in
  --baseline) test=arch_network_baseline ;;
  --overlay) sources+=(app/src/main/java/dev/lumen/chat/{Api,ApiCall,ApiDeadline,ApiDiagnostics,ApiWireJson,NativeToolContract,ArenaRunner,DeepResearch,WebSearch}.kt) ;;
  '') ;;
  *) exit 2 ;;
esac
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
  qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "qa/jvm/$test.kt" "${sources[@]}" -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" "dev.lumen.chat.${test^}Kt"
