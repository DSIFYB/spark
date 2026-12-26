#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; C="$T/compiler"; OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
if [[ -n "${1:-}" ]];then
  APP="$(realpath "$1")"; CP="$APP:$C/stdlib.jar"
  java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" qa/jvm/ReplyMotion221Checks.kt -d "$OUT/check.jar"
else
  CP="$C/stdlib.jar"
  java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" app/src/main/java/dev/lumen/chat/ReplyMotionGate.kt qa/jvm/ReplyMotion221Checks.kt -d "$OUT/check.jar"
fi
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.ReplyMotion221ChecksKt
python3 - <<'PY2'
from pathlib import Path
src=Path('app/src/main/java/dev/lumen/chat/MainActivity.kt').read_text()
viewport=Path('app/src/main/java/dev/lumen/chat/SparkConversationViewport.kt').read_text()
assert 'textView.text=body\n                if(replyMotion.firstBody' in src
assert 'through>0,replyMotionAllowed()&&!animate' in src
assert 'replyMotion.finish(snapshot.id,id,durableSuccess,repaint&&stick&&replyMotionAllowed())' in src
assert 'finalMessage?.role=="assistant"&&finalMessage.text==snapshot.text' in src
assert 'pendingReplyMotion?.takeIf{it.first==active?.id&&it.second==msg.id&&index==last}' in src
assert 'conversationViewport.scrollEnd(smooth,automatic)' in src
assert 'queuedAutomaticFollow?.first===view)return' in viewport
assert 'if(queuedAutomaticFollow?.second!==ticket)return@afterThreadLayout' in viewport
assert 'automatic&&tracked?.canFollow(epoch,priorY)==false' in viewport
assert 'motionOn()&&scroll.isAttachedToWindow' in src
assert 'view.alpha=.94f;view.translationY=dp(3).toFloat()' in src
assert src.count('clearReplyMotion()')>=4
print("PASS source wiring: text immediate before decoration, terminal exact successful message, one queued follow per viewport, existing touch/route guard, pause and reduced-motion handling")
PY2
