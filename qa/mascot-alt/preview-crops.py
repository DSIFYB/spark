#!/usr/bin/env python3
"""Optional QA visualization of the actual bitmap source rectangles and reserved
fit (Pillow). This is a host asset preview, NOT Android UI screenshots."""
from PIL import Image,ImageDraw,ImageFont
from pathlib import Path
import math,sys

root=Path(__file__).resolve().parents[2]
out=Path(sys.argv[1]) if len(sys.argv)>1 else root/'out/qa/mascot-asset-preview'
out.mkdir(parents=True,exist_ok=True)
im=Image.open(root/'app/src/main/assets/spark_mascot_alt_c.png')
a=im.getchannel('A')
full=(307,18,746,1513);portrait=(358,18,655,315)
assert a.point(lambda n:255 if n>=8 else 0).getbbox()==(313,24,740,1507)
assert im.crop(full).getchannel('A').point(lambda n:255 if n>=8 else 0).getbbox()==(6,6,433,1489)
S=3
font=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',14)
themes=(('#F7F8F9','#131416'),('#141517','#F3F4F6'))
def render(can,rect,w,h,atx,aty,still):
    part=im.crop(rect); sw,sh=part.size; w*=S; h*=S
    sl=math.sin(math.radians(3));bX=min(5*S,w*.075);bY=min(5.5*S,h*.075)
    f=min((w-2-(0 if still else 2*bX))/(sw if still else 1.04*(sw+sh*sl)),(h-2-(0 if still else 2*bY))/(sh if still else 1.04*(sh+sw*sl)))
    part=part.resize((round(sw*f),round(sh*f)),Image.Resampling.LANCZOS)
    can.paste(part,(round(atx+(w-part.width)/2),round(aty+(h-part.height)/2)),part)
can=Image.new('RGB',(800,795),'#e1e4e6');d=ImageDraw.Draw(can)
for i,(bg,fg) in enumerate(themes):
    xx=i*400; d.rectangle((xx,0,xx+399,794),fill=bg)
    d.text((xx+12,12),'Host crop preview · not Android UI',font=font,fill=fg)
    d.text((xx+12,41),'23 / 32 / 48 dp portrait; 3× density',font=font,fill=fg)
    for w,x in [(23,18),(32,118),(48,242)]:render(can,portrait,w,w,xx+x,68,w==23)
    d.text((xx+12,230),'320 dp home hero · 100 × 172 dp',font=font,fill=fg)
    render(can,full,100,172,xx+50,253,False)
can.save(out/'theme-crops.png')
can=Image.new('RGB',(930,715),'#e1e4e6');d=ImageDraw.Draw(can)
for i,(bg,fg) in enumerate(themes):
    xx=i*465;d.rectangle((xx,0,xx+464,714),fill=bg)
    d.text((xx+12,12),'411 dp home hero · 112×208 dp, 3×',font=font,fill=fg)
    render(can,full,112,208,xx+64,42,False)
can.save(out/'hero-full.png')
print('PASS alpha>=8 contained in full-body crop; light/dark host native-fit previews')
