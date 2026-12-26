package android.util

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** JVM-only AtomicFile double for project-store tests. Never packaged in an APK. */
class AtomicFile(private val base:File) {
    val baseFile:File get()=base
    private val pending=File(base.path+".new")
    private val backup=File(base.path+".bak")
    fun openRead():FileInputStream {
        if(backup.isFile) Files.move(backup.toPath(),base.toPath(),StandardCopyOption.REPLACE_EXISTING)
        return FileInputStream(base)
    }
    fun readFully():ByteArray = openRead().use { it.readBytes() }
    fun startWrite():FileOutputStream = FileOutputStream(pending)
    fun finishWrite(stream:FileOutputStream) {
        stream.fd.sync();stream.close()
        Files.move(pending.toPath(),base.toPath(),StandardCopyOption.REPLACE_EXISTING)
        backup.delete()
    }
    fun failWrite(stream:FileOutputStream) {runCatching{stream.close()};pending.delete()}
    fun delete(){base.delete();pending.delete();backup.delete()}
}
