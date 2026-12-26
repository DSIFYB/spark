#!/usr/bin/env python3
"""Independent final cross-screen source/contrast checks; not device rendering."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
src=root/"app/src/main/java/dev/lumen/chat"
def read(name): return (src/(name+".kt")).read_text()
def compact(s): return re.sub(r"\s+","",s)
def section(s,a,b):return s.split(a,1)[1].split(b,1)[0]

def lum(color):
    channels=[int(color[i:i+2],16)/255 for i in (0,2,4)]
    return sum(k*(v/12.92 if v<=.04045 else ((v+.055)/1.055)**2.4)
               for k,v in zip((.2126,.7152,.0722),channels))
def contrast(a,b):
    hi,lo=sorted([lum(a),lum(b)],reverse=True)
    return (hi+.05)/(lo+.05)

# Parse the ACTUAL source palette lines (all seven/eight fields) instead of
# validating a newly invented representative palette.
palettes=[]
for name in ("MainActivity","WorkActivity","ArenaActivity"):
    source=read(name)
    lines=[line for line in source.splitlines() if "Palette(" in line and "#121212" in line]
    light=[line for line in source.splitlines() if "Palette(" in line and "#FAFAFA" in line]
    assert len(lines)==1 and len(light)==1,name
    pair=[]
    for theme,line in (("dark",lines[0]),("light",light[0])):
        colors=[x[1:] if x.startswith("#") else "FFFFFF"
                for x in re.findall(r"#[\dA-Fa-f]{6}|Color\.WHITE",line)]
        assert len(colors) in (7,8),(name,colors)
        bg,surface,soft,line_,ink,muted=colors[:6];paper=colors[-1]
        for foreground in (ink,muted):
            for background in (bg,surface,soft):
                assert contrast(foreground,background)>=4.5,(name,theme,foreground,background)
        assert contrast(ink,paper)>=4.5,(name,theme,"primary")
        pair.append(colors[:6]+[paper])
    palettes.append(pair)
assert all(p==palettes[0] for p in palettes),"primary Chat/Work/Arena tokens diverge"
print("PASS actual shared primary palette text foreground contrast >=4.5:1 on bg/surface/soft, both themes")

main=read("MainActivity");nav=read("SparkCompactNavigation");settings=read("SparkSettingsControls")
header=section(main,"private fun header(","private fun TextView.accessibilityHeadingCompat")
assert "screenWidthDp>=348" in header and "fontScale<=1.2f" in header
assert nav.count("bar.addView(destination(")==2
assert "hideWhileKeyboard(root,bar)" in main and "WindowInsets.Type.ime()" in nav
composer=section(main,"private fun renderComposer(","private fun refreshEffortChip(")
assert "ChatChromeSizing.condenseComposer" in composer and "composeBody.orientation=" in composer
assert "removeView(" not in composer and "setContentView(" not in composer
assert "badgeHeight" in composer and "badgeWidth" in composer
assert "otherJobStrip" not in main
assert 'header(root,"Настройки",back=true' in compact(main)
assert 'label("Настройки",31f' not in main
assert "SettingsLayout.heightCap" in settings and "View.MeasureSpec.AT_MOST" in settings
assert "ScrollView(activity)" in settings and "footerRow?.let" in settings
print("PASS source compact header, actual keyboard reclaim, one persistent EditText, no global busy banner, one settings heading and capped scroll sheet")

generation=read("GenerationState");gs=read("GenerationService");agent=read("AgentLocalActions");logic=read("AgentActionLogic")
intent=read("DirectToolIntent")
branch=section(generation,"val agentAction=AgentActionIntent.resolve","val direct=if(req.researchMode")
assert generation.index("AgentActionIntent.parse(current.text)!=null)throw PrepFailure") < generation.index("backend.save(req.thread)")
assert "agentAction!=null&&req.researchMode!=ResearchMode.OFF" in branch
assert branch.index("backend.save(userChat)")<branch.index("backend.agentAction(")
assert "collected.append(localText)" in branch and "finalCompleted=!answer.failed" in branch
assert "backend.stream(" not in branch and "backend.search(" not in branch
assert "AgentLocalActions.execute(app,store,request,command,call,progress)" in gs
assert "isPermanentAgent(thread)" in intent and "messages.dropLast(1)!=thread.messages" in intent
assert "store.getAgentProfile()?.chatId==request.thread.id" in agent
assert "saveAgentMemoryFor(endpoint,snapshot,next)" in agent
assert "enableIfCurrent(context,existing,city,h,m" in agent
assert "disableIfCurrent(context,expected)" in agent
assert "val enabled=enable(city,hour,minute)" in logic and "if(enabled)" in logic
assert "ApiClient." not in agent and "ApiClient." not in logic
assert "SparkAlarms.execute" in agent
print("PASS exact permanent-Agent new turn, durable user before local effect, actual receipt, schedule scope and explicit local-only memory/alarm path")

work=read("WorkActivity");repo=read("WorkspaceRepository");service=read("WorkService")
send=section(work,"private fun sendFollowup(","private fun stepStatus(")
assert "continueFromTaskId=task.id" in send
assert "WorkFollowupContext.material(task)?.takeIf{includePrevious(task)}" in send
assert "WorkCoordinator.start(this,next.id)" in send and "WorkCoordinator.start(this,task.id)" not in send
assert "conversation(task.id)?.turns" in work
assert "deleteWorkConversation(taskId,active?.taskId)" in service and "synchronized(lock)" in service
assert "chain.latest.id==parent.id" in repo and "readable.unreadable==0" in repo
assert 'expandedHelperDetails.add(task.id)' in work and "visibleWorkEvents(task.events)" in work
print("PASS direct Work successor Send, only selected visible answer, one conversation ancestry/active-group delete, real compact worker progress")
