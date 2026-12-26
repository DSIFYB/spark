#!/usr/bin/env bash
# Run only on a disposable Android emulator. Key is fictional and never submitted.
set -euo pipefail
APK="$(realpath "${1:?Usage: ui_settings_check.sh apk emulator-serial}")"
SERIAL="${2:?Provide the serial of a disposable emulator}"
[[ "$SERIAL" == emulator-* ]] || { echo "Only a disposable Android emulator is accepted" >&2; exit 1; }
ADB="${LUMEN_ADB:-/tmp/lumen-toolchain/sdk/platform-tools/adb}"
PACKAGE="${LUMEN_EXPECTED_PACKAGE:-dev.lumen.chat.preview}"
ACTIVITY="${LUMEN_LAUNCH_CLASS:-dev.lumen.chat.MainActivity}"
DIR="$(cd "$(dirname "$0")"; pwd)"
TEMP="$(mktemp -d)"
call() { "$ADB" -s "$SERIAL" "$@"; }
finish() {
  call shell rm -f /data/local/tmp/lumen-settings-qa.xml >/dev/null 2>&1 || true
  rm -rf "$TEMP"
}
trap finish EXIT
ux="$TEMP/current.xml"
snapshot() {
  call shell uiautomator dump /data/local/tmp/lumen-settings-qa.xml >/dev/null
  call exec-out cat /data/local/tmp/lumen-settings-qa.xml > "$ux"
}
locate() { python3 "$DIR/ui_dump_find.py" "$ux" --pkg "$PACKAGE" "$@"; }
tap() {
  local where
  where="$(locate "$@")" || return 1
  local x y
  read -r x y <<<"$where"
  call shell input tap "$x" "$y"
}
[[ "$(call get-state)" == device ]]
call install -r "$APK"
call shell am start -W -n "$PACKAGE/$ACTIVITY" | tee "$TEMP/start.txt"
grep -q '^Status: ok' "$TEMP/start.txt"
snapshot
locate "Подключить API" "Подключить модель" >/dev/null
locate "Сообщение" >/dev/null
locate "Уровень рассуждений: Авто" >/dev/null
tap "История чатов" "Меню" "Открыть меню"
snapshot
locate "Чаты" >/dev/null
locate "Поиск по чатам" >/dev/null
tap "Настройки"
snapshot
locate "Настройки" >/dev/null
tap "API и ключ. Нет подключения" "API и ключ"
snapshot
locate --password "API-ключ" "Ключ API" >/dev/null
tap --password "API-ключ" "Ключ API"
call shell input text "lumen_local_qa_dummy"
snapshot
locate --absent "lumen_local_qa_dummy"
tap "Показать" "Показать ключ"
snapshot
locate "lumen_local_qa_dummy" >/dev/null
tap "Скрыть" "Скрыть ключ"
snapshot
locate --absent "lumen_local_qa_dummy"
call shell input keyevent 4 # close keyboard; do not press submit
printf 'PASS: fresh start, two-level composer, drawer/search, grouped settings, masked fixture key, deliberate reveal and re-mask.\n'
