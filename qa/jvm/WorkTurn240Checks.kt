package dev.lumen.chat

import org.json.JSONObject

fun main() {
    val state=WorkTurnPresentation::state
    check(state(WorkStatus.RUNNING,true,false,false,null)==WorkTurnPresentation.State.ACTIVE)
    check(state(WorkStatus.RUNNING,true,true,false,null)==WorkTurnPresentation.State.STOPPING)
    check(state(WorkStatus.RUNNING,false,false,false,null)==WorkTurnPresentation.State.UNCONFIRMED)
    check(state(WorkStatus.RUNNING,false,false,true,null)==WorkTurnPresentation.State.QUESTION)
    check(state(WorkStatus.DRAFT,false,false,false,null)==WorkTurnPresentation.State.SAVED)
    check(state(WorkStatus.DRAFT,false,false,false,"Invalid input")==WorkTurnPresentation.State.FAILED)
    check(state(WorkStatus.FAILED,false,false,false,
        "Модель не смогла исправить формат команды. Отклонённое действие не выполнялось; готовые файлы сохранены.")==
        WorkTurnPresentation.State.COMMAND_REJECTED)
    check(state(WorkStatus.FAILED,false,false,false,
        "Пауза после нескольких обращений к модели. Готовые действия сохранены. Продолжение только вручную.")==
        WorkTurnPresentation.State.PAUSED)
    check(state(WorkStatus.INTERRUPTED,false,false,false,null)==WorkTurnPresentation.State.INTERRUPTED)
    check(state(WorkStatus.STOPPED,false,false,false,null)==WorkTurnPresentation.State.STOPPED)
    check(state(WorkStatus.COMPLETE,false,false,false,null)==WorkTurnPresentation.State.READY)
    println("PASS: live ownership, pause and rejected-command evidence drive one truthful Work state.")

    val matched=WorkResultProjection.FileState.MATCH
    val changed=WorkResultProjection.FileState.CHANGED
    fun file(name:String,status:WorkResultProjection.FileState)=WorkResultProjection.FileResult(
        WorkResultProjection.FileReceipt(name,1,"0".repeat(64)),status)
    val assets=listOf(file("documents/other.html",matched),file("site.js",matched),file("index.html",changed),
        file("site.css",matched),file("preview/index.html",matched))
    check(WorkTurnPresentation.prioritizeFiles(assets,setOf("documents/other.html","index.html","preview/index.html"))
        .map{it.receipt.path}==listOf("preview/index.html","documents/other.html","site.js","site.css","index.html"))
    val first=WorkCodingReceipt(1,"terminal","","a",JSONObject().put("exitCode",1).put("stdout","")
        .put("stderr","Usage: wc [-l|-w|-c] path\n").put("truncated",false).toString(),false)
    val last=WorkCodingReceipt(2,"terminal","","b",JSONObject().put("exitCode",0).put("stdout","2\n")
        .put("stderr","").put("truncated",false).toString(),true)
    val results=WorkResultProjection.terminals(listOf(first,last))
    check(results[0].result.stderr=="Usage: wc [-l|-w|-c] path\n"&&results[0].result.exitCode==1)
    check(results[1].result.stdout=="2\n"&&results[1].result.exitCode==0)
    println("PASS: verified web preview outranks dependencies only on digest match; terminal text remains exact.")
}
