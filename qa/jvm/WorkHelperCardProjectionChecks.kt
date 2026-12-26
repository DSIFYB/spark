package dev.lumen.chat

import org.json.JSONObject

fun main(){
    val receipt="a".repeat(64)
    val assignment="Проверить факты"
    fun event(state:WorkHelperStatus,at:Long,proof:String?=null,task:String=assignment)=WorkEvent(
        "spark.helper.v1:"+JSONObject().put("assignment",task).put("effort","high").put("status",state.name)
            .apply{if(proof!=null)put("resultFingerprint",proof)}.toString(),createdAt=at
    )
    val initial=WorkTask(title="Test",prompt="Test",status=WorkStatus.RUNNING)
    check(WorkHelperCardProjection.from(initial.copy(events=listOf(WorkEvent("Агент начал задачу"))))==null)
    val running=event(WorkHelperStatus.RUNNING,10)
    val thinking=event(WorkHelperStatus.THINKING,20)
    val writing=event(WorkHelperStatus.WRITING,30)
    val complete=event(WorkHelperStatus.COMPLETE,40,receipt)
    val saved=initial.copy(events=listOf(running,thinking,WorkEvent("fake raw reasoning",createdAt=25),writing,complete),
        helperMemo=WorkHelperMemo(receipt,"<think>private thoughts</think>Факт проверен."),status=WorkStatus.COMPLETE)
    val card=checkNotNull(WorkHelperCardProjection.from(saved))
    check(card.helper.task==assignment&&card.helper.effort=="high"&&card.helper.status==WorkHelperStatus.COMPLETE)
    check(card.timeline.map{it.at}==listOf(10L,20L,30L,40L))
    check(card.timeline.map{it.state}==listOf(WorkHelperStatus.RUNNING,WorkHelperStatus.THINKING,WorkHelperStatus.WRITING,WorkHelperStatus.COMPLETE))
    check(card.result=="Факт проверен.")
    val mismatched=checkNotNull(WorkHelperCardProjection.from(saved.copy(helperMemo=WorkHelperMemo("b".repeat(64),"stale"))))
    check(mismatched.result==null&&mismatched.helper.status==WorkHelperStatus.FAILED)
    val hiddenOnly=checkNotNull(WorkHelperCardProjection.from(saved.copy(helperMemo=WorkHelperMemo(receipt,"<think>private</think>"))))
    check(hiddenOnly.result==null&&hiddenOnly.helper.status==WorkHelperStatus.FAILED&&
        hiddenOnly.timeline.none{it.state==WorkHelperStatus.COMPLETE})
    val fresh=event(WorkHelperStatus.RUNNING,50)
    val restarted=saved.copy(events=saved.events+fresh,status=WorkStatus.RUNNING)
    val inFlight=checkNotNull(WorkHelperCardProjection.from(restarted))
    check(inFlight.timeline.map{it.at}==listOf(50L)&&inFlight.result==null)
    val interrupted=checkNotNull(WorkHelperCardProjection.from(restarted.copy(status=WorkStatus.INTERRUPTED)))
    check(interrupted.helper.status==WorkHelperStatus.STOPPED&&interrupted.timeline.map{it.at}==listOf(50L)&&interrupted.result==null)
    val malformed=WorkEvent("spark.helper.v1:{\"assignment\":\"bogus\"}",createdAt=60)
    check(WorkHelperCardProjection.from(restarted.copy(events=restarted.events+malformed))==null)
    check(WorkHelperCardProjection.visibleNotes("Итог <think>не показывать")=="Итог")
    check(WorkHelperCardProjection.visibleNotes("private</analysis>готово")=="готово")
    check(WorkHelperCardProjection.visibleNotes("<think><analysis>private</analysis></think>") == null)
    check(WorkHelperCardProjection.visibleNotes("Обычная заметка")=="Обычная заметка")
    check(WorkHelperCardProjection.visibleNotes("Допустимый литерал <think-tank>")=="Допустимый литерал <think-tank>")
    check(WorkHelperCardProjection.visibleNotes("<think data-large=\""+" ".repeat(128)+"\">private</think>Видимая заметка")=="Видимая заметка")
    println("PASS: actual helper event timestamps and selected run, matching persisted receipt only; no stale/fake memo or hidden reasoning markers")
}
