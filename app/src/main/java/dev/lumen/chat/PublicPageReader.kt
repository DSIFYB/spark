package dev.lumen.chat

import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.URLDecoder
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

/** Read-only public HTTPS. The model picks an app-issued source ID; no model-
 * authored destination, headers, request body, credentials, proxy or cookies. */
internal object PublicPageReader {
    const val MAX_BYTES = 786_432
    const val MAX_TEXT = 5_800
    private const val MAX_LINKS = 5
    private const val MAX_REDIRECTS = 3
    private const val TOTAL_MS = 12_000L
    private val pool = ThreadPoolExecutor(0,4,30,TimeUnit.SECONDS,SynchronousQueue<Runnable>()) { r ->
        Thread(r,"spark-public-page").apply{isDaemon=true}
    }
    private val sensitivePath=Regex("(?iu)(?:^|[/._-])(?:token|access[_-]?key|api[_-]?key|password|passwd|secret|oauth|invite|reset[_-]?password|activation|magic[_-]?link|credentials|sessions?)(?:[/._=-]|$)|(?:sk|tvly|gsk|ghp|hf|rk|github_pat)[-_][A-Za-z0-9_-]{8,}|[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}")
    private val hostname=Regex("(?i)[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+")
    private val openVerb=Regex("""(?iu)^\s*(?:(?:пожалуйста|please)\s*[,]?\s*)?(?:(?:можешь|можете|can\s+you|could\s+you)\s+)?(?:откро(?:й(?:те)?|ть)|прочита(?:й(?:те)?|ть)|почитай(?:те)?|посмотри(?:те)?|проверь(?:те)?|разбери(?:те)?|изучи(?:те)?|перескажи(?:те)?|open|read|summari[sz]e|check|inspect|visit)(?![\p{L}\p{M}\p{N}_])""")
    private val noOpen=Regex("""(?iu)(?<![\p{L}\p{M}\p{N}_])(?:не\s+(?:открыва(?:й|ть|йте)|чита(?:й|ть|йте)|посеща(?:й|ть|йте))\s+(?:(?:эту|ту|данную|никакую)\s+)?(?:ссылк\p{L}*|страниц\p{L}*|сайт\p{L}*|https?://)|(?:don't|don’t|do\s+not|never)\s+(?:open|read|visit)\s+(?:(?:this|the|that|any)\s+)?(?:link|page|site|https?://))""")
    fun prohibited(raw:String):Boolean=CalculatorIntent.toolsForbidden(raw)||noOpen.containsMatchIn(raw)
    private val address=Regex("""(?iu)https?://[^\s<>"\x60«»“”]+""")
    private val contentBreak=setOf("p","br","div","section","article","li","tr","blockquote","pre","h1","h2","h3","h4","h5","h6","dt","dd","figcaption")
    private val hidden=Regex("""(?i)(?:^|;)\s*(?:display\s*:\s*none|visibility\s*:\s*hidden)\b""")
    private val whitespace=Regex("[\\t\\p{Zs}]+")
    private val wordsWhitespace=Regex("\\s+")
    private val redirects=setOf(301,302,303,307,308)

    data class Link(val url:String,val label:String)
    data class Page(val url:String,val title:String,val text:String,val links:List<Link>,val limited:Boolean) {
        fun source():WebSource=WebSource(title,url,text)
        fun json(sourceId:String,citation:String?=null):JSONObject =
            JSONObject().put("source_id",sourceId).put("url",url).put("title",title)
                .put("text",text).put("text_limited",limited)
                .put("links_for_display_only",JSONArray(links.map{JSONObject().put("url",it.url).put("label",it.label)}))
                .apply{if(citation!=null)put("citation",citation)}
    }
    class Failure(val code:String,message:String):IOException(message),DiagnosticToolFailure { override val diagnosticCode:String get()=code }
    data class Intent(val url:String?,val failure:String?=null)
    internal data class Response(val status:Int,val location:String?=null,val contentType:String?=null,val bytes:ByteArray=ByteArray(0))
    private fun fail(code:String,message:String):Nothing=throw Failure(code,message)

    fun validId(id:String):Boolean=id=="user"||id.length==16&&id.all{it in "0123456789abcdef"}

    /** Only explicit latest-user link instructions, never an attachment or
     * quotation. URL from a search is handled separately by app-owned IDs. */
    fun intent(raw:String,key:String=""):Intent? {
        if(raw.length !in 4..2800||raw.any{it.isISOControl()||Character.getType(it)==Character.FORMAT.toInt()})return null
        if(!openVerb.containsMatchIn(raw))return null
        if(raw.contains("```"))return null
        val urls=address.findAll(raw).filter{match->
            raw.getOrNull(match.range.first-1) !in listOf('`','"','\'','«','“')
        }.map{it.value.trimEnd('.',',',')',';',']','!')}.take(2).toList()
        if(urls.isEmpty())return null
        if(prohibited(raw))return Intent(null,"Вопрос запрещает использование интернета. Страница не открыта.")
        if(urls.size!=1)return Intent(null,"Укажи одну публичную HTTPS-страницу для чтения.")
        val url=canonical(urls[0],key) ?: return Intent(null,"Нужна публичная HTTPS-ссылка без параметров, приватных адресов и токенов.")
        return Intent(url)
    }

    /** Normalize only the URI authority and strip fragment; never turn query
     * strings into requests. Block credential-shaped paths and encoded controls. */
    fun canonical(raw:String,key:String=""):String? {
        if(raw.length !in 9..600||raw.any{it.isWhitespace()||it.isISOControl()||it=='\\'||Character.getType(it)==Character.FORMAT.toInt()})return null
        if(key.isNotBlank()&&raw.contains(key))return null
        return try{
            val uri=URI(raw)
            if(!uri.scheme.equals("https",true)||uri.rawUserInfo!=null||uri.rawQuery!=null||uri.port !in setOf(-1,443))return null
            val host=uri.host?.lowercase(Locale.ROOT)?:return null
            if(host.length>253||!hostname.matches(host)||host.last().isDigit()||
                host.substringAfterLast('.') in setOf("local","localhost","internal","test","example","invalid","onion","lan","home","arpa"))return null
            val fragment=uri.rawFragment
            if(fragment!=null&&(fragment.length>120||fragment.any{it in "=&;"}||sensitivePath.containsMatchIn(fragment)))return null
            val path=uri.rawPath.orEmpty().ifEmpty{"/"}
            var decoded=path
            repeat(3){
                decoded=URLDecoder.decode(decoded.replace("+","%2b"),"UTF-8")
                if(decoded.any{it.isISOControl()||it=='\\'||Character.getType(it)==Character.FORMAT.toInt()}||
                    key.isNotBlank()&&decoded.contains(key)||sensitivePath.containsMatchIn(decoded))return null
            }
            if(decoded.split('/').any{it=="."||it==".."})return null
            URI("https://"+host+path).toASCIIString()
        }catch(_:Exception){null}
    }

    internal fun publicAddress(address:InetAddress):Boolean {
        if(address.isAnyLocalAddress||address.isLoopbackAddress||address.isLinkLocalAddress||
            address.isSiteLocalAddress||address.isMulticastAddress)return false
        val b=address.address.map{it.toInt() and 255}
        if(b.size==4){
            val (a,c,d)=b
            return !(a in setOf(0,10,127)||a>=224||a==100&&c in 64..127||a==169&&c==254||
                a==172&&c in 16..31||a==192&&(c==168||c==0&&d in setOf(0,2)||c==88&&d==99)||
                a==198&&(c in 18..19||c==51&&d==100)||a==203&&c==0&&d==113)
        }
        // Public global-unicast only; no v4-mapped/NAT64/ULA and no transition,
        // protocol-use and documentation blocks.
        return b.size==16&&b[0] in 0x20..0x3f&&!(b[0]==0x20&&(b[1]==2||
            b[1]==1&&(b[2]<=1||b[2]==0x0d&&b[3]==0xb8)))&&!(b[0]==0x3f&&b[1]==0xff&&b[2]<16)
    }

    fun read(url:String,key:String,job:ApiCall):Page {
        val deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(TOTAL_MS)
        val active=AtomicReference<Call?>()
        fun remaining():Long {
            job.check()
            val ms=TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime())
            if(ms<=0)fail("timeout","Страница не ответила вовремя.")
            return ms
        }
        val worker=FutureTask<Page>{
            val client=OkHttpClient.Builder().proxy(Proxy.NO_PROXY).cookieJar(CookieJar.NO_COOKIES)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .dns(object:Dns {
                    override fun lookup(hostname:String):List<InetAddress>{
                        remaining()
                        val addresses=InetAddress.getAllByName(hostname).toList()
                        remaining()
                        if(addresses.isEmpty()||addresses.any{!publicAddress(it)})throw UnknownHostException("Not a public endpoint")
                        // These exact resolved InetAddress objects are passed to
                        // the socket factory; no second DNS lookup follows.
                        return addresses
                    }
                }).connectTimeout(4,TimeUnit.SECONDS).readTimeout(5,TimeUnit.SECONDS)
                .connectionPool(okhttp3.ConnectionPool(0,1,TimeUnit.SECONDS)).build()
            visit(url,key,{hop->
                val request=Request.Builder().url(hop).get()
                    .header("Accept","text/html, application/xhtml+xml, text/plain;q=0.9")
                    .header("User-Agent","SparkPageReader/1").build()
                val call=client.newBuilder().callTimeout(remaining(),TimeUnit.MILLISECONDS).build().newCall(request)
                active.set(call)
                try{
                    remaining()
                    call.execute().use { r ->
                        remaining()
                        if(r.code in redirects)Response(r.code,r.header("Location"))
                        else if(r.code!=200)Response(r.code)
                        else {
                            if(r.header("Content-Disposition")?.trimStart()?.startsWith("attachment",true)==true)
                                fail("download","Читалка открывает страницы, а не скачивает файлы.")
                            val type=r.header("Content-Type")
                            requireText(type)
                            val body=r.body?:fail("no_text","На странице нет доступного текста.")
                            if(body.contentLength()>MAX_BYTES)fail("too_large","Страница слишком большая для лёгкой читалки.")
                            val result=ByteArrayOutputStream()
                            val buf=ByteArray(8192)
                            body.byteStream().use{stream->
                                while(true){
                                    remaining()
                                    val n=stream.read(buf)
                                    if(n<0)break
                                    if(result.size()+n>MAX_BYTES)fail("too_large","Страница слишком большая для лёгкой читалки.")
                                    result.write(buf,0,n)
                                }
                            }
                            Response(200,contentType=type,bytes=result.toByteArray())
                        }
                    }
                }finally{active.compareAndSet(call,null)}
            }){remaining();Unit}
        }
        try{
            job.check()
            pool.execute(worker)
            while(true){
                val wait=minOf(remaining(),80L)
                try{return worker.get(wait,TimeUnit.MILLISECONDS).also{job.check()}}catch(_:TimeoutException){Unit}
            }
        }catch(_:RejectedExecutionException){
            fail("busy","Читалка занята. Повтори запрос позже.")
        }catch(_:InterruptedException){
            Thread.currentThread().interrupt()
            throw CancellationException("Чтение остановлено.")
        }catch(e:ExecutionException){
            job.check()
            when(val cause=e.cause){
                is Failure->throw cause
                is CancellationException->throw cause
                is java.net.SocketTimeoutException,is java.io.InterruptedIOException->fail("timeout","Страница не ответила вовремя.")
                else->fail("unavailable","Не удалось подключиться к публичной странице.")
            }
        }finally{
            if(!worker.isDone)worker.cancel(true)
            active.getAndSet(null)?.cancel()
        }
    }

    /** Same exact bounded path used by production and deterministic fixtures. */
    internal fun visit(url:String,key:String,fetch:(String)->Response,check:()->Unit={}):Page {
        var current=canonical(url,key)?:fail("blocked_url","Страница не открыта: адрес не разрешён.")
        val initialHost=URI(current).host.removePrefix("www.")
        val used=HashSet<String>()
        repeat(MAX_REDIRECTS+1){depth->
            check()
            if(!used.add(current))fail("redirect_loop","На странице обнаружен цикл перенаправлений.")
            val response=fetch(current)
            check()
            if(response.status in redirects){
                if(depth==MAX_REDIRECTS)fail("redirect_limit","Сайт слишком много раз перенаправил запрос.")
                val redirected=runCatching{URI(current).resolve(response.location?:error("Missing redirect")).toString()}.getOrNull()
                val next=redirected?.let{canonical(it,key)}
                    ?:fail("redirect_blocked","Сайт перенаправил на адрес, который читалка не открывает.")
                if(URI(next).host.removePrefix("www.")!=initialHost)
                    fail("cross_site_redirect","Сайт перенаправил на другой домен. Открой его публичную ссылку отдельно.")
                current=next
            }else{
                if(response.status!=200)fail("http_status","Страница недоступна (HTTP ${response.status}).")
                val page=parse(current,response.contentType,response.bytes,key,check)
                check()
                return page
            }
        }
        fail("redirect_limit","Сайт слишком много раз перенаправил запрос.")
    }

    private fun requireText(type:String?):String {
        val mime=type.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
        if(mime !in setOf("text/html","application/xhtml+xml","text/plain"))
            fail("content_type","Читалка поддерживает HTML и обычный текст.")
        return mime
    }
    private val charSetPattern=Regex("""(?i)(?:^|;)\s*charset\s*=\s*["']?([\w.-]{1,42})""")
    private fun clean(raw:String,lines:Boolean=false):String {
        val safe=raw.filter { (lines&&it in "\n\r\t")||
            !it.isISOControl()&&Character.getType(it)!=Character.FORMAT.toInt() }
        return if(lines)safe.lineSequence().map{it.trim().replace(whitespace," ")}
            .filter{it.isNotBlank()}.joinToString("\n").trim()
        else safe.replace(wordsWhitespace," ").trim()
    }
    private fun bounded(raw:String,limit:Int):String {
        var end=minOf(raw.length,limit)
        if(end>0&&raw[end-1].isHighSurrogate())end--
        return raw.substring(0,end).trim()
    }
    private data class ContentShape(val prose:Int,val linkText:Int)
    private data class ReadingFocus(val element:Element,val narrowed:Boolean=false)

    private fun contentShape(element:Element,check:()->Unit):ContentShape {
        var linkDepth=0
        var prose=0
        var linkText=0
        var visited=0
        NodeTraversor.traverse(object:NodeVisitor{
            override fun head(node:Node,depth:Int){
                if((++visited and 127)==0)check()
                if(node.normalName()=="a")linkDepth++
                if(node is TextNode){
                    val visible=node.wholeText.count{!it.isWhitespace()&&!it.isISOControl()&&Character.getType(it)!=Character.FORMAT.toInt()}
                    if(linkDepth==0)prose+=visible else linkText+=visible
                }
            }
            override fun tail(node:Node,depth:Int){
                if(node.normalName()=="a")linkDepth--
            }
        },element)
        check()
        return ContentShape(prose,linkText)
    }

    /** Prefer a single main region; a feed of articles is still a page, not
     * only its first card. Narrow only an oversized link-heavy wrapper whose
     * single substantial article contains nearly all its non-link text.
     * Always disclose narrowing, independently of the final character cap. */
    private fun readingFocus(body:Element,check:()->Unit):ReadingFocus {
        val mains=body.select("main,[role=main]").asSequence()
            .filter{element->element.parents().none{it.normalName()=="main"||it.attr("role")=="main"}}
            .take(2).toList()
        val primary=mains.singleOrNull()?.let{it to contentShape(it,check)}?.takeIf{(_,s)->s.prose>=48}
        val base=primary?.first?:body
        val baseShape=primary?.second?:contentShape(body,check)
        if(baseShape.linkText+baseShape.prose<MAX_TEXT||baseShape.linkText<MAX_TEXT/2)return ReadingFocus(base)
        val candidates=base.select("article").asSequence().filter{it!==base}.take(9).toList()
        if(candidates.size>8)return ReadingFocus(base)
        val articles=candidates.map{it to contentShape(it,check)}.filter{(_,s)->s.prose>=120}
        val (article,shape)=articles.singleOrNull()?:return ReadingFocus(base)
        if(baseShape.prose-shape.prose>maxOf(160,shape.prose/3)||
            baseShape.linkText-shape.linkText<MAX_TEXT/2)return ReadingFocus(base)
        return ReadingFocus(article,true)
    }

    internal fun parse(url:String,type:String?,bytes:ByteArray,key:String="",check:()->Unit={}):Page {
        if(bytes.size>MAX_BYTES)fail("too_large","Страница слишком большая для лёгкой читалки.")
        check()
        val mime=requireText(type)
        val declared=charSetPattern.find(type.orEmpty())?.groupValues?.get(1)
            ?.takeIf{runCatching{java.nio.charset.Charset.isSupported(it)}.getOrDefault(false)}
        val fallbackTitle=URI(url).host
        if(mime=="text/plain"){
            val decoded=String(bytes,declared?.let(java.nio.charset.Charset::forName)?:Charsets.UTF_8)
            val text=clean(decoded,true)
            if(text.isBlank())fail("no_text","На странице нет доступного текста.")
            return Page(url,fallbackTitle,bounded(text,MAX_TEXT),emptyList(),text.length>MAX_TEXT)
        }
        // Jsoup parses only these bytes. No HTTP, scripts or subresources.
        val doc=ByteArrayInputStream(bytes).use{Jsoup.parse(it,declared,url)}
        check()
        val title=bounded(clean(doc.title()),200).ifBlank{fallbackTitle}
        doc.select("script,style,noscript,svg,iframe,canvas,head,template,nav,footer,aside,form,object,embed,[hidden],[aria-hidden=true],[role=navigation],[role=complementary],[role=contentinfo]").remove()
        doc.select("[style]").asSequence().filter{hidden.containsMatchIn(it.attr("style"))}.toList().forEach(Element::remove)
        val selection=readingFocus(doc.body(),check)
        val focus=selection.element
        val text=StringBuilder()
        var visited=0
        NodeTraversor.traverse(object:NodeVisitor{
            override fun head(node:Node,depth:Int){
                if((++visited and 127)==0)check()
                if(text.length>MAX_TEXT+200)return
                if(node is TextNode)text.append(node.text())
                else if(node.normalName() in contentBreak)text.append('\n')
                else if(node.normalName() in setOf("td","th")&&text.lastOrNull()!='\n')text.append(" | ")
            }
            override fun tail(node:Node,depth:Int){
                if(text.length<=MAX_TEXT+200&&node.normalName() in contentBreak)text.append('\n')
            }
        },focus)
        val body=clean(text.toString(),true)
        if(body.isBlank())fail("no_text","Страница не дала читаемого текста. Возможно, ей нужен JavaScript.")
        val links=LinkedHashMap<String,Link>()
        for(link in focus.select("a[href]")){
            if(links.size>=MAX_LINKS)break
            check()
            val href=link.attr("href").trim()
            if(href.startsWith("#")||href.isBlank())continue
            val candidate=runCatching{URI(url).resolve(href).toString()}.getOrNull()
                ?.let{canonical(it,key)}?:continue
            val label=bounded(clean(link.text()),110)
            if(candidate!=url&&label.isNotBlank())links.putIfAbsent(candidate,Link(candidate,label))
        }
        return Page(url,title,bounded(body,MAX_TEXT),links.values.toList(),selection.narrowed||body.length>MAX_TEXT||text.length>MAX_TEXT+200)
    }
}
