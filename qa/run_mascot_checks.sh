#!/usr/bin/env bash
# Compile real Android View against SDK, run only its pure motion policy on host JVM.
set -euo pipefail
cd "$(dirname "$0")/.."
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
C="$TC/compiler"; AJ="$TC/sdk/android-35/android.jar"; OUT=qa/.tmp/mascot
mkdir -p "$OUT"
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$C/stdlib.jar:$AJ" \
    qa/jvm/MascotMotionChecks.kt app/src/main/java/dev/lumen/chat/SparkMascotView.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$C/stdlib.jar:$AJ" dev.lumen.chat.MascotMotionChecksKt
python3 - <<'PY'
import pathlib, hashlib, xml.etree.ElementTree as ET
# User-approved Spark 2.0: retain the B eye cutouts/orientation and round only
# the flame tips. The extra path is a shallow inset tonal detail, not a new symbol.
draw=pathlib.Path("app/src/main/res/drawable")
ns="{http://schemas.android.com/apk/res/android}"
def paths(name):
    root=ET.parse(draw/(name+".xml")).getroot()
    assert root.tag=="vector"
    assert root.get(ns+"viewportWidth")==root.get(ns+"viewportHeight")=="108"
    return root.findall("path")
day,night,icon=paths("spark_mascot"),paths("spark_mascot_dark"),paths("lumen_icon")
assert len(day)==len(night)==2 and len(icon)==3
assert [p.get(ns+"pathData") for p in day]==[p.get(ns+"pathData") for p in night]==[p.get(ns+"pathData") for p in icon[1:]]
body=day[0].get(ns+"pathData")
assert body.count("M")==3 and all(p.get(ns+"fillType")=="evenOdd" for p in (day[0],night[0],icon[1]))
assert hashlib.sha256(body.encode()).hexdigest()=="0bfdc3130f1415c3f33524a1389829c582ec1e1084a8a3ab3cd4406edcb19952"
assert hashlib.sha256((" M"+body.split(" M",1)[1]).encode()).hexdigest()=="33a8a20bd5da2abdb4f71d74c38c6c140e4f35bb51b1f13a62b19222f8fe4df5"
assert "C43.2 24.2" in body and "C71.3 20.1" in body
assert "C41 30 42 27 43 24" not in body and "C59 39 68 30 72 19" not in body
assert [p.get(ns+"fillColor") for p in day]==["#141414","#343434"]
assert [p.get(ns+"fillColor") for p in night]==["#F1F1EF","#CDD0D2"]
assert [p.get(ns+"fillColor") for p in icon]==["#141414","#FFFFFF","#CDD0D2"]
assert day[1].get(ns+"pathData")=="M28 52 C23 60 24 72 33 79 C43 87 56 88 68 84 C57 86 43 82 35 75 C28 67 28 59 28 52Z"
src=pathlib.Path("app/src/main/java/dev/lumen/chat/SparkMascotView.kt").read_text()
assert 'getIdentifier("spark_mascot","drawable",context.packageName)' in src
assert 'getIdentifier("spark_mascot_dark","drawable",context.packageName)' in src
assert "canvas.translate(shift,-move)" in src and "canvas.scale(pose.scale*(1f+squash),pose.scale*(1f-squash),cx,cy)" in src
assert "current?.cancel()" in src and "getLocalVisibleRect" in src and "removeOnScrollChangedListener" in src
assert "ValueAnimator.areAnimatorsEnabled()" in src and "accessibilityLiveRegion=ACCESSIBILITY_LIVE_REGION_NONE" in src
assert "announceForAccessibility" not in src
assert src.count("postDelayed(")==1 and "removeCallbacks(idleTask)" in src
assert "current?.removeAllListeners()" in src and "if(animator!==animation)return" in src
assert "clearPendingTerminal();clearPendingAck();cancelIdle();unwatchViewport();stopAnimation()" in src
assert "fun react(action:UserAction,eventId:Long?=null):Boolean" in src and "reactionGate.claimAcknowledgement(eventId)" in src
assert "if(!preserveAck)" in src and "ACK_LAYOUT_GRACE_MS" in src
assert "clearPendingAck()" in src and "pose.eyeBiasY" in src
assert "TERMINAL_LAYOUT_GRACE_MS" in src and "pendingTerminalUntil" in src
assert "fun playVerifiedTerminal(value:State)" in src and "if(state==value)return" in src
assert "clearPendingTerminal() // consume exactly once" in src
assert "eyelid(canvas,leftEye" in src and "eyelid(canvas,rightEye" in src and "image.draw(canvas)" in src
# Touch interaction is an opt-in visual, never a tool call. All pointer/
# spring resources must be released together with ordinary lifecycle changes.
assert "private var playfulTouchEnabled=false" in src and "override fun onTouchEvent(event:MotionEvent)" in src
assert "touchTracker?.recycle();touchTracker=null" in src
assert "parent?.requestDisallowInterceptTouchEvent(false)" in src
assert "spring?.removeAllUpdateListeners();spring?.removeAllListeners();spring?.cancel()" in src
assert "MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN,MotionEvent.ACTION_POINTER_UP" in src
assert "if(!shouldAnimate()){cancelIdle();stopAnimation();stopTouch();return}" in src
assert "if(value){clearPendingTerminal();clearPendingAck();stopTouch()}" in src
assert "stopTouch();clearPendingTerminal();clearPendingAck();cancelIdle();unwatchViewport();stopAnimation()" in src
main=pathlib.Path("app/src/main/java/dev/lumen/chat/MainActivity.kt").read_text()
assert main.count("setPlayfulTouchEnabled(true)")==2
assert "agentMascot(agentOperationalState()).apply{setPlayfulTouchEnabled(true)}" in main
assert "identity.addView(mascot,lp(dp(48),dp(48)))" in main
assert "agentMascot(SparkMascotView.State.IDLE).apply{setPlayfulTouchEnabled(true)}" in main
assert "setPlayfulTouchEnabled" not in pathlib.Path("app/src/main/java/dev/lumen/chat/SparkCompactNavigation.kt").read_text()
print("PASS Agent header/hero only: local drag enabled, 48dp header, nav/profile remain decorative")
print("PASS matching rounded B silhouette and unchanged eye cutouts, two-tone day/night/icon assets, whole-body transform, one cancellable idle callback, offscreen/detach stop, no announcement loop")
PY
