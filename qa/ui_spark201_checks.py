from pathlib import Path
m=Path('app/src/main/java/dev/lumen/chat/MainActivity.kt').read_text()
a=m[m.index('if(agentHeader){'):m.index('private fun TextView.accessibilityHeadingCompat')]
assert 'identity.addView(names,lp(0,-2,1f))' in a and 'displayTitle.gravity=Gravity.START' in a and 'Agent files' in a
assert 'label(summary+timing,12f' in m and 'visualScale=.84f' in m and 'colors.surface,16,colors.line' in m
assert 'Response actions' in m and 'Share response' in m and 'Response details' in m and 'Source and workspace' in m and 'active?.id==owner' in m
assert 'getString("answer_font",AnswerSizePreview.DEFAULT_STYLE)' in m and 'getInt("answer_size",AnswerSizePreview.DEFAULT_SP)' in m
assert 'SparkAccent.color(this,dark,monochrome.accent)' in m
assert 'val groups=listOf(modelGroup,visualGroup,behaviorGroup)' in m and 'settingsTabOffsets[settingsTabIndex]' in m and 'section(visualGroup' in m and 'section(behaviorGroup' in m
print('PASS source checks: weighted Agent heading, preserved explicit style, compact controls and original scoped response actions (not a device render)')
