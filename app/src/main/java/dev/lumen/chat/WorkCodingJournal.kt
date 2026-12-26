package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject

/** A write-ahead description of the current file transition. No source text,
 * API credential, or executable command is recorded here. */
data class WorkMutationIntent(val path:String,val beforeSha256:String?,val afterSha256:String,val afterSizeBytes:Int)

internal object WorkCodingJournal {
    private val hash=Regex("[0-9a-f]{64}")
    private val mutations=setOf("file_write","file_patch","files_create")
    fun valid(intent:WorkMutationIntent,tool:String):Boolean=tool in mutations&&
        CodingWorkspace.validRelativePath(intent.path)&&
        intent.beforeSha256?.let(hash::matches)!=false&&hash.matches(intent.afterSha256)&&
        intent.beforeSha256!=intent.afterSha256&&intent.afterSizeBytes in 0..CodingWorkspace.MAX_FILE_BYTES&&
        (tool!="file_patch"||intent.beforeSha256!=null)

    sealed interface Observation {
        data class Found(val file:CodingWorkspace.FileInfo):Observation
        object Missing:Observation
        object Unavailable:Observation
    }
    sealed interface Preparation {
        data class Ready(val intent:WorkMutationIntent):Preparation
        data class Batch(val intents:List<WorkMutationIntent>):Preparation
        data class Rejected(val result:CodingToolProtocol.Result):Preparation
    }

    fun validBatch(r:WorkCodingReceipt):Boolean {
        if(r.tool!="files_create")return r.batch.isEmpty()
        if(r.mutation!=null||r.readTarget!=null)return false
        if(r.batch.isEmpty())return r.success!=true // rejected before dispatch
        if(!CodingWorkspace.validBatchPaths(r.batch.map{it.path})||r.batch.any{it.beforeSha256!=null||!valid(it,r.tool)})return false
        return r.success==null||batchExact(r)!=null
    }
    /** Accept only an exhaustive ordered partition of the pre-reserved bundle.
     * Successful file cards may be projected even for a partial recovery. */
    fun batchExact(r:WorkCodingReceipt):List<WorkMutationIntent>? = runCatching{
        val result=JSONObject(r.result?:error("pending"))
        require(CodingWorkspace.validBatchPaths(r.batch.map{it.path})&&r.batch.all{it.beforeSha256==null&&valid(it,"files_create")}&&
            result.opt("ok")==r.success&&result.opt("tool")=="files_create")
        val data=result.getJSONObject("data")
        val files=data.getJSONArray("files")
        val got=(0 until files.length()).map{i->
            val row=files.getJSONObject(i)
            val item=r.batch.single{it.path==row.opt("path")}
            require(row.opt("sha256")==item.afterSha256&&row.opt("sizeBytes") is Number&&row.opt("sizeBytes").toString()==item.afterSizeBytes.toString())
            item
        }
        val recovery=result.optString("recovery")
        if(recovery.isEmpty())require(r.success==true&&got==r.batch)
        else{
            require(recovery=="batch_observed")
            val missing=data.getJSONArray("missing");val conflicts=data.getJSONArray("conflicts")
            val paths=got.map{it.path}+(0 until missing.length()).map{missing.getString(it)}+(0 until conflicts.length()).map{conflicts.getString(it)}
            require(paths.size==r.batch.size&&paths.toSet()==r.batch.map{it.path}.toSet()&&r.success==(got.size==r.batch.size))
            require(got==r.batch.filter{it in got})
        }
        got
    }.getOrNull()
    fun resolveBatch(receipt:WorkCodingReceipt,observe:(String)->Observation):WorkCodingReceipt?{
        if(receipt.success!=null||receipt.batch.isEmpty()||!validBatch(receipt))return null
        val files=JSONArray();val missing=JSONArray();val conflicts=JSONArray()
        for(m in receipt.batch){
            when(val obs=observe(m.path)){
                Observation.Unavailable->return null
                Observation.Missing->missing.put(m.path)
                is Observation.Found->{
                    val f=obs.file
                    if(f.path!=m.path)return null
                    if(f.sha256==m.afterSha256&&f.sizeBytes==m.afterSizeBytes)
                        files.put(JSONObject().put("path",m.path).put("sha256",f.sha256).put("sizeBytes",f.sizeBytes))
                    else conflicts.put(m.path)
                }
            }
        }
        val ok=files.length()==receipt.batch.size
        return receipt.copy(success=ok,result=JSONObject().put("ok",ok).put("tool","files_create").put("recovery","batch_observed")
            .put("data",JSONObject().put("files",files).put("missing",missing).put("conflicts",conflicts)).toString())
    }

    /** Reconcile an unknown reservation without dispatching a tool. Observing
     * the exact post-image proves the present bytes, not who wrote them. */
    fun resolve(receipt:WorkCodingReceipt,observed:Observation):WorkCodingReceipt?{
        val m=receipt.mutation?:return null
        if(receipt.success!=null||!valid(m,receipt.tool)||observed==Observation.Unavailable)return null
        val current=(observed as? Observation.Found)?.file
        if(current!=null&&current.path!=m.path)return null
        val exact=current!=null&&current.sha256==m.afterSha256&&current.sizeBytes==m.afterSizeBytes
        val before=if(current==null)m.beforeSha256==null else current.sha256==m.beforeSha256
        val data=JSONObject().put("path",m.path)
        val response=JSONObject().put("ok",exact).put("tool",receipt.tool)
        if(exact){
            response.put("recovery","verified_current")
            data.put("sizeBytes",m.afterSizeBytes).put("sha256",m.afterSha256)
        }else{
            response.put("code",if(before)"preimage_current" else "mutation_conflict")
                .put("recovery",if(before)"preimage_current" else "revision_conflict")
                .put("message",if(before)"Предыдущая версия сохранилась. Новое действие возможно только в явном продолжении."
                    else "Текущая версия отличается от обоих сохранённых снимков. Прочитай этот файл перед новой правкой.")
            if(current!=null)data.put("sizeBytes",current.sizeBytes).put("sha256",current.sha256)
        }
        response.put("data",data)
        return receipt.copy(result=response.toString(),success=exact)
    }

    /** Exact typed journal transition: append one reserved attempt or finish
     * one existing reservation. Earlier-attempt resolution is local-only,
     * and cannot replace a known outcome. */
    fun validTransition(old:WorkTask,next:WorkTask):Boolean{
        val before=old.codingReceipts;val after=next.codingReceipts
        if(before==after)return true
        if(!old.codingMode||old.modelCalls!=next.modelCalls)return false
        if(after.size==before.size+1){
            val r=after.last()
            return old.status==WorkStatus.RUNNING&&next.status==WorkStatus.RUNNING&&
                after.dropLast(1)==before&&r.attempt==old.modelCalls&&r.success==null&&r.result==null&&
                (r.afterAddenda==null||r.afterAddenda==old.addenda.size)
        }
        if(after.size!=before.size)return false
        val changed=before.indices.filter{before[it]!=after[it]}
        if(changed.size!=1)return false
        val i=changed.single();val previous=before[i];val resolved=after[i]
        if(previous.success!=null||previous.result!=null||resolved.success==null||resolved.result==null||
            resolved.copy(result=null,success=null)!=previous)return false
        val recovery=runCatching{JSONObject(resolved.result).optString("recovery")}.getOrDefault("")
        if(previous.batch.isNotEmpty()){
            if(!validBatch(resolved))return false
            return if(recovery=="batch_observed")old.status==next.status&&old.status in setOf(WorkStatus.RUNNING,WorkStatus.FAILED,WorkStatus.STOPPED,WorkStatus.INTERRUPTED)
                else recovery.isEmpty()&&old.status==WorkStatus.RUNNING&&next.status==WorkStatus.RUNNING&&i==before.lastIndex&&resolved.attempt==old.modelCalls
        }
        if(recovery.isEmpty()){
            val m=previous.mutation
            if(m!=null&&resolved.success){
                val file=WorkResultProjection.files(listOf(resolved)).singleOrNull()?:return false
                if(file.path!=m.path||file.sha256!=m.afterSha256||file.sizeBytes!=m.afterSizeBytes)return false
            }
            return old.status==WorkStatus.RUNNING&&next.status==WorkStatus.RUNNING&&
                i==before.lastIndex&&resolved.attempt==old.modelCalls
        }
        if(old.status!=next.status||old.status !in setOf(WorkStatus.RUNNING,WorkStatus.FAILED,WorkStatus.STOPPED,WorkStatus.INTERRUPTED))return false
        val m=previous.mutation?:return false
        val data=runCatching{JSONObject(resolved.result)}.getOrNull()?:return false
        val file=data.optJSONObject("data")?:return false
        if(file.opt("path")!=m.path||data.opt("tool")!=resolved.tool||data.opt("ok")!=resolved.success)return false
        return when(recovery){
            "verified_current"->resolved.success&&file.opt("sha256")==m.afterSha256&&file.optInt("sizeBytes",-1)==m.afterSizeBytes
            "preimage_current"->!resolved.success&&data.opt("code")=="preimage_current"&&
                (if(m.beforeSha256==null)!file.has("sha256") else file.opt("sha256")==m.beforeSha256)
            "revision_conflict"->!resolved.success&&data.opt("code")=="mutation_conflict"&&file.opt("sha256")!=m.beforeSha256&&file.opt("sha256")!=m.afterSha256
            else->false
        }
    }

    fun payload(records:List<WorkCodingReceipt>)=JSONArray(records.map{r->JSONObject()
        .put("attempt",r.attempt).put("tool",r.tool).put("action_fingerprint",r.fingerprint)
        .put("record",r.result?.let{JSONObject(it)}?:JSONObject().put("status","unknown_interrupted"))
        .put("ok",r.success?:JSONObject.NULL).also{obj->
            if(r.success==null){r.mutation?.let{obj.put("pending_target",it.path)};if(r.batch.isNotEmpty())obj.put("pending_targets",JSONArray(r.batch.map{it.path}))}
        }})

    private fun targetRead(receipt:WorkCodingReceipt,path:String):Boolean {
        if(receipt.tool!="file_read"||receipt.success==null)return false
        return runCatching{
            val data=JSONObject(receipt.result)
            if(receipt.success==true)data.optJSONObject("data")?.opt("path")==path
            else receipt.readTarget==path&&data.opt("code")=="not_found"
        }.getOrDefault(false)
    }
    /** A conflict is not permission to overwrite. Inspect the matching path
     * before another mutation there. Legacy unknown receipts lack a path and
     * retain their conservative old inspection/exact-no-replay rules. */
    fun mutationDenial(records:List<WorkCodingReceipt>,path:String,fingerprint:String):String?{
        if(records.any{it.tool in mutations&&it.fingerprint==fingerprint&&it.success!=false})
            return "Повтор записи не выполнен. Готовые данные сохранены."
        for((index,r) in records.withIndex()){
            if(r.tool !in mutations)continue
            val tail=records.drop(index+1)
            if(r.batch.isNotEmpty()){
                if(path !in r.batch.map{it.path})continue
                val conflict=r.success==null||runCatching{
                    val a=JSONObject(r.result).getJSONObject("data").optJSONArray("conflicts")
                    a!=null&&(0 until a.length()).any{a.getString(it)==path}
                }.getOrDefault(false)
                if(conflict&&tail.none{targetRead(it,path)})return "Исход групповой записи этого файла неизвестен. Сначала прочитай именно этот файл."
                continue
            }
            val target=r.mutation?.path
            if(target==null){
                if(r.success==null&&tail.none{it.success==true&&it.tool in setOf("files_list","file_read")})
                    return "Предыдущая запись не подтверждена. Сначала осмотри рабочую папку."
                continue
            }
            if(target!=path)continue
            val conflict=r.success==null||runCatching{JSONObject(r.result).opt("recovery")=="revision_conflict"}.getOrDefault(false)
            if(conflict&&tail.none{targetRead(it,target)})
                return "Предыдущая запись этого файла не подтверждена. Прочитай именно указанный файл перед новой правкой."
        }
        return null
    }
}
