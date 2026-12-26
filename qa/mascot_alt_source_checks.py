#!/usr/bin/env python3
"""Exact approved artwork, classic draw-path preservation, and Android wiring.
This deliberately does not claim to execute Android Views or TalkBack."""
from pathlib import Path
import hashlib, struct, sys, zipfile

ROOT=Path(__file__).resolve().parents[1]
JAVA=ROOT/'app/src/main/java/dev/lumen/chat'
RES=ROOT/'app/src/main/res'
ASSET=ROOT/'app/src/main/assets/spark_mascot_alt_c.png'
sha=lambda data:hashlib.sha256(data).hexdigest()
raw=ASSET.read_bytes()
assert sha(raw)=='4ca9685ed676ea74658b937c2a82edd43f74691b5e70a5d093abea274ef1d681'
assert raw[:8]==b'\x89PNG\r\n\x1a\n' and raw[12:16]==b'IHDR'
assert struct.unpack('>IIBB',raw[16:26])==(1024,1536,8,6)
for path,expected in {
    'drawable-v26/lumen_icon.xml':'677ebe8870ae2531da720eccfb0612ad6040bcb7bfbaa0f79e184934d54e2113',
    'drawable-v33/lumen_icon.xml':'62c1ec675721edd987693054697d99ad7d659cf2062266ede7e993dfc8eaad32',
    'drawable/lumen_icon.xml':'e5979fa041a31b4abc3510781cef2ad23c0677bfb724bb968b4a4dfe7104e986',
    'drawable/spark_launcher_foreground.xml':'eb7db1126b7fe285a4594e92c60fd16f3490ea950a075c8d44967b18acaa3a5f',
    'drawable/spark_launcher_mono.xml':'fec9f81819f24b9bdbe6c333f7633caf7d51e0679ec2dbdc0b8682a3399b1f39',
    'drawable/spark_mascot.xml':'5258791e89ebd6fe5e0981231ba973c9431413c5599eea28217d4ad32b5f90b6',
    'drawable/spark_mascot_dark.xml':'dbdc7fa165159364ad74db1fd33b359faaa1915b8bd8ada634efbc4ff51b2920',
    'values/spark_launcher_colors.xml':'456f14c3da73015644e776e4645159836010441a203d5cbff5c7f2fe74711ac2',
}.items():assert sha((RES/path).read_bytes())==expected,path
view=(JAVA/'SparkMascotView.kt').read_text()
for start,end,expected in (
    ('internal object MascotMotion','/**\n * Draws the approved','36aa9d22fb37393cd980a01f5729964a677825700b741b64be51f4941eb92c6f'),
    ('        val image=mascot?:return',None,'0c1fba09a7d1d24372c3afe46d95083425fd78340cea498d9f0eab749efbe7f1'),
    ('    override fun onAttachedToWindow()','    /** Fill only the original eye shape','d647a19dd6ee9187fa486a60b33d89c527ee1061fbe756dafac1f20293291111'),
    ('    private fun releasePointer()','    fun setDecorative','0e9e4a618cf8daaa1e7170dbb2821f21004803cefe5428cf8d093068d6b5b0a1'),
):
    i=view.index(start);j=view.index(end,i) if end else len(view)
    assert sha(view[i:j].encode())==expected,start
assert 'variant:SparkMascotVariant=SparkMascotPreferences.current(context)' in view
assert 'fullBody:Boolean=false):View(context)' in view
assert 'SparkAlternateMascotArtwork.load(context)?.let{AlternateRender(it,fullBody)} else null' in view
assert 'alternate?.let{drawAlternate(canvas,it);return}\n        val image=mascot?:return' in view
assert 'hasArtwork&&\n        MascotMotion.eligible(attached,visibleNow(),reducedMotion,ValueAnimator.areAnimatorsEnabled())' in view
assert 'val watch=hasArtwork&&attached&&aggregatedVisible&&windowVisibility==VISIBLE&&!reducedMotion' in view
raster=view.split('private fun drawAlternate(',1)[1].split('override fun onDraw(',1)[0]
assert 'canvas.drawBitmap(art.bitmap,art.rect,art.destination,art.paint)' in raster
assert 'canvas.scale(t.scale,t.scale,cx,cy)' in raster
assert 'eyelid(' not in raster and '.squash' not in raster and 'tint' not in raster.lower()
assert 'reducedMotion||!ValueAnimator.areAnimatorsEnabled()' in raster
appearance=(JAVA/'SparkMascotAppearance.kt').read_text()
assert 'PREFS="spark_visual"' in appearance and 'KEY="agent_mascot"' in appearance
assert 'getString(KEY,null)' in appearance and 'putString(KEY,variant.id).commit()' in appearance
assert '@Synchronized fun load(context:Context)' in appearance and 'if(attempted)return bitmap' in appearance
assert 'inJustDecodeBounds=true;inScaled=false' in appearance and 'inScaled=false;inPreferredConfig=Bitmap.Config.ARGB_8888' in appearance
assert 'image.allocationByteCount>WIDTH*HEIGHT*4' in appearance and '!image.hasAlpha()' in appearance
assert 'URL(' not in appearance and 'openConnection' not in appearance
main=(JAVA/'MainActivity.kt').read_text()
assert 'setting(aesthetics,"spark",tr("Маскот агента","Agent mascot"),mascotSettingDetail()){chooseMascot()}' in main
assert 'setting(aesthetics,"spark",tr("Стиль интерфейса","Interface style")' in main
chooser=main.split('private fun chooseMascot(){',1)[1].split('private fun openSettings(){',1)[0]
assert 'SparkMascotView(this,variant=variant,fullBody=true)' in chooser
assert 'setDarkMode(darkMode);setReducedMotion(true);setDecorative(true)' in chooser
assert 'selected=variant==effective' in chooser
assert 'val available=!alternate||alternateAvailable' in chooser and 'if(available&&page=="settings"&&settingsScroll===owner&&!destroyed&&!isFinishing)' in chooser
assert 'SparkMascotPreferences.save(this,variant)' in chooser and 'chooser?.dismiss();openSettings()' in chooser
assert 'dialog().setTitle(tr("Маскот агента","Agent mascot"))' in chooser and '.setView(body).show()' in chooser
assert 'row.isEnabled=available;row.isClickable=available;row.isFocusable=true' in chooser
assert 'agentMascot(SparkMascotView.State.IDLE,fullBody=true)' in main
assert 'if(hero.isAlternateArtwork)' in main and 'val heroSize=if(resources.configuration.screenWidthDp<320)92 else 112' in main
assert 'headerMascot=agentMascot(agentOperationalState()).also{contentRow.addView(it,lp(dp(32),dp(32)))}' in main
assert 'SparkMascotView(this,fullBody=fullBody).apply{' in main
assert 'setReducedMotion(reduced||homeAgentMascot!=null)' in main
assert main.count('SparkMascotPreferences.save(')==1
nav=(JAVA/'SparkCompactNavigation.kt').read_text()
assert 'val mascot=SparkMascotView(c).apply{' in nav and 'setDarkMode(darkMode);setReducedMotion(true);setDecorative(true)' in nav
assert 'destination(SparkLocale.t(c,"Агент","Agent"),active==2,mascot,onAgent)' in nav
assert 'setPlayfulTouchEnabled' not in nav
if len(sys.argv)>1 and sys.argv[1]:
    with zipfile.ZipFile(sys.argv[1]) as apk:
        assert apk.read('assets/spark_mascot_alt_c.png')==raw
        assert apk.namelist().count('assets/spark_mascot_alt_c.png')==1
    print('PASS exact original PNG included once in unsigned APK')
print('PASS approved RGBA asset, eight byte-identical classic/launcher resources, classic motion/draw/touch/lifecycle, native variant selector/home/header/dock/fallback wiring')
