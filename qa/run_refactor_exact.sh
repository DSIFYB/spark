#!/usr/bin/env bash
# Focused exact-JAR acceptance entry point, without source overlays.
set -euo pipefail
cd "$(dirname "$0")/.."
APP="$(realpath "${1:-out/work/app.jar}")"
export LUMEN_TOOLCHAIN="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
expected="${2:-$(sha256sum "$APP" | cut -d' ' -f1)}"
export SPARK_DOCUMENT_BASELINE="$APP"
export SPARK_UI_APP_JAR="$APP"
fail=0
check(){ printf '\n### %s\n' "$1"; shift; "$@" || { printf 'FAIL suite\n'; fail=$((fail+1)); }; }
printf '%s  %s\n' "$expected" "$APP" | sha256sum -c
case "${SPARK_REFACTOR_GROUP:-all}" in
  all|core) 
    check network bash qa/refactor_network_checks.sh "$APP"
    if [[ "${SPARK_SKIP_STATE:-0}" != 1 ]]; then check state bash qa/refactor_state_durable.sh exact "$APP"; fi
    check work bash qa/refactor_work_checks.sh "$APP"
    ;;
esac
case "${SPARK_REFACTOR_GROUP:-all}" in
  all|surfaces)
    check documents bash qa/refactor_documents_run.sh exact
    check attachments bash qa/refactor_documents_attachment_run.sh exact
    check ui bash qa/refactor_ui_checks.sh --jar
    ;;
esac
printf '%s  %s\n' "$expected" "$APP" | sha256sum -c
printf 'Exact subsystem failures: %d\n' "$fail"
((fail==0))
