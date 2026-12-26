package dev.lumen.chat

/**
 * JVM test of private singleton's apply/undo logic with a synthetic model proposal.
 * No Android Activity, filesystem access, API call, or production reflection is added.
 */
private class Session {
    val type = Class.forName("dev.lumen.chat.WorkspaceSession")
    val proposal = Class.forName("dev.lumen.chat.WsProposal")
    val kind = Class.forName("dev.lumen.chat.WsKind")
    val obj = type.getDeclaredField("INSTANCE").apply { isAccessible = true }.get(null)
    val result = type.getDeclaredField("result").apply { isAccessible = true }
    fun call(name: String, args: Array<Class<*>> = emptyArray(), vararg values: Any?): Any? =
        type.getDeclaredMethod(name, *args).apply { isAccessible = true }.invoke(obj, *values)
    fun doc(): Any {
        val status = checkNotNull(call("state"))
        return status.javaClass.getDeclaredMethod("getDoc").apply { isAccessible = true }.invoke(status)
    }
    fun get(name: String): Any {
        val doc = doc()
        return doc.javaClass.getDeclaredMethod(name).apply { isAccessible = true }.invoke(doc)
    }
    fun replace(text: String) {
        call("replace", arrayOf(String::class.java, String::class.java, ChatAttachment::class.java), "Fixture", text, null)
    }
    fun edit(text: String) {
        call("edit", arrayOf(String::class.java), text)
    }
    fun rev(): Long = get("getRev") as Long
    fun text(): String = get("getText") as String
    fun proposal(kindName: String, newText: String, rev: Long, snap: SelectionSnapshot?): Any {
        val enum = kind.enumConstants.first { (it as Enum<*>).name == kindName }
        val c = proposal.getDeclaredConstructor(kind, String::class.java, String::class.java,
            ArtifactFormat::class.java, Long::class.javaPrimitiveType, SelectionSnapshot::class.java)
        return c.apply { isAccessible = true }.newInstance(enum, newText, "Fixture", ArtifactFormat.TXT, rev, snap)
    }
    fun offer(p: Any) { result.set(obj, p) }
    fun apply(p: Any): Boolean = call("apply", arrayOf(proposal), p) as Boolean
    fun undo(): Boolean = call("undo") as Boolean
}

fun main() {
    val state = Session()
    val original = "Слева 🌙 для правки справа."
    val lo = original.indexOf("🌙")
    val hi = original.indexOf(" справа")
    state.replace(original)
    var rev = state.rev()
    var selected = checkNotNull(WorkspaceText.capture(original, lo, hi, rev))
    val offered = state.proposal("EDIT", "новый фрагмент", rev, selected)
    state.offer(offered)
    check(state.text() == original) // Preview must not apply automatically.
    val copied = state.proposal("EDIT", "новый фрагмент", rev, selected)
    check(!state.apply(copied) && state.text() == original)
    check(state.apply(offered) && state.text() == "Слева новый фрагмент справа.")
    check(state.rev() == rev+1)
    check(!state.apply(offered))
    check(state.undo() && state.text() == original && state.rev() == rev+2)
    check(!state.undo())
    println("PASS: staged result not applied, only current proposal applies, exact span and single undo")

    rev = state.rev()
    selected = checkNotNull(WorkspaceText.capture(original, lo, hi, rev))
    val stale = state.proposal("EDIT", "изменение", rev, selected)
    state.offer(stale)
    state.edit(original + " Ещё.")
    check(!state.apply(stale) && state.text() == original + " Ещё.")
    check(!state.undo())
    val image = state.proposal("IMAGE", "анализ области", state.rev(), null)
    state.offer(image)
    check(!state.apply(image) && state.text().endsWith("Ещё."))
    println("PASS: stale revision and image analysis cannot modify workspace text")

    val create = state.proposal("CREATE", "Текст для нового файла", state.rev(), null)
    state.offer(create)
    check(state.apply(create) && state.text() == "Текст для нового файла")
    check(state.get("getName") == "Fixture.txt")
    check(state.undo() && state.text() == original + " Ещё.")
    println("PASS: confirmed creation name/text and undo restore prior document")
}
