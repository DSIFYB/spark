package dev.lumen.chat

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Manual offline HTML packaging only. Does not compile user code or sign. */
internal object OfflineApk {
    fun create(workspace:CodingWorkspace,revision:String,asset:(String)->ByteArray):ByteArray {
        fun unchanged()=require(ProjectArchive.revision(workspace.list())==revision)
        unchanged()
        val result=CodingPreview.bundle(workspace,"index.html")
        require(result.warnings.isEmpty() && result.html.isNotBlank())
        fun load(name:String,hash:String)=Base64.getMimeDecoder().decode(asset("monolith/$name.b64")).also{
            require(CodingWorkspace.sha256(it)==hash)
        }
        val manifest=load("manifest","ee935b0fa1764aa3f390ebf8eafd9efc8d5468afe4e31a13804c98953530f9a1")
        // The pinned AAPT2 template uses a UTF-16 string pool. Keep offsets intact.
        fun replaceField(old:String,new:String){
            require(old.length==new.length)
            val token=old.toByteArray(Charsets.UTF_16LE)
            val pos=(0..manifest.size-token.size step 2).single{at->
                token.indices.all{manifest[at+it]==token[it]}
            }
            new.toByteArray(Charsets.UTF_16LE).copyInto(manifest,pos)
        }
        val id=workspace.offlineProjectId
        replaceField("dev.monolith.offline.p0000000000000000","dev.monolith.offline.p$id")
        replaceField("Monolith 000000","Monolith "+id.take(6))
        val entries=linkedMapOf(
            "AndroidManifest.xml" to manifest,
            "classes.dex" to load("runtime","8da4b1e53af7702033b20d7ac5cf55a97dc867a052b14ea6bc50f823a4b4253d"),
            "assets/game.html" to result.html.toByteArray()
        )
        val buffer=ByteArrayOutputStream()
        ZipOutputStream(buffer).use{zip->
            for((path,data) in entries){
                zip.putNextEntry(ZipEntry(path).apply{time=0L})
                zip.write(data)
                zip.closeEntry()
            }
        }
        val bytes=buffer.toByteArray()
        ZipInputStream(bytes.inputStream()).use{zip->
            for((path,data) in entries){
                check(zip.nextEntry.name==path && zip.readBytes().contentEquals(data))
            }
            check(zip.nextEntry==null)
        }
        unchanged()
        return bytes
    }
}
