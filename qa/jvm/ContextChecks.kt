package dev.lumen.chat

import kotlin.random.Random

fun main() {
    val small = ChatSettings(contextTokens = 1024)
    val newest = ChatMessage("user", "CURRENT: Как найти ответ? 你好 🌙")
    val image = ChatAttachment("image", "фото.png", "image/png", 68L, imagePath = "fixture-image")
    val doc = ChatAttachment("file", "Заметка [QA]\n.txt", "text/plain", 121L,
        text = "DOCUMENT-SENTINEL", truncated = true)
    var checks = 0
    fun pass(name: String) {
        checks += 1
        println("PASS: $name")
    }
    fun assertBudget(prepared: PreparedContext, budget: Int) {
        check(prepared.estimatedTokens == prepared.messages.sumOf(ContextBuilder::estimate))
        check(prepared.estimatedTokens in 0..budget) { "estimated ${prepared.estimatedTokens}, budget $budget" }
    }
    val raw = listOf(ChatMessage("system", "DO-NOT-INHERIT"),
        ChatMessage("developer", "DO-NOT-INHERIT-2"),
        ChatMessage("user", "Привет!"), ChatMessage("assistant", "Здравствуйте."), newest)
    val noSystem = ContextBuilder.build(raw, small)
    check(noSystem.messages.map { it.text } == raw.drop(2).map { it.text })
    check(noSystem.summary.isEmpty() && noSystem.droppedCount == 0)
    val system = ContextBuilder.build(raw, small.copy(systemPrompt = "Вежливый тон."))
    check(system.messages.count { it.role == "system" } == 1)
    check(system.messages[0].text == "Вежливый тон.")
    assertBudget(system, 1024)
    pass("blank by default; these settings alone may add an explicit system prompt")

    val medium = listOf(ChatMessage("user", "a".repeat(900)),
        ChatMessage("assistant", "b".repeat(900)), ChatMessage("user", "c".repeat(900)), newest)
    val withBudget = ContextBuilder.build(medium, small)
    check(withBudget.messages.map { it.id } == medium.map { it.id })
    check(withBudget.droppedCount == 0)
    assertBudget(withBudget, 1024)
    pass("when the entire modest conversation fits it is preserved without a summary")

    val long = (0..15).map { i ->
        ChatMessage(if (i % 2 == 0) "user" else "assistant", "turn:$i " + "б".repeat(180),
            attachments = listOf(doc))
    } + newest
    val reduced = ContextBuilder.build(long, small, "MY-SAVED-NOTE")
    check(reduced.messages.last().id == newest.id && reduced.messages.last().text == newest.text)
    check(reduced.droppedCount > 0 && reduced.summary.isNotEmpty())
    check(!reduced.summary.contains(doc.text) && !reduced.summary.contains(doc.name))
    check(reduced.messages.single { it.id == "summary" }.role != "system")
    val noMemory = ContextBuilder.build(long, small.copy(memoryEnabled = false), "MY-SAVED-NOTE")
    check(noMemory.summary.isEmpty() && noMemory.messages.none { it.id in setOf("summary", "memory") })
    check(noMemory.messages.last().id == newest.id)
    assertBudget(reduced, 1024)
    assertBudget(noMemory, 1024)
    pass("older context clipped; summary not privileged and excludes attachment bodies; memory-off honored")

    val preparedDoc = ContextBuilder.build(listOf(newest.copy(attachments = listOf(doc))), small)
    check(preparedDoc.messages.last().text.contains(doc.text))
    check(preparedDoc.messages.last().text.contains("[Импортирован не весь файл]"))
    check(!preparedDoc.messages.last().text.contains("[QA]"))
    check(preparedDoc.messages.last().attachments.isEmpty())
    val clipped = ContextBuilder.build(listOf(newest.copy(text = "🤖".repeat(2000), attachments = listOf(doc))), small)
    check(clipped.latestTruncated)
    check(clipped.messages.last().text.endsWith("…"))
    check(!clipped.messages.last().text.any { it == '\uFFFD' })
    val clippedBody = clipped.messages.last().text.dropLast(1)
    check(!clippedBody.endsWith("\uD83E")) // no dangling high surrogate before the truncation mark
    assertBudget(clipped, 1024)
    pass("document body and truncation markers, long latest message bounded without broken surrogate")

    val vision = ContextBuilder.build(listOf(newest.copy(attachments = listOf(image))), small.copy(contextTokens = 4096))
    check(vision.messages.last().attachments == listOf(image) && !vision.latestTruncated)
    val lowVision = ContextBuilder.build(listOf(newest.copy(attachments = listOf(image))), small)
    check(lowVision.messages.last().attachments.isEmpty() && lowVision.latestTruncated)
    assertBudget(lowVision, 1024)
    pass("vision files remain in larger contexts, overflow flagged in low budget")

    val rng = Random(749)
    repeat(250) {
        val budget = rng.nextInt(1024, 16385)
        val old = List(rng.nextInt(0, 30)) {
            ChatMessage(if (rng.nextBoolean()) "user" else "assistant",
                "中文🌙с".repeat(rng.nextInt(0, 300)),
                attachments = if (rng.nextBoolean()) List(rng.nextInt(0, 6)) { if (rng.nextBoolean()) image else doc }
                              else emptyList())
        }
        val checked = ContextBuilder.build(old + newest, small.copy(
            contextTokens = budget, memoryEnabled = rng.nextBoolean(),
            systemPrompt = "Промпт!".repeat(rng.nextInt(0, 150))), "текст памяти")
        assertBudget(checked, budget)
        check(checked.messages.last().id == newest.id)
    }
    pass("250 deterministic randomized contexts respect computed budget and keep newest user turn")

    val source = WebSource("  Документ\nОфициальный  ", "HTTPS://EXAMPLE.com:443/a?q=1#fragment", "LOCAL-ONLY-SNIPPET", 1L)
    val validated = validatedWebSources(listOf(source, source.copy(url="https://example.com/a?q=1")))
    check(validated.size == 1 && validated[0].url == "https://example.com/a?q=1" && validated[0].title == "Документ Официальный")
    val unsafeUrls = listOf("http://example.com", "file:///etc/passwd", "javascript:alert(1)", "https://user:pass@example.com/", "https://localhost/a", "https://127.0.0.1/x", "https://[::1]/", "https://foo.internal/", "https://example.com:8443/", "https://example.com/?access%5ftoken=x", "https://example.com/?X-Amz-Signature=x", "https://example.com/%0a")
    check(validatedWebSources(unsafeUrls.map { WebSource("bad", it) }).isEmpty())
    val cappedSources = validatedWebSources(List(160) { WebSource("a".repeat(500), "https://example.com/$it", "b".repeat(2000), -1L) })
    check(cappedSources.size == 120 && cappedSources.all { it.title.length == 200 && it.snippet.length == 600 && it.fetchedAt > 0 })
    val withSources = ChatMessage("assistant", "Ответ", webSources=validated)
    val ctx = ContextBuilder.build(listOf(withSources, newest), small)
    check(ctx.messages.all { it.webSources.isEmpty() } && ctx.messages.none { it.text.contains("LOCAL-ONLY-SNIPPET") } && ctx.summary.isEmpty())
    val dataClass = Class.forName("dev.lumen.chat.DataKt")
    val encodeMessage = dataClass.getDeclaredMethod("json", ChatMessage::class.java).apply { isAccessible = true }
    val decodeMessage = dataClass.getDeclaredMethod("message", org.json.JSONObject::class.java).apply { isAccessible = true }
    val json = encodeMessage.invoke(null, withSources) as org.json.JSONObject
    check(json.has("webSources"))
    val restored = decodeMessage.invoke(null, org.json.JSONObject(json.toString())) as ChatMessage
    check(restored == withSources)
    val userJson = encodeMessage.invoke(null, withSources.copy(role="user")) as org.json.JSONObject
    check(!userJson.has("webSources"))
    userJson.put("webSources", json.getJSONArray("webSources"))
    check((decodeMessage.invoke(null, userJson) as ChatMessage).webSources.isEmpty())
    json.remove("webSources")
    check((decodeMessage.invoke(null, json) as ChatMessage).webSources.isEmpty())
    pass("web source validation, 120-cap, legacy/assistant-only roundtrip, context metadata exclusion")

    val oneMillion = ChatSettings(contextTokens=ContextBuilder.MAX_BUDGET, memoryEnabled=false)
    check(ContextBuilder.MAX_BUDGET == 1_000_000 && ChatSettings().contextTokens == 16384)
    val bigTurn = ChatMessage("user", "a".repeat(2_900_000))
    val bigPrepared = ContextBuilder.build(listOf(bigTurn), oneMillion)
    check(bigPrepared.estimatedTokens in 900_000..1_000_000 && !bigPrepared.latestTruncated)
    check(bigPrepared.messages.last().text == bigTurn.text)
    val tooBig = ChatMessage("user", "🌙".repeat(800_000))
    val clippedBig = ContextBuilder.build(listOf(tooBig), oneMillion.copy(contextTokens=Int.MAX_VALUE))
    check(clippedBig.latestTruncated && clippedBig.estimatedTokens <= 1_000_000)
    check(clippedBig.messages.last().text.endsWith("…") && !clippedBig.messages.last().text.dropLast(1).last().isHighSurrogate())
    val imageTurns = List(4) { ChatMessage("user", "images-$it", attachments=List(4) { image }) }
    val boundedImages = ContextBuilder.build(imageTurns, oneMillion)
    check(boundedImages.messages.sumOf { it.attachments.size } <= 8 && boundedImages.droppedCount > 0)
    check(boundedImages.messages.last().id == imageTurns.last().id && !boundedImages.latestTruncated)
    val planText = "Первая строка\nВторая строка"
    val withPlan = ChatMessage("assistant", "Ответ", researchPlan=planText)
    val planContext = ContextBuilder.build(listOf(withPlan, newest), small)
    check(planContext.messages.all { it.researchPlan.isEmpty() && !it.text.contains(planText) })
    val dataClassPlan = Class.forName("dev.lumen.chat.DataKt")
    val encodePlan = dataClassPlan.getDeclaredMethod("json", ChatMessage::class.java).apply { isAccessible = true }
    val decodePlan = dataClassPlan.getDeclaredMethod("message", org.json.JSONObject::class.java).apply { isAccessible = true }
    val planJson = encodePlan.invoke(null, withPlan) as org.json.JSONObject
    check(planJson.getString("researchPlan") == planText)
    check((decodePlan.invoke(null, planJson) as ChatMessage).researchPlan == planText)
    check(!(encodePlan.invoke(null, withPlan.copy(role="user")) as org.json.JSONObject).has("researchPlan"))
    planJson.put("researchPlan", "x".repeat(3000))
    check((decodePlan.invoke(null, planJson) as ChatMessage).researchPlan.length == 2500)
    planJson.put("researchPlan", "line\u0000one\r\nline\ttwo\u202e")
    check((decodePlan.invoke(null, planJson) as ChatMessage).researchPlan == "lineone\nline two")
    pass("1M context ceiling, oversized latest rejection, bounded vision payload and local plan roundtrip")

    val parityCases = listOf("", "hello", "Привет", "中文", "🌙", "x\uD800y", "\uDC00", "\uD800\uDC00", "\n\r\u0000", "é")
    fun parity(value:String) {
        val expected = 16 + (value.toByteArray(Charsets.UTF_8).size + 2) / 3
        check(ContextBuilder.estimate(ChatMessage("user", value)) == expected)
    }
    parityCases.forEach(::parity)
    repeat(750) {
        val value = buildString { repeat(rng.nextInt(0, 100)) { append(rng.nextInt(0, 65536).toChar()) } }
        parity(value)
    }
    pass("linear UTF-8 estimator matches previous byte-array calculation over 760 mixed/random inputs")
    println("$checks context scenario groups passed.")
}
