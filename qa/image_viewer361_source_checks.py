#!/usr/bin/env python3
"""Wiring checks only: Android gesture dispatch/SAF/chooser needs a device."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

root=Path(__file__).resolve().parents[1]
src=root/"app/src/main/java/dev/lumen/chat"
android="{http://schemas.android.com/apk/res/android}"
manifest=ET.parse(root/"app/src/main/AndroidManifest.xml").getroot()
# Keep the viewer regression active after 3.6.1; reject downgrades and
# mismatched version metadata rather than pinning every future build to 62.
version=(manifest.get(android+"versionCode"),manifest.get(android+"versionName"))
core=re.fullmatch(r"(\d+)\.(\d+)\.(\d+)(?:[-+][A-Za-z0-9._-]+)?",version[1] or "")
assert version[0] and version[0].isdigit() and int(version[0])>=62
assert core and tuple(map(int,core.groups()))>=(3,6,1)
gradle=(root/"app/build.gradle.kts").read_text()
assert re.findall(r"^\s*versionCode\s*=\s*(\d+)\s*$",gradle,re.M)==[version[0]]
assert re.findall(r'^\s*versionName\s*=\s*"([^"\n]+)"\s*$',gradle,re.M)==[version[1]]
builder=(root/"build-cli.sh").read_text()
assert re.findall(r"--version-code\s+(\d+)\s+--version-name\s+(\S+)",builder)==[version]
app=manifest.find("application")
viewer=next(e for e in app.findall("activity") if e.get(android+"name")=="dev.lumen.chat.SparkImageViewerActivity")
provider=next(e for e in app.findall("provider") if e.get(android+"name")=="dev.lumen.chat.SparkImageShareProvider")
assert viewer.get(android+"exported")==provider.get(android+"exported")=="false"
assert provider.get(android+"grantUriPermissions")=="true"
assert provider.get(android+"authorities")==manifest.get("package")+".image-share"
assert not list(viewer) and not list(provider)
main=(src/"MainActivity.kt").read_text()
assert "addGeneratedImage(parent,available,chatId,msg.id,image)" in main
assert "SparkGeneratedImageThumb(this,receipt,area.longEdge,generatedImageThumbs.value)" in main
assert "SparkImageViewerActivity.launch(this,target,motionOn())" in main
assert "SparkGeneratedImageActions.save(app,target,uri)" in main
assert "previewGeneratedImage" not in main
assets=(src/"SparkGeneratedImageActions.kt").read_text()
assert "FLAG_GRANT_READ_URI_PERMISSION" in assets and "FLAG_GRANT_WRITE_URI_PERMISSION" not in assets and "FLAG_GRANT_PREFIX_URI_PERMISSION" not in assets
for entry in ("Intent.ACTION_SEND","Intent.EXTRA_STREAM","ClipData.newRawUri","Intent.ACTION_CREATE_DOCUMENT",
    "GeneratedImageStore(app).load(receipt)","claim=true","ParcelFileDescriptor.MODE_READ_ONLY"):
    assert entry in assets,entry
assert 'if(mode!="r"||!reads.tryAcquire())' in assets
ui=(src/"SparkImageViewerActivity.kt").read_text()
assert "startActivity(Intent.createChooser(send," in ui
assert "if(!multiTouch&&!pinch.isInProgress&&now.pointerCount==1)" in ui
assert "io.execute" in ui and "runOnUiThread" in ui
print("PASS Android wiring: private viewer, actual generated-card entry, bounded background decode, exact read-only chooser URI and user-directed SAF")
