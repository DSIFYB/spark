package dev.lumen.chat

import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Base64
import java.io.InputStream
import java.io.IOException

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

    /** Full strict syntax/duplicates/depth validation, but never materialize the
     * large image string inside org.json (which may allocate multiple UTF-16 copies).
     * Only the documented root.data[0].b64_json string can yield PNG bytes. */
    fun imageBytesOrNull(raw:String,maxEncoded:Int):ByteArray?=try {
        val scan=Scanner(raw, captureImage=true)
        scan.read()
        scan.imageRange?.let { decodeImageString(raw,it,maxEncoded) }
    }catch(_:IllegalArgumentException){null}catch(_:JSONException){null}catch(_:IOException){null}

    private fun decodeImageString(raw:String,range:IntRange,maxEncoded:Int):ByteArray? {
        // Scanner validated JSON syntax/escapes. Count and validate the ASCII
        // alphabet before allocating only the decoded PNG, not a second encoded
        // array. JDK's decoder still determines the actual byte values.
        val measured=ImageAscii(raw,range)
        var size=0
        var padding=0
        while(true){
            val c=measured.read()
            if(c<0)break
            require(size<maxEncoded)
            if(c==61)padding++ else require(padding==0 && (c in 65..90||c in 97..122||c in 48..57||c==43||c==47))
            size++
        }
        if(size==0||size%4==1||padding>2||padding>0&&size%4!=0)return null
        val result=ByteArray(size/4*3+(size%4*6)/8-padding)
        val input=ImageAscii(raw,range)
        Base64.getDecoder().wrap(input).use{decoder->
            var at=0
            while(at<result.size){
                val n=decoder.read(result,at,result.size-at)
                require(n>0);at+=n
            }
            // No trailing decoded data or bytes after the padded quantum.
            require(decoder.read()==-1&&input.exhausted)
        }
        return result
    }

    /** Escape-aware ASCII view of a previously validated JSON string token. */
    private class ImageAscii(private val raw:String,private val range:IntRange):InputStream(){
        private var at=range.first
        val exhausted:Boolean get()=at>range.last
        override fun read():Int {
            if(exhausted)return -1
            var c=raw[at++].code
            if(c==92){
                c=when(val e=raw[at++]){
                    'u'->{
                        var value=0
                        repeat(4){value=value*16+Character.digit(raw[at++],16)}
                        value
                    }
                    'b'->8;'f'->12;'n'->10;'r'->13;'t'->9
                    else->e.code // validated quote, backslash or slash
                }
            }
            require(c in 0..127)
            return c
        }
    }

    private enum class ImagePath { NONE, ROOT, DATA, ITEM, BASE64 }
    private class Scanner(private val text: String,private val captureImage:Boolean=false) {
        private var at = 0
        private var values=0
        var imageRange:IntRange?=null
            private set

        fun read() {
            value(0,if(captureImage)ImagePath.ROOT else ImagePath.NONE)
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

        private fun value(depth: Int,path:ImagePath=ImagePath.NONE) {
            // Bound object graph expansion before JSONTokener allocates arrays/maps.
            require(depth <= MAX_DEPTH && ++values<=120_000)
            whitespace()
            when (peek()) {
                '{' -> readObject(depth,path)
                '[' -> readArray(depth,path)
                '"' -> {
                    val start=at
                    string()
                    if(path==ImagePath.BASE64)imageRange=(start+1)..(at-2)
                }
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                else -> number()
            }
        }

        private fun readObject(depth: Int,path:ImagePath) {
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
                val child=when {
                    path==ImagePath.ROOT&&key=="data"->ImagePath.DATA
                    path==ImagePath.ITEM&&key=="b64_json"->ImagePath.BASE64
                    else->ImagePath.NONE
                }
                value(depth + 1,child)
                whitespace()
                if (peek() == '}') { at++; return }
                eat(',')
            }
        }

        private fun readArray(depth: Int,path:ImagePath) {
            at++
            whitespace()
            if (peek() == ']') { at++; return }
            var items=0
            while (true) {
                value(depth + 1,if(path==ImagePath.DATA&&items==0)ImagePath.ITEM else ImagePath.NONE)
                items++
                whitespace()
                if (peek() == ']') {
                    if(path==ImagePath.DATA&&items!=1)imageRange=null
                    at++; return
                }
                eat(',')
            }
        }
    }
}
