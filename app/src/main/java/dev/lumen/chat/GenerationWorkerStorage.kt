package dev.lumen.chat

import java.io.IOException
import java.util.concurrent.CancellationException

/**
 * One worker's checked chat transaction. Android setup, optional tools and
 * provider transport do not own this record. Keep the last confirmed write
 * so that a worker failure cannot roll back a user turn already on disk.
 */
internal class GenerationWorkerStorage(private val store:ChatStore) {
    private var expectedStored:ChatThread?=null
    private var lastVerifiedWrite:ChatThread?=null

    fun scopeCheck(request:GenerationRequest){
        try {
            val stored=store.getChat(request.thread.id)
                ?:throw GenerationScopeFailure("Чат больше недоступен.",stale=true)
            val requested=request.thread
            if(stored.temporary!=requested.temporary||stored.projectId!=requested.projectId||stored.projectId!=request.projectScope)
                throw GenerationScopeFailure("Чат перенесён в другой проект. Открой его заново.",stored,true)
            if(!sameChatLineage(requested.messages,stored.messages))
                throw GenerationScopeFailure("История чата изменилась. Открой его заново.",stored,true)
            if(stored.chatPinned!=requested.chatPinned||pins(stored)!=pins(requested))
                throw GenerationScopeFailure("Закрепления чата изменились. Открой его заново.",stored,true)
            if(stored.modeSelection!=requested.modeSelection||stored.workMode!=requested.workMode||
                stored.legacyWorkRootId!=requested.legacyWorkRootId||stored.hasUnifiedWork!=requested.hasUnifiedWork||
                stored.pendingWorkSubmission!=requested.pendingWorkSubmission)
                throw GenerationScopeFailure("Чат изменился. Открой его и повтори отправку.",stored,true)
            val project=request.projectScope?.let { id ->
                store.getProject(id) ?: throw GenerationScopeFailure("Проект больше недоступен.",stored,true)
            }
            if(project?.instructions.orEmpty()!=request.projectInstructions)
                throw GenerationScopeFailure("Инструкции проекта изменились. Повтори отправку.",stored,true)

            // If all memory is explicitly off, an unreadable unrelated memory
            // record must not break plain chat. Any enabled scope is still
            // checked against the exact frozen request.
            if(!requested.temporary){
                if(request.settings.memoryEnabled||request.profile.enabled){
                    val currentMemory=store.requestMemoryFor(request.config.baseUrl,requested.id)
                    if(request.settings.memoryEnabled&&currentMemory.context!=request.memory||
                        request.profile.enabled&&currentMemory.profile!=request.profile)
                        throw GenerationScopeFailure("Память или API изменилась. Открой чат и повтори отправку.",stored,true)
                }else if(store.settings().baseUrl.trim().trimEnd('/')!=request.config.baseUrl.trim().trimEnd('/')){
                    throw GenerationScopeFailure("Подключение изменилось. Открой чат и повтори отправку.",stored,true)
                }
            }
            expectedStored=stored
        }catch(e:GenerationScopeFailure){throw e}
        catch(_:Exception){throw GenerationScopeFailure("Не удалось проверить сохранённый контекст чата.",stale=true)}
    }

    fun save(value:ChatThread){
        val expected=expectedStored?:throw GenerationScopeFailure("Не удалось проверить сохранённый чат.",stale=true)
        require(value.id==expected.id&&value.projectId==expected.projectId&&value.temporary==expected.temporary)
        store.saveChatChecked(value){ actual ->
            if(actual==null)throw GenerationScopeFailure("Чат больше недоступен.",stale=true)
            if(actual.temporary!=expected.temporary||actual.projectId!=expected.projectId||
                !sameChatLineage(actual.messages,expected.messages)||actual.draft!=expected.draft||
                actual.draftAttachments!=expected.draftAttachments||actual.chatPinned!=expected.chatPinned||
                pins(actual)!=pins(expected)||actual.modeSelection!=expected.modeSelection||
                actual.workMode!=expected.workMode||actual.legacyWorkRootId!=expected.legacyWorkRootId||
                actual.hasUnifiedWork!=expected.hasUnifiedWork||actual.pendingWorkSubmission!=expected.pendingWorkSubmission)
                throw GenerationScopeFailure("Чат изменился во время генерации. Открой его заново.",actual,true)
        }
        // Only a verified storage write advances this pointer; an I/O
        // exception never fabricates a published turn or erases a draft.
        expectedStored=value
        lastVerifiedWrite=value
    }

    internal fun confirmedWrite():ChatThread?=lastVerifiedWrite

    private fun pins(thread:ChatThread)=thread.pinnedMessageIds.take(500)
        .filter{id->thread.messages.any{it.id==id}}.distinct().take(MAX_CHAT_PINS)
}

/** The Service uses this exact failure path; JVM QA can run it with local
 * storage and a controlled transport. There is deliberately no retry here. */
internal object GenerationWorkerExecution {
    fun run(ledger:GenerationLedger,job:GenerationLedger.Job,
            openStorage:()->GenerationWorkerStorage,execute:(GenerationWorkerStorage)->Unit){
        var storage:GenerationWorkerStorage?=null
        try{
            job.call.check()
            val opened=openStorage()
            storage=opened
            execute(opened)
        }catch(e:Exception){
            val live=ledger.snapshot(job.chatId)?.takeIf{it.id==job.id&&it.busy}?:return
            val req=job.request
            val known=storage?.confirmedWrite()
            val terminalReply=known?.messages?.lastOrNull()?.takeIf{it.id==job.assistantId&&it.role=="assistant"}
            val committed=live.committed||terminalReply!=null||(known!=null&&
                sameChatLineage(known.messages,req.messages)&&known.draft.isEmpty()&&known.draftAttachments.isEmpty())
            val latest=when{
                terminalReply!=null->checkNotNull(known)
                live.committed&&(known==null||live.thread.messages.size>known.messages.size)->live.thread
                known!=null&&committed->known
                else->req.thread
            }
            val stopped=job.call.isCanceled||e is CancellationException
            val ticket=SparkApiDiagnostics.beginLocalAction("chat_worker")
            val code=when{
                stopped->"cancelled"
                storage==null->"worker_setup_failed"
                e is IOException->"worker_io_failed"
                else->"worker_failed"
            }
            SparkApiDiagnostics.finishLocalAction(ticket,if(stopped)"cancelled" else "error",code)
            val message=when{
                terminalReply!=null||stopped->null
                committed->"Ответ прервался. Сообщение сохранено; запрос не повторён автоматически."
                storage==null->"Не удалось подготовить локальный чат. Черновик остался в поле ввода."
                else->"Не удалось начать обработку сообщения. Черновик остался в поле ввода."
            }
            ledger.finish(job,latest,terminalReply?.text?:live.text.takeIf{committed}.orEmpty(),
                live.contextNote,message,stopped,live.usage,committed,webCitations=live.webCitations)
        }
    }
}
