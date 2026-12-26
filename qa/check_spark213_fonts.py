#!/usr/bin/env python3
"""Verify bundled fonts and wiring; device glyph sizing still needs device QA."""
from pathlib import Path
from fontTools.ttLib import TTFont
import hashlib, sys, zipfile
base=Path(__file__).resolve().parents[1]
assets=base/'app/src/main/assets/fonts'
src=base/'app/src/main/java/dev/lumen/chat'
known={
    'manrope.ttf': ('Manrope','3ae11c49db0455a3cc33e37d380f20fdb8c7f8b41dc07625c177e3d87a9d6ae6','OFL-Manrope.txt'),
    'golos.ttf': ('Golos Text','7beaf350d662e9304e61f0781d90ff340ed013c04b2e56607a160db444be2a4c','OFL-Golos-Text.txt'),
    'ibm-plex-mono.ttf': ('IBM Plex Mono','6a3412f058c7d8dfd9170c41e85ade48e5156ecb89356110ca57a0a27734af46','OFL-IBM-Plex-Mono.txt')
}
letters=''.join(chr(c) for c in range(ord('А'),ord('я')+1))+'ЁёABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789'
for file,(family,sha,license_name) in known.items():
    path=assets/file; f=TTFont(path)
    assert family in f['name'].getDebugName(1), file
    assert hashlib.sha256(path.read_bytes()).hexdigest()==sha,file
    assert set(map(ord,letters))<=set(f.getBestCmap()),file
    assert 'SIL OPEN FONT LICENSE' in (assets/license_name).read_text().upper()
    if file=='ibm-plex-mono.ttf':
        cmap=f.getBestCmap(); assert len({f['hmtx'][cmap[ord(c)]][0] for c in letters})==1
    else:
        weight=next(a for a in f['fvar'].axes if a.axisTag=='wght')
        assert weight.minValue<=400<=550<=650<=weight.maxValue
m=(src/'MainActivity.kt').read_text();w=(src/'WorkActivity.kt').read_text()
assert 'SparkTypography.ui(this)' in m and 'SparkTypography.reading(this)' in m
assert 'fontStyle()=="sans"' in m and 'readingSans else serif' in m
assert 'SparkTypography.ui(this)' in w and 'SparkTypography.reading(this)' in w
assert 'if(book)serif else readingSans' in w
assert 'SparkTypography.mono(context)' in (src/'WorkAnswerRenderer.kt').read_text()
if len(sys.argv)>1:
    with zipfile.ZipFile(sys.argv[1]) as z:
        for file,(_,sha,license_name) in known.items():
            assert hashlib.sha256(z.read('assets/fonts/'+file)).hexdigest()==sha
            assert 'assets/fonts/'+license_name in z.namelist()
print("PASS: verified local font assets, licenses, full Cyrillic/Latin/digits, variable weights, fixed-width mono, preserved reading preference; APK assets when supplied")
