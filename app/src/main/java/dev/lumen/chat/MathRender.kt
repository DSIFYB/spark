package dev.lumen.chat

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import java.util.Base64
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import kotlin.math.ceil

/** Local, read-only rendering. An answer is always escaped data, never a document or a script. */
object MathRender {
    private const val BASE = "https://appassets.androidplatform.net/lumen-math/index.html"
    @Volatile private var configured: MathMarkup.Bundle? = null
    @Synchronized private fun bundled(context: Context): MathMarkup.Bundle =
        configured ?: MathMarkup.bundle { path ->
            context.assets.open("math/" + path).use { it.readBytes() }
        }.also { configured = it }

    private const val HEIGHT = """(function(){return window.__lumenMathReady===true&&typeof window.__lumenMathFitHeight==='function'&&window.innerWidth>1 ? window.__lumenMathFitHeight() : -1;})()"""

    fun hasMath(text: String): Boolean = MathMarkup.hasMath(text)

    fun fallbackView(context: Context, text: String, dark: Boolean, fontSize: Float, book: Boolean = true): TextView {
        val fg = Color.parseColor(if (dark) "#F1F1EF" else "#181818")
        val soft = Color.parseColor(if (dark) "#252525" else "#F0F0EE")
        val m=context.resources.displayMetrics
        val maxWidth=(m.widthPixels-40*m.density).toInt().coerceAtLeast(100)
        val source=text
        return object:TextView(context) {
            private var fitWidth=maxWidth
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
                // A chat can be narrower than the device metrics (multi-window/orientation).
                if(View.MeasureSpec.getMode(widthMeasureSpec)!=View.MeasureSpec.UNSPECIFIED){
                    val available=(View.MeasureSpec.getSize(widthMeasureSpec)-totalPaddingLeft-totalPaddingRight-4).coerceAtLeast(1)
                    if(available!=fitWidth){
                        fitWidth=available
                        this.text=NativeMath.format(source,fitWidth,soft)
                    }
                }
                super.onMeasure(widthMeasureSpec,heightMeasureSpec)
            }
        }.apply {
            this.text = NativeMath.format(source,maxWidth,soft)
            setTextColor(fg)
            typeface = android.graphics.Typeface.create(runCatching { android.graphics.Typeface.createFromAsset(context.assets,
                if (book) "fonts/source-serif.ttf" else "fonts/golos.ttf") }.getOrNull()
                ?: (if (book) android.graphics.Typeface.SERIF else android.graphics.Typeface.SANS_SERIF),android.graphics.Typeface.NORMAL)
            textSize = fontSize
            setTextIsSelectable(true)
            setLineSpacing(4f * resources.displayMetrics.density, 1.08f)
        }
    }

    fun view(context: Context, text: String, dark: Boolean, fontSize: Int, book: Boolean = true): View =
        view(context, text, dark, fontSize.toFloat(), book)

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    fun view(context: Context, text: String, dark: Boolean, fontSize: Float, book: Boolean = true): View {
        val fallback = fallbackView(context,text,dark,fontSize,book)
        if (!hasMath(text)) return fallback
        val bundle = try { bundled(context) } catch (_: Exception) { return fallback }
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        content.addView(fallback, LinearLayout.LayoutParams(-1, -2))
        val metrics = context.resources.displayMetrics
        val cssSize = (TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, fontSize, metrics) / metrics.density)
            .coerceIn(10f, 64f)
        val document = MathMarkup.page(text,dark,cssSize,book,bundle.css,bundle.js,bundle.sha,
            if(book) bundle.serif else bundle.sans).toByteArray(Charsets.UTF_8)
        val web = try { WebView(context) } catch (_: RuntimeException) { return fallback.also { content.removeView(it) } }
        web.setBackgroundColor(Color.TRANSPARENT)
        // Keep the 1px probe visible to Chromium's layout engine, but transparent to the user.
        // INVISIBLE WebViews can have their visual pipeline paused on some Android builds.
        web.alpha = 0f
        web.isVerticalScrollBarEnabled = false
        web.isHorizontalScrollBarEnabled = false
        web.overScrollMode = View.OVER_SCROLL_NEVER
        web.settings.apply {
            javaScriptEnabled = true // only the bundled hash-authorized script
            javaScriptCanOpenWindowsAutomatically = false
            domStorageEnabled = false
            databaseEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            blockNetworkLoads = true
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
            setSupportZoom(false)
            textZoom = 100 // sp scaling accounted for by native Android calculations below
            cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
            if(android.os.Build.VERSION.SDK_INT>=29) forceDark=android.webkit.WebSettings.FORCE_DARK_OFF
            if(android.os.Build.VERSION.SDK_INT>=33) isAlgorithmicDarkeningAllowed=false
        }
        var active = true
        var loaded = false
        fun measure() {
            if (!active || !loaded || web.width <= 1) return
            val measuringWidth=web.width
            web.evaluateJavascript(HEIGHT) { result ->
                if (!active || web.width!=measuringWidth) return@evaluateJavascript
                val cssHeight = result?.toDoubleOrNull()?.let { ceil(it).toInt() } ?: return@evaluateJavascript
                if (cssHeight !in 1..100_000) return@evaluateJavascript
                val height = ceil((cssHeight + 2) * metrics.density).toInt()
                if (web.layoutParams.height != height) web.layoutParams = LinearLayout.LayoutParams(-1, height)
                web.alpha = 1f
                fallback.visibility = View.GONE
            }
        }
        fun release() {
            if (!active) return
            active = false
            content.removeView(web)
            web.stopLoading()
            web.destroy()
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                !request.isForMainFrame || request.method != "GET" || request.url.toString() != BASE
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = url != BASE
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                // Inlined font URLs are produced by bundled(), never by the message.
                val url = request.url
                if (request.isForMainFrame && request.method == "GET" && url.toString() == BASE) {
                    return WebResourceResponse("text/html", "UTF-8", 200, "OK",
                        mapOf("Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff"), ByteArrayInputStream(document))
                }
                if (!request.isForMainFrame && url.scheme == "data") {
                    val data = url.encodedSchemeSpecificPart.orEmpty()
                    if (data.startsWith("font/woff2;base64,") || data.startsWith("font/woff;base64,")) return null
                }
                return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }
            override fun onPageFinished(view: WebView, url: String) {
                if(url != BASE) return
                loaded = true
                measure()
                // Fonts may complete after the document is laid out.
                web.postDelayed({ measure() }, 120L)
                web.postDelayed({ measure() }, 400L)
                web.postDelayed({ measure() }, 1_000L)
                web.postDelayed({ measure() }, 2_500L)
            }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                fallback.visibility = View.VISIBLE
                release()
                return true
            }
        }
        web.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (r-l != oldR-oldL) {
                // Android's native width can change a frame before Chromium's viewport.
                measure()
                web.postDelayed({ measure() },90L)
                web.postDelayed({ measure() },350L)
            }
        }
        content.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) { measure() }
            override fun onViewDetachedFromWindow(view: View) {
                // A short reparent won't destroy the WebView; a removed chat message should release it.
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    if (!view.isAttachedToWindow) {
                        fallback.visibility = View.VISIBLE
                        release()
                    }
                }, 100L)
            }
        })
        content.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        // Intercept the exact synthetic URL and stream the document from memory. Do not send
        // a large data URL through Android IPC, and never reach the host over the network.
        web.loadUrl(BASE)
        return content
    }
}

/** A conservative presentation-only subset for ordinary data tables, not matrices.
 * Cells are kept as TeX except for top-level natural language text and explicit one-column
 * stacks. Thus the original message and mathematical structures are never rewritten. */
internal object MathTable {
    data class Piece(val value:String,val text:Boolean)
    data class Cell(val rows:List<List<Piece>>)
    data class Row(val cells:List<Cell>,val ruleAbove:Boolean)
    data class Table(val align:List<Char>,val rules:Set<Int>,val rows:List<Row>)
    private data class Group(val body:String,val end:Int)
    private data class RawRow(val cells:List<String>,val ruleAbove:Boolean)
    private data class Grid(val rows:List<RawRow>)
    private val env=Regex("""\\(begin|end)\{([A-Za-z*]+)\}""")
    private val rowSpace=Regex("""\s*\[\s*[+-]?(?:\d+(?:[.]\d+)?|[.]\d+)\s*(?:pt|em|ex|mu|mm|cm|in|bp)\s*]""")
    private val scopedCommands=Regex("""\\(?:left|right|def|gdef|edef|xdef|let|color|textcolor)\b""")
    private val textCmds=listOf("\\text","\\textrm","\\textnormal","\\mbox")

    private fun groupAt(src:String,offset:Int):Group?{
        var i=offset
        while(i<src.length&&src[i].isWhitespace())i++
        if(src.getOrNull(i)!='{')return null
        val start=++i;var depth=1
        while(i<src.length){
            val c=src[i++]
            if(c=='\\'&&i<src.length){if(!src[i].isLetter())i++;continue}
            if(c=='{'){if(++depth>28)return null}
            else if(c=='}'&&--depth==0)return Group(src.substring(start,i-1),i)
        }
        return null
    }

    /** Unframe only an expression whose whole content is explicitly boxed. An inner box
     * used in a larger expression (or a quoted code sample) remains unchanged. */
    fun presentationTex(raw:String):String{
        val value=raw.trim()
        val prefix=if(value.startsWith("\\displaystyle")&&value.getOrNull(13)?.isLetter()!=true)"\\displaystyle" else ""
        val start=value.drop(prefix.length).indexOfFirst{!it.isWhitespace()}.let{if(it<0)return raw else it+prefix.length}
        if(!value.startsWith("\\boxed",start)||value.getOrNull(start+6)?.isLetter()==true)return raw
        val group=groupAt(value,start+6)?:return raw
        val rest=value.substring(group.end)
        if(rest.trim().any{it !in ".,;:"})return raw
        return (if(prefix.isEmpty())"" else "$prefix ")+group.body+rest
    }

    /** Split only at outer table row/column delimiters. Nested groups and environments
     * are atomic; unsupported alignment directives are kept with the original KaTeX path. */
    private fun grid(body:String,columns:Int):Grid?{
        val rows=ArrayList<RawRow>();val cells=ArrayList<String>();val cell=StringBuilder()
        val environments=ArrayDeque<String>();var braces=0;var i=0;var rule=false
        fun endCell(){cells.add(cell.toString().trim());cell.clear()}
        fun endRow():Boolean{
            endCell()
            if(cells.size>columns||rows.size>=40)return false
            while(cells.size<columns)cells.add("") // TeX's omitted trailing cells are empty.
            rows.add(RawRow(cells.toList(),rule));cells.clear();rule=false
            return true
        }
        while(i<body.length){
            val ch=body[i];val outer=braces==0&&environments.isEmpty()
            if(ch=='%')return null // TeX comments may consume row delimiters; do not reinterpret
            if(ch=='\\'){
                if(outer&&body.startsWith("\\\\",i)){
                    if(!endRow())return null
                    i+=2
                    // Keep the data and normalize explicit visual row spacing (including
                    // negative spacing) to the table's non-overlapping cell padding.
                    rowSpace.matchAt(body,i)?.let{i=it.range.last+1}
                    continue
                }
                if(outer&&body.startsWith("\\hline",i)&&body.getOrNull(i+6)?.isLetter()!=true){
                    if(cells.isNotEmpty()||cell.isNotBlank())return null
                    rule=true;i+=6;continue
                }
                if(outer && listOf("\\multicolumn","\\multirow","\\cline","\\cr","\\noalign","\\vline").any{body.startsWith(it,i)&&body.getOrNull(i+it.length)?.isLetter()!=true})return null
                val match=if(braces==0)env.matchAt(body,i) else null
                if(match!=null){
                    val name=match.groupValues[2]
                    if(match.groupValues[1]=="begin"){if(environments.size>=12)return null;environments.addLast(name)}
                    else if(environments.removeLastOrNull()!=name)return null
                    cell.append(match.value);i=match.range.last+1;continue
                }
                // A control sequence or escaped punctuation cannot be a delimiter.
                val start=i++;if(i<body.length){if(body[i].isLetter()){while(i<body.length&&body[i].isLetter())i++}else i++}
                cell.append(body.substring(start,i));continue
            }
            if(ch=='&'&&outer){endCell();if(cells.size>=columns)return null;i++;continue}
            if(ch=='{'){if(++braces>28)return null}
            if(ch=='}'&&--braces<0)return null
            cell.append(ch);i++
        }
        if(braces!=0||environments.isNotEmpty())return null
        if(cell.isNotBlank()||cells.isNotEmpty()){if(!endRow())return null}
        return Grid(rows)
    }

    private fun literal(value:String):String?=buildString{
        var i=0
        while(i<value.length){
            val c=value[i++]
            if(c in "{}$%_#&^~")return null
            if(c=='\\'){
                val next=value.getOrNull(i++)?:return null
                if(next !in "{}$%_#& ")return null
                append(next)
            }else append(c)
        }
    }

    private fun pieces(source:String):List<Piece>{
        // Keep scoped constructs in one KaTeX instance; splitting across a paired
        // delimiter or a macro/color scope could change the expression.
        if(scopedCommands.containsMatchIn(source))return listOf(Piece(source,false))
        val result=ArrayList<Piece>()
        var i=0;var start=0;var braces=0;var environmentDepth=0
        while(i<source.length){
            val c=source[i]
            if(c=='\\'){
                val match=if(braces==0)env.matchAt(source,i) else null
                if(match!=null){
                    environmentDepth+=if(match.groupValues[1]=="begin")1 else -1
                    i=match.range.last+1;continue
                }
                val command=if(braces==0&&environmentDepth==0)textCmds.firstOrNull{
                    source.startsWith(it,i)&&source.getOrNull(i+it.length)?.isLetter()!=true
                }else null
                if(command!=null){
                    val group=groupAt(source,i+command.length)
                    val value=group?.let{literal(it.body)}
                    if(group!=null&&value!=null){
                        if(i>start&&source.substring(start,i).isNotBlank())result.add(Piece(source.substring(start,i),false))
                        result.add(Piece(value,true));i=group.end;start=i;continue
                    }
                }
                i++
                if(i<source.length){if(source[i].isLetter()){while(i<source.length&&source[i].isLetter())i++}else i++}
                continue
            }
            if(c=='{')braces++
            if(c=='}')braces--
            i++
        }
        if(start<source.length&&source.substring(start).isNotBlank())result.add(Piece(source.substring(start),false))
        return result
    }

    private fun cell(raw:String):Cell{
        val value=raw.trim()
        val stack=when {
            value.startsWith("\\substack") -> groupAt(value,9)?.takeIf{it.end==value.length}?.body
            value.startsWith("\\begin{gathered}")&&value.endsWith("\\end{gathered}") ->
                value.removePrefix("\\begin{gathered}").removeSuffix("\\end{gathered}")
            value.startsWith("\\begin{array}")&&value.endsWith("\\end{array}") -> {
                val g=groupAt(value,13)
                g?.takeIf{it.body.trim() in listOf("c","l","r")}?.let{value.substring(it.end,value.length-11)}
            }
            else -> null
        }
        val nested=stack?.let{grid(it,1)}?.rows?.takeIf{it.isNotEmpty()&&it.size<=12&&it.none{r->r.ruleAbove}}
        return Cell(nested?.map{pieces(it.cells.single())}?:listOf(pieces(raw)))
    }

    fun parse(source:String):Table?{
        if(source.length>4096)return null
        val value=source.trim()
        if(!value.startsWith("\\begin{array}")||!value.endsWith("\\end{array}"))return null
        val specification=groupAt(value,13)?:return null
        if(specification.end>value.length-11)return null
        val format=specification.body.filterNot{it.isWhitespace()}
        if(format.isEmpty()||format.any{it !in "lcr|"})return null
        val align=format.filter{it in "lcr"}.toList()
        if(align.size !in 2..6)return null
        var position=0;val rules=mutableSetOf<Int>()
        for(c in format){if(c=='|')rules.add(position) else position++}
        val grid=grid(value.substring(specification.end,value.length-11),align.size)?:return null
        if(grid.rows.size<2||grid.rows.size*align.size>120)return null
        val rows=grid.rows.map{r->Row(r.cells.map(::cell),r.ruleAbove)}
        val languageHeaders=rows.first().cells.count{c->c.rows.flatten().any{it.text&&it.value.any(Char::isLetter)}}
        // A verbal header plus a visible divider (or multiple verbal headers) identifies
        // a data table. Ordinary matrices/augmented arrays/cases stay KaTeX.
        if(languageHeaders==0||languageHeaders<2&&!rows[1].ruleAbove)return null
        return Table(align,rules,rows)
    }
}

internal object MathMarkup {
    private val FONT_SOURCE = Regex("""url\(fonts/(KaTeX_[A-Za-z0-9-]+[.]woff2)\) format\("woff2"\),url\(fonts/KaTeX_[A-Za-z0-9-]+[.]woff\) format\("woff"\),url\(fonts/KaTeX_[A-Za-z0-9-]+[.]ttf\) format\("truetype"\)""")
    data class Bundle(val css: String, val js: String, val sha: String, val serif: String, val sans: String)
    /** Only packaged, pinned assets are used; answers never enter script or stylesheet bytes. */
    fun bundle(read: (String) -> ByteArray): Bundle {
        fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
        fun text(path: String): String = read(path).toString(Charsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n')
        val regex = FONT_SOURCE
        val css = regex.replace(text("katex.min.css")) { hit ->
            "url(data:font/woff2;base64," + encode(read("fonts/" + hit.groupValues[1])) + ") format(\"woff2\")"
        }
        check(!css.contains("url(fonts/") && !css.contains("</style", ignoreCase = true))
        val js = text("katex.min.js") + "\n;\n" + text("render.js")
        check(!js.contains("</script", ignoreCase = true))
        val sha = encode(MessageDigest.getInstance("SHA-256").digest(js.toByteArray(Charsets.UTF_8)))
        return Bundle(css, js, sha, encode(read("serif.woff")), encode(read("sans.woff")))
    }

    private const val LIMIT = 80_000
    private const val FORMULA_LIMIT = 4_096
    // Formula matching is restricted to prose outside exact Markdown code spans.
    private val tokens = Regex("""(?s)(?<!\\)\\\[(.{1,4096}?)(?<!\\)\\\]|(?<!\\)\\\((.{1,4096}?)(?<!\\)\\\)|(?<![\\\x24])\x24\x24(.{1,4096}?)(?<!\\)\x24\x24|(?<![\\\x24])\x24(?![\s\x24])([^\x24\r\n]{1,4096}?)(?<![\\\s])\x24(?![\d\x24])""")
    private val fence=Regex("^[ ]{0,3}(`{3,}|~{3,})(.*)$")
    private data class CodeRegion(val start:Int,val end:Int,val bodyStart:Int,val bodyEnd:Int,val block:Boolean)
    private fun fenceAt(line:String):MatchResult?=fence.matchEntire(line.trimEnd('\r'))?.takeIf{
        it.groupValues[1][0]!='`'||'`' !in it.groupValues[2]
    }
    private fun codeRegions(text:String):List<CodeRegion>{
        val result=ArrayList<CodeRegion>()
        var start=0
        while(start<text.length){
            val end=text.indexOf('\n',start).let{if(it<0)text.length else it}
            val line=text.substring(start,end)
            val opening=fenceAt(line)
            if(opening!=null){
                val marker=opening.groupValues[1]
                val bodyStart=if(end<text.length)end+1 else end
                var at=bodyStart;var bodyEnd=text.length;var regionEnd=text.length
                while(at<text.length){
                    val nextEnd=text.indexOf('\n',at).let{if(it<0)text.length else it}
                    val close=fenceAt(text.substring(at,nextEnd))
                    if(close!=null&&close.groupValues[1][0]==marker[0]&&close.groupValues[1].length>=marker.length&&close.groupValues[2].isBlank()){
                        bodyEnd=at;regionEnd=nextEnd;break
                    }
                    at=if(nextEnd<text.length)nextEnd+1 else nextEnd
                }
                result.add(CodeRegion(start,regionEnd,bodyStart,bodyEnd,true))
                start=if(regionEnd<text.length)regionEnd+1 else regionEnd
                continue
            }
            if('`' in line){
                val runs=ArrayList<Pair<Int,Int>>();var i=0
                while(i<line.length){
                    if(line[i]!='`'){i++;continue}
                    val from=i;while(i<line.length&&line[i]=='`')i++
                    runs.add(from to i-from)
                }
                val next=HashMap<Int,Int>();val closes=HashMap<Int,Int>()
                for((from,n) in runs.asReversed()){next[n]?.let{closes[from]=it};next[n]=from}
                var consumed=-1
                for((from,n) in runs){
                    if(from<consumed)continue
                    var prev=from-1;while(prev>=0&&line[prev]=='\\')prev--
                    if((from-1-prev)%2!=0)continue
                    val close=closes[from]?:continue
                    consumed=close+n
                    result.add(CodeRegion(start+from,start+consumed,start+from+n,start+close,false))
                }
            }
            start=if(end<text.length)end+1 else end
        }
        return result
    }
    // A standalone Markdown horizontal rule, not minus signs inside ordinary prose/math/code.
    private const val DIVIDER="[ \\t]{0,3}(?:-{3,}|_{3,}|[*]{3,})[ \\t]*\\r?"
    private val dividerLine=Regex("^$DIVIDER$")
    fun isDivider(line:String):Boolean=dividerLine.matches(line)
    private val formatting = Regex("""(?m)(^$DIVIDER$)|(^ {0,3}#{1,6}[ \t]+[^\r\n]+)|(^[-*] )|(\*\*[^*\r\n]+\*\*)|(\*[^*\r\n]+\*)""")

    /** Keep prose paragraph spacing but remove redundant blank lines adjacent to display math. */
    fun tightenProse(raw:String,previousDisplay:Boolean,nextDisplay:Boolean):String {
        var clean=raw.replace(Regex("\\r\\n"),"\n").replace(Regex("\\n(?:[ \\t]*\\n){2,}"),"\n\n")
        if(previousDisplay)clean=clean.replaceFirst(Regex("^(?:[ \\t]*\\n)+"),"")
        if(nextDisplay)clean=clean.replaceFirst(Regex("(?:\\n[ \\t]*)+$"),"")
        return clean
    }

    fun hasMath(text: String): Boolean =
        text.length <= LIMIT && ('$' in text||'\\' in text) && parts(text).any { it.tex?.length in 1..FORMULA_LIMIT }

    private fun formula(m: MatchResult): Pair<String, Boolean>? =
        m.groups[1]?.let { it.value to true }
            ?: m.groups[2]?.let { it.value to false }
            ?: m.groups[3]?.let { it.value to true }
            ?: m.groups[4]?.let { it.value to false }

    data class Part(val raw:String,val tex:String?=null,val display:Boolean=false,val code:Boolean=false,
                    val codeText:String?=null,val codeBlock:Boolean=false)
    fun parts(text:String):List<Part> {
        val result=ArrayList<Part>()
        fun prose(from:Int,to:Int){
            if(to<=from)return
            val source=text.substring(from,to);var cursor=0
            for(m in tokens.findAll(source)){
                if(m.range.first>cursor)result.add(Part(source.substring(cursor,m.range.first)))
                val f=checkNotNull(formula(m))
                result.add(Part(m.value,f.first,f.second))
                cursor=m.range.last+1
            }
            if(cursor<source.length)result.add(Part(source.substring(cursor)))
        }
        var cursor=0
        for(region in if('`' in text||'~' in text)codeRegions(text) else emptyList()){
            prose(cursor,region.start)
            result.add(Part(text.substring(region.start,region.end),code=true,
                codeText=text.substring(region.bodyStart,region.bodyEnd),codeBlock=region.block))
            cursor=region.end
        }
        prose(cursor,text.length)
        return result
    }

    private fun escape(s: String): String = buildString(s.length) {
        s.forEach { append(when (it) {
            '&' -> "&amp;"
            '<' -> "&lt;"
            '>' -> "&gt;"
            '"' -> "&quot;"
            '\'' -> "&#39;"
            else -> it
        }) }
    }

    private fun plain(text: String): String = buildString {
        var offset = 0
        var afterRule=false
        fun chunk(value:String,beforeRule:Boolean=false) {
            var clean=value
            if(afterRule)clean=clean.trimStart(' ', '\t','\r','\n')
            if(beforeRule)clean=clean.trimEnd(' ','\t','\r','\n')
            append(escape(clean))
            afterRule=false
        }
        for (m in formatting.findAll(text)) {
            val rule=m.groups[1]!=null
            chunk(text.substring(offset, m.range.first),rule)
            val value = m.value
            when {
                rule -> { append("<hr class=\"reply-divider\" aria-hidden=\"true\">");afterRule=true }
                m.groups[2] != null -> append("<strong class=\"heading\">").append(escape(value.trimStart().trimStart('#').trimStart())).append("</strong>")
                m.groups[3] != null -> append("• ")
                m.groups[4] != null -> append("<strong>").append(escape(value.drop(2).dropLast(2))).append("</strong>")
                m.groups[5] != null -> append("<em>").append(escape(value.drop(1).dropLast(1))).append("</em>")
                else -> append(escape(value))
            }
            offset = m.range.last + 1
        }
        chunk(text.substring(offset))
    }

    fun page(text: String, dark: Boolean, cssSize: Float, book: Boolean, css: String, js: String, sha: String, font: String): String {
        val fg = if (dark) "#F1F1EF" else "#181818"
        val soft = if (dark) "#252525" else "#F0F0EE"
        val family = if (book) "Georgia,serif" else "system-ui,sans-serif"
        val body = buildString {
            val segments=parts(text)
            var count=0
            fun appendFormula(value:String,raw:String,display:Boolean){
                count++
                append("<span class=\"tex")
                if(display)append(" math-block")
                append("\" data-display=\"").append(if(display)"1" else "0")
                append("\" data-raw=\"").append(escape(raw)).append("\">")
                append(escape(value)).append("</span>")
            }
            fun appendTable(table:MathTable.Table){
                append("<div class=\"math-table-wrap\"><table class=\"math-table\" role=\"table\"><thead role=\"rowgroup\">")
                table.rows.forEachIndexed{rowIndex,row->
                    if(rowIndex==1)append("</thead><tbody role=\"rowgroup\">")
                    append("<tr role=\"row\"")
                    if(row.ruleAbove)append(" class=\"math-table-rule\"")
                    append(">")
                    row.cells.forEachIndexed{column,cell->
                        val tag=if(rowIndex==0)"th" else "td"
                        append('<').append(tag)
                        if(rowIndex==0)append(" scope=\"col\" role=\"columnheader\"")
                        else append(" role=\"cell\"")
                        append(" class=\"math-table-cell align-").append(table.align[column])
                        if(column in table.rules)append(" math-table-border-left")
                        if(column==table.align.lastIndex&&column+1 in table.rules)append(" math-table-border-right")
                        append("\">")
                        cell.rows.forEach{line->
                            append("<div class=\"math-cell-line\">")
                            line.forEach{piece->
                                if(piece.text)append("<span class=\"math-cell-text\">").append(escape(piece.value)).append("</span>")
                                else appendFormula(MathTable.presentationTex(piece.value),piece.value,false)
                            }
                            append("</div>")
                        }
                        append("</").append(tag).append('>')
                    }
                    append("</tr>")
                }
                append("</tbody></table></div>")
            }
            segments.forEachIndexed { index,part ->
                val tex=part.tex
                if(tex!=null && tex.length in 1..FORMULA_LIMIT && count<128){
                    val table=if(part.display)MathTable.parse(tex) else null
                    val tableFormulas=table?.rows?.sumOf{r->r.cells.sumOf{c->c.rows.sumOf{line->line.count{!it.text}}}}?:0
                    if(table!=null&&count+tableFormulas.coerceAtLeast(1)<=128){
                        appendTable(table)
                        if(tableFormulas==0)count++
                    }else appendFormula(MathTable.presentationTex(tex),part.raw,part.display)
                }else if(part.code && part.codeBlock){
                    append("<pre><code>").append(escape(part.codeText ?: part.raw)).append("</code></pre>")
                }else if(part.code){
                    append("<code>").append(escape(part.codeText ?: part.raw)).append("</code>")
                }else if(tex==null){
                    append(plain(tightenProse(part.raw,segments.getOrNull(index-1)?.display==true,segments.getOrNull(index+1)?.display==true)))
                }else append(escape(part.raw))
            }
        }
        return """<!doctype html>
<html lang="ru"><head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'sha256-$sha'; style-src 'unsafe-inline'; font-src data:; connect-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'; frame-src 'none'; media-src 'none'; worker-src 'none'">
<style>
$css
@font-face{font-family:LumenReply;src:url(data:font/woff;base64,$font) format('woff');font-display:swap}
html,body{margin:0;padding:0;background:transparent;color:$fg;}
#answer{display:flow-root;white-space:pre-wrap;overflow-wrap:anywhere;line-height:1.48;font-weight:400;font-family:LumenReply,$family;font-size:${cssSize}px;padding:0 1px 3px;}
.tex{white-space:normal;}
.math-block{display:block;max-width:100%;margin:.32em 0;}
.math-block .katex-display{margin:0;padding:0;}
.math-wide-inline{display:block;max-width:100%;margin:.24em 0;}
.math-fit-viewport{display:block;position:relative;width:100%;max-width:100%;overflow:hidden;}
.math-fit-content{display:inline-block;position:absolute;top:2px;left:2px;width:max-content;max-width:none;transform-origin:top left;white-space:nowrap;line-height:1.55;text-align:center;}
.math-fit-content .katex-display{margin:0;padding:0;}
.math-fit-content .katex-display>.katex>.katex-html>.katex-tag{position:static;margin-left:.5em;}
.math-fit-wrap,.math-fit-wrap .katex,.math-fit-wrap .katex-html{white-space:normal!important;}
.math-fit-wrap .katex-html>.katex-base,.math-fit-wrap .katex-html>.base{display:inline-block;white-space:nowrap;}
.math-probe-inline{display:inline-block;width:max-content;max-width:none;white-space:nowrap;}
.math-source-fallback{white-space:pre-wrap;overflow-wrap:anywhere;}
/* Verbal LaTeX data tables use independent, naturally expanding cells instead of
   scaling an entire KaTeX vlist. Mathematical matrices still use KaTeX as before. */
.math-table-wrap{display:block;max-width:100%;margin:.55em 0;white-space:normal;font-variant-numeric:tabular-nums;}
.math-table{width:100%;max-width:100%;table-layout:fixed;border-collapse:collapse;font-size:1em;line-height:1.4;}
.math-table-cell{box-sizing:border-box;vertical-align:middle;padding:.32em .28em;min-width:0;white-space:normal;overflow-wrap:break-word;overflow-wrap:anywhere;border-bottom:1px solid ${if(dark) "#303236" else "#DFE1E4"};}
.math-table thead th{font-weight:600;vertical-align:bottom;background:$soft;border-bottom:1px solid ${if(dark) "#53575C" else "#B3B7BD"};}
.math-table tbody tr:last-child td{border-bottom:0;}
.math-table-rule .math-table-cell{border-top:1px solid ${if(dark) "#53575C" else "#B3B7BD"};}
.math-table-border-left{border-left:1px solid ${if(dark) "#303236" else "#DFE1E4"};}
.math-table-border-right{border-right:1px solid ${if(dark) "#303236" else "#DFE1E4"};}
.math-table-cell.align-l{text-align:left;}.math-table-cell.align-c{text-align:center;}.math-table-cell.align-r{text-align:right;}
.math-cell-line{display:block;max-width:100%;min-width:0;line-height:1.45;overflow-wrap:break-word;overflow-wrap:anywhere;}
.math-cell-line+.math-cell-line{margin-top:.25em;}
.math-cell-text{white-space:pre-wrap;overflow-wrap:break-word;overflow-wrap:anywhere;}
.math-table .math-fit-viewport{width:100%;max-width:100%;}
.math-cell-label{display:none;}
.math-table-compact{display:block;position:relative;}
.math-table-compact thead{position:absolute;width:1px;height:1px;overflow:hidden;clip:rect(0,0,0,0);}
.math-table-compact tbody,.math-table-compact tbody tr,.math-table-compact tbody td{display:block;width:100%;}
.math-table-compact tbody tr{box-sizing:border-box;border:1px solid ${if(dark) "#303236" else "#DFE1E4"};border-radius:.5em;margin:.28em 0;padding:.1em 0;}
.math-table-compact tbody td.math-table-cell{box-sizing:border-box;text-align:left;border:0;padding:.22em .5em;}
.math-table-compact .math-cell-label{display:block;font-weight:600;margin-bottom:.1em;opacity:.85;}
.math-table-compact .math-cell-label .math-cell-line{line-height:1.28;}

.reply-divider{border:0;border-top:1px solid ${if(dark) "#343434" else "#DFDFDC"};margin:.65em 0;}
.heading{font-size:1.18em;}
code{font:0.88em ui-monospace,monospace;background:$soft;border-radius:4px;padding:.04em .25em;}
pre{white-space:pre-wrap;padding:.6em;border-radius:10px;background:$soft;}
</style>
</head><body><main id="answer">$body</main><script>$js</script></body></html>"""
    }
}
