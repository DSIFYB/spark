package dev.lumen.chat

import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

internal fun ByteArray.toLowerHex():String=joinToString(""){b->"%02x".format(b.toInt() and 0xff)}

/**
 * AtomicFile owns recovery of .bak/.new files. Its finishWrite can report
 * sync/rename trouble only to logcat, so a repository must not acknowledge
 * a turn, checkpoint, or artifact until the bytes can actually be read.
 * The repository must hold its usual lock for the entire operation.
 */
internal object ConfirmedFileCommit {
    fun write(file:File, bytes:ByteArray) =
        publish(file, bytes.size.toLong()) { ByteArrayInputStream(bytes) }

    fun copy(file:File, source:File, expectedSize:Long) =
        publish(file, expectedSize, source::inputStream)

    private fun publish(file:File, length:Long, open:()->InputStream) {
        require(length >= 0)
        val atomic=AtomicFile(file)
        val stream=atomic.startWrite()
        val expected=try {
            val hash=open().use{input->
                fingerprint(input,length){bytes, count->stream.write(bytes,0,count)}
            }
            // Report write/sync errors before AtomicFile's void finish step.
            stream.fd.sync()
            hash
        }catch(e:Exception){
            // Only rollback a still-unpublished staging file. Never delete or
            // rewrite the last good record after finishWrite/openRead.
            try { atomic.failWrite(stream) } catch(cleanup:Exception){e.addSuppressed(cleanup)}
            throw e
        }
        atomic.finishWrite(stream)
        val verified=atomic.openRead().use{
            it.channel.size()==length && fingerprint(it,length).contentEquals(expected)
        }
        if(!verified)throw IOException("Не удалось подтвердить запись файла")
    }

    private fun fingerprint(input:InputStream,length:Long,onChunk:((ByteArray,Int)->Unit)?=null):ByteArray{
        val digest=MessageDigest.getInstance("SHA-256")
        val buffer=ByteArray(minOf(DEFAULT_BUFFER_SIZE.toLong(),length.coerceAtLeast(1L)).toInt())
        var remaining=length
        while(remaining>0){
            val count=input.read(buffer,0,minOf(remaining,buffer.size.toLong()).toInt())
            if(count<=0)throw IOException("Неполная запись файла")
            digest.update(buffer,0,count)
            onChunk?.invoke(buffer,count)
            remaining-=count
        }
        if(input.read()!=-1)throw IOException("Размер файла изменился")
        return digest.digest()
    }

    /** Enforce repository limits before allocating according to the file. */
    fun readBounded(file:File,maxBytes:Int):ByteArray=AtomicFile(file).openRead().use{input->
        val length=input.channel.size()
        require(length in 0..maxBytes.toLong()){"Файл превышает допустимый объём"}
        val bytes=ByteArray(length.toInt())
        var offset=0
        while(offset<bytes.size){
            val read=input.read(bytes,offset,bytes.size-offset)
            if(read<=0)throw IOException("Неполная запись файла")
            offset+=read
        }
        if(input.read()!=-1)throw IOException("Размер файла изменился")
        bytes
    }

    /** Exact authenticated local record identity without decoding the whole
     * conversation or keeping its byte array. The repository holds its lock. */
    fun recordDigest(file:File):String=AtomicFile(file).openRead().use{input->
        fingerprint(input,input.channel.size()).toLowerHex()
    }

    fun deleteConfirmed(file:File) {
        AtomicFile(file).delete()
        val family=listOf(file,File(file.path+".bak"),File(file.path+".new"))
        if(family.any{!Files.notExists(it.toPath(),LinkOption.NOFOLLOW_LINKS)})
            throw IOException("Не удалось подтвердить удаление файла")
    }
}
