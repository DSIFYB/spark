package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject

/** User scope and durable completion evidence are separate from transport parsing.
 * Nothing here dispatches a tool or trusts the model's completion prose. */
internal object WorkCodingPolicy {
    /** Conservative completion evidence checks for clearly requested practical
     * creation/execution. No model is dispatched by this check and it is not
     * a semantic verifier of the code. Read/review-only requests stay valid. */
    private val createVerb=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:создай|создайте|сделай|сгенерируй|напиши|сохрани|исправь|измени|отредактируй|create|make|generate|write|save|edit|modify|fix|patch)(?![\p{L}\p{N}_])""")
    private val sourceNoun=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:файл\p{L}*|скрипт\p{L}*|исходник\p{L}*|сайт\p{L}*|веб[- ]?страниц\p{L}*|проект\p{L}*|код\p{L}*|files?|scripts?|source|website|web\s+page|project|code)(?![\p{L}\p{N}_])""")
    private val fileName=Regex("""(?iu)(?<![\p{L}\p{N}_./-])((?:[\p{L}\p{M}\p{N}_-]+/){0,7}[\p{L}\p{M}\p{N}_.-]{1,160}\.(?:js|mjs|ts|jsx|tsx|css|html?|py|kt|rs|java|cpp|json|md|txt|svg))(?![\p{L}\p{N}_.-])""")
    private val namePrefix=Regex("""(?iu)^\s*(?:(?:мне|нам|нов\p{L}*|коротк\p{L}*|маленьк\p{L}*|небольш\p{L}*|просто\p{L}*|js|html|css|файл\p{L}*|скрипт\p{L}*|a|an|the|new|short|small|simple|file|files|script)\s+){0,8}[«“"'`]?\s*$""")
    private val nameJoin=Regex("""(?iu)^\s*[»”"'`]?\s*(?:(?:,|\+|&|и|and)\s*)+(?:(?:файл\p{L}*|file)\s+)?[«“"'`]?\s*$""")
    private val noCreate=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:не\s+(?:создавай(?:те)?|создавать|сохраняй(?:те)?|записывай(?:те)?)|без\s+файл\p{L}*|(?:do\s+not|don['’]t)\s+(?:create|write|save)|no\s+files)(?![\p{L}\p{N}_])""")
    private val noEdit=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:не\s+(?:меняй(?:те)?|изменяй(?:те)?|редактируй(?:те)?|перезаписывай(?:те)?)\s+(?:(?:никакие|мои|существующие)\s+)?файл\p{L}*|(?:do\s+not|don['’]t)\s+(?:edit|modify|overwrite|change)\s+(?:(?:my|any|existing|the)\s+)?files?)(?![\p{L}\p{N}_])""")
    private val readOnly=Regex("""(?iu)(?:^|[;.!?\n]|,\s*)\s*(?:(?:работай|use|stay)\s+)?(?:в\s+режиме\s+)?(?:только\s+чтени\p{L}*|read[- ]only)(?=\s*(?:[;,.!?\n]|$))""")
    private val noSave=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:не\s+(?:сохраняй(?:те)?|записывай(?:те)?)|без\s+файл\p{L}*|(?:do\s+not|don['’]t)\s+(?:write|save)|no\s+files)(?![\p{L}\p{N}_])""")
    private val noRun=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:не\s+(?:запускай(?:те)?|запускать|выполняй(?:те)?|выполнять)|без\s+запуска|(?:do\s+not|don['’]t)\s+(?:run|execute)|without\s+(?:running|executing))(?![\p{L}\p{N}_])""")
    private val explicitRun=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:запусти(?:те)?|выполни\s+(?:js|javascript|скрипт)|run|execute)(?![\p{L}\p{N}_])""")
    private val runVerb=Regex("""(?iu)(?:запусти|запустите|выполни\s+(?:js|javascript|скрипт)|проверь\s+вывод|что\s+выводит|выведет[^.\n]{0,80}покажи[^.\n]{0,50}результат|(?<![\p{L}\p{N}_])(?:run|execute)(?![\p{L}\p{N}_])|check\s+(?:its\s+|the\s+)?output)""")
    private val browserRun=Regex("""(?iu)(?:запусти\s+(?:сайт|страниц\p{L}*|html)|(?:run|open)\s+(?:the\s+)?(?:website|web\s+page|html))""")
    /** Ignore example/quoted prohibitions while keeping natural contractions. */
    private fun unquoted(raw:String):String{
        val out=StringBuilder(raw.length)
        var quote:Char?=null
        var fence=false
        var i=0
        while(i<raw.length){
            if(quote==null&&raw.startsWith("```",i)){out.append("   ");i+=3;fence=!fence;continue}
            val c=raw[i++]
            if(fence){out.append(if(c=='\n')'\n' else ' ');continue}
            if(quote!=null){
                out.append(if(c=='\n')'\n' else ' ')
                if(c=='\\'&&i<raw.length){out.append(' ');i++}
                else if(c==quote)quote=null
                continue
            }
            quote=when(c){
                '«'->'»';'“'->'”';'‘'->'’';'"'->'"';'`'->'`'
                '\''->if(i==1||!raw[i-2].isLetterOrDigit())'\'' else null
                else->null
            }
            out.append(if(quote==null)c else ' ')
        }
        return out.toString()
    }

    private val imperativeLead=Regex("""(?iu)(?:^|[;.!?\n]|,\s*)\s*(?:(?:теперь|вс[её][- ]таки|пожалуйста|now|pls|please)\s+)*$""")
    private val runOnly=Regex("""(?iu)(?<![\p{L}\p{N}_])(?:запусти(?:те)?\s+только|(?:only\s+(?:run|execute)|(?:run|execute)\s+only))(?![\p{L}\p{N}_])""")

    /** Explicit prohibitions come only from the user's current task/addenda.
     * A later, unambiguous instruction may lift a previous prohibition. */
    fun denial(task:WorkTask,action:CodingToolProtocol.Call,ancestors:List<WorkTask> = emptyList()):String?{
        var blockCreate=false
        var blockEdit=false
        var blockExecution=false
        var onlyScripts:Set<String> = emptySet()
        for(raw in (ancestors+task).flatMap{listOf(it.prompt)+it.addenda.map{a->a.text}}){
            val text=unquoted(raw)
            val readOnlyNow=readOnly.containsMatchIn(text)||noSave.containsMatchIn(text)
            val createNow=noCreate.containsMatchIn(text)||readOnlyNow
            val editNow=noEdit.containsMatchIn(text)||readOnlyNow
            val allowWrite=createVerb.findAll(text).firstOrNull{verb->
                imperativeLead.containsMatchIn(text.substring(0,verb.range.first))
            }?.value?.lowercase(java.util.Locale.ROOT)
            val editVerb=allowWrite in setOf("исправь","измени","отредактируй","edit","modify","fix","patch")
            if(createNow)blockCreate=true else if(allowWrite!=null&&!editVerb)blockCreate=false
            if(editNow)blockEdit=true else if(allowWrite!=null&&editVerb)blockEdit=false
            val allowRun=explicitRun.findAll(text).any{verb->
                imperativeLead.containsMatchIn(text.substring(0,verb.range.first))
            }
            if(noRun.containsMatchIn(text))blockExecution=true
            else if(allowRun&&!browserRun.containsMatchIn(text)){blockExecution=false;onlyScripts=emptySet()}
            if(runOnly.containsMatchIn(text))onlyScripts=namedRunTargets(raw)
        }
        val script=if(action is CodingToolProtocol.Call.Terminal)CodingTerminal.scriptPath(action.command)else null
        return when{
            blockCreate&&(action is CodingToolProtocol.Call.Write&&action.expectedSha256==null||action is CodingToolProtocol.Call.WriteBatch)->
                "Файл не создан: в задании запрещено создавать файлы."
            blockEdit&&(action is CodingToolProtocol.Call.Patch||action is CodingToolProtocol.Call.Write&&action.expectedSha256!=null)->
                "Файл не изменён: в задании запрещено менять файлы."
            blockExecution&&script!=null->
                "Скрипт не запущен: в задании запрещён запуск. Уже сохранённые файлы доступны."
            script!=null&&onlyScripts.isNotEmpty()&&script !in onlyScripts->
                "Скрипт не запущен: в задании разрешён запуск только указанных файлов."
            else->null
        }
    }

    private val runNamePrefix=Regex("""(?iu)^\s*(?:(?:только|сначала|затем|скрипт|файл|командой|js|qjs|only|then|the|script|file)\s+)*[«“"'`]?\s*$""")
    private val runNameJoin=Regex("""(?iu)^\s*[»”"'`]?\s*(?:(?:,|\+|&|и|and)\s*)+[«“"'`]?\s*$""")
    private fun namedRunTargets(text:String):Set<String>{
        val targets=linkedSetOf<String>()
        for(verb in runVerb.findAll(unquoted(text)).take(16)){
            val tail=text.substring(verb.range.last+1).take(400).substringBefore('\n').substringBefore(';')
            val paths=fileName.findAll(tail).toList()
            val first=paths.firstOrNull()?:continue
            if(!runNamePrefix.matches(tail.substring(0,first.range.first)))continue
            val path=normalizeName(first.groupValues[1])
            if(!path.endsWith(".js",true))continue
            targets.add(path)
            var end=first.range.last+1
            for(next in paths.drop(1)){
                if(!runNameJoin.matches(tail.substring(end,next.range.first)))break
                val nextPath=normalizeName(next.groupValues[1])
                if(!nextPath.endsWith(".js",true))break
                targets.add(nextPath);end=next.range.last+1
            }
        }
        return targets
    }

    internal data class CompletionNeed(val create:Boolean,val names:Set<String>,val run:Boolean,val runTargets:Set<String>,
        val mutationAfterAddendum:Int=0,val runAfterAddendum:Int=0)
    private fun normalizeName(path:String)=java.text.Normalizer.normalize(path,java.text.Normalizer.Form.NFC)
    internal fun completionNeed(task:WorkTask):CompletionNeed=completionNeed(listOf(task.prompt)+task.addenda.map{it.text})
    private fun completionNeed(instructions:List<String>):CompletionNeed{
        var create=false;var run=false;var mutationAfter=0;var runAfter=0
        val names=linkedSetOf<String>();val runTargets=linkedSetOf<String>()
        for((requirement,text) in instructions.withIndex()){
            val visible=unquoted(text)
            if(noCreate.containsMatchIn(visible)||noEdit.containsMatchIn(visible)||readOnly.containsMatchIn(visible)){create=false;names.clear()}
            else for(verb in createVerb.findAll(visible).take(16)){
                val tail=text.substring(verb.range.last+1).take(400).substringBefore('\n').substringBefore(';')
                val paths=fileName.findAll(tail).toList()
                if(sourceNoun.containsMatchIn(tail)||paths.isNotEmpty()){
                    if(requirement>mutationAfter){names.clear();mutationAfter=requirement}
                    create=true
                    val first=paths.firstOrNull()
                    if(first!=null&&namePrefix.matches(tail.substring(0,first.range.first))){
                        names.add(normalizeName(first.groupValues[1]))
                        var end=first.range.last+1
                        for(path in paths.drop(1)){
                            if(!nameJoin.matches(tail.substring(end,path.range.first)))break
                            names.add(normalizeName(path.groupValues[1]));end=path.range.last+1
                        }
                    }else if(paths.size==1&&verb.value.lowercase(java.util.Locale.ROOT) in
                        setOf("исправь","измени","отредактируй","edit","modify","fix","patch")){
                        // The sole named file in an explicit edit clause is
                        // the target even when nouns intervene ("fix a bug in app.js").
                        names.add(normalizeName(paths.single().groupValues[1]))
                    }
                }
            }
            if(noRun.containsMatchIn(visible)){run=false;runTargets.clear()}
            else if(runVerb.containsMatchIn(visible)&&!browserRun.containsMatchIn(visible)){
                if(requirement>runAfter){runTargets.clear();runAfter=requirement}
                run=true
                runTargets.addAll(namedRunTargets(text))
            }
        }
        // Explicit browser-page output, without a named standalone
        // script, must not automatically demand the local JS shell.
        if(run&&runTargets.isEmpty()&&names.any{it.endsWith(".html",true)||it.endsWith(".css",true)})run=false
        // An unnamed "run it" after creating exactly one standalone JS file refers to it.
        if(run&&runTargets.isEmpty())names.filter{it.endsWith(".js",true)}.singleOrNull()?.let{runTargets.add(it)}
        return CompletionNeed(create,names,run,runTargets,mutationAfter,runAfter)
    }
    private fun exactExitZero(raw:JSONObject):Boolean=when(val value=raw.opt("exitCode")){
        is Int->value==0
        is Long->value==0L
        else->false
    }
    fun actionFingerprint(tool:String,args:List<Any?>)=java.security.MessageDigest.getInstance("SHA-256")
        .digest(JSONArray(listOf(tool)+args).toString().toByteArray(Charsets.UTF_8))
        .joinToString(""){b->"%02x".format(b.toInt()and 255)}
    private fun commandFingerprint(command:String)=actionFingerprint("terminal",listOf(command))
    /** An interrupted create is not blindly repeated. A subsequent complete
     * read may verify the exact intended bytes by reproducing the reserved
     * write fingerprint. Mere presence, especially for a patch, is not proof. */
    internal fun completionIssue(task:WorkTask,currentRunStartCalls:Int=0,currentRevision:((String)->String?)?=null,
                                 ancestors:List<WorkTask> = emptyList()):String? {
        val chain=ancestors+task
        val instructions=chain.flatMapIndexed{owner,t->
            (listOf(t.prompt)+t.addenda.map{it.text}).mapIndexed{addition,text->Triple(owner,addition,text)}
        }
        val need=completionNeed(instructions.map{it.third})
        val allRecords=WorkCodingSession.receipts(chain)
        val localRevisions=mutableMapOf<String,String?>()
        fun current(path:String,digest:String?):Boolean {
            if(currentRevision==null)return true
            if(digest==null)return false
            if(path !in localRevisions)localRevisions[path]=currentRevision(path)
            return localRevisions[path]==digest
        }
        fun after(requirement:Int):List<WorkCodingReceipt>{
            val (owner,addition)=instructions[requirement]
            var offset=0
            return chain.flatMapIndexed{index,t->
                // New receipts carry their exact instruction revision. Only
                // legacy records use the old human-readable event fallback.
                val marker=if(index==owner&&addition>0)t.events.indexOfLast{it.message=="Пользователь добавил требование №$addition."}else -1
                val first=if(marker>=0)t.events.drop(marker+1).firstNotNullOfOrNull{e->
                    Regex("Попытка обращения к модели: .+ · ([0-9]+)/[0-9]+\\.?").matchEntire(e.message)?.groupValues?.get(1)?.toIntOrNull()
                }else null
                val remapped=t.codingReceipts.filter{r->index>owner||index==owner&&
                    (addition==0||(r.afterAddenda?.let{it>=addition}?: (r.attempt>=(first?:if(index==chain.lastIndex)currentRunStartCalls+1 else Int.MAX_VALUE))))}
                    .map{r->r.copy(attempt=offset+r.attempt)}
                offset+=t.modelCalls
                remapped
            }
        }
        val receipts=after(need.mutationAfterAddendum)
        val mutationProof=WorkResultProjection.files(receipts).associate{it.path to it.sha256}
        val reconciled=linkedMapOf<String,String>()
        for((index,r) in receipts.withIndex()){
            if(r.tool!="file_read"||r.success!=true)continue
            val result=r.result?.let{runCatching{JSONObject(it)}.getOrNull()}?:continue
            val data=result.optJSONObject("data")?:continue
            if(result.opt("ok")!=true||result.opt("tool")!="file_read"||data.opt("truncated")!=false||
                data.optInt("startLine",0)!=1||data.optInt("startColumn",1)!=1)continue
            val path=data.opt("path") as? String?:continue
            val text=data.opt("text") as? String?:continue
            val bytes=text.toByteArray(Charsets.UTF_8)
            val sha=CodingWorkspace.sha256(bytes)
            if(bytes.size!=data.optInt("sizeBytes",-1)||sha!=data.opt("sha256"))continue
            val intended=actionFingerprint("file_write",listOf(path,text,null))
            if(receipts.take(index).any{it.tool=="file_write"&&it.success==null&&it.fingerprint==intended})
                reconciled[path]=sha
        }
        // A broad project request need not list every filename in the
        // natural-language parser. The actual reserved batch is also concrete
        // evidence of pending deliverables. Do not mark the task complete
        // after a partial/conflicting recovery or stale successful receipt,
        // even when some files still exist.
        if(need.create){
            for((index,r) in receipts.withIndex()){
                if(r.batch.isEmpty())continue
                val proven=WorkResultProjection.files(receipts.drop(index)).associate{it.path to it.sha256}
                if(r.batch.any{m->!current(m.path,proven[m.path])||m.path !in proven})
                    return "Не все текущие версии файлов группы подтверждены. Проверь оставшиеся файлы; повторной записи нет."
            }
        }
        if(need.create){
            val verifiedPaths=(reconciled+mutationProof).filter{(path,digest)->current(path,digest)}.keys
            if(if(need.names.isEmpty())verifiedPaths.isEmpty() else !need.names.all{it in verifiedPaths})
                return "Запрошенная запись или правка текущей версии файла не подтверждена. Уже готовые данные сохранены; продолжи явно."
        }
        if(need.run){
            val records=allRecords
            val latestWrite=mutableMapOf<String,Int>()
            for((index,receipt) in records.withIndex()){
                WorkResultProjection.files(listOf(receipt)).forEach{latestWrite[it.path]=index}
            }
            val runReceipts=after(need.runAfterAddendum).map{it.attempt}.toSet()
            val provenRuns=linkedSetOf<String>()
            for((index,r) in records.withIndex()){
                if(r.attempt !in runReceipts||r.tool!="terminal"||r.success!=true)continue
                val result=r.result?.let{runCatching{JSONObject(it)}.getOrNull()}?:continue
                if(!exactExitZero(result))continue
                val path=(result.opt("executedScript") as? String)?.takeIf{it.endsWith(".js",true)}
                    ?:need.runTargets.singleOrNull{target->
                        // Legacy native records lacked the display path. Their
                        // exact reserved command, not tool stdout, identifies it.
                        listOf("js $target","js ./$target","js \"$target\"","js '$target'").any{commandFingerprint(it)==r.fingerprint}
                    }?:continue
                if((latestWrite[path]?:-1)>=index)continue
                val executedRevision=(result.opt("executedSha256") as? String)?.takeIf{it.matches(Regex("[0-9a-f]{64}"))}
                // An older receipt shows historical stdout, but never proves
                // the particular bytes executed. Do not silently run it again.
                if(!current(path,executedRevision))continue
                // A later unknown mutation does not prove which revision survived.
                if(records.drop(index+1).any{it.success==null&&it.tool in setOf("file_write","file_patch","files_create")&&
                    (if(it.batch.isNotEmpty())it.batch.any{m->m.path==path} else it.mutation==null||it.mutation.path==path)})continue
                provenRuns.add(path)
            }
            if(if(need.runTargets.isEmpty())provenRuns.isEmpty() else !provenRuns.containsAll(need.runTargets))
                return "Запрошенный запуск JavaScript после последней записи файла не подтверждён. Готовые файлы сохранены; продолжи явно."
        }
        return null
    }

}
