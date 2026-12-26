package dev.lumen.chat

fun main(){
    val original=WorkTask(title="Previous task",prompt="Original private prompt",autoOutputs=true,files=listOf(
        WorkInput(newLocalId(),"original.txt","text/plain","ORIGINAL_SELECTED_SECRET")
    ),steps=listOf(
        WorkStep(title="Read",tool=WorkTool.READ_DOCUMENT,status=WorkStepStatus.COMPLETED,output="READ_SECRET"),
        WorkStep(title="Compose",tool=WorkTool.COMPOSE,status=WorkStepStatus.COMPLETED,output="OLD DRAFT"),
        WorkStep(title="Review",tool=WorkTool.REVIEW,status=WorkStepStatus.COMPLETED,output="FINAL VISIBLE ANSWER"),
        WorkStep(title="Save",tool=WorkTool.SAVE_ARTIFACT,status=WorkStepStatus.COMPLETED,output="SAVE_INTERNAL")
    ),events=listOf(WorkEvent("INTERNAL_EVENT")),status=WorkStatus.COMPLETE)
    val context=WorkFollowupContext.material(original)!!
    check(context.name==WorkFollowupContext.DISPLAY_NAME&&context.mime=="text/plain"&&context.text=="FINAL VISIBLE ANSWER")
    check(context.id!=original.files.single().id&&!context.truncated)
    check(original.prompt=="Original private prompt"&&original.files.single().text=="ORIGINAL_SELECTED_SECRET")
    check(WorkFollowupContext.material(original.copy(status=WorkStatus.RUNNING))==null)
    check(WorkFollowupContext.material(original.copy(steps=emptyList()))==null)
    check(WorkFollowupContext.visibleAnswer(original.copy(autoOutputs=false)).isEmpty())
    check(WorkFollowupContext.material(original.copy(autoOutputs=false))==null)
    val huge="x".repeat(15999)+"🌙"+"end"
    val large=WorkFollowupContext.material(original.copy(steps=listOf(WorkStep(title="Complete",tool=WorkTool.COMPOSE,status=WorkStepStatus.COMPLETED,output=huge))))!!
    check(large.truncated&&large.text.length==15999&&!large.text.last().isHighSurrogate())
    println("Work follow-up fixtures PASS: exact last prepared visible result, no inherited original inputs/events, bounded surrogate-safe snapshot, completed-only")
}
