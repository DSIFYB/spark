package dev.lumen.chat

import java.io.ByteArrayOutputStream
import java.io.File

private fun artifact(kind: ArtifactFormat, content: String): ByteArray =
    ByteArrayOutputStream().also { ArtifactEncoding.write(kind, content, it) }.toByteArray()

fun main(args: Array<String>) {
    var count = 0
    fun pass(s: String) { count++; println("PASS: $s") }
    val raw = "Вступление 🌙\nПример: 中文 <тег> & \"кавычки\"\nСтрока\tколонка\nКонец"
    val chars = "Начало［🙂 текст в выделении］Конец"
    val lo = chars.indexOf("🙂")
    val hi = chars.indexOf("］")
    val rev = 27L
    val clip = checkNotNull(WorkspaceText.capture(chars, hi, lo, rev))
    check(clip.start == lo && clip.end == hi)
    check(clip.selected == "🙂 текст в выделении")
    check(WorkspaceText.apply(chars, rev, clip, "🌕 исправлено") ==
        "Начало［🌕 исправлено］Конец")
    check(WorkspaceText.capture(chars, lo + 1, hi, rev) == null)
    check(WorkspaceText.capture(chars, 0, lo + 1, rev) == null)
    check(WorkspaceText.capture(chars, lo, lo, rev) == null)
    check(WorkspaceText.capture(chars, -1, hi, rev) == null)
    pass("UTF-16 exact reversed selection, surrogate pair protection, non-selected text preserved")

    check(WorkspaceText.apply(chars, rev + 1, clip, "замена") == null)
    check(WorkspaceText.apply(chars + "!", rev, clip, "замена") == null)
    check(WorkspaceText.apply(chars, rev, clip.copy(selected = "🙂 другой текст"), "замена") == null)
    check(WorkspaceText.apply(chars, rev, clip, "t".repeat(WorkspaceText.MAX_CHARS)) == null)
    val isolatedOverLimit = "t".repeat(WorkspaceText.MAX_SELECTION + 1)
    check(WorkspaceText.capture(isolatedOverLimit, 0, isolatedOverLimit.length, 1L) == null)
    pass("revision and full-document hash guards, empty/stale/over-limit selection rejected")

    val sampleDocx = File(args.single(), "qa-unicode.docx").apply {
        writeBytes(artifact(ArtifactFormat.DOCX, raw))
    }
    check(sampleDocx.length() in 512..1_000_000)
    check(sampleDocx.readBytes().take(4) == listOf<Byte>(0x50, 0x4b, 0x03, 0x04))
    for (name in listOf("../Отчёт/конспект", "\\\\раздел:страница.docx", ".", "\u0000", "🙂".repeat(90))) {
        val safe = ArtifactEncoding.filename(name, ArtifactFormat.DOCX)
        check(safe.endsWith(".docx") && safe.length in 6..110)
        check(safe.none { it in "/\\:*?\"<>|" || it.isISOControl() })
        check(File(safe).name == safe)
    }
    pass("real OOXML zip bytes and safe document name generation")

    val valid = listOf("""{"text":"Привет 🌙","cells":[1,2.4e-3,true,false,null]}""", "[-0,0,1e1]", """{"k":"\u0410"}""")
    val invalid = listOf("""{"a":1,}""", """{"a":NaN}""", """{"a":01}""", """{"a":1.}""",
        """{"a":1e+-1}""", "[1,2] comment", " ".repeat(100_001))
    for (text in valid) check(String(artifact(ArtifactFormat.JSON, text), Charsets.UTF_8) == text)
    for (text in invalid) check(runCatching { artifact(ArtifactFormat.JSON, text) }.exceptionOrNull() is IllegalArgumentException)
    check(WorkspaceText.normalizeModelOutput("```json\n{\"a\":1}\n```", ArtifactFormat.JSON) == """{"a":1}""")
    check(WorkspaceText.normalizeModelOutput("Remark\n```json\n{}\n```", ArtifactFormat.JSON).startsWith("Remark"))
    pass("JSON syntax/size validation and lossless file text; only full matching outer fence stripped")

    val csv = "имя,город\r\n\"Иван, младший\",\"上海\""
    check(String(artifact(ArtifactFormat.CSV, csv), Charsets.UTF_8) == csv)
    check(runCatching { artifact(ArtifactFormat.CSV, "\"a,b") }.exceptionOrNull() is IllegalArgumentException)
    check(runCatching { artifact(ArtifactFormat.CSV, "\"a\"b,c") }.exceptionOrNull() is IllegalArgumentException)
    check(String(artifact(ArtifactFormat.TXT, raw), Charsets.UTF_8) == raw)
    check(String(artifact(ArtifactFormat.MD, "# Раздел\n\nТекст"), Charsets.UTF_8) == "# Раздел\n\nТекст")
    val html = String(artifact(ArtifactFormat.HTML, "1 & 2"), Charsets.UTF_8)
    check(html.startsWith("<!doctype html>") && html.contains("1 &amp; 2"))
    pass("CSV quote bounds, TXT/MD preservation and escaped plain HTML fallback")

    println("$count workspace/artifact scenario groups passed on JVM. Native PDF, SAF and Undo UI are separate.")
}
