#!/usr/bin/env bash
# Installs a release APK on a dedicated, disposable, rootable Android emulator ONLY.
# Seed public/synthetic saved-chat responses; no provider credentials or network requests.
set -euo pipefail
APK="$(realpath "${1:?Usage: ui_inline_fixture_check.sh APK emulator-serial [output]}" )"
SERIAL="${2:?Dedicated disposable emulator serial required}"
OUT="${3:-/tmp/lumen-inline-ui-result}"
[[ "$SERIAL" == emulator-* ]] || { echo 'Only disposable emulator allowed'; exit 1; }
ADB="${LUMEN_ADB:-/tmp/lumen-toolchain/sdk/platform-tools/adb}"
PACKAGE="dev.lumen.chat.preview"; ACTIVITY="dev.lumen.chat.MainActivity"
DIR="$(cd "$(dirname "$0")"; pwd)"
call(){ "$ADB" -s "$SERIAL" "$@"; }
mkdir -p "$OUT"
python3 "$DIR/inline_regression_fixture.py" "$OUT/fixture"
[[ "$(call get-state)" == device ]]
[[ "$(call shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
[[ "$(call shell getprop ro.build.type | tr -d '\r')" == userdebug || "$(call shell getprop ro.build.type | tr -d '\r')" == eng ]]
if [[ "$(call shell id -u | tr -d '\r')" != 0 ]]; then call root; call wait-for-device; fi
[[ "$(call shell id -u | tr -d '\r')" == 0 ]]
# In a no-KVM guest dexopt is extremely slow; verify-mode preserves bytecode verification.
# This modifies only the disposable emulator's ephemeral property, not the APK.
call shell setprop pm.dexopt.install verify || true
call shell getprop pm.dexopt.install
call install --no-streaming -r "$APK"
call shell am force-stop "$PACKAGE"
uid="$(call shell dumpsys package "$PACKAGE" | sed -nE 's/.*userId=([0-9]+).*/\1/p' | head -1)"
[[ "$uid" =~ ^[0-9]+$ ]]
private="/data/user/0/$PACKAGE/no_backup/lumen_local_v1"
call shell "mkdir -p '$private/chats'; chown $uid:$uid '$private/..' '$private' '$private/chats'; chmod 700 '$private/..' '$private' '$private/chats'"
for f in "$OUT"/fixture/*.json; do
  name="${f##*/}"
  call push "$f" "/data/local/tmp/lumen-$name" >/dev/null
  call shell "cp '/data/local/tmp/lumen-$name' '$private/chats/$name'; chown $uid:$uid '$private/chats/$name'; chmod 600 '$private/chats/$name'; rm '/data/local/tmp/lumen-$name'"
done
call shell restorecon -RF "/data/user/0/$PACKAGE/no_backup"
# Record native render evidence for manual visual check; assertions use accessibility data.
call shell input keyevent 82 || true
call shell am start -W -n "$PACKAGE/$ACTIVITY" | tee "$OUT/start.txt"
grep -q '^Status: ok' "$OUT/start.txt"
call shell wm size | tee "$OUT/display.txt"
call shell wm density | tee -a "$OUT/display.txt"
# API 27 uiautomator can be slow; screenshots are saved before each XML dump.
snapshot(){ local tag="$1"; call exec-out screencap -p > "$OUT/$tag.png"; call shell uiautomator dump /data/local/tmp/lumen-inline-qa.xml >/dev/null; call exec-out cat /data/local/tmp/lumen-inline-qa.xml > "$OUT/$tag.xml"; }
locate(){ local tag="$1"; shift; python3 "$DIR/ui_dump_find.py" "$OUT/$tag.xml" --pkg "$PACKAGE" "$@"; }
tap(){ local tag="$1"; shift; local p x y; p="$(locate "$tag" "$@")"; read -r x y <<< "$p"; call shell input tap "$x" "$y"; }
sleep 8
snapshot math-bottom
locate math-bottom "QA — интеграл" >/dev/null
# This screenshot includes bottom of the proof and box. Inspect to ensure KaTeX/native math, not raw commands.
call shell input swipe 380 450 380 1120 600
sleep 2
snapshot math-top
# Navigate through the same actual drawer that the user uses.
tap math-top "История чатов"
sleep 1
snapshot drawer
tap drawer "QA — интерактив"
sleep 8
snapshot circle-before
locate circle-before "QA — интерактив" >/dev/null
# If accessibility exposes the HTML/native slider, tap 85% of its bounds.
if p="$(locate circle-before --x-fraction 0.85 "Радиус окружности")"; then
  read -r x y <<< "$p"; call shell input tap "$x" "$y"
  sleep 2
  snapshot circle-after
else
  echo 'Slider accessibility target unavailable; manual tap via screenshot is required.'
fi
call logcat -d -t 2000 > "$OUT/logcat.txt"
call shell rm -f /data/local/tmp/lumen-inline-qa.xml
echo "UI artifacts in $OUT; compare circle before/after and inspect math pixel output."
