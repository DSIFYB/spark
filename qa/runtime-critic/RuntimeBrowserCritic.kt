package dev.lumen.chat

import java.io.File
import java.net.InetAddress
import java.util.concurrent.CancellationException
import kotlin.system.measureNanoTime

/** Independent deterministic checks using the exact production redirect and parse state machine. */
fun main(args:Array<String>) {
    val pages=args.getOrNull(0)?.takeIf{it!="-"}?.let(::File); val browser=PublicPageReader
    check(browser.intent("Прочитай https://EXAMPLE.com/docs#intro")?.url=="https://example.com/docs")
    check(browser.intent("В тексте ссылка https://example.com/docs") == null)
    check(browser.intent("Открой http://example.com/docs")?.failure != null)
    check(browser.intent("Открой https://example.com/docs и https://www.nasa.gov/")?.failure != null)
    check(browser.intent("Открой https://example.com/docs без интернета")?.failure != null)
    listOf("Открой","прочитай","Посмотри","Разбери","Проверь","Open","Read").forEach{ verb ->
        check(browser.intent("$verb https://example.com/docs")?.url=="https://example.com/docs"){verb}
    }
    check(browser.prohibited("Не открывай эту ссылку"))
    check(browser.prohibited("Don’t visit this page"))
    check(browser.intent("Открой https://example.com/docs, но не открывай эту ссылку")?.failure != null)
    listOf("https://localhost/","https://127.0.0.1/","https://[::1]/","https://private.internal/","https://example.com:8443/","https://user@example.com/","https://example.com/?personal=fixture","https://example.com/invite/fixture").forEach{check(browser.canonical(it)==null)}
    listOf("127.0.0.1","10.11.12.13","192.168.10.2","172.16.0.1","100.64.0.1","169.254.0.1","::1","fc00::42","fe80::42","2001:db8::1").forEach{check(!browser.publicAddress(InetAddress.getByName(it)))}
    listOf("8.8.8.8","2001:4860:4860::8888").forEach{check(browser.publicAddress(InetAddress.getByName(it)))}
    println("PASS W1 explicit instruction interpretation, public-only address policy, credential/query restrictions and offline override")

    var calls=mutableListOf<String>()
    fun checkFailure(code:String, test:()->Unit) {
        val err=runCatching(test).exceptionOrNull() as? PublicPageReader.Failure
        check(err?.code==code){"want=$code got=${err?.code}"}
    }
    val sample="""<!doctype html><title>Страница проверки</title><nav>Navigation excludes</nav><main>
       <h1>Графы и таблицы</h1><p>В этом примере документация показывает, как получить строку и прочитать заголовки таблиц.</p>
       <p>Проверка кириллицы 🌱 <a href="/section#part">продолжение</a> и <a href="https://example.org/other">ссылка</a>.</p>
       <script>script marker</script><div hidden>hidden marker</div><iframe src="https://example.org/resource">iframe marker</iframe>
       <table><tr><th>Тема</th><th>Итого</th></tr><tr><td>Пример</td><td>42</td></tr></table>
       </main>""".toByteArray()
    val got=browser.visit("https://example.com/start", "", fetch={ url ->
        calls+=url
        if(calls.size==1) PublicPageReader.Response(301,"/end")
        else PublicPageReader.Response(200,contentType="text/html;charset=UTF-8",bytes=sample)
    })
    check(calls==listOf("https://example.com/start","https://example.com/end"))
    check(got.url=="https://example.com/end"&&got.title=="Страница проверки"&&"Проверка кириллицы 🌱" in got.text)
    check(listOf("script marker","Navigation excludes","hidden marker","iframe marker").none { it in got.text })
    check(got.links.map{it.url}==listOf("https://example.com/section","https://example.org/other"))
    check("Пример42" !in got.text&&"ТемаИтого" !in got.text){"table cells lose separator: ${got.text.lines().takeLast(2)}"}
    for((target,code) in listOf("https://localhost/a" to "redirect_blocked", "https://example.org/a" to "cross_site_redirect", "/start" to "redirect_loop")){
        calls.clear()
        checkFailure(code){browser.visit("https://example.com/start","",{url->calls+=url;PublicPageReader.Response(302,target)})}
        check(calls.size==1)
    }
    checkFailure("content_type"){browser.visit("https://example.com/","",{PublicPageReader.Response(200,contentType="application/pdf",bytes="test".toByteArray())})}
    checkFailure("too_large"){browser.visit("https://example.com/","",{PublicPageReader.Response(200,contentType="text/plain",bytes=ByteArray(browser.MAX_BYTES+1))})}
    checkFailure("http_status"){browser.visit("https://example.com/","",{PublicPageReader.Response(404)})}
    checkFailure("no_text"){browser.visit("https://example.com/","",{PublicPageReader.Response(200,contentType="text/html",bytes="<script>empty page</script>".toByteArray())})}
    var transmitted=false
    check(runCatching{browser.visit("https://example.com/","",{transmitted=true;error("unexpected fetch")},{throw CancellationException("cancel fixture")})}.exceptionOrNull() is CancellationException && !transmitted)
    check(runCatching{browser.read("https://example.com/","",ApiCall().apply{cancel()})}.exceptionOrNull() is CancellationException)
    println("PASS W2 genuine same-site redirect, no external/link/subresource retrieval, unsafe redirect/refusal budget, MIME/size/empty/status checks, fresh cancellation")

    data class Source(val path:String,val url:String,val expect:String)
    val sources=listOf(Source("example.html","https://example.com/","Example Domain"),
        Source("mdn-json.html","https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/JSON","JSON"),
        Source("nasa.html","https://science.nasa.gov/solar-system/","Solar System"),
        Source("wikipedia-ru.html","https://ru.wikipedia.org/wiki/%D0%9A%D0%BB%D0%B5%D1%82%D0%BA%D0%B0","Клетка"))
    if(pages==null)println("SKIP W3 external corpus not provided; deterministic checks above are independent")
    else for(src in sources){
        val bytes=pages.resolve(src.path).readBytes()
        lateinit var page:PublicPageReader.Page
        val ns=measureNanoTime { page=browser.parse(src.url,"text/html",bytes) }
        check(page.url==src.url && page.title.isNotBlank() && page.text.isNotBlank())
        check((page.title+" "+page.text).contains(src.expect,ignoreCase=true))
        check(page.text.length<=browser.MAX_TEXT&&page.links.size<=12)
        check(page.links.all { browser.canonical(it.url)==it.url })
        println("PASS W3 corpus ${src.path}: raw ${bytes.size} B -> ${page.text.length} chars/${page.links.size} links; trunc=${page.limited}; parse ${ns/1_000_000} ms")
    }
    if(args.getOrNull(1)=="live") {
        for(src in sources.take(2)){
            val begin=System.nanoTime();val result=runCatching{browser.read(src.url,"",ApiCall())}
            val p=result.getOrNull()
            if(p!=null){check(src.expect in p.title || src.expect in p.text);println("LIVE PASS ${src.path}: ${p.text.length} chars, ${(System.nanoTime()-begin)/1_000_000} ms")}
            else {
                val why=result.exceptionOrNull()
                println("LIVE NOT VERIFIED ${src.path}: ${(why as? PublicPageReader.Failure)?.code ?: why?.javaClass?.simpleName}, ${(System.nanoTime()-begin)/1_000_000} ms")
            }
        }
    }
}
