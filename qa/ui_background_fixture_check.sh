#!/usr/bin/env bash
# Real Android lifecycle QA, only a dedicated rootable disposable emulator.
# Give it a TEST variant from make_background_fixture.sh, never release APK.
set -euo pipefail
[[ "${LUMEN_BACKGROUND_QA_DISPOSABLE:-}" == 1 ]] || { echo 'Set LUMEN_BACKGROUND_QA_DISPOSABLE=1 only for a dedicated emulator'; exit 1; }
APK="$(realpath "${1:?Usage: ui_background_fixture_check.sh FIXTURE_APK emulator-serial [output]}" )"
SERIAL="${2:?Dedicated disposable emulator serial required}"
OUT="${3:-/tmp/lumen-background-ui-results}"
[[ "$SERIAL" == emulator-* ]] || { echo 'Only emulator accepted'; exit 1; }
ADB="${LUMEN_ADB:-/tmp/lumen-toolchain/sdk/platform-tools/adb}"
BT="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}/sdk/android-15"
PACKAGE="dev.lumen.chat.backgroundqa"; ACTIVITY="dev.lumen.chat.MainActivity"; DIR="$(cd "$(dirname "$0")"; pwd)"
"$BT/aapt" dump badging "$APK" | grep -q "package: name='$PACKAGE'" || { echo 'Rejecting non-fixture APK'; exit 1; }
call(){ "$ADB" -s "$SERIAL" "$@"; }
[[ "$(call get-state)" == device ]]
[[ "$(call shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
[[ "$(call shell getprop ro.build.type | tr -d '\r')" == userdebug || "$(call shell getprop ro.build.type | tr -d '\r')" == eng ]]
if [[ "$(call shell id -u | tr -d '\r')" != 0 ]]; then call root; call wait-for-device; fi
[[ "$(call shell id -u | tr -d '\r')" == 0 ]]
mkdir -p "$OUT"
old_finish="$(call shell settings get global always_finish_activities | tr -d '\r')"
restore(){ if [[ "$old_finish" == null ]]; then call shell settings delete global always_finish_activities >/dev/null || true; else call shell settings put global always_finish_activities "$old_finish" >/dev/null || true; fi; call shell rm -f /data/local/tmp/lumen-background-qa.xml >/dev/null || true; }
trap restore EXIT
call shell settings put global always_finish_activities 0
# Dedicated fixture package only, never touch production/user storage.
call shell setprop pm.dexopt.install verify || true
call install --no-streaming -r "$APK"
call shell am force-stop "$PACKAGE"
call shell pm clear "$PACKAGE" >/dev/null
uid="$(call shell dumpsys package "$PACKAGE" | sed -nE 's/.*userId=([0-9]+).*/\1/p' | head -1)"
[[ "$uid" =~ ^[0-9]+$ ]]
private="/data/user/0/$PACKAGE/no_backup/lumen_local_v1"
call shell "mkdir -p '$private/chats'; chown $uid:$uid '$private/..' '$private' '$private/chats'; chmod 700 '$private/..' '$private' '$private/chats'"
printf '%s' '{"baseUrl":"https://fixture.invalid/v1","model":"lumen-background-fixture","contextTokens":16384,"memoryEnabled":false}' > "$OUT/settings-fixture.json"
call push "$OUT/settings-fixture.json" /data/local/tmp/lumen-backgroundqa-settings.json >/dev/null
call shell "cp /data/local/tmp/lumen-backgroundqa-settings.json '$private/settings.json'; chown $uid:$uid '$private/settings.json'; chmod 600 '$private/settings.json'; rm /data/local/tmp/lumen-backgroundqa-settings.json"
call shell restorecon -RF "/data/user/0/$PACKAGE/no_backup" || true
api="$(call shell getprop ro.build.version.sdk | tr -d '\r')"
# On API33+ grant once to exercise ordinary flow; denial checked separately below.
if ((api>=33)); then call shell pm grant "$PACKAGE" android.permission.POST_NOTIFICATIONS || true; fi
snapshot(){ local tag="$1"; call exec-out screencap -p > "$OUT/$tag.png"; call shell uiautomator dump /data/local/tmp/lumen-background-qa.xml >/dev/null; call exec-out cat /data/local/tmp/lumen-background-qa.xml > "$OUT/$tag.xml"; }
tap(){ local tag="$1"; shift; local p x y; p="$(python3 "$DIR/ui_dump_find.py" "$OUT/$tag.xml" --pkg "$PACKAGE" "$@")"; read -r x y <<< "$p"; call shell input tap "$x" "$y"; }
launch(){ call shell am start -W -n "$PACKAGE/$ACTIVITY" >/dev/null; sleep 2; }
read_history(){
  # One fixture conversation. Require one filesystem-backed thread with the marker.
  local marker="$1"; local state="$2"
  call shell "for f in '$private'/chats/*.json; do [ -f \"\$f\" ] && cat \"\$f\" && echo; done" > "$OUT/history-current.jsonl"
  python3 - "$OUT/history-current.jsonl" "$marker" "$state" <<'PY'
import json,sys
path,marker,state=sys.argv[1:]; hist=[]
for line in open(path):
    try: data=json.loads(line); hist.append(data)
    except (ValueError,TypeError): continue
val=[d for d in hist if any(m.get('role')=='user' and m.get('text')==marker for m in d.get('messages',[]))]
assert len(val)==1,(marker,'thread count',len(val))
msgs=val[0]['messages']; indices=[idx for idx,m in enumerate(msgs) if m.get('role')=='user' and m.get('text')==marker]
assert len(indices)==1,(marker,'user count',len(indices))
following=[]
for m in msgs[indices[0]+1:]:
    if m.get('role')=='user': break
    if m.get('role')=='assistant': following.append(m)
if state=='committed':
    assert len(following)<=1,(marker,'assistant count',len(following))
    if following: assert following[0].get('text','').startswith('qa_begin|') and 'qa_done|' not in following[0].get('text','')
    print(f'PASS disk {marker}: user turn committed before force-stop, no finished response')
    sys.exit(0)
assert len(following)==1,(marker,'assistant count',len(following))
text=following[0].get('text',''); assert text.startswith('qa_begin|')
if state=='done': assert text.endswith('qa_done|') and 'chunk-28|' in text, text
elif state=='partial': assert 'qa_done|' not in text, text
else: raise AssertionError(state)
print(f'PASS disk {marker}: exact 1 user + 1 {state} assistant; {len(text)} chars')
PY
}
wait_history(){ local marker="$1"; local state="$2"; for _ in {1..100}; do if read_history "$marker" "$state" 2>/dev/null; then cp "$OUT/history-current.jsonl" "$OUT/$marker-$state.jsonl"; return 0; fi; sleep 1; done; read_history "$marker" "$state"; }
submit(){ local marker="$1"; launch; snapshot "$marker-before"; tap "$marker-before" "Сообщение"; call shell input text "$marker"; snapshot "$marker-filled"; tap "$marker-filled" "Отправить"; }
# HOME, ordinary response saves with no UI and no user foreground.
submit QA_HOME
call shell input keyevent 3
sleep 3
call shell dumpsys activity services "$PACKAGE" > "$OUT/QA_HOME-services.txt"
grep -Eq 'isForeground=true|foregroundId=[1-9][0-9]*' "$OUT/QA_HOME-services.txt"
wait_history QA_HOME done
launch; snapshot QA_HOME-returned
# Force Android to destroy Activity on background (developer option), service must survive.
call shell settings put global always_finish_activities 1
submit QA_DESTROY
call shell input keyevent 3
sleep 3
call shell dumpsys activity services "$PACKAGE" > "$OUT/QA_DESTROY-services.txt"
call shell dumpsys activity activities "$PACKAGE" > "$OUT/QA_DESTROY-activities.txt" || true
grep -Eq 'isForeground=true|foregroundId=[1-9][0-9]*' "$OUT/QA_DESTROY-services.txt"
wait_history QA_DESTROY done
call shell settings put global always_finish_activities 0
launch; snapshot QA_DESTROY-returned
if [[ "${LUMEN_BACKGROUND_QA_QUICK:-}" == 1 ]]; then
  call logcat -d -t 2000 > "$OUT/logcat.txt"
  echo "Android lifecycle quick fixture: both HOME and Activity destruction completed, $OUT"
  exit 0
fi
# Stop from foreground UI. One partial assistant, no final completion or duplication.
submit QA_CANCEL
sleep 4
snapshot QA_CANCEL-running
tap QA_CANCEL-running "Остановить"
wait_history QA_CANCEL partial
sleep 3
read_history QA_CANCEL partial
# Simulated provider failure preserves partial text.
submit QA_ERROR
wait_history QA_ERROR partial
sleep 6
read_history QA_ERROR partial
# User force-stop is deliberately different: no continued service, durable partial only.
submit QA_FORCESTOP
wait_history QA_FORCESTOP committed
call shell am force-stop "$PACKAGE"
read_history QA_FORCESTOP committed
launch; sleep 3
read_history QA_FORCESTOP committed
call shell dumpsys activity services "$PACKAGE" > "$OUT/QA_FORCESTOP-services.txt"
! grep -Eq 'isForeground=true|foregroundId=[1-9][0-9]*' "$OUT/QA_FORCESTOP-services.txt"
# Notification permission denied shouldn't stop a foreground service (API33+). Denial may
# show a runtime prompt; reject it on emulator if necessary before continuing.
if ((api>=33)); then
  call shell pm revoke "$PACKAGE" android.permission.POST_NOTIFICATIONS
  submit QA_DENIED
  call shell input keyevent 3
  wait_history QA_DENIED done
fi
call logcat -d -t 2000 > "$OUT/logcat.txt"
echo "Android lifecycle fixture complete, artifacts $OUT (all data synthetic)."
