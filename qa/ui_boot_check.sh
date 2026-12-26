#!/usr/bin/env bash
# Requires a disposable Android emulator with no user data. No credentials entered.
set -euo pipefail
APK="$(realpath "${1:?Usage: ui_boot_check.sh apk emulator-serial}")"
SERIAL="${2:?Provide the serial of a disposable emulator}"
[[ "$SERIAL" == emulator-* ]] || { echo "Only a disposable Android emulator is accepted" >&2; exit 1; }
ADB="${LUMEN_ADB:-/tmp/lumen-toolchain/sdk/platform-tools/adb}"
PACKAGE="${LUMEN_EXPECTED_PACKAGE:-dev.lumen.chat.preview}"
ACTIVITY="${LUMEN_LAUNCH_CLASS:-dev.lumen.chat.MainActivity}"
TEMP="$(mktemp -d)"
trap 'rm -rf "$TEMP"' EXIT
call() { "$ADB" -s "$SERIAL" "$@"; }
[[ "$(call get-state)" == device ]]
call install -r "$APK"
call shell am start -W -n "$PACKAGE/$ACTIVITY" | tee "$TEMP/start.txt"
grep -q '^Status: ok' "$TEMP/start.txt"
for i in {1..5}; do
  call shell uiautomator dump /data/local/tmp/lumen-boot-qa.xml >/dev/null
  call exec-out cat /data/local/tmp/lumen-boot-qa.xml > "$TEMP/window.xml"
  if grep -Fq 'Чем помочь?' "$TEMP/window.xml"; then
    grep -Eq 'Подключить (API|модель)' "$TEMP/window.xml"
    grep -Fq 'Вложения' "$TEMP/window.xml"
    grep -Fq 'История чатов' "$TEMP/window.xml"
    call shell rm -f /data/local/tmp/lumen-boot-qa.xml
    echo "PASS: Lumen launches and empty Android chat controls are exposed."
    exit 0
  fi
  sleep 1
done
call shell rm -f /data/local/tmp/lumen-boot-qa.xml
echo "FAIL: Expected fresh install chat and setup affordance were not visible." >&2
exit 1
