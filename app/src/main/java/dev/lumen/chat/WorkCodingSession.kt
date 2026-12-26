package dev.lumen.chat

/** Frozen authorization boundary for a Work turn. A conversation is the folder;
 * only a separately persisted explicit continuation link carries instructions,
 * old receipts, or unresolved requirements into the new budget. */
internal object WorkCodingSession {
    fun ancestors(task:WorkTask,find:(String)->WorkTask?):List<WorkTask>{
        fun requireKnownScope(t:WorkTask){
            if(t.continuationFormat==0&&t.codingMode&&t.previousTaskId!=null){
                val parent=find(t.previousTaskId)
                if(parent==null||workExhaustedCodingTask(parent))
                    throw WorkFailure("$LEGACY_WORK_CONTINUATION_REJECTED Напиши нужное поручение заново в следующем сообщении. Старые файлы и подтверждения сохранены.")
            }
        }
        requireKnownScope(task)
        val chain=ArrayList<WorkTask>()
        var child=task
        while(child.continuationOfTaskId!=null){
            val id=child.continuationOfTaskId
            val parent=id?.let(find)?:throw WorkFailure("Незавершённое поручение недоступно. Новая задача не запущена.")
            if(parent.id!=child.previousTaskId||parent.conversationId!=task.conversationId||
                parent.turnIndex+1!=child.turnIndex||!workExhaustedCodingTask(parent)||
                parent.baseUrl!=task.baseUrl||parent.model!=task.model||chain.size>=MAX_WORK_TURNS-1||
                parent.id==task.id||chain.any{it.id==parent.id})
                throw WorkFailure("Сохранённое продолжение Work не соответствует этой рабочей задаче.")
            requireKnownScope(parent)
            chain.add(parent)
            child=parent
        }
        return chain.asReversed()
    }
    fun receipts(tasks:List<WorkTask>):List<WorkCodingReceipt>{
        var offset=0
        return tasks.flatMap{t->
            val result=t.codingReceipts.map{r->r.copy(attempt=offset+r.attempt)}
            offset+=t.modelCalls
            result
        }
    }
}
