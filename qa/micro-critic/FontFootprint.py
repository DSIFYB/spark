#!/usr/bin/env python3
"""Independent packaged font checks. Metadata/advances, no claim of Android rendering."""
from io import BytesIO
from zipfile import ZipFile
from hashlib import sha256
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont
import sys
apk, base = sys.argv[1:3]
with ZipFile(apk) as a, ZipFile(base) as b:
    def font(n): return TTFont(BytesIO(a.read('assets/fonts/'+n)))
    for name in ('golos.ttf', 'source-serif.ttf', 'ibm-plex-mono.ttf'):
        path='assets/fonts/'+name
        assert a.read(path)==b.read(path), f'Changed font bytes: {name}'
    golos=font('golos.ttf')
    axes={ax.axisTag: (ax.minValue,ax.maxValue) for ax in golos['fvar'].axes}
    assert axes['wght'][0]<=460 and axes['wght'][1]>=800, axes
    cmap=golos.getBestCmap()
    characters='ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯабвгдеёжзийклмнопрстуфхцчшщъыьэюя…–'
    assert not [c for c in characters if ord(c) not in cmap], 'Golos lacks Latin/Cyrillic points'
    static={w:instantiateVariableFont(golos,{'wght':w},inplace=False) for w in [460,640,700]}
    def width(text,w,sp):
        f=static[w];m=f['hmtx'].metrics
        return sum(m[cmap[ord(c)]][0] for c in text)*sp/f['head'].unitsPerEm
    for label in ('Ищу источники в интернете','Читаю публичную страницу','Выполняю команду','Пишу ответ'):
        w=width(label,640,14)
        assert 45<=w<=233, (label,w)
    assert a.read('assets/fonts/OFL-Golos-Text.txt').find(b'SIL OPEN FONT LICENSE')>=0
    assert any('Golos' in n.toUnicode() for n in golos['name'].names if n.nameID in (1,16))
    print('PASS APK font metadata: exact prior Golos bytes, OFL, genuine weight axis, full Russian/English repertoire; Book/mono bytes preserved; chosen default 14sp activity labels measured <233dp by font advances')
    print('APK Golos SHA256',sha256(a.read('assets/fonts/golos.ttf')).hexdigest())
