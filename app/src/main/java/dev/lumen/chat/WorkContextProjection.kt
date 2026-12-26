package dev.lumen.chat

/** Local, display-only view: no model calls, filesystem reads, or provider accounting. */
internal object WorkContextProjection {
    data class Node(val name:String,val path:String,val file:CodingWorkspace.FileInfo?,val children:List<Node>){
        val fileCount:Int get()=if(file!=null)1 else children.sumOf{it.fileCount}
    }

    /** The input is already scoped and validated by CodingWorkspace.list(). Preserve
     * the exact FileInfo (path/digest/size) for open/save, never synthesize a file. */
    fun tree(files:List<CodingWorkspace.FileInfo>):List<Node>{
        fun branch(items:List<CodingWorkspace.FileInfo>,prefix:String):List<Node>{
            val grouped=items.groupBy{it.path.removePrefix(prefix).substringBefore('/')}
            return grouped.map{(name,group)->
                val path=prefix+name
                val file=group.singleOrNull()?.takeIf{it.path==path}
                Node(name,path,file,if(file==null)branch(group.filter{it.path.startsWith("$path/")},"$path/") else emptyList())
            }.sortedWith(compareBy<Node>{it.file!=null}.thenBy{it.name.lowercase(java.util.Locale.ROOT)}.thenBy{it.name})
        }
        // Defensive guard against malformed paths; list() normally guarantees this.
        val clean=files.filter{it.path.isNotBlank()&&it.path.split('/').none{part->part.isBlank()||part=="."||part==".."}}
            .distinctBy{it.path}
        return branch(clean,"")
    }

    /** User text + the actual attached/extracted text only, not the model prompt
     * envelope, tool receipts, future calls, or provider tokenizer/billing. */
    fun inputTokenEstimate(prompt:String,attachments:List<String>,addenda:List<String> = emptyList()):Long{
        val byteCount=sequenceOf(prompt).plus(attachments.asSequence()).plus(addenda.asSequence())
            .sumOf{it.toByteArray(Charsets.UTF_8).size.toLong()}
        return (byteCount+2L)/3L
    }

    data class Preview(val text:String,val shortened:Boolean)
    /** Bound inline previews without cutting surrogate pairs or claiming the preview
     * contains full output. The original value remains available in the detail view. */
    fun preview(raw:String,maxLines:Int=3,maxChars:Int=280):Preview{
        val value=raw.trimEnd('\n','\r')
        require(maxLines>0&&maxChars>0)
        val lines=value.lineSequence().take(maxLines).joinToString("\n")
        var clipped=lines.take(maxChars)
        if(clipped.lastOrNull()?.isHighSurrogate()==true)clipped=clipped.dropLast(1)
        return Preview(clipped,clipped!=value)
    }
}
