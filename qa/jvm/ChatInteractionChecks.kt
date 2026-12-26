package dev.lumen.chat

private fun followGateChecks() {
    val follow=ChatFollowGate()
    check(follow.canFollow(0L,30,30,0L))
    check(!follow.canFollow(0L,30,29,1000L))
    val beforeTouch=follow.epoch
    follow.touch(ChatFollowGate.Touch.DOWN,100L)
    check(!follow.canFollow(beforeTouch,30,30,100L))
    val duringTouch=follow.epoch
    follow.touch(ChatFollowGate.Touch.MOVE,500L)
    check(!follow.canFollow(duringTouch,30,32,800L))
    follow.touch(ChatFollowGate.Touch.END,810L)
    check(!follow.canFollow(duringTouch,30,35,1100L))
    check(!follow.canFollow(follow.epoch,30,35,989L))
    check(follow.canFollow(follow.epoch,30,35,990L))
    check(!follow.canFollow(follow.epoch,30,28,990L))
}

private fun quoteDraftChecks() {
    val fragment="Пример с эмодзи 🌱\r\nВторая строка\rТретья"
    val original="Черновик\n  со своими пробелами  "
    val quote=ChatQuoteDraft.prepare(fragment,original)
    check(quote=="Цитата из сообщения:\n> Пример с эмодзи 🌱\n> Вторая строка\n> Третья\n\n"+original)
    check(ChatQuoteDraft.prepare(" ",original)==null)
    check(ChatQuoteDraft.prepare("a".repeat(ChatQuoteDraft.MAX_SELECTION),original)?.endsWith(original)==true)
    check(ChatQuoteDraft.prepare("a".repeat(ChatQuoteDraft.MAX_SELECTION+1),original)==null)
    check(ChatQuoteDraft.prepare("Видимый текст","")?.endsWith("\n\n")==true)
}

fun main() {
    followGateChecks()
    quoteDraftChecks()
    println("PASS: original keyboard scroll, queued focus/scroll touch epochs, upward navigation, editable bounded multiline quote")
}
