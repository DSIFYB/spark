#!/usr/bin/env bash
# Compatibility entry point: never expand a single paid lane into a live suite.
set -euo pipefail
case "${1:---preflight}" in
  --compile-only|--preflight) exec bash "$(dirname "$0")/../../../gate.sh" "${1:---preflight}" ;;
  *) echo 'Use qa/gate.sh --live for the fixed 13-case suite. No request sent.' >&2; exit 2 ;;
esac
