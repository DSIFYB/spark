#!/usr/bin/env bash
# Compile real Android View against SDK, run only its pure motion policy on host JVM.
set -euo pipefail
cd "$(dirname "$0")/.."
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
C="$TC/compiler"; AJ="$TC/sdk/android-35/android.jar"; OUT=qa/.tmp/mascot
mkdir -p "$OUT"
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$C/stdlib.jar:$AJ" \
    qa/jvm/MascotMotionChecks.kt app/src/main/java/dev/lumen/chat/{SparkMascotView,SparkMascotAppearance}.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$C/stdlib.jar:$AJ" dev.lumen.chat.MascotMotionChecksKt
python3 - <<'PY'
import pathlib, hashlib, xml.etree.ElementTree as ET
draw=pathlib.Path("app/src/main/res/drawable")
ns="{http://schemas.android.com/apk/res/android}"
def paths(name):
    root=ET.parse(draw/(name+".xml")).getroot()
    assert root.get(ns+"viewportWidth")==root.get(ns+"viewportHeight")=="108"
    return list(root.iter("path"))
def data(nodes):return [n.get(ns+"pathData") for n in nodes]
day,night,icon,fg,mono=map(paths,["spark_mascot","spark_mascot_dark","lumen_icon","spark_launcher_foreground","spark_launcher_mono"])
assert len(day)==4 and data(day)==data(night)==data(icon[1:])==data(fg)
assert data(mono)==[data(day)[0],data(day)[-1]]
assert all(n.get(ns+"fillType")=="evenOdd" for n in (day[0],night[0],icon[1],fg[0],mono[0]))
assert hashlib.sha256(data(day)[0].encode()).hexdigest()=="6ca3a015543c781b2886022bf0e1c5265ffed9a1653d60f3eeba84be66fe1173"
assert day[0].get(ns+"fillColor")=="#222427" and night[0].get(ns+"fillColor")=="#F0F1F2"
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
assert main.count("setPlayfulTouchEnabled(true)")==3
assert "bar.addView(mascot,lp(dp(48),dp(48)))" in main
assert "agentMascot(agentOperationalState()).apply{setPlayfulTouchEnabled(true)}" in main
assert "identity.addView(mascot,lp(dp(48),dp(48)))" in main
assert "agentMascot(SparkMascotView.State.IDLE,fullBody=true).apply{setPlayfulTouchEnabled(true)}" in main
assert "setPlayfulTouchEnabled" not in pathlib.Path("app/src/main/java/dev/lumen/chat/SparkCompactNavigation.kt").read_text()
print("PASS Agent header/hero only: local drag enabled, 48dp header, nav/profile remain decorative")
print("PASS matching rounded B silhouette and unchanged eye cutouts, matching day/night/icon assets, whole-body transform, one cancellable idle callback, offscreen/detach stop, no announcement loop")
PY
