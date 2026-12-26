package dev.lumen.chat

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal enum class DocumentOriginKind { CHAT, WORK }
/** Intent contains local identifiers only: no source text, URI, API key or chat history. */
internal data class DocumentOrigin(val kind:DocumentOriginKind,val ownerId:String,val itemId:String,val chatArtifactId:String?=null){
    init {
        require(validLocalId(ownerId)&&validLocalId(itemId))
        require(chatArtifactId==null||kind==DocumentOriginKind.CHAT&&validLocalId(chatArtifactId))
    }
}
internal data class EditableDocumentSource(val origin:DocumentOrigin,val name:String,val format:ArtifactFormat,val text:String,val identity:String){
    init {
        require(WorkDocumentText.document(format)&&WorkDocumentText.validStored(format,text))
        require(chatArtifactName(name,format.extension)==name&&identity.matches(Regex("[a-f0-9]{64}")))
    }
}
internal object DocumentSourceResolver {
    private fun identity(origin:DocumentOrigin,vararg parts:String)=chatArtifactDigest(
        listOf("spark-document-source-v1",origin.kind.name,origin.ownerId,origin.itemId,*parts).joinToString(""){it.length.toString()+":"+it})
    fun chat(thread:ChatThread,messageId:String,artifactId:String?=null):EditableDocumentSource? {
        if(thread.temporary)return null
        val artifact=if(artifactId!=null)ChatFileProjection.resolveGenerated(thread,messageId,artifactId)
            else thread.messages.singleOrNull{it.id==messageId&&it.role=="assistant"}
                ?.takeIf{it.chatArtifactBatch.isEmpty()}?.generatedChatArtifacts()?.singleOrNull()
        artifact?:return null
        val format=ArtifactFormat.entries.firstOrNull{it.extension==artifact.format&&WorkDocumentText.document(it)}?:return null
        return runCatching{
            val origin=DocumentOrigin(DocumentOriginKind.CHAT,thread.id,messageId,artifactId)
            EditableDocumentSource(origin,artifact.name,format,artifact.content,
                identity(origin,artifact.name,artifact.format,artifact.sourceSha256,artifact.fileSha256,artifact.cacheId,artifact.sizeBytes.toString()))
        }.getOrNull()
    }
    /** Exact canonical content used by a completed SAVE, not a later amendment's draft. */
    fun work(task:WorkTask,artifactId:String,fileDigest:String):EditableDocumentSource?{
        val artifact=task.artifacts.singleOrNull{it.id==artifactId}?:return null
        if(!WorkDocumentText.document(artifact.format)||!fileDigest.matches(Regex("[a-f0-9]{64}"))||
            artifact.mime!=artifact.format.mime||artifact.sizeBytes !in 1..16_777_216L)return null
        val index=task.steps.indexOfFirst{it.id==artifact.id&&it.tool==WorkTool.SAVE_ARTIFACT&&it.status==WorkStepStatus.COMPLETED&&it.artifactId==artifact.id}
        if(index<0||task.steps.count{it.id==artifact.id}!=1)return null
        val save=task.steps[index]
        val draft=task.steps.take(index).lastOrNull{it.tool in setOf(WorkTool.COMPOSE,WorkTool.REVIEW)&&it.status==WorkStepStatus.COMPLETED}?:return null
        val text=if(task.autoOutputs){
            val target=save.outputTarget?:return null
            if(target.format!=artifact.format||target.name!=artifact.name)return null
            draft.outputFiles.singleOrNull{it.stepId==save.id}?.text?:return null
        }else{
            if(task.outputFormat!=artifact.format)return null
            draft.output
        }
        return runCatching{
            val origin=DocumentOrigin(DocumentOriginKind.WORK,task.id,artifact.id)
            EditableDocumentSource(origin,artifact.name,artifact.format,text,
                identity(origin,artifact.name,artifact.format.extension,artifact.storageKey,artifact.sizeBytes.toString(),fileDigest,draft.id,chatArtifactDigest(text)))
        }.getOrNull()
    }
    fun resolve(context:Context,origin:DocumentOrigin):EditableDocumentSource?=runCatching{
        when(origin.kind){
            DocumentOriginKind.CHAT->ChatStore(context).getChat(origin.ownerId)?.let{chat(it,origin.itemId,origin.chatArtifactId)}
            DocumentOriginKind.WORK->{
                val repo=WorkspaceRepository(context)
                val before=repo.getWorkTask(origin.ownerId)?:return null
                val artifact=before.artifacts.singleOrNull{it.id==origin.itemId}?:return null
                val hash=repo.openArtifact(origin.ownerId,origin.itemId)?.use{input->
                    val digest=MessageDigest.getInstance("SHA-256");val buf=ByteArray(8192);var count=0L
                    while(true){
                        val n=input.read(buf);if(n<0)break;if(n==0)continue;count+=n
                        require(count<=artifact.sizeBytes&&count<=16_777_216L);digest.update(buf,0,n)
                    }
                    require(count==artifact.sizeBytes)
                    digest.digest().joinToString(""){"%02x".format(it.toInt()and 255)}
                }?:return null
                val first=work(before,origin.itemId,hash)?:return null
                // Recheck actual source after the potentially lengthy binary read.
                val after=repo.getWorkTask(origin.ownerId)?:return null
                work(after,origin.itemId,hash)?.takeIf{it==first}
            }
        }
    }.getOrNull()
}

internal enum class DocumentEditKind { MANUAL, MODEL }
internal data class DocumentVersion(val number:Int,val parent:Int,val createdAt:Long,val kind:DocumentEditKind,val text:String,val hash:String)
internal data class DocumentHistory(val identity:String,val versions:List<DocumentVersion> =emptyList()){
    val head:Int get()=versions.lastOrNull()?.number?:1
    fun sourceAt(source:EditableDocumentSource,number:Int):String?=
        if(identity!=source.identity)null else if(number==1)source.text else versions.singleOrNull{it.number==number}?.text
}

/** V1 is immutable canonical source, V2+ are private independent copies.
 * Storage is bounded, never auto-deletes old versions or overwrites the origin. */
internal class DocumentVersionStore(context:Context){
    private val directory=File(context.noBackupFilesDir,"document-versions")
    companion object{
        private val lock=Any()
        const val MAX_VERSIONS=12
        private const val MAX_RECORD_BYTES=16_777_216
        private val keys=setOf("identity","versions")
        private val versionKeys=setOf("number","parent","createdAt","kind","text","hash")
    }
    private fun file(source:EditableDocumentSource)=File(directory,source.identity+".json")
    fun read(source:EditableDocumentSource):DocumentHistory=synchronized(lock){readLocked(source)}
    private fun readLocked(source:EditableDocumentSource):DocumentHistory{
        val target=file(source);val af=AtomicFile(target)
        val raw=try{
            require(listOf(target,File(target.path+".bak"),File(target.path+".new")).all{!it.exists()||it.length()<=MAX_RECORD_BYTES})
            af.readFully().also{require(it.size<=MAX_RECORD_BYTES)}
        }catch(e:java.io.FileNotFoundException){
            if(target.exists()||File(target.path+".bak").exists())throw e
            return DocumentHistory(source.identity)
        }
        val obj=JSONObject(String(raw,Charsets.UTF_8));require(obj.keys().asSequence().toSet()==keys)
        require(obj.get("identity")==source.identity)
        val arr=obj.getJSONArray("versions");require(arr.length()<MAX_VERSIONS)
        val versions=ArrayList<DocumentVersion>()
        for(i in 0 until arr.length()){
            val row=arr.getJSONObject(i);require(row.keys().asSequence().toSet()==versionKeys)
            val n=row.get("number") as? Int?:error("invalid number")
            val parent=row.get("parent") as? Int?:error("invalid parent")
            val created=when(val value=row.get("createdAt")){is Long->value;is Int->value.toLong();else->error("invalid date")}
            val kind=DocumentEditKind.valueOf(row.get("kind") as? String?:error("invalid kind"))
            val text=row.get("text") as? String?:error("invalid text");val hash=row.get("hash") as? String?:error("invalid hash")
            require(n==i+2&&parent in 1 until n&&created>0&&WorkDocumentText.validStored(source.format,text)&&chatArtifactDigest(text)==hash)
            versions.add(DocumentVersion(n,parent,created,kind,text,hash))
        }
        return DocumentHistory(source.identity,versions)
    }
    /** Exact CAS: fail without write on stale version or source. Success is
     * reported only after read-back. No mutation to Work/Chat or original cache. */
    fun append(source:EditableDocumentSource,expected:DocumentHistory,parent:Int,text:String,kind:DocumentEditKind,
               verifySource:()->Boolean,now:Long=System.currentTimeMillis()):DocumentHistory?=synchronized(lock){
        require(WorkDocumentText.validStored(source.format,text)&&now>0)
        if(expected.identity!=source.identity||expected.head>=MAX_VERSIONS||expected.sourceAt(source,parent)==null||
            expected.sourceAt(source,parent)==text||!verifySource()||readLocked(source)!=expected)return@synchronized null
        val added=DocumentVersion(expected.head+1,parent,now,kind,text,chatArtifactDigest(text))
        val next=expected.copy(versions=expected.versions+added)
        val o=JSONObject().put("identity",source.identity).put("versions",JSONArray(next.versions.map{v->
            JSONObject().put("number",v.number).put("parent",v.parent).put("createdAt",v.createdAt).put("kind",v.kind.name)
                .put("text",v.text).put("hash",v.hash)
        }))
        val bytes=o.toString().toByteArray(Charsets.UTF_8);require(bytes.size<=MAX_RECORD_BYTES)
        check(directory.isDirectory||directory.mkdirs())
        val af=AtomicFile(file(source));val out=af.startWrite()
        try{out.write(bytes);af.finishWrite(out)}catch(e:Exception){af.failWrite(out);throw e}
        if(readLocked(source)!=next)throw IOException("Не удалось подтвердить сохранение версии")
        next
    }
    fun filename(source:EditableDocumentSource,version:Int):String{
        require(version in 1..MAX_VERSIONS)
        val suffix="_v$version";val stem=source.name.dropLast(source.format.extension.length+1)
        val bound=100-source.format.extension.length-1-suffix.length
        var short=stem.take(bound).trimEnd(' ','.')
        if(short.lastOrNull()?.isHighSurrogate()==true)short=short.dropLast(1)
        return ArtifactEncoding.filename(short.ifBlank{"Документ"}+suffix,source.format)
    }
}

/** Screen-only notes, pinned to an immutable version and exact UTF-16 range.
 * They never enter generated files or model prompts unless the user writes them
 * into an explicit edit instruction. No automatic relocation onto newer text. */
internal data class DocumentNote(val id:String,val version:Int,val start:Int,val end:Int,val excerptHash:String,val text:String)
internal data class DocumentDraft(val version:Int,val baseHash:String,val value:String,val start:Int,val end:Int)
internal object DocumentAnchor {
    fun valid(source:String,start:Int,end:Int,max:Int=36_000):Boolean{
        fun split(i:Int)=i>0&&i<source.length&&source[i-1].isHighSurrogate()&&source[i].isLowSurrogate()
        return start in 0..source.length&&end in start..source.length&&end-start in 1..max&&!split(start)&&!split(end)
    }
    /** A measured page slice has its own displayed offsets; do not scan the
     * whole paragraph for each displayed page of a long paragraph. */
    fun slice(slices:List<DocumentStructure.SourceSlice>,start:Int,end:Int):List<DocumentStructure.SourceSlice>{
        val at=slices.binarySearchBy(start){it.visibleStart}
        var index=if(at>=0)at else (-at-2).coerceAtLeast(0)
        val result=ArrayList<DocumentStructure.SourceSlice>()
        while(index<slices.size){
            val s=slices[index++];if(s.visibleStart>=end)break
            val from=maxOf(start,s.visibleStart);val to=minOf(end,s.visibleStart+s.length)
            if(from<to)result.add(DocumentStructure.SourceSlice(from-start,s.sourceStart+from-s.visibleStart,to-from))
        }
        return result
    }

    /** Never guess by text search. Require the exact visual coordinates to
     * cover one contiguous literal source interval without hidden markup. */
    fun locate(source:String,within:DocumentStructure.SourceRange,rendered:CharSequence,start:Int,end:Int,
        slices:List<DocumentStructure.SourceSlice>):DocumentStructure.SourceRange?{
        if(!valid(source,within.start,within.end,WorkDocumentText.MAX_DOCUMENT_CHARS)||
            start !in 0..rendered.length||end !in start..rendered.length||end-start !in 1..36_000)return null
        val selected=slice(slices,start,end)
        val first=selected.firstOrNull()?.sourceStart?:return null
        var covered=0
        for(s in selected){
            if(s.visibleStart!=covered||s.sourceStart!=first+covered)return null
            covered+=s.length
        }
        val last=first+covered
        if(covered!=end-start||first<within.start||last>within.end||!valid(source,first,last))return null
        val visible=rendered.subSequence(start,end).toString()
        if(visible.isBlank()||!source.regionMatches(first,visible,0,covered))return null
        return DocumentStructure.SourceRange(first,last)
    }
}
internal class DocumentSidecars(context:Context){
    private val directory=File(context.noBackupFilesDir,"document-editor-local")
    companion object{private val lock=Any();const val MAX_NOTES=80;const val MAX_NOTE_CHARS=1200}
    private fun af(source:EditableDocumentSource,suffix:String)=AtomicFile(File(directory,source.identity+"."+suffix+".json"))
    private fun raw(file:AtomicFile,max:Int):JSONObject?{
        val target=file.baseFile
        require(listOf(target,File(target.path+".bak"),File(target.path+".new")).all{!it.exists()||it.length()<=max})
        return try{
            val bytes=file.readFully();require(bytes.size<=max);JSONObject(String(bytes,Charsets.UTF_8))
        }catch(e:java.io.FileNotFoundException){
            if(target.exists()||File(target.path+".bak").exists())throw e else null
        }
    }
    private fun write(file:AtomicFile,obj:JSONObject,max:Int){
        check(directory.isDirectory||directory.mkdirs())
        val bytes=obj.toString().toByteArray(Charsets.UTF_8);require(bytes.size<=max)
        val out=file.startWrite()
        try{out.write(bytes);file.finishWrite(out)}catch(e:Exception){file.failWrite(out);throw e}
    }
    private fun validNote(note:DocumentNote,source:EditableDocumentSource,history:DocumentHistory):Boolean{
        val value=history.sourceAt(source,note.version)?:return false
        return validLocalId(note.id)&&note.text.isNotBlank()&&note.text.length<=MAX_NOTE_CHARS&&
            WorkDocumentText.validStored(ArtifactFormat.TXT,note.text)&&
            DocumentAnchor.valid(value,note.start,note.end)&&chatArtifactDigest(value.substring(note.start,note.end))==note.excerptHash
    }
    fun notes(source:EditableDocumentSource,history:DocumentHistory):List<DocumentNote> = synchronized(lock){
        val o=raw(af(source,"notes"),500_000)?:return@synchronized emptyList()
        require(o.keys().asSequence().toSet()==setOf("identity","notes")&&o.getString("identity")==source.identity)
        val rows=o.getJSONArray("notes");require(rows.length()<=MAX_NOTES)
        val notes=(0 until rows.length()).map{i->
            val row=rows.getJSONObject(i)
            require(row.keys().asSequence().toSet()==setOf("id","version","start","end","hash","text"))
            DocumentNote(row.getString("id"),row.getInt("version"),row.getInt("start"),row.getInt("end"),row.getString("hash"),row.getString("text"))
        }
        require(notes.map{it.id}.distinct().size==notes.size&&notes.all{validNote(it,source,history)})
        notes
    }
    fun changeNotes(source:EditableDocumentSource,history:DocumentHistory,expected:List<DocumentNote>,next:List<DocumentNote>):Boolean=synchronized(lock){
        require(next.size<=MAX_NOTES&&next.map{it.id}.distinct().size==next.size&&next.all{validNote(it,source,history)})
        if(DocumentVersionStore(contextForStore).read(source)!=history||notes(source,history)!=expected)return@synchronized false
        val o=JSONObject().put("identity",source.identity).put("notes",JSONArray(next.map{
            JSONObject().put("id",it.id).put("version",it.version).put("start",it.start).put("end",it.end).put("hash",it.excerptHash).put("text",it.text)
        }))
        write(af(source,"notes"),o,500_000);notes(source,history)==next
    }
    private val contextForStore=context.applicationContext
    fun draft(source:EditableDocumentSource,history:DocumentHistory):DocumentDraft?=synchronized(lock){
        val o=raw(af(source,"draft"),2_000_000)?:return@synchronized null
        require(o.keys().asSequence().toSet()==setOf("identity","version","baseHash","value","start","end")&&o.getString("identity")==source.identity)
        val d=DocumentDraft(o.getInt("version"),o.getString("baseHash"),o.getString("value"),o.getInt("start"),o.getInt("end"))
        val base=history.sourceAt(source,d.version)?:return@synchronized null
        require(chatArtifactDigest(base)==d.baseHash&&d.value.length<=WorkDocumentText.MAX_DOCUMENT_CHARS&&
            d.start in 0..d.value.length&&d.end in 0..d.value.length&&unicodeDraft(d.value))
        // An interrupted Activity may leave the pre-save draft on disk; do not
        // resurrect the identical text after that exact version was committed.
        if(history.versions.any{it.parent==d.version&&it.text==d.value})null else d
    }
    fun writeDraft(source:EditableDocumentSource,history:DocumentHistory,draft:DocumentDraft):Boolean=synchronized(lock){
        val base=history.sourceAt(source,draft.version)?:return@synchronized false
        if(chatArtifactDigest(base)!=draft.baseHash||draft.value.length>WorkDocumentText.MAX_DOCUMENT_CHARS||
            draft.start !in 0..draft.value.length||draft.end !in 0..draft.value.length)return@synchronized false
        // Draft may be temporarily empty/incomplete. Reject broken Unicode and controls,
        // but do not require finished Markdown/page markers before recovery.
        val valid=unicodeDraft(draft.value)
        if(!valid)return@synchronized false
        write(af(source,"draft"),JSONObject().put("identity",source.identity).put("version",draft.version)
            .put("baseHash",draft.baseHash).put("value",draft.value).put("start",draft.start).put("end",draft.end),2_000_000)
        true
    }
    private fun unicodeDraft(s:String):Boolean{
        var i=0
        while(i<s.length){val c=s[i++]
            if(c.isHighSurrogate()){if(i>=s.length||!s[i++].isLowSurrogate())return false}
            else if(c.isLowSurrogate()||c.isISOControl()&&c !in "\r\n\t"||c=='\uFFFE'||c=='\uFFFF')return false
        };return true
    }
    fun clearDraft(source:EditableDocumentSource)=synchronized(lock){af(source,"draft").delete()}
}
