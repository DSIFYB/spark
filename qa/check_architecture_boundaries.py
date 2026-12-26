#!/usr/bin/env python3
"""Structural guard only. No UI, transport or runtime behavior is inferred from this.
Keeps deliberately pure policies usable in JVM checks, and audits the latest
source map against filenames so extracted components remain navigable.
"""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/dev/lumen/chat'
PURE=('ApiWireJson','NativeToolContract','WorkCodingPolicy','ChatStatePolicy','SparkStartupRoutes','DocumentStructure','SmoothReplyReveal','SparkDateSeries','WorkHostPolicy')
for name in PURE:
 p=src/(name+'.kt'); assert p.is_file(),f'missing boundary:{name}'
 text=p.read_text(); assert not re.search(r'^\s*import\s+android\.',text,re.M),f'Android dependency in pure boundary:{name}'
 assert not any(token in text for token in ('MainActivity(', 'WorkActivity(', 'android.view.View(', 'HttpURLConnection(')),f'UI/transport construction inside pure policy:{name}'
print('PASS pure boundary guard:', ', '.join(PURE))
maptext=(root/'ARCHITECTURE_MAP_RU.md').read_text()
missing=set(re.findall(r'`([A-Za-z0-9_]+\.kt)`',maptext))-{p.name for p in src.rglob('*.kt')}
assert not missing,f'architecture map references missing Kotlin files: {sorted(missing)}'
print('PASS architecture navigation map file references')
# Report sizes solely as a review aid; no arbitrary threshold is a correctness assertion.
counts=sorted((sum(1 for _ in p.open()),p.name) for p in src.rglob('*.kt'))[::-1]
print('Kotlin units:',len(counts),'lines:',sum(n for n,_ in counts));print('Largest:',', '.join(f'{name}={n}' for n,name in counts[:8]))
