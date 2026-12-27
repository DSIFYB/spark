#!/usr/bin/env python3
"""Source wiring only; actual Samsung UI and TalkBack are separate gates."""
from pathlib import Path
r=Path(__file__).resolve().parents[1]/'app/src/main/java/dev/lumen/chat'
main=(r/'MainActivity.kt').read_text(); runner=(r/'GenerationState.kt').read_text(); service=(r/'GenerationService.kt').read_text(); policy=(r/'ExplicitImageMode.kt').read_text()
composer=main.split('private fun renderComposer(',1)[1].split('private fun refreshEffortChip(',1)[0]
assert 'icon("image",tr("Image: выключено","Image: off")' in composer
assert 'researchControl?.let{addView(it,lp(dp(48),dp(48)))}' in composer and 'imageModeControl?.let{addView(it,lp(dp(48),dp(48)))}' in composer
assert 'SparkComposerDock(this,field,attach,toolRow,sendControl)' in composer
assert 'imageRouteChip=imageRoute' in composer and 'imageComposerMode.switch(current)' in composer
assert 'imageComposerMode.clear()' in main.split('private fun markActive(',1)[1].split('private fun generationActive(',1)[0]
refresh=main.split('private fun refreshImageMode()',1)[1].split('private fun openEffortMenu()',1)[0]
assert 'isSelected=enabled' in refresh and 'choice?.route is ImageRoute.Edit->tr("Правка картинки","Edit image")' in refresh and 'choice?.route==ImageRoute.New->tr("Новая картинка","New image")' in refresh and 'contentDescription="Image: $modeLabel"' in refresh
send=main.split('private fun sendDraft()',1)[1].split('private fun retryLast()',1)[0]
assert send.index('startCheck(c,turns,title,true,explicit);return')<send.index('AgentAlarmIntent.resolve')
assert 'explicitImageRequest=explicit!=null' in send and 'explicitImageTurn=explicit' in main
assert 'if(c.messages[userIndex].explicitImageRequest||imageComposerMode.current(c)!=null)' in main
branch=runner.split('val explicit=req.explicitImageTurn',1)[1].split('val imageFollowup=SparkImageIntent.forTurn',1)[0]
assert branch.index('val resolved=ExplicitImageMode.resolve')<branch.index('commitUser()')<branch.index('checkNotNull(generate)')
assert 'backend.stream' not in branch and 'return' in branch
assert 'confirmExplicitImageGeneration(job.request,store,brief,call)' in service
assert 'source==null)TookenImageClient.generate' in service and 'else TookenImageClient.edit' in service
assert 'fun owns(chat:ChatThread)=!chat.temporary' in policy and 'if(latest(chat)!=route||route.target.receipt(chat)==null)' in policy
print('PASS explicit Image composer/active route/accessibility/scope/source freeze/worker/transport wiring; device UI NOT_RUN')
