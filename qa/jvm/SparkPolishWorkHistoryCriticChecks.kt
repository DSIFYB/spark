package dev.lumen.chat

/** Screen-shot-driven status differentiator: FAILED is a stored execution
 * state, but it no longer means every visible row should read Error. */
fun main(){
    val pause="Пауза после нескольких обращений к модели. Готовые действия сохранены. Продолжение только вручную."
    val rejected="Модель не смогла исправить формат команды. Отклонённое действие не выполнялось; готовые файлы сохранены."
    val row=WorkTask(title="Тест",prompt="Create a report",status=WorkStatus.FAILED,error=pause)
    check(WorkHistoryState.from(row)==WorkHistoryState.PAUSED)
    check(WorkHistoryState.from(row.copy(status=WorkStatus.INTERRUPTED))==WorkHistoryState.PAUSED)
    check(WorkHistoryState.from(row.copy(error=rejected))==WorkHistoryState.COMMAND_REJECTED)
    check(WorkHistoryState.from(row.copy(error="HTTP 429"))==WorkHistoryState.FAILED)
    check(WorkHistoryState.from(row.copy(error="Нужно уточнить: какой формат?"))==WorkHistoryState.QUESTION)
    val question=WorkQuestion("Какой формат?",listOf("Word","PDF"),0)
    check(WorkHistoryState.from(row.copy(error=null,clarification=question))==WorkHistoryState.QUESTION)
    val answered=row.copy(error=null,clarification=question,addenda=listOf(WorkAddendum(text="Word")))
    check(WorkHistoryState.from(answered)==WorkHistoryState.FAILED) // no fake 'ready'
    check(WorkHistoryState.from(row.copy(status=WorkStatus.STOPPED,error=null))==WorkHistoryState.STOPPED)
    check(WorkHistoryState.from(row.copy(status=WorkStatus.INTERRUPTED,error=null))==WorkHistoryState.INTERRUPTED)
    check(WorkHistoryState.from(row.copy(status=WorkStatus.COMPLETE,error=null))==WorkHistoryState.READY)
    check(WorkHistoryState.from(row.copy(status=WorkStatus.DRAFT,error=null))==WorkHistoryState.DRAFT)
    check(WorkHistoryState.from(row.copy(status=WorkStatus.DRAFT,error="Unreadable input"))==WorkHistoryState.FAILED)
    check(WorkTurnPresentation.state(WorkStatus.INTERRUPTED,false,false,false,pause)==WorkTurnPresentation.State.PAUSED)
    check(WorkTurnPresentation.state(WorkStatus.INTERRUPTED,true,false,false,pause)==WorkTurnPresentation.State.ACTIVE)
    check(row.status==WorkStatus.FAILED&&row.error==pause) // presentation must not mutate evidence
    // No claim of provider signal/active merely because persisted state says running.
    check(projectWorkClock(360,340,null,true).quiet=="5:40")
    check(projectWorkClock(360,340,2,true).signal==WorkClockSignal.RECEIVED)
    println("PASS Work history: paused/rejected/question/failed/stopped distinct, stale clarification not ready, active ownership and real clock policy")
}
