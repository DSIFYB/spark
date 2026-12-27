package dev.lumen.chat

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.OpenOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import java.util.UUID

internal class CodingWorkspaceException(val code:String,message:String):IOException(message)

/** Work's private text-file workspace. The caller supplies only the verified logical
 * Work conversation ID and the app's no-backup directory. No tool gets a host path,
 * arbitrary stream, shell, a storage URI, or access to a second conversation. */
internal class CodingWorkspace(private val privateBase:File, private val conversationId:String) {
    val offlineProjectId get()=sha256(("monolith.offline/"+conversationId).toByteArray()).take(16)
    data class FileInfo(val path:String,val sizeBytes:Int,val sha256:String)
    data class ReadResult(val file:FileInfo,val text:String,val startLine:Int,val endLine:Int,val totalLines:Int,val truncated:Boolean,
        val startColumn:Int=1,val nextStartLine:Int?=null,val nextStartColumn:Int?=null)
    private data class Inventory(val files:List<Pair<String,Path>>,val dirs:Int,val size:Long)

    init{if(!validLocalId(conversationId))fail("invalid_scope","Invalid Work workspace identity.")}

    /** Shows only supported relative paths in the current conversation. */
    fun list(prefix:String?=null,check:()->Unit={}):List<FileInfo> = safely {
        val selected=prefix?.let{validatePath(it);it}
        val scope=scope(false)?:return@safely emptyList()
        inventory(scope,check).files.filter{(p,_)->selected==null||p==selected||p.startsWith("$selected/")}
            .sortedBy{it.first}.map{(p,f)->check();fileInfo(p,readRegular(f,check))}
    }

    /** Name-only inventory for ls/find/recursive grep. The same path and
     * file/scope quota checks as list apply, but no file content is opened
     * or hashed until a caller actually needs it. */
    fun listPaths(prefix:String?=null,check:()->Unit={}):List<String> = safely {
        val selected=prefix?.let{validatePath(it);it}
        val scope=scope(false)?:return@safely emptyList()
        inventory(scope,check).files.asSequence().map{it.first}
            .filter{selected==null||it==selected||it.startsWith("$selected/")}
            .sorted().toList()
    }

    /** Full exact bytes for an explicitly selected local preview/export or bounded
     * terminal program. Never used to dump an entire project into a model turn. */
    fun readBytes(path:String,check:()->Unit={}):ByteArray = safely {
        val parts=validatePath(path)
        val scope=scope(false)?:fail("not_found","File not found in this Work workspace.")
        val f=filePath(scope,parts,false)
        readRegular(f,check).also{decode(it)}
    }

    fun readText(path:String,check:()->Unit={}):String=decode(readBytes(path,check))

    fun read(path:String,startLine:Int=1,maxLines:Int=200,check:()->Unit={}):ReadResult =
        readChunk(path,startLine,maxLines,1,check)

    /** The line/UTF-16 column cursor progresses even within a minified or
     * escaped long line. Bound both raw excerpt and worst-case JSON encoding;
     * UTF-16 surrogate pairs remain indivisible. No filesystem capability
     * changes: the same private readBytes and path limits apply. */
    fun readChunk(path:String,startLine:Int=1,maxLines:Int=200,startColumn:Int=1,check:()->Unit={}):ReadResult {
        if(startLine !in 1..MAX_FILE_BYTES+1||maxLines !in 1..200||startColumn !in 1..MAX_FILE_BYTES+1)
            fail("invalid_range","Choose a valid line, column, and at most 200 lines per read.")
        val bytes=readBytes(path,check)
        val raw=decode(bytes)
        val out=StringBuilder();var line=1;var at=0;var end=0;var encoded=0
        var nextLine:Int?=null;var nextColumn:Int?=null
        while(at<raw.length){
            if(line and 127==0)check()
            val newline=raw.indexOf('\n',at);val until=if(newline<0)raw.length else newline+1
            if(line>=startLine&&nextLine==null){
                if(line-startLine>=maxLines){
                    nextLine=line;nextColumn=1
                }else{
                    var pos=at+if(line==startLine)startColumn-1 else 0
                    if(pos>=until||raw[pos].isLowSurrogate())
                        fail("invalid_range","The requested column is outside the line or splits a character. Use the returned next cursor.")
                    while(pos<until){
                        if(pos and 255==0)check()
                        val c=raw[pos]
                        val width=if(c.isHighSurrogate())2 else 1
                        val cost=when{
                            width==2->12
                            c<' '||c=='\u2028'||c=='\u2029'->6
                            c=='"'||c=='\\'||c=='/'->2
                            else->1
                        }
                        if(out.length+width>MAX_MODEL_READ_CHARS||encoded+cost>MAX_MODEL_READ_JSON_CHARS){
                            nextLine=line;nextColumn=pos-at+1;break
                        }
                        out.append(raw,pos,pos+width);encoded+=cost;pos+=width;end=line
                    }
                }
            }
            at=until
            if(newline>=0&&at<raw.length)line++
        }
        val total=if(raw.isEmpty())0 else line
        if(startColumn>1&&startLine>total)fail("invalid_range","The requested line is unavailable.")
        return ReadResult(fileInfo(path,bytes),out.toString(),startLine,end,total,nextLine!=null,startColumn,nextLine,nextColumn)
    }

    /** Compute the exact pre/post image using the same validation as the
     * commit. Neither preparation nor inspection creates a folder or file. */
    private data class PreparedMutation(val parts:List<String>,val old:ByteArray?,val bytes:ByteArray,val scope:Path?){
        fun intent(path:String)=WorkMutationIntent(path,old?.let{sha256(it)},sha256(bytes),bytes.size)
    }
    private fun prepareWrite(path:String,content:String,expectedSha256:String?,check:()->Unit):PreparedMutation {
        val parts=validatePath(path)
        validateDigest(expectedSha256)
        val bytes=encode(content)
        val existingScope=scope(false)
        if(existingScope==null&&expectedSha256!=null)fail("not_found","The file no longer exists.")
        val existing=existingScope?.let{filePath(it,parts,false,allowMissing=true)}
        val old=existing?.takeIf{exists(it)}?.let{readRegular(it,check)}
        requireVersion(old,expectedSha256)
        return PreparedMutation(parts,old,bytes,existingScope)
    }
    private fun preparePatch(path:String,oldText:String,newText:String,expectedSha256:String,check:()->Unit):PreparedMutation {
        val parts=validatePath(path);validateDigest(expectedSha256)
        if(oldText.isEmpty()||oldText.length>MAX_PATCH_CHARS||newText.length>MAX_PATCH_CHARS)
            fail("invalid_patch","An exact patch needs a nonempty old fragment and bounded replacement.")
        if(oldText==newText)fail("invalid_patch","The replacement equals the old fragment.")
        val scope=scope(false)?:fail("not_found","The file no longer exists.")
        val f=filePath(scope,parts,false)
        val old=readRegular(f,check)
        requireVersion(old,expectedSha256)
        val raw=decode(old);val match=raw.indexOf(oldText)
        if(match<0)fail("patch_not_found","The exact old fragment was not found. Read the file again before editing.")
        if(raw.indexOf(oldText,match+1)>=0)fail("patch_ambiguous","The old fragment appears more than once. Choose a longer unique fragment.")
        val bytes=encode(raw.substring(0,match)+newText+raw.substring(match+oldText.length))
        return PreparedMutation(parts,old,bytes,scope)
    }
    fun prepareWriteIntent(path:String,content:String,expectedSha256:String?,check:()->Unit={}):WorkMutationIntent=safely{
        val intent=prepareWrite(path,content,expectedSha256,check).intent(path)
        if(intent.beforeSha256==intent.afterSha256)fail("unchanged","The file is already identical; no new write was made.")
        intent
    }
    /** Create-only bundle. Validate the entire bounded plan under the same
     * workspace lock before creating folders or moving any file. */
    private fun batchPlan(files:List<CodingToolProtocol.Call.Write>,check:()->Unit):List<PreparedMutation>{
        val paths=files.map{it.path}
        if(!validBatchPaths(paths)||files.any{it.expectedSha256!=null}||files.sumOf{it.content.length}>36_000)
            fail("invalid_batch","Use 2–4 distinct new files, up to 36000 total characters.")
        val prepared=files.map{check();prepareWrite(it.path,it.content,null,check)}
        val existing=scope(false)
        val stock=existing?.let{inventory(it,check)}?:Inventory(emptyList(),0,0)
        val growth=prepared.sumOf{it.bytes.size}
        if(stock.files.size+files.size>MAX_FILES||stock.size+growth>MAX_WORKSPACE_BYTES)
            fail("workspace_quota","Bundle exceeds workspace quota.")
        val needed=linkedSetOf<String>()
        for(m in prepared)for(i in 1 until m.parts.size){
            val parent=m.parts.take(i)
            if(existing==null||missingDirectories(existing,parent)>0)needed.add(parent.joinToString("/"))
        }
        if(stock.dirs+needed.size>MAX_DIRS)fail("workspace_quota","Bundle exceeds folder quota.")
        globalBudget(growth,existing==null,check)
        return prepared
    }
    fun prepareBatch(files:List<CodingToolProtocol.Call.Write>,check:()->Unit={}):List<WorkMutationIntent> = safely {
        batchPlan(files,check).mapIndexed{i,m->m.intent(files[i].path)}
    }
    fun createBatch(files:List<CodingToolProtocol.Call.Write>,check:()->Unit={}):List<FileInfo> = safely {
        val plan=batchPlan(files,check)
        val done=ArrayList<FileInfo>()
        for((i,m) in plan.withIndex()){
            check()
            try{done+=commit(files[i].path,m.parts,m.bytes,null,scope(false),check,exclusiveCreate=true)}
            catch(e:java.util.concurrent.CancellationException){throw e}
            catch(e:Exception){
                // Even if an I/O failure followed the last move, do NOT mark
                // the reservation failed or replay. Explicit recovery observes
                // every expected target independently.
                throw IllegalStateException("File bundle interrupted; inspect the saved journal.",e)
            }
        }
        done
    }
    fun preparePatchIntent(path:String,oldText:String,newText:String,expectedSha256:String,check:()->Unit={}):WorkMutationIntent=safely{
        preparePatch(path,oldText,newText,expectedSha256,check).intent(path)
    }
    /** Null denotes verified absence, not a read error. */
    fun inspect(path:String,check:()->Unit={}):FileInfo?=safely {
        val parts=validatePath(path)
        val scope=scope(false)?:return@safely null
        val file=filePath(scope,parts,false,allowMissing=true)
        if(!exists(file))return@safely null
        fileInfo(path,readRegular(file,check).also{decode(it)})
    }
    /** Missing digest means create; updates and patches require an exact real revision. */
    fun write(path:String,content:String,expectedSha256:String?=null,check:()->Unit={}):FileInfo = safely {
        val prepared=prepareWrite(path,content,expectedSha256,check)
        commit(path,prepared.parts,prepared.bytes,prepared.old,prepared.scope,check)
    }
    fun patch(path:String,oldText:String,newText:String,expectedSha256:String,check:()->Unit={}):FileInfo = safely {
        val prepared=preparePatch(path,oldText,newText,expectedSha256,check)
        commit(path,prepared.parts,prepared.bytes,prepared.old,prepared.scope,check)
    }

    /** Call only after the Work repository has durably deleted this logical
     * conversation and quiesced its owner. Not a model or terminal tool. */
    fun removeAfterConversationDeleted(check:()->Unit={}):Boolean=safely {
        val scope=scope(false)?:return@safely true
        inventory(scope,check) // fail closed on unknown/special entries
        fun remove(dir:Path){
            directory(dir)
            Files.newDirectoryStream(dir).use{children->for(p in children){
                check();val a=attributes(p)
                if(a.isDirectory)remove(p)else{regular(p,a);Files.delete(p)}
            }}
            Files.delete(dir)
        }
        remove(scope);!exists(scope)
    }

    private fun commit(path:String,parts:List<String>,bytes:ByteArray,old:ByteArray?,existingScope:Path?,check:()->Unit,exclusiveCreate:Boolean=false):FileInfo {
        val stock=existingScope?.let{inventory(it,check)}?:Inventory(emptyList(),0,0)
        if((old==null&&stock.files.size>=MAX_FILES)||stock.size-(old?.size?:0)+bytes.size>MAX_WORKSPACE_BYTES)
            fail("workspace_quota","This Work workspace reached its file or storage limit.")
        val growth=(bytes.size-(old?.size?:0)).coerceAtLeast(0)
        if(growth>0||existingScope==null)globalBudget(growth,existingScope==null,check)
        val missingParents=if(existingScope==null)parts.size-1 else missingDirectories(existingScope,parts.dropLast(1))
        if(stock.dirs+missingParents>MAX_DIRS)fail("workspace_quota","This Work workspace reached its folder limit.")
        check()
        val scope=scope(true)?:fail("storage","Cannot open the Work workspace.")
        purgeStages(scope)
        val target=filePath(scope,parts,true,allowMissing=true)
        val stage=scope.resolve((if(exclusiveCreate)BATCH_STAGE_PREFIX else STAGE_PREFIX)+UUID.randomUUID().toString())
        try{
            Files.newByteChannel(stage,setOf<OpenOption>(StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)).use{
                val data=ByteBuffer.wrap(bytes);while(data.hasRemaining()){check();it.write(data)}
                if(it is java.nio.channels.FileChannel)it.force(true)
            }
            check()
            // Revalidate both path and the version right before the one commit.
            // Legitimate process-local readers/writers share LOCK. NOFOLLOW
            // also refuses a planted final symlink instead of following it.
            val currentPath=filePath(scope,parts,false,allowMissing=true)
            val current=if(exists(currentPath))readRegular(currentPath,check)else null
            requireVersion(current,old?.let{sha256(it)})
            if(target!=currentPath)fail("unsafe_path","The destination changed during the operation.")
            check()
            if(exclusiveCreate){
                // Atomic exclusive directory-entry publication of fully written
                // bytes. Unlike ATOMIC_MOVE, createLink cannot replace a target
                // that appeared after requireVersion. No overwrite fallback.
                check(old==null)
                try{Files.createLink(target,stage)}
                catch(_:java.nio.file.FileAlreadyExistsException){fail("exists","The new file already exists; it was not overwritten.")}
                catch(_:UnsupportedOperationException){fail("storage","Storage does not support safe exclusive file creation.")}
                // On death between link/unlink, only the reserved hidden
                // stage alias remains. Scoped housekeeping removes it before
                // normal inventory/inspection, never removes the target.
                Files.delete(stage)
            }else{
                try{Files.move(stage,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)}
                catch(_:AtomicMoveNotSupportedException){fail("storage","This storage does not support a safe atomic file update.")}
            }
            return fileInfo(path,bytes)
        }finally{runCatching{Files.deleteIfExists(stage)}}
    }

    private fun requireVersion(old:ByteArray?,expected:String?){
        if(expected==null&&old!=null)fail("exists","The file already exists. Read it and provide its sha256 before updating.")
        if(expected!=null&&old==null)fail("not_found","The file no longer exists.")
        if(expected!=null&&old!=null&&sha256(old)!=expected)fail("version_conflict","The file changed. Read the current revision before editing.")
    }

    private fun namespace(create:Boolean):Path?{
        // privateBase is an app-supplied trusted anchor, not model input. Android
        // may expose it through a system symlink; resolve it once before scoping.
        val base=privateBase.toPath().toRealPath()
        directory(base)
        return childDirectory(base,NAMESPACE,create)
    }
    private fun scope(create:Boolean):Path?=namespace(create)?.let{childDirectory(it,conversationId,create)}?.also(::purgeBatchStages)
    private fun childDirectory(parent:Path,name:String,create:Boolean):Path?{
        directory(parent)
        val child=parent.resolve(name)
        if(!exists(child)){
            if(!create)return null
            Files.createDirectory(child)
        }
        directory(child)
        return child
    }
    private fun filePath(scope:Path,parts:List<String>,makeParents:Boolean,allowMissing:Boolean=false):Path{
        var parent=scope
        for(p in parts.dropLast(1)){
            val child=childDirectory(parent,p,makeParents)
            if(child==null){
                if(!allowMissing)fail("not_found","File not found in this Work workspace.")
                return parts.fold(scope){base,name->base.resolve(name)}
            }
            parent=child
        }
        directory(parent)
        val target=parent.resolve(parts.last())
        if(!target.normalize().startsWith(scope))fail("unsafe_path","Only paths inside this Work workspace are allowed.")
        if(exists(target))regular(target)
        else if(!allowMissing)fail("not_found","File not found in this Work workspace.")
        return target
    }
    private fun missingDirectories(scope:Path,parts:List<String>):Int{
        var parent=scope
        for((i,p) in parts.withIndex())parent=childDirectory(parent,p,false)?:return parts.size-i
        return 0
    }

    private fun inventory(scope:Path,check:()->Unit):Inventory{
        purgeBatchStages(scope)
        val files=ArrayList<Pair<String,Path>>();var dirs=0;var total=0L;var stages=0
        fun visit(dir:Path,depth:Int){
            directory(dir)
            Files.newDirectoryStream(dir).use{children->for(p in children){
                check()
                if(depth==0&&isStage(p.fileName.toString())){
                    regular(p);if(++stages>MAX_FILES)fail("workspace_quota","Too many incomplete file updates.")
                    continue
                }
                val rel=scope.relativize(p).toString();validatePath(rel)
                val a=attributes(p)
                if(a.isDirectory){
                    if(++dirs>MAX_DIRS||depth>=MAX_DEPTH-1)fail("workspace_quota","This workspace has too many nested folders.")
                    visit(p,depth+1)
                }else {
                    regular(p,a);total+=a.size()
                    files.add(rel to p)
                    if(files.size>MAX_FILES||total>MAX_WORKSPACE_BYTES)fail("workspace_quota","This Work workspace exceeds its storage limits.")
                }
            }}
        }
        visit(scope,0)
        return Inventory(files,dirs,total)
    }
    private fun globalBudget(growth:Int,newScope:Boolean,check:()->Unit){
        val home=namespace(false)?:return
        var groups=0;var total=0L
        Files.newDirectoryStream(home).use{roots->for(root in roots){
            check()
            if(!validLocalId(root.fileName.toString()))fail("unsafe_path","Invalid workspace storage entry.")
            directory(root)
            if(++groups>MAX_WORKSPACES)fail("workspace_quota","Too many Work workspaces. Remove an unused Work conversation first.")
            total+=inventory(root,check).size
            if(total+growth>MAX_ALL_BYTES)fail("workspace_quota","Work coding storage is full. Remove an unused Work conversation first.")
        }}
        if(newScope&&groups>=MAX_WORKSPACES)fail("workspace_quota","Too many Work workspaces. Remove an unused Work conversation first.")
    }
    /** Only app-reserved batch-stage names in the private workspace root.
     * Their inode may have two links after a stopped publication. Unlink the
     * staging name itself without reading its contents or following a link;
     * preserve every actual project path. Old stage/unknown entry handling
     * and hard-link rejection for visible project names remain unchanged.
     * All callers hold LOCK so no live stage of our process can be removed. */
    private fun purgeBatchStages(scope:Path){
        directory(scope)
        Files.newDirectoryStream(scope).use{files->for(f in files){
            val name=f.fileName.toString()
            if(!name.startsWith(BATCH_STAGE_PREFIX)||!validLocalId(name.removePrefix(BATCH_STAGE_PREFIX)))continue
            val a=attributes(f)
            if(!a.isRegularFile||a.isSymbolicLink||a.size() !in 0L..MAX_FILE_BYTES.toLong())
                fail("unsafe_path","Invalid private staging entry.")
            Files.deleteIfExists(f)
        }}
    }
    private fun purgeStages(scope:Path){
        Files.newDirectoryStream(scope).use{files->for(f in files){if(isStage(f.fileName.toString())){regular(f);Files.deleteIfExists(f)}}}
    }
    private fun isStage(name:String)=name.startsWith(STAGE_PREFIX)&&validLocalId(name.removePrefix(STAGE_PREFIX))

    private fun exists(path:Path)=Files.exists(path,LinkOption.NOFOLLOW_LINKS)
    private fun attributes(path:Path)=Files.readAttributes(path,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
    private fun directory(path:Path){if(!attributes(path).isDirectory||Files.isSymbolicLink(path))fail("unsafe_path","Only real local workspace folders are allowed.")}
    private fun regular(path:Path,a:BasicFileAttributes=attributes(path)){
        if(!a.isRegularFile||a.isSymbolicLink)fail("unsafe_path","Links and special files are not allowed in a Work workspace.")
        if(a.size() !in 0L..MAX_FILE_BYTES.toLong())fail("file_too_large","This file exceeds the 256 KiB workspace limit.")
        // The app never creates links. Where the Linux provider exposes nlink,
        // also refuse a preexisting hard-link alias to a different file.
        val nlink=runCatching{Files.getAttribute(path,"unix:nlink",LinkOption.NOFOLLOW_LINKS) as? Number}.getOrNull()
        if(nlink!=null&&nlink.toInt()!=1)fail("unsafe_path","Linked workspace files are not allowed.")
    }
    private fun readRegular(path:Path,check:()->Unit):ByteArray{
        regular(path);check()
        return Files.newByteChannel(path,setOf<OpenOption>(StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)).use{channel->
            val out=ByteArrayOutputStream();val buffer=ByteBuffer.allocate(8192)
            while(true){
                check();buffer.clear();val n=channel.read(buffer);if(n<0)break
                if(out.size()+n>MAX_FILE_BYTES)fail("file_too_large","This file exceeds the 256 KiB workspace limit.")
                if(n>0)out.write(buffer.array(),0,n)
            }
            out.toByteArray()
        }
    }
    private fun validatePath(path:String)=checkedPath(path)
    private fun validateDigest(expected:String?){if(expected!=null&&!SHA.matches(expected))fail("invalid_version","Provide the exact sha256 from a workspace file receipt.")}
    private fun encode(text:String):ByteArray{
        if(text.length>MAX_FILE_BYTES)fail("file_too_large","This file exceeds the 256 KiB workspace limit.")
        if(text.any{it.isISOControl()&&it!='\n'&&it!='\r'&&it!='\t'})fail("not_text","Only UTF-8 text files are supported in this workspace.")
        val buf=try{StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(text))}
            catch(_:CharacterCodingException){fail("not_text","Only valid UTF-8 source text is supported.")}
        if(buf.remaining()>MAX_FILE_BYTES)fail("file_too_large","This file exceeds the 256 KiB workspace limit.")
        return ByteArray(buf.remaining()).also{buf.get(it)}
    }
    private fun decode(bytes:ByteArray):String{
        val out=try{StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()}
            catch(_:CharacterCodingException){fail("not_text","Only valid UTF-8 source text is supported.")}
        if(out.any{it.isISOControl()&&it!='\n'&&it!='\r'&&it!='\t'})fail("not_text","Only UTF-8 text files are supported in this workspace.")
        return out
    }
    private fun fileInfo(path:String,bytes:ByteArray)=FileInfo(path,bytes.size,sha256(bytes))
    private inline fun <T> safely(action:()->T):T=synchronized(LOCK){
        try{action()}catch(e:CodingWorkspaceException){throw e}
        catch(_:IOException){fail("storage","The Work workspace could not complete this file operation.")}
        catch(_:SecurityException){fail("storage","The Work workspace has no access to this file operation.")}
    }

    companion object {
        internal fun validBatchPaths(paths:List<String>):Boolean =
            paths.size in 2..4&&paths.all(::validRelativePath)&&paths.distinct().size==paths.size&&
                paths.none{path->paths.any{other->other!=path&&other.startsWith("$path/")}}
        internal fun validRelativePath(path:String):Boolean=runCatching{checkedPath(path)}.isSuccess
        private fun checkedPath(path:String):List<String>{
            if(path.length !in 1..MAX_PATH_CHARS||path!=Normalizer.normalize(path,Normalizer.Form.NFC)||path.contains('\\'))
                fail("unsafe_path","Use a safe relative path inside the current Work workspace.")
            val parts=path.split('/')
            if(parts.size>MAX_DEPTH||parts.any{p->p.length !in 1..64||p!=p.trim()||p.endsWith('.')||!PATH_PART.matches(p)||blocked(p)})
                fail("unsafe_path","That path is outside the allowed workspace file names, or is reserved for sensitive files.")
            return parts
        }
        private fun blocked(part:String):Boolean{
            val p=part.lowercase(Locale.ROOT)
            return p in setOf(".","..","credentials","credential","secrets","secret","id_rsa","id_ed25519","id_dsa","id_ecdsa","known_hosts","authorized_keys")||
                p.startsWith('.')&&p !in SAFE_DOTFILES||
                p.substringBefore('.') in setOf("credentials","credential","secrets","secret","id_rsa","id_ed25519","id_dsa","id_ecdsa")||
                p.substringAfterLast('.',"") in setOf("pem","key","jks","keystore","p12","pfx","kdbx")
        }
        fun sha256(bytes:ByteArray)=hexDigest(MessageDigest.getInstance("SHA-256").digest(bytes))
        fun hexDigest(hash:ByteArray):String {
            val hex="0123456789abcdef"
            return buildString(hash.size*2){for(b in hash){val n=b.toInt()and 255;append(hex[n ushr 4]);append(hex[n and 15])}}
        }
        const val MAX_FILE_BYTES=256*1024
        const val MAX_MODEL_READ_CHARS=8_000
        private const val MAX_MODEL_READ_JSON_CHARS=12_000
        const val MAX_PATCH_CHARS=32_000
        const val MAX_PATH_CHARS=200
        const val MAX_FILES=96
        private const val MAX_DIRS=128
        private const val MAX_DEPTH=8
        private const val MAX_WORKSPACES=48
        private const val MAX_WORKSPACE_BYTES=2L*1024*1024
        private const val MAX_ALL_BYTES=24L*1024*1024
        private const val NAMESPACE="spark_coding_v1"
        private const val STAGE_PREFIX=".spark-stage-"
        private const val BATCH_STAGE_PREFIX=".spark-batch-stage-"
        private val LOCK=Any()
        private val SHA=Regex("[0-9a-f]{64}")
        private val PATH_PART=Regex("[\\p{L}\\p{M}\\p{N}._ -]+")
        private val SAFE_DOTFILES=setOf(".gitignore",".gitattributes",".editorconfig",".prettierrc",".eslintignore",".prettierignore")
        private fun fail(code:String,message:String):Nothing=throw CodingWorkspaceException(code,message)
    }
}
