#!/usr/bin/env python3
"""Read-only checks of privacy and confirmation seams added in Lumen Beta."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

base = Path(__file__).resolve().parents[1] / "app/src/main"
sources = base / "java/dev/lumen/chat"
activity = (sources / "MainActivity.kt").read_text()
workspace = (sources / "WorkspaceActivity.kt").read_text()
math = (sources / "MathRender.kt").read_text()
geometry = (sources / "GeometryActivity.kt").read_text()
artifact = (sources / "ArtifactStore.kt").read_text()
manifest = ET.parse(base / "AndroidManifest.xml").getroot()
am = "{http://schemas.android.com/apk/res/android}"
def span(src, lo, hi):
    return src.split(lo, 1)[1].split(hi, 1)[0]
def compact(s):
    return re.sub(r"\s+", "", s)

reason = span(activity, "private fun prepareAndSend(", "private fun pollGeneration(")
assert "effort!=null&&!effortChoices(opt).any{it.id==effort}" in compact(reason)
assert "GenerationCoordinator.start(this,GenerationRequest(c,messages,title,consumeDraft,opt,config," in compact(reason)
assert 'effort,supportsImages,if(directTool)""elsememory,if(directTool)""elselocalClassName' in compact(reason)
service = (sources / "GenerationService.kt").read_text()
assert "ApiClient.stream(request.config,request.settings.model,messages,request.effort,request.settings.temperature,call,onDelta)" in compact(service)
scope = span(activity, "private fun prefScope(", "private fun renderFiles(")
assert 'prefScope("chosen-effort:",s.baseUrl,s.model)' in compact(scope)
assert "Заявлено API" in scope and "Экспериментально:" in scope
print("PASS: model/provider option scoping, evidence labels and no silent effort fallback")

composer_tools = span(activity, "private fun openComposerTools(", "private fun prepareInteractiveDraft(")
make_interactive = span(activity, "private fun prepareInteractiveDraft(", "private fun chooseStudyMode(")
apply_draft = span(activity, "private fun applyEditableDraft(", "private fun pickAttachment(")
assert "GeometryActivity.intent" in composer_tools and "prepareInteractiveDraft()" in composer_tools
assert "applyEditableDraft(chat.id,prepared)" in compact(make_interactive)
assert "chat.copy(draft=prepared)" in compact(apply_draft)
assert all(x not in composer_tools+make_interactive+apply_draft for x in ("startGeneration", "sendDraft(", "GenerationCoordinator.start"))
print("PASS: interactive generation prompt only fills a draft; opening local geometry does not hit API")

request = span(workspace, "fun start(app:", "class WorkspaceActivity")
assert "listOf(RequestMessage(\"user\",prompt,listOfNotNull(image)))" in compact(request)
assert "settings.systemPrompt" not in request and "ContextBuilder" not in request and ".memory()" not in request
pick = span(workspace, "private fun editSelection()", "private fun send(")
assert "WorkspaceText.capture(doc.text,editor.selectionStart,editor.selectionEnd,doc.rev)" in compact(pick)
assert "selected.selected" in pick and "crop.image(rect)" in pick
assert "WorkspaceSession.state().doc.rev!=doc.rev" in compact(pick)
dialog = span(workspace, "private fun promptDialog(", "private fun bar(")
assert 'primary="Отправить"to{' in compact(dialog)
assert "elseconfirm(text)" in compact(dialog)
popup = span(workspace, "private fun popup(", "private fun bar(")
assert "primary?.let" in popup and "action(row,text){if(perform())" in compact(popup)
proposal = span(workspace, "private fun showProposal(", "private fun exportCurrent(")
assert "WorkspaceSession.apply(value)" in proposal and '"Применить"' in proposal
assert "value.rev==current.rev" in compact(proposal)
state = span(workspace, "fun apply(proposal:", "fun cancel()")
assert "proposal.rev!=doc.rev" in compact(state)
assert "WorkspaceText.apply(" in state and "undoRev!=doc.rev" in compact(state)
print("PASS: only task/text selection/pixel crop sent; send and apply require user action, stale edits rejected")

assert 'File(context.cacheDir, "workspace-artifacts")' in artifact
assert 'UUID.randomUUID().toString() + "." + format.extension' in artifact
assert "FileOutputStream(file)" in artifact and "16_777_216L" in artifact
assert 'Intent.ACTION_CREATE_DOCUMENT' in workspace and 'uri?.scheme == "content"' in workspace
assert ".openOutputStream(uri," in workspace and ".openOutputStream(" not in artifact
pdf=artifact.split("private object StructuredPdf",1)[1]
assert "StructuredPdf.write(DocumentStructure.parse(normalized), out)" in artifact
assert "check(number<150)" in compact(pdf) and "number++;page=document.startPage" in compact(pdf)
assert "document.finishPage(p);page=null" in compact(pdf) and "document.close()" in pdf
assert "Thread.currentThread().isInterrupted" in pdf and "valp=page?:return" in compact(pdf)
print("PASS: bounds, generated cache name, Android content picker and PDF page limits")

for guard in ('allowFileAccess = false','allowContentAccess = false','blockNetworkLoads = true',
              "connect-src 'none'", "frame-src 'none'", 'shouldInterceptRequest', 'url.scheme == "data"'):
    assert guard in math, guard
assert "addJavascriptInterface" not in math and "script-src 'sha256-" in math
assert "java.net" not in geometry and "WebView" not in re.sub(r"/\*.*?\*/", "", geometry, flags=re.S)
for name in ("WorkspaceActivity", "GeometryActivity"):
    a = next(e for e in manifest.iter("activity") if e.get(am+"name") == "dev.lumen.chat."+name)
    assert a.get(am+"exported") == "false"
print("PASS: math local-only, geometry native, newly added screens are not exported")
