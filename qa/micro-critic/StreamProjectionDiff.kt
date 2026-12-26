package dev.lumen.chat

import java.security.MessageDigest
import kotlin.random.Random

/** Differential black-box output test of released StreamPresentation and the
 * source-only overlay. No timing claims: verifies visual output exactly,
 * including intermediate prefixes and an intentional source-code turn. */
fun main() {
    val digest=MessageDigest.getInstance("SHA-256")
    fun record(text:String) {
        val bytes=text.toByteArray(Charsets.UTF_8)
        digest.update((bytes.size.toString()+":").toByteArray())
        digest.update(bytes)
    }
    val raw="""<!doctype html><html><body><script>window.fake="</html>";</script><!-- </html> --><p>secret_fixture</p></body></html>"""
    val svg="""<?xml version="1.0"?><svg xmlns="http://www.w3.org/2000/svg"><g><svg/></g></svg>"""
    val ordinary="**Задача**\nТекст и формула 2*2\n```kotlin\nval n=1\n```\nИтог 🌟"
    val seeds= listOf("", " ", "\uFEFF", "Слово\n\uFEFF\n", "Слово\n\uFEFF" + raw,
        raw, svg, "\uFEFF$svg", "До.\n\n$raw\nПосле.", "До.\r\n\r\n$svg\r\nИтог.",
        "```lumen-widget\n$raw\n```", "```lumen-widget\n```\nДо HTML",
        "````markdown\n```lumen-widget\n$raw\n```\n````",
        "```html\n$raw\n```", "До.\n```lumen-widget\n$raw\n```\n$svg\nПосле.",
        "До.\n$raw\nМежду.\n$svg\nПосле.", "Пример <html> в предложении, а 1 < 2", ordinary,
        "До.\n<sv", "До.\n<!DOCTYPE HTML><html><title>", "До.\n    $raw", "a\n \uFEFF<svg/>\nTail",
        "### A\n| X | Y |\n|---|---|\n| 1 | 2 |\n[[source:x]]")
    val inputs=ArrayList<String>()
    seeds.forEach{seed -> for(i in 0..seed.length)inputs.add(seed.take(i))}
    val r=Random(72)
    repeat(220){
        val s=buildString{repeat(r.nextInt(1,9)){append(seeds[r.nextInt(seeds.size)]);append(if(r.nextBoolean())"\n" else " ")}}
        inputs.add(s.take(r.nextInt(s.length+1)))
    }
    inputs.add("x".repeat(159_999)+"🌟<")
    inputs.add("before\n<!doctype html><html><body>"+"x".repeat(180_001)+"</html>")
    inputs.add("plain text ".repeat(20_000))
    var cases=0
    for(input in inputs)for(widget in listOf(false,true))for(source in listOf(false,true)){
        val value=StreamPresentation.parse(input,widget,source,
            citationLabels=mapOf("x" to "Synthetic test source"),tableProjection={it})
        check(value.spans.all{it.start>=0&&it.end<=value.text.length&&it.start<it.end})
        record(value.text)
        record(value.spans.joinToString(";"){"${it.start}:${it.end}:${it.style}:${it.level}"})
        cases++
    }
    println("STREAM_DIFF cases=$cases digest="+digest.digest().joinToString(""){"%02x".format(it)})
}
