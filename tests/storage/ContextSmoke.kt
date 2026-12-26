package dev.lumen.chat

fun main() {
    val settings = ChatSettings(contextTokens = 1024, systemPrompt = "Краткость.")
    val file = ChatAttachment("document", "notes.docx", "text/plain", 10, "Материалы пользователя.")
    val small = ContextBuilder.build(listOf(ChatMessage("user", "Ответь", attachments = listOf(file))), settings)
    check(small.messages.first().role == "system")
    check(small.messages.last().text.contains(file.text))
    check(small.messages.last().attachments.isEmpty())
    check(!small.latestTruncated)
    val noSystem = ContextBuilder.build(listOf(ChatMessage("user", "Привет")), ChatSettings())
    check(noSystem.messages.none { it.role == "system" })

    val short = "Проверка старой реплики, контекст должен быть стабилен. "
    val newest = ChatMessage("user", "Текущий вопрос: «Сколько?»")
    val old = (0..30).map { ChatMessage(if (it % 2 == 0) "user" else "assistant", "$it/$short".repeat(12), attachments = listOf(file)) }
    val compressed = ContextBuilder.build(old + newest, settings, "Мне нужны точные факты.")
    check(compressed.messages.last() == newest)
    check(compressed.estimatedTokens <= 1024)
    check(compressed.summary.isNotBlank())
    check(!compressed.summary.contains(file.text))
    check(compressed.droppedCount > 0)
    check(compressed.messages.first { it.id == "summary" }.role == "user")
    val changed = old.map { it.copy(text = "Другие данные: " + it.text) }
    check(ContextBuilder.build(changed + newest, settings).summary != ContextBuilder.build(old + newest, settings).summary)
    val without = ContextBuilder.build(old + newest, settings.copy(memoryEnabled = false), "Секретные заметки")
    check(without.summary.isEmpty() && without.messages.none { it.id == "memory" })

    val image = ChatAttachment("img", "x.png", "image/png", 111, imagePath = "img")
    val big = ChatMessage("user", "😀 и объёмный текст".repeat(10000), attachments = listOf(image, file))
    val clipped = ContextBuilder.build(listOf(big), settings)
    check(clipped.latestTruncated)
    check(clipped.estimatedTokens <= 1024)
    check(clipped.messages.last().text.endsWith("…"))
    check(clipped.messages.last().text.dropLast(1).lastOrNull()?.isHighSurrogate() != true)
    val reasonable = ContextBuilder.build(listOf(ChatMessage("user", "Распознай", attachments = listOf(image))), ChatSettings())
    check(reasonable.messages.last().attachments.single() == image)
    check(!reasonable.latestTruncated)
    println("ContextSmoke: passed (verbatim preferred, scoped notes, deterministic summary, attachment bounds, Cyrillic/emoji)")
}
