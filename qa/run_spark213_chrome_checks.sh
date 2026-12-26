#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${1:-out/work/app.jar}")"
C="$T/compiler"; CP="$APP:$C/stdlib.jar:$T/sdk/android-35/android.jar"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" qa/jvm/Spark213ChromeChecks.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.Spark213ChromeChecksKt
python3 - <<'PY'
from pathlib import Path
p=Path('app/src/main/java/dev/lumen/chat');m=(p/'MainActivity.kt').read_text();n=(p/'SparkCompactNavigation.kt').read_text();w=(p/'WorkActivity.kt').read_text()
assert n.count('bar.addView(destination(')==2
assert n.count('modes.addView(choice(')==2 and 'LinearLayout.LayoutParams(0,dp(c,48),1f)' in n
assert 'track.put(owner(context),selected)' in n and 'motion?.cancel();motion=null' in n
assert 'SparkChromeMotion.slides(previous,selected,!ValueAnimator.areAnimatorsEnabled())' in n
assert 'val a=getChildAt(0);val b=getChildAt(1)' in n and 'b.left-a.left' in n
assert 'SparkCompactNavigation.bottomBar' in m and 'SparkCompactNavigation.bottomBar' in w
menu=m.split('private fun openComposerTools(anchor:View)',1)[1].split('private fun prepareInteractiveDraft',1)[0]
assert 'minimumHeight=dp(48)' in menu and 'PopupWindow(sc,menuWidth,menuHeight,true)' in menu
assert 'available<dp(112)' in menu and 'sheet=dialog()' in menu
assert 'onViewDetachedFromWindow(v:View){popup.dismiss()}' in menu
assert 'setOnClickListener{composerToolsPopup?.dismiss();sheet?.dismiss();if(active?.id==chat.id&&page=="chat")action()}' in menu
assert 'toggleResearchMode(ResearchMode.DEEP)' in menu and 'prepareInteractiveDraft()' in menu and 'pickAttachment()' in menu
assert 'menuHeight-anchor.height' in menu and 'if(motionOn())' in menu
send=m.split('private fun prepareAndSend(',1)[1].split('private fun pollGeneration()',1)[0]
assert send.index('if(!started)')<send.index('pendingSentBubble=')<send.index('syncGeneration()\n        pollGeneration()')
assert 'if(consumeDraft&&page=="chat"&&resumed&&drawer==null&&atBottom())' in send
assert 'if(pendingSentBubble==(active?.id to msg.id))' in m and 'pendingSentBubble=null\n                if(resumed&&drawer==null&&motionOn())' in m
assert 'if(!snapshot.committed&&pendingSentBubble?.first==id)pendingSentBubble=null' in m
print('PASS source wiring: 48dp shared chrome; attached-only selection; anchored menu and fallback; exact new Send marker with no network or replay added')
PY
