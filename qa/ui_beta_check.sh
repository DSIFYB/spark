#!/usr/bin/env bash
# Native UI smoke for a fresh, disposable Android emulator. No API credentials or requests.
set -euo pipefail
APK="$(realpath "${1:?Usage: ui_beta_check.sh apk emulator-serial}")"
SERIAL="${2:?Provide the serial of a disposable emulator}"
[[ "$SERIAL" == emulator-* ]] || exit 1
ADB="${LUMEN_ADB:-/tmp/lumen-toolchain/sdk/platform-tools/adb}"
PACKAGE="${LUMEN_EXPECTED_PACKAGE:-dev.lumen.chat.preview}"
ACTIVITY="${LUMEN_LAUNCH_CLASS:-dev.lumen.chat.MainActivity}"
DIR="$(cd "$(dirname "$0")"; pwd)"
TEMP="$(mktemp -d)"
call() { "$ADB" -s "$SERIAL" "$@"; }
finish() {
  call shell rm -f /data/local/tmp/lumen-beta-qa.xml >/dev/null 2>&1 || true
  rm -rf "$TEMP"
}
trap finish EXIT
ux="$TEMP/current.xml"
snapshot() {
  call shell uiautomator dump /data/local/tmp/lumen-beta-qa.xml >/dev/null
  call exec-out cat /data/local/tmp/lumen-beta-qa.xml > "$ux"
}
locate() { python3 "$DIR/ui_dump_find.py" "$ux" --pkg "$PACKAGE" "$@"; }
tap() {
  local where x y
  where="$(locate "$@")" || return 1
  read -r x y <<<"$where"
  call shell input tap "$x" "$y"
}
[[ "$(call get-state)" == device ]]
call install -r "$APK"
call shell am start -W -n "$PACKAGE/$ACTIVITY" | tee "$TEMP/start.txt"
grep -q '^Status: ok' "$TEMP/start.txt"
snapshot
tap "Вложения"
snapshot
tap "Рабочее пространство" "Рабочая область"
snapshot
locate "Рабочая область" "Рабочее пространство" >/dev/null
tap "Текст документа"
call shell input text "Lumen_Beta_Local_QA"
snapshot
locate "Lumen Beta Local QA" "Lumen_Beta_Local_QA" >/dev/null
tap "К чатам"
snapshot
tap "Вложения"
snapshot
tap "Интерактив"
snapshot
tap "Геометрическая доска"
snapshot
locate "Окружность" >/dev/null
locate "Радиус: 6 ед." >/dev/null
tap --x-fraction 0.82 "Радиус окружности"
snapshot
locate --absent "Радиус: 6 ед."
locate "Окружность" >/dev/null
printf 'PASS: app launches, opens local workspace/editor and native interactive geometry; radius changes.\n'
