package dev.lumen.chat

import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** Syntax and nesting gate for bounded provider input, independent of HTTP.
 * Android's org.json accepts non-JSON syntax; do not rely on the platform to
 * enforce syntax, unique property names or limits on recursive parsing. */
internal object ApiWireJson {
    private const val MAX_DEPTH = 48

    fun objectOrNull(raw: String, allowLeadingBom: Boolean = false): JSONObject? =
        valueOrNull(raw, allowLeadingBom) as? JSONObject

    fun valueOrNull(raw: String, allowLeadingBom: Boolean = false): Any? {
        val text = if (allowLeadingBom) raw.removePrefix("\uFEFF") else raw
        return try {
            Scanner(text).read()
            JSONTokener(text).nextValue()
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: JSONException) {
            null
        }
    }

    private class Scanner(private val text: String) {
        private var at = 0

        fun read() {
            value(0)
            whitespace()
            require(at == text.length)
        }

        private fun peek(): Char = text.getOrNull(at) ?: '\u0000'

        private fun whitespace() {
            while (at < text.length && text[at] in " \t\r\n") at++
        }

        private fun eat(c: Char) {
            require(at < text.length && text[at++] == c)
        }

        /** Return whether canonical key extraction needs the platform escape decoder. */
        private fun string(): Boolean {
            eat('"')
            var escaped = false
            while (at < text.length) {
                val c = text[at++]
                if (c == '"') return escaped
                require(c >= ' ')
                if (c != '\\') continue
                escaped = true
                require(at < text.length)
                when (text[at++]) {
                    'u' -> repeat(4) {
                        require(at < text.length && text[at++] in "0123456789abcdefABCDEF")
                    }
                    '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> Unit
                    else -> throw IllegalArgumentException("Invalid JSON escape")
                }
            }
            throw IllegalArgumentException("Unclosed JSON string")
        }

        private fun digits() {
            require(peek() in '0'..'9')
            while (peek() in '0'..'9') at++
        }

        private fun number() {
            if (peek() == '-') at++
            if (peek() == '0') at++ else digits()
            if (peek() == '.') { at++; digits() }
            if (peek() in "eE") {
                at++
                if (peek() in "+-") at++
                digits()
            }
        }

        private fun literal(expected: String) {
            require(text.startsWith(expected, at))
            at += expected.length
        }

        private fun value(depth: Int) {
            require(depth <= MAX_DEPTH)
            whitespace()
            when (peek()) {
                '{' -> readObject(depth)
                '[' -> readArray(depth)
                '"' -> string()
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                else -> number()
            }
        }

        private fun readObject(depth: Int) {
            at++
            whitespace()
            if (peek() == '}') { at++; return }
            val keys = HashSet<String>()
            while (true) {
                whitespace()
                val start = at
                val escaped = string()
                // Ordinary keys need no second tokenization. Escaped spellings
                // still use the same decoder, so they collide with literal keys.
                val key = if (escaped) JSONTokener(text.substring(start, at)).nextValue() as String
                    else text.substring(start + 1, at - 1)
                require(keys.add(key))
                whitespace()
                eat(':')
                value(depth + 1)
                whitespace()
                if (peek() == '}') { at++; return }
                eat(',')
            }
        }

        private fun readArray(depth: Int) {
            at++
            whitespace()
            if (peek() == ']') { at++; return }
            while (true) {
                value(depth + 1)
                whitespace()
                if (peek() == ']') { at++; return }
                eat(',')
            }
        }
    }
}
