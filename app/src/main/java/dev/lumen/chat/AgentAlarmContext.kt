package dev.lumen.chat

import java.util.Locale

private fun shortAlarmCancel(raw:String):Boolean {
    if(raw.length !in 3..240||raw.any{it.isISOControl()||it in "`\"'«»“”‘’"})return false
    val text=raw.lowercase(Locale.ROOT).replace('ё','е').trim().trimEnd('.','!').replace(Regex("\\s+")," ")
        .replace(Regex("^(?:пожалуйста|please)[, ]+"),"").replace(Regex("[, ]+(?:пожалуйста|please)$"),"")
    return text.matches(Regex("^(?:(?:отмени(?:ть)?|отключи(?:ть)?|выключи(?:ть)?|останови(?:ть)?)(?: его| этот будильник| будильник)?|(?:cancel|turn off|disable) (?:it|this alarm|the alarm|my alarm|alarm))$"))
}
/** Only the adjacent app-owned registration is eligible. A different tool,
 * missing receipt, or unrelated turn cannot select an alarm. The backend
 * additionally verifies the journal/legacy record before disabling it. */
internal fun AgentAlarmIntent.resolve(thread:ChatThread,messages:List<ChatMessage>):AgentAlarmIntent.Command?{
    if(thread.temporary||!isPermanentAgent(thread))return null
    val latest=messages.lastOrNull()?.takeIf{it.role=="user"&&it.attachments.isEmpty()}?:return null
    val explicit=parseCommand(latest.text)
    if(explicit!=null&&explicit!=AgentAlarmIntent.Command.CancelOnly)return explicit
    if(!shortAlarmCancel(latest.text))return explicit
    val answer=messages.getOrNull(messages.size-2)?.takeIf{it.role=="assistant"&&it.attachments.isEmpty()}
    val prior=messages.getOrNull(messages.size-3)?.takeIf{it.role=="user"&&it.attachments.isEmpty()}
    // Never reinterpret a valid timer/weather/other typed result as an alarm.
    if(answer?.timerReceipt!=null||answer?.weatherCard!=null||answer?.routeCard!=null||answer?.calculatorValue!=null||answer?.hasGeneratedChatArtifacts()==true)return explicit
    val request=prior?.let{parseCommand(it.text) as? AgentAlarmIntent.Command.Create}?.request
    val receipt=answer?.alarmReceipt
    if(prior!=null&&request!=null&&receipt!=null&&prior.id!=latest.id&&
        AlarmRecordCodec.validId(prior.id)&&request.hour==receipt.hour&&request.minute==receipt.minute&&request.days.toSet()==receipt.days.toSet())
        return AgentAlarmIntent.Command.CancelReceipt(receipt,prior.id)
    // If recent conversation identifies only the alarm topic but not the
    // actual target, ask explicitly instead of giving permission to cancel one.
    if(request!=null||receipt!=null||prior?.let{parseCommand(it.text)}==AgentAlarmIntent.Command.ListAlarms)return AgentAlarmIntent.Command.NeedsCancelTarget
    return explicit
}

