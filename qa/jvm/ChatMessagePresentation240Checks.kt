package dev.lumen.chat

fun main() {
    check(ChatMessagePresentation.answerStyle(null) == "sans")
    check(ChatMessagePresentation.answerStyle("unknown") == "sans")
    check(ChatMessagePresentation.answerStyle("sans") == "sans")
    check(ChatMessagePresentation.answerStyle("book") == "book")
    check(ChatMessagePresentation.answerStyle("serif") == "book")
    check(!ChatMessagePresentation.showHistoryStages(emptyList()))
    check(!ChatMessagePresentation.showHistoryStages(listOf("Готовлю ответ…","Обдумываю","Формирую ответ")))
    check(ChatMessagePresentation.showHistoryStages(listOf("Обдумываю","Назначаю таймер","Таймер запущен")))
    check(ChatMessagePresentation.showHistoryStages(listOf("Ищу источники в интернете")))
    check(ChatMessagePresentation.showLiveStatus(false, false, false))
    check(!ChatMessagePresentation.showLiveStatus(true, false, false))
    check(ChatMessagePresentation.showLiveStatus(true, true, false))
    check(ChatMessagePresentation.showLiveStatus(true, false, true))
    println("PASS: default regular sans, explicit book retained, technical history quiet and actual steps preserved, live indicators only when needed")
}
