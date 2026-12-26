package dev.lumen.chat

/** Exact policy regression derived from the four Samsung screenshots.
 * Native measurement, IME handling and font rasterization remain device QA. */
fun main(){
    for(width in listOf(320,360,411)){
        val h=SparkHeaderGeometry.from(width,1f)
        check(h.compactModes&&!h.showFiles)
        val available=width-24 // 8dp outer + 4dp dock per edge
        val dock=ChatChromeSizing.composerLayout(available,48,48,48,124,true)
        check(dock.inline&&!dock.splitTools&&!dock.splitTrailing)
        check(dock.editorWidth==available-144&&dock.editorWidth>=124)
        val largeHeader=SparkHeaderGeometry.from(width,2f)
        check(!largeHeader.compactModes&&!largeHeader.showFiles)
        val large=ChatChromeSizing.composerLayout(available,48,48,48,248,true)
        check(!large.inline&&large.editorWidth==available)
        check(!large.splitTools&&!large.splitTrailing)
    }
    check(SparkHeaderGeometry.from(600,1f).showFiles)
    check(!SparkHeaderGeometry.from(600,2f).showFiles)
    check(ChatMessagePresentation.answerStyle("book")=="book")
    check(ChatMessagePresentation.answerStyle(null)=="sans")
    check(!ChatMessagePresentation.showHistoryStages(listOf("Обдумываю","Формирую ответ")))
    check(ChatMessagePresentation.showHistoryStages(listOf("Назначаю таймер","Таймер запущен")))
    println("PASS screenshot-derived layout: 320/360/411dp one normal composer row, high-font input retained full width, phone header file-slot reduction, explicit reading style preserved and only actual actions visible")
}
