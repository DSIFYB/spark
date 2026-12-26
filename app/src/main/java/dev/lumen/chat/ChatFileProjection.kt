package dev.lumen.chat

/** Present exactly the files from the current conversation, not project-wide
 * references or other chats. Keep real source identities for click revalidation. */
internal sealed interface ChatFileRef {
    val name:String
    data class Uploaded(val file:ChatAttachment,val draft:Boolean):ChatFileRef{
        override val name:String get()=file.name
    }
    data class Generated(val messageId:String,val record:ChatArtifactDescriptor):ChatFileRef{
        override val name:String get()=record.name
    }
    data class Widget(val messageId:String,val start:Int,val messageIndex:Int):ChatFileRef{
        override val name:String get()="Интерактив · ${messageIndex+1}"
    }
}
internal object ChatFileProjection {
    private fun widgets(thread:ChatThread,index:Int):List<ChatFileRef.Widget>{
        val message=thread.messages[index]
        if(message.role!="assistant"||message.hasGeneratedChatArtifacts()||message.text.isBlank())return emptyList()
        val raw=message.text
        if("\u0060\u0060\u0060" !in raw&&!raw.contains("<svg",true)&&!raw.contains("<html",true)&&!raw.contains("<!doctype html",true))return emptyList()
        val before=thread.messages.subList(0,index)
        if(ChatCapabilities.sourceOnly(before))return emptyList()
        val expected=ChatCapabilities.shouldPresentWidget(before)
        return WidgetProtocol.responseBlocks(raw,expected,false).filter{
            it.closed&&WidgetProtocol.isWidgetOpening(it.header,it.code,0,expected,false,false)&&
                WidgetProtocol.renderableHtml(it.code)&&InlineWidgetMarkup.supported(it.code)
        }.map{ChatFileRef.Widget(message.id,it.start,index)}
    }
    fun list(thread:ChatThread):List<ChatFileRef>{
        if(thread.temporary)return emptyList()
        val result=ArrayList<ChatFileRef>()
        val seen=HashSet<String>()
        fun attachments(files:List<ChatAttachment>,draft:Boolean){
            for(file in files)if(seen.add(file.id))result.add(ChatFileRef.Uploaded(file,draft))
        }
        attachments(thread.draftAttachments,true)
        for(index in thread.messages.indices.reversed()){
            val message=thread.messages[index]
            message.generatedChatArtifacts().forEach{result.add(ChatFileRef.Generated(message.id,it))}
            result.addAll(widgets(thread,index))
            attachments(message.attachments,false)
        }
        return result
    }
    /** Re-resolve the exact immutable record, never the first file of a message. */
    fun resolveGenerated(thread:ChatThread,messageId:String,cacheId:String):ChatArtifactDescriptor?{
        if(thread.temporary||!validLocalId(messageId)||!validLocalId(cacheId))return null
        return thread.messages.singleOrNull{it.id==messageId&&it.role=="assistant"}
            ?.generatedChatArtifacts()?.singleOrNull{it.cacheId==cacheId}
    }
    fun resolve(thread:ChatThread,reference:ChatFileRef):ChatFileRef?{
        if(thread.temporary)return null
        return when(reference){
            is ChatFileRef.Generated->reference.takeIf{
                resolveGenerated(thread,it.messageId,it.record.cacheId)==it.record
            }
            is ChatFileRef.Uploaded->reference.takeIf{
                if(it.draft)thread.draftAttachments.contains(it.file)else thread.messages.any{m->m.attachments.contains(it.file)}
            }
            is ChatFileRef.Widget->reference.takeIf{
                thread.messages.getOrNull(it.messageIndex)?.id==it.messageId&&widgets(thread,it.messageIndex).contains(it)
            }
        }
    }
}
