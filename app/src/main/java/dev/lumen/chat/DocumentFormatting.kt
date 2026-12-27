package dev.lumen.chat

/** Small source edits shared by source selection and mapped preview selections. */
internal data class FormatEdit(val start:Int,val end:Int,val insert:String,val selectStart:Int,val selectEnd:Int){
    fun checked(raw:String):FormatEdit{
        require(raw.length-(end-start)+insert.length<=WorkDocumentText.MAX_DOCUMENT_CHARS)
        return this
    }
}

internal object DocumentFormatting {
    private fun line(raw:String,start:Int,end:Int):IntRange{
        require(start in 0..raw.length && end in start..raw.length)
        require(start>=DocxLayoutDirective.decode(raw).bodyOffset)
        require(raw.getOrNull(start)?.isLowSurrogate()!=true && raw.getOrNull(end)?.isLowSurrogate()!=true)
        val left=raw.lastIndexOfAny(charArrayOf('\r','\n'),start-1)+1
        val right=raw.indexOfAny(charArrayOf('\r','\n'),start).let{if(it<0)raw.length else it}
        require(end<=right)
        val value=raw.substring(left,right)
        require(value.isNotBlank()&&value.trim()!=WorkDocumentText.PAGE_BREAK)
        require(!value.trimStart().startsWith("```") && !value.contains('$') && !value.contains('`'))
        require(!value.contains("\\(")&&!value.contains("\\["))
        return left until right
    }

    fun bold(raw:String,start:Int,end:Int):FormatEdit{
        val bounds=line(raw,start,end)
        val selected=raw.substring(start,end)
        require(selected.isNotBlank()&&'|' !in selected&&'*' !in selected)
        val prefix=raw.substring(bounds.first,start)
        val suffix=raw.substring(end,bounds.last+1)
        var inside=false
        var offset=0
        while(true){
            val marker=prefix.indexOf("**",offset)
            if(marker<0)break
            inside=!inside
            offset=marker+2
        }
        if(inside){
            require(prefix.endsWith("**")&&suffix.startsWith("**"))
            return FormatEdit(start-2,end+2,selected,start-2,end-2)
        }
        require(!prefix.endsWith('*')&&!suffix.startsWith('*'))
        require(!raw.substring(bounds).trim().matches(Regex("[:| \\t-]+")))
        require(!raw.substring(bounds).trimStart().startsWith("#")||prefix.contains(' '))
        return FormatEdit(start,end,"**$selected**",start+2,end+2).checked(raw)
    }

    fun heading(raw:String,start:Int,end:Int):FormatEdit{
        val bounds=line(raw,start,end)
        val value=raw.substring(bounds)
        require('|' !in value && !value.startsWith(' ') && !value.startsWith('\t'))
        val old=Regex("^#{1,6}[ \\t]+").find(value)?.value.orEmpty()
        require(value.removePrefix(old).isNotBlank())
        val marker=if(old.isEmpty())"## " else ""
        val pos=bounds.first+marker.length
        return FormatEdit(bounds.first,bounds.first+old.length,marker,pos,pos+value.length-old.length).checked(raw)
    }

    fun table(raw:String,rows:List<List<String>>):FormatEdit{
        require(rows.size in 2..21)
        val columns=rows.first().size
        require(columns in 2..4 && rows.all{it.size==columns})
        fun row(values:List<String>)=values.joinToString(" | ","| "," |"){value->
            require(value.length<=128 && value.none{it.isISOControl()||it=='`'||it=='$'||it=='\\'})
            value.trim().replace("|","\\|")
        }
        require(rows.first().all{it.isNotBlank()}&&rows.drop(1).all{r->r.any{it.isNotBlank()}})
        val body=buildString{
            append(row(rows.first())).append('\n')
            append(row(List(columns){"---"}))
            for(values in rows.drop(1))append('\n').append(row(values))
        }
        val prefix=if(raw.isEmpty())"" else "\n\n"
        val end=raw.length+prefix.length+body.length
        return FormatEdit(raw.length,raw.length,prefix+body,end,end).checked(raw)
    }
}
