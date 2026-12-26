package dev.lumen.chat

/** Small UI-only projection. A model's answer or a receipt alone cannot
 * promote a stopped, interrupted or unfinished task to a completed turn. */
internal object WorkTurnPresentation {
    enum class State { ACTIVE, STOPPING, SAVED, QUESTION, READY, FAILED, COMMAND_REJECTED, PAUSED, STOPPED, INTERRUPTED, UNCONFIRMED }

    fun state(status:WorkStatus,active:Boolean,stopping:Boolean,question:Boolean,error:String?):State {
        if(active)return if(stopping)State.STOPPING else State.ACTIVE
        if(question)return State.QUESTION
        if(status in setOf(WorkStatus.FAILED,WorkStatus.INTERRUPTED)&&error==
            "Пауза после нескольких обращений к модели. Готовые действия сохранены. Продолжение только вручную.")return State.PAUSED
        return when(status){
            WorkStatus.COMPLETE->State.READY
            WorkStatus.STOPPED->State.STOPPED
            WorkStatus.INTERRUPTED->State.INTERRUPTED
            WorkStatus.RUNNING,WorkStatus.PLANNING->State.UNCONFIRMED
            WorkStatus.DRAFT->if(error.isNullOrBlank())State.SAVED else State.FAILED
            WorkStatus.FAILED->when(error){
                "Модель не смогла исправить формат команды. Отклонённое действие не выполнялось; готовые файлы сохранены."->State.COMMAND_REJECTED
                "Пауза после нескольких обращений к модели. Готовые действия сохранены. Продолжение только вручную."->State.PAUSED
                else->State.FAILED
            }
        }
    }

    /** Put the actual openable page before its dependencies, while preserving
     * order for equally useful items. Changed files never qualify for preview. */
    fun prioritizeFiles(verified:List<WorkResultProjection.FileResult>,previewable:Set<String>):
        List<WorkResultProjection.FileResult> = verified.sortedBy { item->
        when {
            item.state!=WorkResultProjection.FileState.MATCH->3
            item.receipt.path in previewable&&item.receipt.path.substringAfterLast('/').equals("index.html",true)->0
            item.receipt.path in previewable->1
            else->2
        }
    }
}
