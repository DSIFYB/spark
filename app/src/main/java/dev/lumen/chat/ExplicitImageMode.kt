package dev.lumen.chat

/** Image is a visible, process-only user choice, never model-provided authority. */
internal sealed interface ImageRoute {
    object New:ImageRoute
    data class Edit(val target:SparkImageTarget):ImageRoute
    object Unavailable:ImageRoute
}
internal data class ExplicitImageTurn(val owner:String,val project:String?,val route:ImageRoute){
    fun owns(chat:ChatThread)=!chat.temporary&&chat.id==owner&&chat.projectId==project
}
internal data class ExplicitImagePlan(val brief:String,val target:SparkImageTarget?)
internal data class ExplicitImageResolution(val plan:ExplicitImagePlan?=null,val error:String?=null)

internal object ExplicitImageMode {
    /** The newest actual typed image is the only possible edit source. A
     * damaged newer receipt (even after a later plain reply) is a barrier,
     * never permission to upload an older verified PNG. */
    fun latest(chat:ChatThread):ImageRoute {
        if(chat.temporary)return ImageRoute.Unavailable
        val message=chat.messages.lastOrNull{it.role=="assistant"&&
            (it.generatedImage!=null||it.imageReceiptUnavailable||it.generationProgress.any{p->p.label=="Изображение готово"})}
            ?:return ImageRoute.New
        val receipt=validatedGeneratedImage(message.generatedImage)?:return ImageRoute.Unavailable
        if(message.imageReceiptUnavailable||chat.messages.count{it.id==message.id}!=1)return ImageRoute.Unavailable
        return SparkImageTarget.of(chat.id,message.id,receipt)?.let{ImageRoute.Edit(it)}?:ImageRoute.Unavailable
    }

    /** Pure preflight used both before user commit and before the service reads
     * the exact source. No origin text, model output, chat context, or other
     * attachments enter the provider's brief. */
    fun resolve(chat:ChatThread,user:ChatMessage,turn:ExplicitImageTurn):ExplicitImageResolution {
        fun error(text:String)=ExplicitImageResolution(error=text)
        if(!turn.owns(chat)||user.role!="user"||!user.explicitImageRequest)
            return error("Режим Image или чат изменился. Запрос не отправлен.")
        if(user.attachments.isNotEmpty()||chat.draftAttachments.isNotEmpty())
            return error("Image принимает только текст описания. Убери текущие вложения; запрос не отправлен.")
        if(chat.modeSelection!=null)return error("Выключи выбранный навык перед Image. Запрос не отправлен.")
        val raw=user.text.trim()
        val route=turn.route
        val problem=SparkImageIntent.explicitProblem(raw,route is ImageRoute.Edit)
        if(problem!=null)return error(problem)
        return when(route){
            ImageRoute.Unavailable->error("Последнее изображение не подтверждено. Выбери «Новое» или восстанови исходное; запрос не отправлен.")
            ImageRoute.New->ExplicitImageResolution(ExplicitImagePlan(raw,null))
            is ImageRoute.Edit->{
                if(latest(chat)!=route||route.target.receipt(chat)==null)
                    return error("Последнее изображение изменилось или недоступно. Выбери источник снова; запрос не отправлен.")
                val russian=raw.any{it in 'А'..'я'||it=='ё'||it=='Ё'}
                val prefix=if(russian)"Измени предоставленный PNG. Сохрани всё, что не требуется изменить. Текущая правка: " else
                    "Edit the supplied PNG. Preserve everything not requested to change. Current edit: "
                val brief=prefix+raw
                if(brief.length>SparkImageIntent.MAX_PROMPT_CHARS)return error("Сократи описание правки. Запрос не отправлен.")
                ExplicitImageResolution(ExplicitImagePlan(brief,route.target))
            }
        }
    }
}

/** A single visible owner's mode. Nothing is persisted or restored as implicit
 * authorization. Source changes only by an explicit choice or the confirmed
 * successful completion of the same submitted job. */
internal class ImageComposerMode {
    private var choice:ExplicitImageTurn?=null
    private var pending:Long?=null
    fun current(chat:ChatThread?):ExplicitImageTurn?=choice?.takeIf{chat!=null&&it.owns(chat)}
    fun clear(){choice=null;pending=null}
    fun activate(chat:ChatThread){
        clear()
        if(!chat.temporary)choice=ExplicitImageTurn(chat.id,chat.projectId,ExplicitImageMode.latest(chat))
    }
    fun switch(chat:ChatThread){
        val current=current(chat)?:return
        if(pending!=null)return
        val latest=ExplicitImageMode.latest(chat)
        val next=if(current.route==ImageRoute.New){
            if(latest is ImageRoute.Edit)latest else return
        }else ImageRoute.New
        choice=current.copy(route=next)
    }
    fun launched(turn:ExplicitImageTurn,job:Long){if(choice==turn)pending=job}
    fun completed(job:Long,thread:ChatThread,success:Boolean){
        if(pending!=job)return
        pending=null
        val active=current(thread)?:return
        if(success){
            // Only the just-completed typed image can become the new edit source.
            val last=thread.messages.lastOrNull()
            val next=ExplicitImageMode.latest(thread)
            if(next is ImageRoute.Edit&&last?.id==next.target.messageId)choice=active.copy(route=next)
        }
    }
}
