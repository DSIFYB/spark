#!/usr/bin/env python3
"""Check real variable font files/metrics and their native call sites (not a device render)."""
from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
import re
from zipfile import ZipFile
from fontTools.ttLib import TTFont
from PIL import Image, ImageDraw, ImageFont

ap = ArgumentParser(description=__doc__)
ap.add_argument('--apk', type=Path)
ap.add_argument('--pre2', type=Path, help='optional original Spark 1.1/1.2/1.4 source zip')
ap.add_argument('--specimen', type=Path, help='optional FreeType specimen PNG (not Android screen)')
options = ap.parse_args()
root = Path(__file__).resolve().parents[1]
source = root / 'app/src/main/java/dev/lumen/chat'
assets = root / 'app/src/main/assets/fonts'
contract = (source / 'SparkDesignTokens.kt').read_text()
faces = {
    'golos.ttf': ('Golos Text', '7beaf350d662e9304e61f0781d90ff340ed013c04b2e56607a160db444be2a4c', 'OFL-Golos-Text.txt'),
    'manrope.ttf': ('Manrope', '3ae11c49db0455a3cc33e37d380f20fdb8c7f8b41dc07625c177e3d87a9d6ae6', 'OFL-Manrope.txt'),
    'source-serif.ttf': ('Source Serif 4', '97b2d4da6e3cb494b5a1e66ae176914d852ccabef49e0c02c0df25f3e39aca0b', 'OFL-Source-Serif-4.txt'),
    'ibm-plex-mono.ttf': ('IBM Plex Mono', '6a3412f058c7d8dfd9170c41e85ade48e5156ecb89356110ca57a0a27734af46', 'OFL-IBM-Plex-Mono.txt'),
}
letters = ''.join(chr(c) for c in range(ord('А'), ord('я') + 1)) + 'ЁёABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789'
for file, (family, digest, license_file) in faces.items():
    tt = TTFont(assets / file)
    assert family in tt['name'].getDebugName(1), file
    assert sha256((assets / file).read_bytes()).hexdigest() == digest, file
    assert set(map(ord, letters)) <= tt.getBestCmap().keys(), file
    assert 'SIL OPEN FONT LICENSE' in (assets / license_file).read_text().upper(), file
    if file == 'ibm-plex-mono.ttf':
        glyphs = tt.getBestCmap()
        assert len({tt['hmtx'][glyphs[ord(c)]][0] for c in letters}) == 1
    tt.close()
if options.pre2:
    with ZipFile(options.pre2) as z:
        match = [n for n in z.namelist() if n.endswith('/assets/fonts/golos.ttf')]
        assert len(match) == 1 and z.read(match[0]) == (assets / 'golos.ttf').read_bytes()
    print('PASS: exact OFL Golos Text bytes match the original pre-2.0 Spark source archive')
else:
    print('PASS: pinned OFL Golos Text bytes verified')
if options.apk:
    with ZipFile(options.apk) as z:
        for file, (_, digest, license_file) in faces.items():
            assert sha256(z.read('assets/fonts/' + file)).hexdigest() == digest
            assert 'assets/fonts/' + license_file in z.namelist()
    print('PASS: exact APK font files and licenses match checked sources')

def integer(name):
    return int(re.search(rf'\b{name}\s*=\s*(\d+)f?\b', contract).group(1))

regular, medium, control, progress, dock, title, display = map(integer, ['REGULAR', 'MEDIUM','CONTROL_WEIGHT','PROGRESS_WEIGHT','DOCK_SELECTED_WEIGHT','TITLE_WEIGHT','HEADING'])
assert 'UI_FONT="fonts/golos.ttf"' in contract and 'SANS_READING_FONT=UI_FONT' in contract
assert regular == 460 and 600 <= control <= medium <= dock <= progress < title < display <= 800
axis = next(a for a in TTFont(assets / 'golos.ttf')['fvar'].axes if a.axisTag == 'wght')
assert axis.minValue <= regular < display <= axis.maxValue
print('PASS: full Cyrillic and Latin; real numeric axes form a mild body → action → title hierarchy; Book and mono assets unchanged')

def font(name, size, weight):
    f = ImageFont.truetype(str(assets / name), size)
    f.set_variation_by_axes([weight])
    return f

# Compare outlines at the exact same nominal size, not marketing typography.
sample = 'Съешь ещё этих мягких французских булок 25'
def coverage(weight):
    return sum(bytes(font('golos.ttf', 48, weight).getmask(sample)))
base = coverage(400)
assert base < coverage(regular) < coverage(control) < coverage(title) < coverage(display)
assert coverage(regular) / base < 1.2
print(f'PASS: Golos 460 adds {(coverage(regular)/base-1)*100:.1f}% ink vs 400 at same size; 700 adds {(coverage(title)/base-1)*100:.1f}%; no synthetic bold')

# Three tabs share one measured fallback; large fonts are expected to stack
# instead of truncating. This predicts geometry, not Android TextPaint pixels.
sp = integer('DOCK_SP')
labels = ['Чат','Работа','Агент','Chat','Work','Agent']
for width, scale in [(320,1.0),(360,1.0),(411,1.0),(320,1.5),(360,1.5),(320,2.0),(411,2.0)]:
    max_caption = max(font('golos.ttf', round(sp*scale*4), dock).getlength(s)/4 for s in labels)
    cell = (width-24)/3
    inline = max_caption + integer('DOCK_ICON_DP') + 5 + 8 <= cell
    assert inline if scale==1.0 else max_caption + 8 <= cell
    if width == 320 and scale == 2.0:
        assert not inline
    print(f'PASS: {width} dp ×{scale:.1f} estimate; longest caption {max_caption:.1f} dp, tab {cell:.1f} dp, {"inline" if inline else "stacked"}')
assert integer('TAP_DP')==48 and integer('DOCK_DP')==52 and integer('HEADER_DP')==58
assert 20 < integer('COMPOSER_RADIUS_DP') <= 30 and integer('DOCK_SELECTION_RADIUS_DP')<=18
fonts=(source/'SparkTypography.kt').read_text()
main=(source/'MainActivity.kt').read_text()
work=(source/'WorkActivity.kt').read_text()
renderer=(source/'WorkAnswerRenderer.kt').read_text()
composer=(source/'SparkComposerDock.kt').read_text()
assert fonts.count('weight:Int=SparkDesignTokens.Type.REGULAR')==2
assert 'setFontVariationSettings' in fonts and 'setWeight(weight)' in fonts
assert 'Type.READING_FONT,350' in fonts and 'Type.MONO_FONT,null' in fonts and 'isFakeBoldText=false' in fonts
assert 'fontStyle()=="book"' in main and 'serif else readingSans' in main and 'if(book)serif else readingSans' in work
assert 'fontSize().toFloat()' in main and 'val normal=regular' in renderer and 'textSize=fontSize' in renderer
assert 'SparkTypography.title(this)' in main and 'SparkTypography.title(this)' in work
assert 'ValueAnimator.areAnimatorsEnabled()' in composer and 'ValueAnimator.ofArgb(edge,to)' in composer
assert 'composerSurface?.active(editor.hasFocus(),animate=false)' in composer and 'composerSurface?.active(false,animate=false)' in composer
assert 'focusMotion?.cancel()' in composer and 'setStroke(strokeWidth,edge)' in composer
assert 'setSingleLine' not in composer and 'MeasureSpec' in composer
print('PASS: native font roles wired to Chrome and Work; saved reading choice/size retained; focus tint stops on detach and respects Android motion setting')

if options.specimen:
    # Authored typography specimen, not an edited screenshot or device test.
    pane_w, h, gap, scale = 360, 370, 16, 3
    img=Image.new('RGB',((pane_w*2+gap*3)*scale,h*scale),'#101113')
    d=ImageDraw.Draw(img)
    def p(v):return round(v*scale)
    def text(x,y,s,size,file='golos.ttf',weight=regular,color='#F3F4F6'):
        d.text((p(x),p(y)),s,font=font(file,p(size),weight),fill=color,anchor='lt')
    def rect(x,y,w,h,r,fill,outline=None):
        d.rounded_rectangle((p(x),p(y),p(x+w),p(y+h)),radius=p(r),fill=fill,outline=outline,width=p(1))
    for i, current in enumerate((False,True)):
        x=gap+i*(pane_w+gap)
        regular_weight=460 if current else 400
        ui='golos.ttf' if current else 'manrope.ttf'
        rect(x,16,pane_w,330,20,'#141517','#303236')
        text(x+18,33,'Предлагаемый стиль' if current else 'Spark 2.7.0',12,weight=630,color='#B3B7BD')
        text(x+18,67,'Чем помочь?',30,ui,760 if current else 800)
        text(x+18,119,'Настройки чата',18,ui,700 if current else 650)
        text(x+18,155,'Всё важное на одном экране.',16,weight=regular_weight)
        text(x+18,178,'Пример ответа и размер шрифта.',16,weight=regular_weight)
        text(x+18,218,'Ожидаю ответ…',14,ui,640 if current else 550,'#C9CCD1')
        rect(x+12,252,pane_w-24,52,27 if current else 24,'#1E2022','#303236')
        text(x+28,269,'Напиши сообщение…',15,weight=regular_weight,color='#B3B7BD')
        rect(x+120,313,120,26,16 if current else 14,'#3A3D42')
        text(x+32,319,'Чат',12,weight=regular_weight,color='#B3B7BD')
        text(x+158,319,'Работа',12,weight=630 if current else 550)
        text(x+278,319,'Агент',12,weight=regular_weight,color='#B3B7BD')
    img.save(options.specimen,optimize=True)
    print(f'Saved original FreeType typography specimen: {options.specimen.name}')
