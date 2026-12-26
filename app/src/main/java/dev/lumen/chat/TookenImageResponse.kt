package dev.lumen.chat

import java.io.InputStream
import java.net.HttpURLConnection

/** Shared generation/edit response boundary. Size, strict JSON and PNG
 * invariants are unchanged; never hold a second copy of the complete body or
 * allocate an org.json StringBuilder for its multi-megabyte base64 value. */
internal object TookenImageResponse {
    private const val MAX_ENCODED=(SparkImagePng.MAX_BYTES+2)/3*4
    private const val MAX_RESPONSE=MAX_ENCODED+64*1024

    fun read(http:HttpURLConnection,call:ApiCall):ByteArray=try{
        readResponse(http,call)
    }catch(_:OutOfMemoryError){
        // Catch only this isolated response allocation/decode boundary after
        // its buffers have unwound. A system process kill cannot be caught.
        call.check()
        throw imageMemoryFailure()
    }

    private fun readResponse(http:HttpURLConnection,call:ApiCall):ByteArray {
        val mime=http.getHeaderField("Content-Type")?.substringBefore(';')?.trim()
        if(!mime.equals("application/json",ignoreCase=true))invalidImage()
        val declared=http.contentLengthLong
        if(declared>MAX_RESPONSE)invalidImage()
        val text=http.inputStream.use{readText(it,declared,call)}
        call.check()
        val decoded=ApiWireJson.imageBytesOrNull(text,MAX_ENCODED)?:invalidImage()
        if(SparkImagePng.inspect(decoded)==null)invalidImage()
        call.check()
        return decoded
    }

    private fun readText(input:InputStream,declared:Long,call:ApiCall):String {
        // Known lengths are allocated exactly. Unknown lengths grow only as
        // needed, never past the existing wire cap (even during resize).
        var bytes=ByteArray(if(declared>=0)declared.toInt().coerceAtLeast(1) else 64*1024)
        var size=0
        while(true){
            call.check()
            if(size==bytes.size){
                val next=input.read()
                if(next<0)break
                if(size>=MAX_RESPONSE||declared>=0)invalidImage()
                bytes=bytes.copyOf((size*2).coerceAtMost(MAX_RESPONSE))
                bytes[size++]=next.toByte()
            }else{
                val n=input.read(bytes,size,minOf(8192,bytes.size-size))
                if(n<0)break
                if(n==0||n>bytes.size-size)invalidImage()
                size+=n
            }
        }
        if(declared>=0&&size.toLong()!=declared)invalidImage()
        return String(bytes,0,size,Charsets.UTF_8)
    }
    private fun invalidImage():Nothing=throw SparkImageFailure("Tooken не вернул корректный PNG. Запрос не повторён.","invalid_image")
}

/** Both a received PNG and its local verification may exhaust the heap. No
 * retry or fabricated receipt; the already committed user turn stays intact. */
internal fun imageMemoryFailure()=SparkImageFailure(
    "Не хватило памяти для обработки изображения. Запрос не повторён; проверь историю расходов.","image_memory")
