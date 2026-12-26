#!/usr/bin/env python3
"""Source wiring only; Android gesture dispatch, layout, TalkBack and IME need real devices."""
from pathlib import Path
r=Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat"
main=(r/"MainActivity.kt").read_text()
chrome=(r/"SparkGestureChrome.kt").read_text()
logic=(r/"SparkGestureNavigation.kt").read_text()
def part(src,a,b):
    return src.split(a,1)[1].split(b,1)[0]
assert 'getBoolean(SparkGestureNavigation.PREFERENCE,false)' in main
assert 'SparkGestureNavigation.enabled(' in main and 'page=="chat",active?.temporary!=false' in main
owner=part(main,"private fun gestureOwnerCurrent","private fun gestureDestination")
for guard in ('active?.id==owner','chatViewId==owner','appBody===root','root.isAttachedToWindow','drawer==null','!destroyed','!isFinishing'):
    assert guard in owner
action=part(main,"private fun gestureAction","private fun showGestureMenu")
assert 'Action.HISTORY->openHistory()' in action and 'Action.FILES->openChatFiles()' in action
menu=part(main,"private fun showGestureMenu","private fun gesturePad")
for action in ('openOrdinaryChats(forceChat=true)','openAgent()','openHistory()','openChatFiles()','newChat(null)','openProjects()','openHistoryPanel(true,agentOnly=true)','openSettings()','saveGestureNavigation(false)'):
    assert action in menu
assert menu.count('gestureOwnerCurrent(owner,root)')==2
assert '.setItems(entries.map(::name).toTypedArray())' in menu
builder=part(main,'private inner class SheetBuilder','private fun edit(')
assert 'body.addView(label(message' in builder and 'body.addView(panelChoice(v' in builder
header=part(main,"private fun header(","private fun TextView.accessibilityHeadingCompat")
assert 'if(!back&&!temporaryHeader&&gestureNavigationHere())' in header and 'renderGestureHeader(parent,title,sub,agentHeader);return' in header
assert 'bar.addView(navigation,lp(dp(48),dp(48)))' in header and 'openChatFiles()' in header
bottom=part(main,"private fun renderBottomNavigation","private fun openWorkConversation")
assert 'if(gestureNavigationHere()){renderGestureDock(root);return}' in bottom
assert 'SparkCompactNavigation.bottomBar' in bottom
assert 'renderComposer(root,chat)' in main and 'renderBottomNavigation(root)' in main
assert 'SparkCompactNavigation.hideWhileKeyboard(root,lane)' in main
drawer=part(main,"private inner class DrawerHost","override fun onCreate(")
assert 'if(side==null&&gestureNavigationHere())return super.onInterceptTouchEvent(event)' in drawer
for protected in ('EditText','android.webkit.WebView','android.widget.HorizontalScrollView','android.widget.SeekBar','isTextSelectable'):
    assert protected in drawer
assert not ('setSystemGestureExclusionRects(' in chrome or 'requestDisallowInterceptTouchEvent(' in chrome)
for flag in ('AccessibilityManager','isTouchExplorationEnabled==true','return super.onTouchEvent(event)','isFocusable=true;isClickable=true','android.widget.Button','setOnClickListener{onMenu()}','MotionEvent.ACTION_POINTER_DOWN','MotionEvent.ACTION_CANCEL','MotionEvent.ACTION_UP','onDetachedFromWindow','cancelForGeometry()'):
    assert flag in chrome
assert 'systemGestureInsets.left' in chrome and 'systemGestureInsets.right' in chrome
assert 'setPaddingRelative(lane.inset' in chrome and 'measured.safeForSwipes' in chrome
assert 'previousWidth!=measuredWidth' in chrome and 'if(field!=value)cancelForGeometry()' in chrome
assert 'EDGE_DP = 40' in logic and 'TAP_DP = 48' in logic and 'SWIPE_DP = 48f' in logic
assert 'if(headerMascot==null&&!gestureNavigationHere())' in main
browse=part(main,'private fun browseChat(','private fun ',)
assert 'active?.let(::persist)' in browse and 'markActive(' in browse
print('PASS source wiring: dedicated lanes, scoped click/swipe, native menu+TalkBack fallback, normal chrome/temporary, old navigation and composer')
