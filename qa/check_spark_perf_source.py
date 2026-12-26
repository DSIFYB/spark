#!/usr/bin/env python3
"""Source call-path audit paired with exact-JAR perf smoke.

Pass a matching release's source root. This is not a frame-time benchmark or
proof of runtime UI state. The JAR smoke separately tests the actual production
ledger's stream/commit revisions and the projection policy.
"""
from pathlib import Path
import re
import sys
root=Path(sys.argv[1]).resolve() if len(sys.argv)>1 else Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/dev/lumen/chat'
read=lambda name:(src/f'{name}.kt').read_text()
def region(s,start,end):
    return s[s.index(start):s.index(end,s.index(start)+len(start))]
def squeeze(s): return re.sub(r'\s+','',s)
def require(s,*needles):
    actual=squeeze(s)
    for n in needles: assert squeeze(n) in actual,n

main=read("MainActivity")
generation=read("GenerationState")
nav=read("SparkCompactNavigation")
composer=read("SparkComposerDock")
transient=region(main,"private fun renderTransient(","private fun addMessage(")
sync=region(main,"private fun syncGeneration(","/** Reject a stale scope")
assert transient.index("StreamRefreshPolicy.shouldProject(") < transient.index("StreamPresentation.parse(")
require(transient,"if(!rawChanged&&!bodyContextChanged)oldProjection","preview!=oldProjection",
        "renderedStreamAt=now","streamIntentMessages!==snapshot.thread.messages")
assert all(name not in transient for name in ("openChat(","refreshGenerationChat(","renderThread(","setContentView("))
require(sync,"previous?.committed!=snapshot.committed","seen!=snapshot.revision",
        "else if(viewing)visibleDelta=snapshot",
        "if(visibleChanged)refreshGenerationChat(stick,!stick)",
        "else visibleDelta?.let{delta->if(renderTransient(delta)&&stick)scrollEnd(automatic=true)}")
# The producer bounds actual StringBuilder snapshot copies separately from UI
# projection. A terminal-only publication is allowed; raw deltas remain collected.
publish=region(generation,"fun visible(delta:String,","fun invoke(effort:String?")
require(publish,"collected.append(delta)","now-lastPaint>=70L","ledger.publish(job,userChat,collected.toString()")
# Observer registration and removal are paired. On ordinary repeated layout,
# no view hierarchy remount or mutation occurs unless visibility really changes.
ime=region(nav,"fun hideWhileKeyboard(","private class Glyph(")
require(ime,"isVisible(WindowInsets.Type.ime())","addOnGlobalLayoutListener(listener)",
        "removeOnGlobalLayoutListener(listener)","if(bar.visibility!=desired)bar.visibility=desired")
measure=region(composer,"override fun onMeasure(","override fun onLayout(")
require(measure,"ChatChromeSizing.composerLayout(","editor.paint.measureText(","MeasureSpec.EXACTLY")
assert all(name not in measure for name in ("editor.text","hasFocus()","addView(","removeView(",
                                            "getSharedPreferences(","requestLayout("))
print(f"PASS {root.name}: bounded producer + revision gate + in-place transient projection; paired IME observer and stable composer measurement (source-only)")
