package dev.lumen.chat

/** Additional display route for one complete, explicitly requested visual.
 * These checks choose presentation; InlineWidgets remains the security boundary. */
internal object InteractiveReply {
    fun localDocument(html:String):Boolean {
        if(!InlineWidgetMarkup.supported(html)||!WidgetProtocol.looksLikeBareHtml(html)||
            !WidgetProtocol.renderableHtml(html))return false
        // Conservative availability check, not a sanitizer. Keep source intact.
        // Generated JS still runs only inside the existing offline opaque iframe.
        return runCatching{
            val doc=org.jsoup.Jsoup.parse(html)
            doc.select("base,iframe,object,embed,script[src],link[href],meta[http-equiv=refresh]").isEmpty()&&
                doc.select("[src],[srcset]").none{el->
                    el.hasAttr("srcset")||!el.attr("src").startsWith("data:",ignoreCase=true)
                }
        }.getOrDefault(false)
    }
    fun single(answer:String):WidgetProtocol.Fence?{
        if(answer.length>200_000)return null
        return WidgetProtocol.responseBlocks(answer,true).singleOrNull()?.takeIf{
            it.closed&&WidgetProtocol.isWidgetOpening(it.header,it.code,0,true,false)&&localDocument(it.code)
        }
    }
    fun work(task:WorkTask,answer:String):WidgetProtocol.Fence? {
        // Only a completed result with a single unambiguous owner request.
        // Files, pending addenda, edits and example code remain inert.
        if(task.status!=WorkStatus.COMPLETE||task.files.isNotEmpty()||task.addenda.isNotEmpty()||
            !ChatCapabilities.explicitInteractive(task.prompt))return null
        return single(answer)
    }
}
