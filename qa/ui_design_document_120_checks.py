#!/usr/bin/env python3
"""Independent final 1.2 source/color/authorization checks, not Android rendering."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]
s=root/"app/src/main/java/dev/lumen/chat"
def read(name):return (s/(name+".kt")).read_text()
def c(text):return re.sub(r"\s+","",text)
def between(text,a,b):return text.split(a,1)[1].split(b,1)[0]
def lum(h):
    p=[int(h[i:i+2],16)/255 for i in (0,2,4)]
    return sum(k*(v/12.92 if v<=.04045 else ((v+.055)/1.055)**2.4) for k,v in zip((.2126,.7152,.0722),p))
def contrast(a,b):
    hi,lo=sorted([lum(a),lum(b)],reverse=True)
    return (hi+.05)/(lo+.05)

accent=read("SparkAccent")
styles={}
for row in accent.splitlines():
    m=re.match(r"\s*(BLUE|SAGE|AMBER|LAVENDER)\(",row)
    if m:styles[m[1]]=re.findall(r"0xFF([0-9A-Fa-f]{6})",row)
assert set(styles)=={"BLUE","SAGE","AMBER","LAVENDER"} and all(len(v)==4 for v in styles.values())
ratios=[]
for name,(li,di,lf,df) in styles.items():
    for ink,colors in ((li,[lf,"FAFAFA","FFFFFF","F0F0EF"]),(di,[df,"121212","1C1C1C","272727"])):
        for color in colors:
            v=contrast(ink,color)
            assert v>=4.5,(name,ink,color,v)
            ratios.append(v)
assert 'if(this==DEFAULT)fallback' in c(accent)
assert 'entries.firstOrNull{it.id==id}?:DEFAULT' in c(accent)
print(f"PASS actual optional accent color pairs on tint and neutral surfaces ≥{min(ratios):.2f}:1, default/unknown preserve original palette")

settings=read("SparkSettingsControls")
thin=between(settings,"fun thinSlider(","fun sliderState(")
assert "setLayerHeight(i,dp(3))" in thin and "setSize(dp(16),dp(16))" in thin
assert "minimumHeight=dp(SettingsLayout.TAP_DP)" in thin
assert "const val TAP_DP=48" in settings
quick=between(settings,"fun showQuickReasoning(","\n    fun ")
assert "QuickReasoningPolicy.ranked(options)" in quick
assert "if(!fromUser||cancelled)return" in quick and "MotionEvent.ACTION_CANCEL" in quick
assert "if(cancelled){cancelled=false;bar.progress=original;preview(currentChoice);return}" in c(quick)
assert "if(closed||!alive()||options.none{it==choice})return" in c(quick)
assert "if(choice.id==selected)return" in c(quick)
assert "QuickReasoningPolicy.requiresWarning(choice,selected)" in quick
assert "setPositiveButton(\"Использовать\")" in quick
assert "s.root.addView(bar,LinearLayout.LayoutParams(-1,s.dp(SettingsLayout.TAP_DP)))" in c(quick)
print("PASS actual small visual track/thumb but 48dp native interactive height, one selected real reasoning level, cancellation and experimental approval")

main=read("MainActivity")
drawer=between(main,"private fun openHistory()","private fun drawerButton(")
assert "val width=minOf(available,dp(520))" in drawer
assert '"Agent" else "Spark",20f' in drawer
projects=drawer.index('pane.addView(projectRow')
assert projects<drawer.index('pane.addView(drawerButton("settings","Настройки"',projects)
assert 'footer.addView(drawerButton("new","Новый чат",true){newChat()},lp(-2,-2))' in drawer
assert "WorkCoordinator.activeTaskId()==work.latestTaskId" in c(drawer)
print("PASS responsive full-phone drawer cap, Projects/Settings before history, compact New chat, exact ongoing Work identity")

editor=read("DocumentEditorActivity");edit=read("DocumentEditPolicy")
send=between(editor,"private fun startModel(","private fun showProposal(")
assert "DocumentSourceResolver.resolve(app,origin)==src" in send
assert "DocumentVersionStore(app).read(src)==h" in send
assert "DocumentModelEditor.propose(" in send and "ApiClient.streamWithInfo(" in send
assert "DocumentVersionStore(app).append" not in send
assert "DocumentEditPolicy.apply" in send and "proposal=candidate" in c(send)
apply=between(editor,"private fun showProposal(","private fun prepareExport(")
assert 'setPositiveButton("Сохранить новую версию",null)' in apply
assert "verifySource={DocumentSourceResolver.resolve(app,origin)==s}" in c(apply)
export=between(editor,"private fun prepareExport(","private fun restoreExport(")
assert "Intent.ACTION_CREATE_DOCUMENT" in export and 'openOutputStream(uri,"wt")' in export
assert "ArtifactStore(app).prepare(s.format,name,value,workDocument=true)" in c(export)
assert "ExportStaging.commit(app,pending.saved,ExportStaging.Proof(pending.size,pending.sha)" in c(export) and "readDestination={app.contentResolver.openInputStream(uri)}" in c(export)
assert "selection.selected.contains(key)" in edit and "call.check()" in edit
manifest=ET.parse(root/"app/src/main/AndroidManifest.xml").getroot()
android="{http://schemas.android.com/apk/res/android}"
activity=[x for x in manifest.findall(".//activity") if x.get(android+"name","").endswith("DocumentEditorActivity")]
assert len(activity)==1 and activity[0].get(android+"exported")=="false"
print("PASS document model proposal revalidates exact selected source/credential/settings, no implicit commit, explicit V2 CAS and new copy export, private Activity")

runner=read("WorkRunner")
assert "if(searchAuthorization==null&&helperRequest==null)WorkPlan.quickDocumentPlan(task)" in c(runner)
assert "WorkPlan.appendDocumentSection" in runner and 'document_section' in runner
assert 'const val MAX_MODEL_CALLS_PER_RUN=3' in runner and 'const val MAX_MODEL_CALLS_PER_TASK=6' in runner
print("PASS simple local planning only with no search/helper, bounded section continuation and attempt caps")
