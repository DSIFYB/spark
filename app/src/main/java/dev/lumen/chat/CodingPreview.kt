package dev.lumen.chat

/** A bounded snapshot of a Work web page. The caller must render this only in
 * the existing opaque-origin InlineWidgets sandbox, never an unrestricted WebView.
 * Nothing is fetched from the internet; original files remain unchanged. */
internal object CodingPreview {
    data class Result(val html:String,val warnings:List<String>,val problemLines:List<Int> = emptyList())
    private const val MAX_RESOURCES=16
    private val scheduledScript=Regex("""(?i)\s(?:async|defer)(?=\s|=|/?>)""")
    private val tags=Regex("""(?is)<!--.*?-->|<script\b[^>]*>.*?</script\s*>|<style\b[^>]*>.*?</style\s*>|<link\b[^>]*>""")
    private val attributes=Regex("""(?i)([a-z][a-z0-9_.:-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""")
    private val relative=Regex("""[\p{L}\p{M}\p{N}_. -]+(?:/[\p{L}\p{M}\p{N}_. -]+){0,7}""")
    fun bundle(workspace:CodingWorkspace,path:String,expectedSha256:String?=null,check:()->Unit={}):Result {
        require(path.endsWith(".html",true)||path.endsWith(".htm",true)){"Select an HTML file."}
        val sourceBytes=workspace.readBytes(path,check)
        if(expectedSha256!=null){
            val actual=CodingWorkspace.sha256(sourceBytes)
            require(expectedSha256==actual){"The selected HTML file has changed."}
        }
        val raw=String(sourceBytes,Charsets.UTF_8)
        require(raw.isNotBlank()&&raw.length<=InlineWidgetMarkup.MAX_HTML){"HTML preview exceeds the local limit."}
        // Even malformed unmatched opening tags cannot cause unbounded regex rescans.
        if(Regex("(?i)<!--|<(?:script|style|link)\\b").findAll(raw).take(129).count()>128)
            return Result(raw,listOf("Complex HTML: local resource bundling was skipped."))
        val warnings=linkedSetOf<String>();var included=0
        val problems=linkedSetOf<Int>()
        var line=1
        var cursor=0
        fun warn(text:String){
            if(warnings.size<8)warnings.add(text)
            if(problems.size<8)problems.add(line)
        }
        fun readLocal(ref:String,extension:String):String?{
            if(!relative.matches(ref)||ref.split('/').any{it=="."||it==".."||it.isBlank()}||!ref.endsWith(extension,true)){
                warn("External or unsupported resource was not bundled.");return null
            }
            if(included>=MAX_RESOURCES){warn("Preview resource limit reached.");return null}
            val resolved=path.substringBeforeLast('/',"").let{if(it.isEmpty())ref else "$it/$ref"}
            val data=runCatching{workspace.readText(resolved,check)}.getOrElse{
                check();warn("A local resource is unavailable.");return null
            }
            included++
            return data
        }
        val result=StringBuilder();var at=0
        fun append(value:CharSequence){require(value.length<=InlineWidgetMarkup.MAX_HTML-result.length){"Combined HTML preview exceeds the local limit."};result.append(value)}
        for(match in tags.findAll(raw)){
            while(cursor<match.range.first)if(raw[cursor++]=='\n')line++
            check();append(raw.subSequence(at,match.range.first));val text=match.value
            val opening=text.substringBefore('>')+">"
            val attrs=attributes.findAll(opening).toList().groupBy{it.groupValues[1].lowercase(java.util.Locale.ROOT)}
            fun attr(name:String):String?=attrs[name]?.singleOrNull()?.let{m->(2..4).firstNotNullOfOrNull{i->m.groups[i]?.value}}
            val link=text.startsWith("<link",true)&&attr("rel")?.split(Regex("\\s+"))?.any{it.equals("stylesheet",true)}==true
            val script=text.startsWith("<script",true)&&attrs.containsKey("src")
            val replacement=when {
                script && attr("src").isNullOrBlank() ||
                    link && attr("href").isNullOrBlank() ||
                    text.startsWith("<link",true) && (attrs["rel"]?.size?:0)>1 -> {
                    warn("Missing or ambiguous resource attribute.");text
                }
                link->{
                    val ref=attr("href");val content=ref?.let{readLocal(it,".css")}
                    if(content==null)text else if(content.contains("</style",true)){warn("Unsupported CSS source was not bundled.");text}
                    else {
                        val media=attr("media")?.takeIf{it.length<=100&&it.none{c->c in "<>\"'&"||c.isISOControl()}}
                        "<style"+(media?.let{" media=\"$it\""}?:"")+">\n$content\n</style>"
                    }
                }
                script->{
                    val type=attr("type")?.lowercase(java.util.Locale.ROOT)
                    val body=text.substringAfter('>').let{v->val closing=v.lastIndexOf("</script",ignoreCase=true);if(closing<0)v else v.substring(0,closing)}
                    val scheduled=scheduledScript.containsMatchIn(opening)
                    if(type!=null&&type !in setOf("","application/javascript","text/javascript")||body.isNotBlank()||scheduled){
                        warn("Module, async or defer script was not bundled; use a classic script at the end of the body.");text
                    }else {
                        val content=attr("src")?.let{readLocal(it,".js")}
                        if(content==null)text else if(content.contains("</script",true)){warn("Unsupported script source was not bundled.");text}
                        else "<script>\n$content\n</script>"
                    }
                }
                else->text
            }
            append(replacement);at=match.range.last+1
        }
        append(raw.subSequence(at,raw.length));check()
        return Result(result.toString(),warnings.toList(),problems.toList())
    }
}
