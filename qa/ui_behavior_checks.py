#!/usr/bin/env python3
"""Local optional behavior controls and request-only merge."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
src=(root/"app/src/main/java/dev/lumen/chat/MainActivity.kt").read_text()
literal=r'"(?:\\.|[^"\\])*"'
src=re.sub(r'tr\(('+literal+r'),'+literal+r'\)',r'\1',src)
s=re.sub(r"\s+","",src)
assert 'section(form,"ПоведениеИИ")' in s
assert 'setting(behavior,"behavior","Стильответов",behaviorSummary(profile)){openBehaviorPreferences()}' in s
for tone in ['DEFAULT','PROFESSIONAL','FRIENDLY','EFFICIENT']: assert 'BehaviorTone.'+tone in src
for level in ['LESS','DEFAULT','MORE']: assert 'BehaviorLevel.'+level in src
for field in ['friendliness','enthusiasm','structure','emoji']: assert f'edited=edited.copy({field}=it)' in s
assert 'edited=BehaviorProfile();refresh()' in s
assert 'funrefresh(){refreshers.forEach{it()}}' in s
assert 'minHeight=dp(48);setPadding(dp(6),dp(5),dp(6),dp(5))' in s
assert 'BehaviorPreferences.save(this,edited)' in s
assert 'valopt=settings.copy(contextTokens=effectiveBudget).let{base->' in s
assert 'systemPrompt=BehaviorPreferences.merge(base.systemPrompt,BehaviorPreferences.load(this)))' in s
assert 'changeSettings(settings.copy(systemPrompt=BehaviorPreferences' not in s
assert 'значения по умолчанию' in src.lower()
print("PASS: grouped behavior controls, four three-position segments, explicit save/reset; merge is per request only")
