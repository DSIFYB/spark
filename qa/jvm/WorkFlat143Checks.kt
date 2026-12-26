package dev.lumen.chat

import java.io.File

fun main(args:Array<String>){
    val src=File(args.single()).readText()
    // Source-level layout invariants plus pure breakpoint logic; not a device rendering claim.
    val files=src.substringAfter("private fun outputFileRow(").substringBefore("private fun renderWorkResults")
    val output=src.substringAfter("val terminals=if(task.codingMode)").substringBefore("val sources=if(task.codingMode)")
    val detail=src.substringAfter("private fun renderDetail(").substringBefore("detailFolderControl?.visibility")
    check("background=card(colors.surface,12,colors.line)" !in files)
    check("minimumHeight=dp(48)" in files && "lp(dp(48),dp(48))" in files)
    check("background=card(colors.surface,12,colors.line)" !in output)
    check("background=card(colors.soft,7)" !in output && "showCodingReceipt(terminal.receipt)" in output)
    check("composerRow.addView(it,lp(-2,-2))" in detail && "footer.addView(it,ww())" !in detail)
    check("InsetDrawable(tap(colors.ink,18),dp(8))" in src && "WorkAnswerRenderer.add(this,body,answer" in src)
    check(WorkUiDiagnostics.workspaceInMenu(320,2f))
    check(!WorkUiDiagnostics.workspaceInMenu(320,1f)&&!WorkUiDiagnostics.workspaceInMenu(400,2f))
    check("codingTurn(task.id)==null||workspaceInMenu()" in src && "if(workspaceInMenu()||page==\"list\")codingTurn(id)" in src)
    println("PASS 1 — flat file/output layout, single-row context composer, 48dp controls and narrow large-text workspace menu policy (source and pure check; no device claim)")

    val timeout="Слишком долго не поступал ответ от модели. Готовые этапы сохранены. Продолжение только вручную."
    check(WorkUiDiagnostics.error(timeout)=="No model response arrived for too long. Completed steps are saved. Continue manually.")
    check(WorkUiDiagnostics.error("Модель не смогла исправить формат команды. Отклонённое действие не выполнялось; готовые файлы сохранены.")!!.contains("not run"))
    check(WorkUiDiagnostics.repairEvent("Команда отклонена без выполнения. Модель исправляет формат вызова (2/2).")!!.contains("(2/2)"))
    check(WorkUiDiagnostics.repairEvent("Команда отклонена без выполнения. Модель исправляет формат вызова (3/2).") == null)
    check(WorkUiDiagnostics.error("Нужно уточнить: каков исходный файл?")==null)
    check(WorkUiDiagnostics.error("Произвольный ответ пользователя или провайдера")==null)
    check("tr(\"$"+"bytes Б\",\"$"+"bytes B\")" in src)
    check("tr(\"История рабочих чатов\",\"Work history\")" in src && "tr(\"Рабочий чат\",\"Work chat\")" in src)
    check("WorkUiDiagnostics.error(failure)" in src && "previewText(tr(\"Подробности ошибки\",\"Error details\"),failure)" in src)
    println("PASS 2 — app errors/repair/timeout localized, unknown and model questions not translated; RU branding, size units and EN details mapped")
}
