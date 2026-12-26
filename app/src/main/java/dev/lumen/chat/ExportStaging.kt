package dev.lumen.chat

import android.content.Context
import java.io.File
import java.io.ByteArrayInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

/** Private per-picker immutable copy. A second export of the same cache entry
 * cannot steal the first picker's file; the cache/original is never moved. */
internal object ExportStaging {
    private const val DIR="workspace-export-staging"
    private const val CACHE="workspace-artifacts"
    private const val MAX_BYTES=16_777_216L
    private const val MAX_PENDING=32
    private const val STALE_MS=7L*24*60*60*1000
    private val lock=Any()
    private val live=HashSet<String>()
    private val committing=HashSet<String>()
    data class Proof(val size:Long,val sha:String){
        init{require(size in 0..MAX_BYTES&&sha.matches(Regex("[0-9a-f]{64}")))}
    }
    internal fun ownsName(name:String):Boolean=ownsGeneratedArtifactFilename(name)
    internal fun stale(modified:Long,now:Long):Boolean=modified>0&&now>=modified&&now-modified>STALE_MS
    private fun directory(context:Context):File=File(context.noBackupFilesDir,DIR).canonicalFile.apply{
        check(isDirectory||mkdirs()){"Не удалось подготовить сохранение файла"}
    }
    private fun owned(root:File,filename:String,format:ArtifactFormat):File?{
        if(!ownsName(filename)||!filename.endsWith(".${format.extension}"))return null
        return runCatching{File(root,filename).canonicalFile.takeIf{it.parentFile==root.canonicalFile&&it.name==filename}}.getOrNull()
    }
    private fun valid(file:File)=file.isFile&&file.length() in 1..MAX_BYTES
    private fun proofFile(file:File):File=File(file.parentFile,file.name+".proof").apply{check(canonicalFile==absoluteFile)}
    private fun storedProof(file:File):Proof?=runCatching{
        val proof=proofFile(file);require(proof.isFile&&proof.length() in 66..90)
        val raw=proof.readText(Charsets.US_ASCII).split(':');require(raw.size==2)
        Proof(raw[0].toLong(),raw[1])
    }.getOrNull()
    private fun persistProof(file:File,proof:Proof){
        val target=proofFile(file);check(target.createNewFile())
        FileOutputStream(target).use{out->out.write("${proof.size}:${proof.sha}".toByteArray(Charsets.US_ASCII));out.flush();out.fd.sync()}
    }
    /** Shared bounded transfer with real byte count and hash; an output that
     * acknowledges writes but silently discards them is caught by read-back. */
    private fun transfer(input:InputStream,out:OutputStream?=null):Proof{
        val sha=MessageDigest.getInstance("SHA-256");val buf=ByteArray(32768);var count=0L
        while(true){
            check(!Thread.currentThread().isInterrupted){"Сохранение остановлено"}
            var n=input.read(buf);if(n<0)break
            if(n==0){val one=input.read();if(one<0)break;buf[0]=one.toByte();n=1}
            count+=n;check(count<=MAX_BYTES){"Файл превышает допустимый размер"};sha.update(buf,0,n);out?.write(buf,0,n)
        }
        return Proof(count,sha.digest().joinToString(""){"%02x".format(it.toInt()and 255)})
    }
    private fun fingerprint(file:File)=file.inputStream().use{transfer(it)}
    private fun remove(file:File):Boolean{
        val proof=runCatching{proofFile(file)}.getOrNull()
        val deleted=!file.exists()||file.delete()
        if(deleted)proof?.delete()
        return deleted
    }
    private fun cleanup(root:File,now:Long){
        val files=root.listFiles().orEmpty()
        live.retainAll(files.mapTo(HashSet()){it.name})
        files.filter{it.isFile&&ownsName(it.name)&&it.name !in live&&it.name !in committing&&
            runCatching{it.canonicalFile.parentFile==root}.getOrDefault(false)&&stale(it.lastModified(),now)}.forEach(::remove)
        files.filter{f->f.name.endsWith(".proof")&&ownsName(f.name.removeSuffix(".proof"))&&
            !File(root,f.name.removeSuffix(".proof")).exists()&&runCatching{f.canonicalFile==f.absoluteFile}.getOrDefault(false)&&stale(f.lastModified(),now)}.forEach{it.delete()}
    }
    fun stage(context:Context,saved:SavedArtifact):SavedArtifact=synchronized(lock){
        val cache=File(context.cacheDir,CACHE).canonicalFile
        val src=owned(cache,saved.file.name,saved.format)?.takeIf{it==saved.file.canonicalFile&&valid(it)}?:error("Подготовленный файл недоступен")
        val expected=fingerprint(src)
        stageFromSource(context,saved.title,saved.format,expected.size,expected){src.inputStream()}
    }
    /** Work already re-resolves its durable artifact before picker completion.
     * Snapshot its exact bounded local stream without moving repository bytes. */
    fun stageOwnedStream(context:Context,title:String,format:ArtifactFormat,size:Long,openSource:()->InputStream?):SavedArtifact=synchronized(lock){
        stageFromSource(context,title,format,size,null,openSource)
    }
    private fun stageFromSource(context:Context,title:String,format:ArtifactFormat,size:Long,expected:Proof?,openSource:()->InputStream?):SavedArtifact{
        require(size in 1..MAX_BYTES)
        val dir=directory(context);val now=System.currentTimeMillis();cleanup(dir,now)
        val count=dir.listFiles()?.count{it.isFile&&ownsName(it.name)}?:0
        check(count<MAX_PENDING){"Слишком много незавершённых сохранений. Заверши системные окна выбора файла."}
        val target=checkNotNull(owned(dir,UUID.randomUUID().toString()+"."+format.extension,format))
        check(target.createNewFile()){"Конфликт подготовленного файла"}
        try{
            val copied=FileOutputStream(target).use{out->checkNotNull(openSource()).use{input->transfer(input,out)}.also{out.flush();out.fd.sync()}}
            check(copied.size==size&&(expected==null||copied==expected)&&fingerprint(target)==copied){"Подготовленная копия повреждена"}
            persistProof(target,copied);target.setLastModified(now);live.add(target.name)
            return SavedArtifact(target,title,format)
        }catch(e:Exception){remove(target);throw e}
    }
    /** Rotation restores only the exact pending copy and its durable proof. Old
     * records without a proof cannot silently become verified exports. A legacy
     * document-editor state with its own hash may explicitly recover the proof. */
    fun restore(context:Context,name:String,format:ArtifactFormat,title:String,expected:Proof?=null):SavedArtifact?=synchronized(lock){
        runCatching{
            val staged=owned(directory(context),name,format)?.takeIf(::valid)?:return@synchronized null
            val known=storedProof(staged)
            val proof=known?:expected?.also{if(proofFile(staged).exists())return@synchronized null;persistProof(staged,it)}?:return@synchronized null
            if(expected!=null&&expected!=proof||proof.size!=staged.length()||name in committing)return@synchronized null
            staged.setLastModified(System.currentTimeMillis());live.add(name)
            SavedArtifact(staged,title,format)
        }.getOrNull()
    }
    fun proof(context:Context,saved:SavedArtifact):Proof=synchronized(lock){
        val file=exact(context,saved);check(valid(file));checkNotNull(storedProof(file)).also{check(it.size==file.length())}
    }
    private fun exact(context:Context,saved:SavedArtifact):File=checkNotNull(owned(directory(context),saved.file.name,saved.format)?.takeIf{it==saved.file.canonicalFile})

    /** Claim the stage before opening a destination, verify its bytes, copy
     * through the user-authorized picker stream, and verify destination bytes
     * after the provider has closed the stream. Never delete or retry the
     * user's URI on failure (it may be an existing user-selected document). */
    fun commit(context:Context,saved:SavedArtifact,expected:Proof?=null,openDestination:()->OutputStream?,readDestination:()->InputStream?){
        val file=synchronized(lock){
            val local=exact(context,saved);check(local.name !in committing){"Сохранение уже выполняется"}
            check(valid(local));committing.add(local.name);local
        }
        try{
            val proof=proof(context,saved)
            check(expected==null||expected==proof){"Подготовленная копия не соответствует версии"}
            check(fingerprint(file)==proof){"Подготовленная копия повреждена"}
            writeAndVerify(proof,{file.inputStream()},openDestination,readDestination)
        }finally{synchronized(lock){committing.remove(file.name);live.remove(file.name);remove(file)}}
    }
    /** Already materialized, owner-checked local bytes (original attachments,
     * widgets, coding workspace exports, diagnostic snapshots). Empty code
     * files are allowed; generated document stages still require nonempty data. */
    fun writeVerifiedBytes(bytes:ByteArray,openDestination:()->OutputStream?,readDestination:()->InputStream?){
        require(bytes.size.toLong()<=MAX_BYTES)
        val proof=ByteArrayInputStream(bytes).use{transfer(it)}
        writeAndVerify(proof,{ByteArrayInputStream(bytes)},openDestination,readDestination)
    }
    private fun writeAndVerify(proof:Proof,source:()->InputStream,openDestination:()->OutputStream?,readDestination:()->InputStream?){
        checkNotNull(openDestination()){"Не удалось открыть выбранное место"}.use{out->
            source().use{input->check(transfer(input,out)==proof)};out.flush()
        }
        checkNotNull(readDestination()){"Провайдер не дал проверить сохранённые байты"}.use{input->
            check(transfer(input)==proof){"Провайдер сохранил не все байты файла"}
        }
    }
    fun release(context:Context,saved:SavedArtifact):Boolean=synchronized(lock){
        val file=runCatching{exact(context,saved)}.getOrNull()?:return@synchronized false
        if(file.name in committing)return@synchronized false
        live.remove(file.name);remove(file)
    }
}
