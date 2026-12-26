#!/usr/bin/env bash
# UI projection and preference tests. No Android device, API key, or network.
set -euo pipefail
cd "$(dirname "$0")/.."
TC="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
C="$TC/compiler"; ANDROID="$TC/sdk/android-35/android.jar"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
CP="$C/stdlib.jar:$ANDROID"; SRC=app/src/main/java/dev/lumen/chat
if [[ $# == 0 ]]; then
    APP_ARGS=("$SRC/SmoothReplyReveal.kt" "$SRC/ReplyRevealAndroid.kt")
else
    APP="$(realpath "$1")"; CP="$APP:$CP"; APP_ARGS=("-Xfriend-paths=$APP")
fi
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" \
    "${APP_ARGS[@]}" qa/jvm/reveal/Context.kt qa/jvm/SmoothReplyRevealChecks.kt -d "$OUT/reveal.jar"
java -cp "$OUT/reveal.jar:$CP" dev.lumen.chat.SmoothReplyRevealChecksKt
python3 - <<'PY'
from pathlib import Path
root=Path('app/src/main/java/dev/lumen/chat')
main=(root/'MainActivity.kt').read_text()
view=(root/'ReplyRevealAndroid.kt').read_text()
assert 'Activity' in main and 'ReplyRevealPreferences.enabled(this)' in main
assert 'replyRevealRun=null;savedReplyReveal=null' in main
assert 'if(viewing)remember(snapshot.thread) else rememberHistory(snapshot.thread)' in main
assert 'GenerationCoordinator.isBusy(smoothReply.chatId)' in main
assert 'body.append(preview.text,0,through)' in main
assert 'StreamPresentation.parse(raw' in main and main.index('StreamPresentation.parse(raw', main.index('private fun renderTransient')) < main.index('reveal?.project(visibleText')
assert '.setSingleChoiceItems(speeds.map(::speedLabel).toTypedArray()' in main
assert 'getBoolean(ENABLED,false)' in view and 'isTouchExplorationEnabled!=true' in view
assert 'view.removeCallbacks(this)' in view and 'view.removeOnAttachStateChangeListener(this)' in view
assert 'view.text=body' in view and 'BreakIterator.getCharacterInstance' in view
for name in ['Api.kt','GenerationState.kt','GenerationService.kt','Data.kt','WorkRunner.kt','WorkService.kt']:
    assert 'ReplyReveal' not in (root/name).read_text(), name+' must not depend on visual pacing'
print('PASS 6 — native hooks: explicit opt-in, current-job ownership, storage/API isolation, reduced motion and detach cleanup')
PY
