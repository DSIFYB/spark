#!/usr/bin/env python3
"""Read-only regression guard for privacy-critical Native UI bindings."""
from pathlib import Path
import re

P = Path(__file__).resolve().parents[1]
src = (P / "app/src/main/java/dev/lumen/chat/MainActivity.kt").read_text()
manifest = (P / "app/src/main/AndroidManifest.xml").read_text()


def section(start, end):
    return src.split(start, 1)[1].split(end, 1)[0]


key = section("val keyInput=", "var shown=")
for need in ("TYPE_TEXT_VARIATION_PASSWORD", "PasswordTransformationMethod.getInstance()",
             "isSaveEnabled=false", "IMPORTANT_FOR_AUTOFILL_NO"):
    assert re.sub(r"\s+", "", need) in re.sub(r"\s+", "", key), need
assert not re.search(r'val keyInput=edit\(\s*key\b', src), "credential must not populate edit field"
print("PASS: masked API key; no autofill/view state")

widget = (Path(__file__).resolve().parents[1] / "app/src/main/java/dev/lumen/chat/InlineWidgets.kt").read_text()
markup = (Path(__file__).resolve().parents[1] / "app/src/main/java/dev/lumen/chat/InlineWidgetMarkup.kt").read_text()
compact = re.sub(r"\s+", "", widget)
for need in ("allowFileAccess=false", "allowContentAccess=false", "blockNetworkLoads=true",
             "allowFileAccessFromFileURLs=false", "allowUniversalAccessFromFileURLs=false",
             "domStorageEnabled=false", "MIXED_CONTENT_NEVER_ALLOW", "shouldOverrideUrlLoading",
             "shouldInterceptRequest", "onPermissionRequest", "onShowFileChooser"):
    assert need in compact, need
for deny in ("connect-src 'none'", "form-action 'none'", "frame-src 'none'", "object-src 'none'", 'sandbox="allow-scripts"'):
    assert deny in markup, deny
assert "addJavascriptInterface" not in src + widget, "No native bridge allowed"
assert "inlineWidgets.add(" in src and "inlineWidgets.end(threadScroll)" in src and "Открыть предпросмотр" not in src
assert "MAX_LIVE = 3" in widget
frameless = section("private fun addInlineWidget(", "private fun openAnswerWorkspace(")
assert "Color.TRANSPARENT" in frameless and "inlineWidgets.add(" in frameless
assert "background=card" not in re.sub(r"\s+", "", frameless)
for label in ("В чате · без сети", "Увеличить", "Исходный HTML", "Открыть предпросмотр"):
    assert label not in frameless, label
assert "viewport.addView(go" not in src and "tools.addView(go" in src
assert "openAnswerWorkspace(msg.text,widgetExpected,sourceOnly)" in src
assert "event.source!==widget.contentWindow" in markup and "event.origin!=='null'" in markup
assert "Number.isFinite(n)" in markup and "Math.min(16384" in markup
assert "value.isFinite()" in widget and ".coerceIn(72,maxHeightDp())" in widget
print("PASS: frameless full-width inline widget; source in message actions, scroll navigation in composer; bounded numeric size")
print("PASS: generated HTML mounts in chat with bounded, isolated, network/file/content-denied WebView")

send = section("private fun startCheck(", "private fun prepareAndSend(")
assert "previous!=target" in re.sub(r"\s+", "", send)
assert 'setNegativeButton("Отмена"' in send
assert "if(directToolRequest(messages,consumeDraft)){prepareAndSend(c,messages,title,consumeDraft);return}" in re.sub(r"\s+", "", send)
normal=send.split("if(key.isBlank()||settings.model.isBlank())",1)[1]
assert normal.index("setPositiveButton") < normal.index("prepareAndSend")
print("PASS: explicit confirmation before sending an existing chat to a changed endpoint")

for require in ('android:allowBackup="false"', 'android:usesCleartextTraffic="false"'):
    assert require in manifest, require
assert set(re.findall(r'<uses-permission android:name="([^"]+)"', manifest)) == {"android.permission.INTERNET", "android.permission.FOREGROUND_SERVICE", "android.permission.FOREGROUND_SERVICE_DATA_SYNC", "android.permission.POST_NOTIFICATIONS", "android.permission.WAKE_LOCK", "android.permission.RECEIVE_BOOT_COMPLETED", "android.permission.SCHEDULE_EXACT_ALARM", "android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED", "android.permission.VIBRATE"}
print("PASS: manifest permits scoped persisted weather jobs; backup and cleartext disabled")
