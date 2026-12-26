package dev.lumen.chat

/** Read-only projection of actual durable auxiliary-worker events and result.
 * The UI has no authority to allocate a call, inspect a model's reasoning or
 * invent intermediate text. Historical attempts are not merged into this run. */
internal data class WorkHelperCardData(
    val helper:WorkHelperPresence,
    val timeline:List<WorkHelperTimelineEntry>,
    val result:String?
)

internal object WorkHelperCardProjection {
    fun from(task:WorkTask):WorkHelperCardData? {
        val helper=workHelperPresence(task)?:return null
        val typed=task.events.mapNotNull{event->
            workHelperEvent(event)?.takeIf{event.at>0}?.let{event.at to it}
        }
        val latest=typed.lastOrNull()?.second?:return null
        if(latest.task!=helper.task||latest.effort!=helper.effort)return null
        // A resumed/new request can leave old attempt events and memo in the
        // same task. Start at the most recent actual RUNNING receipt, not at
        // model-created text or a new UI timer.
        val start=typed.indexOfLast{it.second.status==WorkHelperStatus.RUNNING}.coerceAtLeast(0)
        val timeline=ArrayList<WorkHelperTimelineEntry>()
        typed.drop(start).forEach{(at,entry)->
            if(entry.task==helper.task&&entry.effort==helper.effort&&timeline.lastOrNull()?.state!=entry.status)
                timeline+=WorkHelperTimelineEntry(at,entry.status)
        }
        if(timeline.isEmpty())return null
        // The runner verifies the matching completion receipt/fingerprint;
        // never show notes from an unrelated or obsolete helper attempt.
        val result=if(helper.status==WorkHelperStatus.COMPLETE)workHelperResult(task) else null
        val validCompletion=helper.status!=WorkHelperStatus.COMPLETE||result!=null
        val visible=if(validCompletion)helper else helper.copy(status=WorkHelperStatus.FAILED)
        return WorkHelperCardData(visible,timeline.filter{it.state!=WorkHelperStatus.COMPLETE||validCompletion},result)
    }

    internal fun visibleNotes(notes:String):String? = visibleWorkHelperNotes(notes)
}
