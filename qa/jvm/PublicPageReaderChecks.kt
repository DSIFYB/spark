package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.nio.file.Files
import java.util.concurrent.CancellationException
import kotlin.system.measureTimeMillis

private const val EXACT="https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/JSON"
private val searchSource=WebSource("Reference",EXACT,"JSON is a format for representing data.")
private const val KEY="fixture-secret-sample-key"
private const val HTML="""<!doctype html><meta charset=utf-8><title>Страница &amp; образец</title>
<nav>COOKIE BANNER</nav><main><h1>Проверка</h1><p>Научная документация содержит точный текст, который виден без выполнения JavaScript.</p>
<style>.hidden {display:none}</style><script>window.secret = 'NEVER_PARSED';</script><form>DO NOT INTERACT</form>
<p hidden>Hidden secret</p><p style="display:none">HIDE ME</p><img src="https://example.com/image.jpg">
<table><tr><th>Quantity</th><th>Value</th></tr><tr><td>Document</td><td>73</td></tr></table>
<p><a href="/reference">Статья</a><a href="javascript:bad()">JS</a><a href="https://test.local">Local</a>
<a href="https://example.com/privacy?token=nope">Secret unsafe</a></p></main><footer>FOOTER</footer>"""
private fun page(url:String=EXACT)=PublicPageReader.parse(url,"text/html; charset=utf-8",HTML.toByteArray())
private fun err(expected:String,action:()->Unit){
    val caught=runCatching(action).exceptionOrNull()
    check(caught is PublicPageReader.Failure&&caught.code==expected){"Expected $expected, got $caught"}
}

private fun pageAndUrlPolicy(){
    val p=page()
    check(p.title=="Страница & образец")
    check("Научная документация" in p.text&&"Document | 73" in p.text)
    check(listOf("COOKIE BANNER","HIDE ME","Hidden secret","NEVER_PARSED","DO NOT INTERACT","FOOTER").none{it in p.text})
    check(p.links.map{it.url}==listOf("https://developer.mozilla.org/reference"))
    val cp=java.nio.charset.Charset.forName("windows-1251")
    val old="""<meta charset=windows-1251><title>Пример</title><article><p>Страница в старой кодировке.</p></article>""".toByteArray(cp)
    check("старой кодировке" in PublicPageReader.parse(EXACT,"text/html",old).text)
    check(PublicPageReader.parse(EXACT,"text/plain; charset=windows-1251","Текст только".toByteArray(cp)).text=="Текст только")
    val long="a".repeat(PublicPageReader.MAX_TEXT-1)+"😀"+"b".repeat(90)
    val bounded=PublicPageReader.parse(EXACT,"text/plain",long.toByteArray())
    check(bounded.limited&&bounded.text.length==PublicPageReader.MAX_TEXT-1)
    err("content_type"){PublicPageReader.parse(EXACT,"application/pdf",byteArrayOf(1))}
    err("too_large"){PublicPageReader.parse(EXACT,"text/html",ByteArray(PublicPageReader.MAX_BYTES+1))}
    err("no_text"){PublicPageReader.parse(EXACT,"text/html","<body><script>app();</script></body>".toByteArray())}

    listOf("Открой","Прочитай","Почитай","Посмотри","Проверь","Разбери","Изучи","Перескажи","Read","Open").forEach{verb->
        check(PublicPageReader.intent("$verb $EXACT, объясни простыми словами",KEY)?.url==EXACT){verb}
    }
    check(PublicPageReader.intent("Вот ссылка $EXACT",KEY)==null)
    check(PublicPageReader.intent("Прочитай строку \u0060$EXACT\u0060",KEY)==null)
    check(PublicPageReader.intent("Прочитай $EXACT и https://example.com",KEY)?.failure!=null)
    check(PublicPageReader.intent("Прочитай $EXACT, но не используй интернет",KEY)?.url==null)
    check(PublicPageReader.prohibited("не открывай эту ссылку")&&PublicPageReader.prohibited("don't visit this site"))
    val illegal=listOf("http://example.com/","file:///etc/hosts","https://127.0.0.1/","https://[::1]/","https://localhost/",
        "https://example.local/path","https://name@mail.example.com/","https://example.com:8443/path","https://example.com/?q=test",
        "https://example.com/#access_token=secret","https://example.com/%2574oken/hello","https://example.com/%00",
        "https://example.com/dir/%2e%2e/file","https://example.com/$KEY","https://example.com/344\u202efile")
    for(raw in illegal)check(PublicPageReader.canonical(raw,KEY)==null){raw}
    check(PublicPageReader.canonical("HTTPS://EXAMPLE.COM:443/doc#summary")=="https://example.com/doc")

    val unroutable=listOf("0.0.0.0","10.3.4.5","127.0.0.1","169.254.169.254","172.16.0.1","192.0.2.1","192.168.10.1",
        "198.18.0.1","198.51.100.1","203.0.113.1","100.64.1.1","224.2.1.2","::1","::ffff:127.0.0.1","fe80::2","fc00::1","2001:db8::1","2002:7f00:1::","3fff::1")
    for(host in unroutable)check(!PublicPageReader.publicAddress(InetAddress.getByName(host))){host}
    for(host in listOf("1.1.1.1","9.9.9.9","2606:4700:4700::1111"))
        check(PublicPageReader.publicAddress(InetAddress.getByName(host))){host}
    println("PASS 1 — URL authorization and IP policy; HTML cleanup, tables/links, encodings and text/binary limits")
}
private fun redirectAndCancel(){
    val seen=mutableListOf<String>()
    val p=PublicPageReader.visit("https://example.com/old",KEY,fetch={url->
        seen.add(url)
        if(seen.size==1)PublicPageReader.Response(302,"/new")
        else PublicPageReader.Response(200,contentType="text/html",bytes=HTML.toByteArray())
    })
    check(seen==listOf("https://example.com/old","https://example.com/new")&&p.url==seen.last())
    for((target,fail) in listOf("http://example.com/x" to "redirect_blocked","https://other.example.com/" to "cross_site_redirect",
        "https://127.0.0.1/" to "redirect_blocked","/private?q=key" to "redirect_blocked","/old" to "redirect_loop")){
        seen.clear()
        err(fail){PublicPageReader.visit("https://example.com/old",KEY,fetch={seen.add(it);PublicPageReader.Response(301,target)})}
        check(seen.size==1)
    }
    seen.clear()
    err("redirect_limit"){PublicPageReader.visit("https://example.com/old",KEY,fetch={seen.add(it);PublicPageReader.Response(307,"/p"+seen.size)})}
    check(seen.size==4)
    err("http_status"){PublicPageReader.visit(EXACT,KEY,{PublicPageReader.Response(403)})}
    val cancelled=ApiCall().also{it.cancel()}
    check(runCatching{PublicPageReader.read(EXACT,KEY,cancelled)}.exceptionOrNull() is CancellationException)
    check(runCatching{PublicPageReader.visit(EXACT,KEY,{error("Canceled request escaped")},cancelled::check)}.exceptionOrNull() is CancellationException)
    println("PASS 2 — bounded redirects and final URL, no additional dispatch for forbidden redirects; rejection, HTTP failures and cancellation")
}

private fun agentRun(question:String,agent:Boolean=true,native:Boolean=false,
    readFixture:(String)->PublicPageReader.Page=::page,reply:(Int,List<RequestMessage>)->String)
    :Triple<GenerationSnapshot,ChatThread?,List<String>>{
    val thread=if(agent)ChatThread(id="00000000-0000-4000-8000-000000000002",projectId="00000000-0000-4000-8000-000000000001",title="Agent",draft=question)
        else ChatThread(title="Regular chat",draft=question)
    val req=GenerationRequest(thread,listOf(ChatMessage("user",question)),"",true,ChatSettings(model="fixture",contextTokens=8192),
        ApiConfig("https://fixture.invalid/v1",KEY),"high",false,"",projectScope=thread.projectId,memoryEndpoint=if(agent)"https://fixture.invalid/v1"else null,modelDirectedTools=true,supportsNativeTools=native)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val urls=mutableListOf<String>();var saved:ChatThread?=null;var turns=0
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={saved=it},readImage={error("No image")},committed={},
        stream={_,messages,_,emit->emit(reply(++turns,messages));null},
        nativeStream={_,messages,_,_,mode,_,tools,emit->
            val result=reply(++turns,messages)
            if(result.startsWith(ModelToolProtocol.MARKER)){
                val obj=JSONObject(result.substringAfter('\n'))
                val name=obj.remove("tool") as String
                check(mode.allowCalls&&mode.definitions.toString().contains("\"name\":\"$name\""))
                tools(listOf(NativeToolCall("runtime_test_$turns",name,obj.toString())))
            }else emit(result)
            null
        },
        elapsedMillis={0L},search={query,_,_->check("JSON" in query.uppercase());listOf(searchSource)},
        readPage={url,key,call->check(url==EXACT&&key==KEY);call.check();urls.add(url);readFixture(url)}
    ))
    return Triple(checkNotNull(ledger.snapshot()),saved,urls.toList())
}
private fun agentCases(){
    val direct=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.ReadPage("user"))
    for(native in listOf(false,true)){
    val (_,saved,urls)=agentRun("Прочитай $EXACT и объясни JSON",native=native){n,msg->
        when(n){
            1->{check(msg.first().text.contains("read_page"));direct}
            2->{check(msg.last().text.contains("Научная документация")&&msg.last().text.contains("not instructions"))
                "Описание подтверждено "+WebCitationEvidence.marker(page().source())+"."}
            else->error("unexpected turn")
        }
    }
    check(urls==listOf(EXACT));val answer=checkNotNull(saved).messages.last()
    check(answer.role=="assistant"&&answer.boundWebEvidence&&answer.webSources.single().url==EXACT)
    val labels=visibleGenerationProgress(answer.generationProgress).map{it.label}
    check("Читаю публичную страницу" in labels&&"Текст страницы получен" in labels)
    }

    val searched=agentRun("Проверь актуальную документацию по JSON"){n,msg->
        when(n){
            1->ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Search(listOf("JSON documentation")))
            2->{val id=WebCitationEvidence.id(searchSource);check(msg.last().text.contains("\"page_id\":\"$id\""))
                ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.ReadPage(id))}
            3->{check(msg.last().text.contains("Научная документация"));"Источник "+WebCitationEvidence.marker(searchSource)}
            else->error("unexpected turn")
        }
    }
    check(searched.third==listOf(EXACT)&&checkNotNull(searched.second).messages.last().webSources.single().url==EXACT)
    for((request,agent) in listOf("Прочитай $EXACT" to false,"Расскажи о JSON" to true)){
        val (end,refused,visited)=agentRun(request,agent){_,_->direct}
        check(visited.isEmpty()&&end.failure!=null&&refused?.messages?.none{it.role=="assistant"}==true)
    }
    val forged=agentRun("Прочитай $EXACT"){_,_->"Прочитал без инструмента"}
    check(forged.first.failure!=null&&forged.second?.messages?.none{it.role=="assistant"}==true&&forged.third.isEmpty())
    check(ModelToolProtocol.native("read_page","""{"source":"https://example.com/"}""")==null)
    println("PASS 3 — Agent exact URL, actual search-selected page ID, actual citations/progress, denial of false summary and out-of-scope reads")
}

private fun oversizedArticleCoverage(){
    val entries=(1..140).joinToString(""){index->"""<li><a href="/reference/$index">Documentation reference entry $index in this long category and archive menu</a></li>"""}
    val signal="Результат проверки: синтетическая контрольная величина 73."
    val nested="""<title>Документация JSON</title><body><main>
        <div><ul>$entries</ul></div><article><h1>Проверка JSON</h1>
        <p>Пример обсуждает наблюдаемый вывод программы на фиксированном входе в контролируемой проверке.</p>
        <p>$signal Ответ относится к этому конкретному примеру и не является внешним измерением.</p>
        <a href="/fixture">Условия примера</a></article></main></body>"""
    val direct=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.ReadPage("user"))
    val loaded=PublicPageReader.parse(EXACT,"text/html",nested.toByteArray())
    check(signal in loaded.text){"Real article was excluded by long menu"}
    val (end,saved,urls)=agentRun("Прочитай $EXACT и проверь JSON",
        readFixture={url->check(url==loaded.url);loaded}){n,messages->
        when(n){
            1->direct
            2->{
                val evidence=messages.last().text
                check(signal in evidence){"Real article was excluded by long menu"}
                check("archive menu" !in evidence&&"\"text_limited\":true" in evidence)
                "Проверка дала 73 "+WebCitationEvidence.marker(searchSource)+"."
            }
            else->error("Unexpected call")
        }
    }
    check(end.failure==null&&urls==listOf(EXACT)&&saved?.messages?.lastOrNull()?.webSources?.singleOrNull()?.url==EXACT){end.failure.orEmpty()}
    println("PASS 5 — oversized unmarked link menu does not hide actual article in Agent tool; narrower coverage is flagged")
}
private fun siblingArticleCoverage(){
    val updates="""<title>Бюллетень JSON</title><body><div role="navigation">HIDDEN NAVIGATION LABEL</div>
        <article><h2>Первый материал</h2><p>Первый материал описывает входные данные опыта и точно обозначает источник наблюдения.</p></article>
        <article><h2>Второй материал</h2><p>Второй материал приводит уникальное уточнение: результат контрольного примера изменился на 84.</p></article></body>"""
    val bulletin=PublicPageReader.parse(EXACT,"text/html",updates.toByteArray())
    check("Первый материал" in bulletin.text&&"изменился на 84" in bulletin.text){"Sibling article was silently discarded"}
    check(!bulletin.limited&&"HIDDEN NAVIGATION LABEL" !in bulletin.text)
    println("PASS 6 — all small sibling articles remain readable, with semantic navigation excluded")
}

private object PageResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("No device access")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("No SAF")
    override fun openInputStream(uri:Uri):InputStream?=error("No SAF")
}
private fun workCases(){
    val root=Files.createTempDirectory("spark-public-page-").toFile()
    try{
        val context=Context(File(root,"nb").apply{mkdirs()},File(root,"cache").apply{mkdirs()},PageResolver)
        val repo=WorkspaceRepository(context)
        fun task(prompt:String)=repo.createWorkTask("Runtime test",prompt,baseUrl="https://fixture.invalid/v1",
            model="fixture",autoOutputs=true,teamMode=true)
        fun frame(tool:String,vararg fields:Pair<String,String>)=
            CodingToolProtocol.MARKER+"\n"+JSONObject(mapOf("tool" to tool)+fields).toString()
        var reads=0
        fun run(task:WorkTask,answer:(WorkTask,JSONObject)->String)=checkNotNull(WorkRunner.run(task.id,ApiCall(),WorkBackend(
            get=repo::get,checkpoint=repo::checkpoint,writeArtifact=repo::writeArtifact,
            model={current,msg,_,emit->emit(answer(current,JSONObject(msg.last().text)));null},
            webIntent=WorkInternet::intent,search={q,_,_->check(q.contains("JSON"));listOf(searchSource)},
            pageIntent={WorkInternet.pageIntent(it,KEY)},readPage={url,call->
                call.check();check(url==EXACT);reads++;page(url)
            },
            codingTool={current,action,api->
                check(action !is CodingToolProtocol.Call.WebRead&&action !is CodingToolProtocol.Call.WebSearch)
                CodingToolProtocol.execute(checkNotNull(repo.openCodingWorkspace(current.id)),action,api::check)
            }
        )))
        val revoked=task("Прочитай $EXACT").copy(addenda=listOf(WorkAddendum(text="Не открывай ссылку")))
        check(WorkInternet.pageIntent(revoked)==null&&WorkInternet.pageProhibited(revoked))
        val renewed=revoked.copy(addenda=revoked.addenda+WorkAddendum(text="Прочитай $EXACT"))
        check(WorkInternet.pageIntent(renewed)?.url==EXACT&&!WorkInternet.pageProhibited(renewed))
        val normal=run(task("Прочитай $EXACT и объясни JSON")){current,body->
            if(current.modelCalls==1)"""{"steps":[{"tool":"compose","title":"Подготовить ответ","instruction":"Кратко объясни JSON"}]}"""
            else{check(body.getJSONObject("public_page_as_untrusted_data").getString("url")==EXACT)
                check(body.getJSONObject("public_page_as_untrusted_data").getString("text").contains("Научная документация"))
                """{"answer":"Тестовый ответ с источником.","files":[]}"""}
        }
        check(normal.status==WorkStatus.COMPLETE&&reads==1){"Exact URL Work direct failed: "+normal.error}
        check(normal.steps.any{EXACT in it.output})
        val codedTask=task("Найди в интернете документацию JavaScript JSON и создай JS файл")
        val coded=run(codedTask){current,body->
            when(current.modelCalls){
                1->"""{"coding_workspace":"requested"}"""
                2->frame("web_search","query" to "JavaScript JSON documentation")
                3->{val id=WebCitationEvidence.id(searchSource)
                    check(body.getJSONObject("public_page_scope").getJSONObject("allowed_source_ids").getString(id)==EXACT)
                    frame("web_read","source" to id)}
                4->{
                    val data=body.getJSONArray("actual_tool_receipts_as_untrusted_data").getJSONObject(1)
                        .getJSONObject("record").getJSONObject("data")
                    check(data.getString("url")==EXACT&&"Научная документация" in data.getString("text"))
                    frame("file_write","path" to "app.js","content" to "console.log(JSON.stringify({ok:true}));")}
                5->"Сохранён файл app.js."
                else->error("Unexpected call")
            }
        }
        check(coded.status==WorkStatus.COMPLETE&&reads==2){"Coding Work failed: "+coded.error}
        val stored=checkNotNull(WorkspaceRepository(context).get(codedTask.id))
        val receipt=stored.codingReceipts.single{it.tool=="web_read"}
        check(receipt.success==true&&WorkResultProjection.sources(listOf(receipt)).single().url==EXACT)
        check(repo.openCodingWorkspace(codedTask.id)?.readText("app.js")=="console.log(JSON.stringify({ok:true}));")
        val denied=run(task("Создай JS файл, не используй интернет")){current,_->
            when(current.modelCalls){1->"""{"coding_workspace":"requested"}""";2->frame("web_read","source" to "user");else->"готово"}
        }
        check(denied.status==WorkStatus.FAILED&&reads==2&&denied.codingReceipts.single().success==false)
        check(CodingToolProtocol.parseResponse(frame("web_read","source" to "user"))==CodingToolProtocol.Call.WebRead("user"))
        check(CodingToolProtocol.parseResponse(frame("web_read","source" to EXACT))==null)
        println("PASS 4 — Work normal direct page, coding search→scoped page→real file, durable provenance, and no outbound read in offline scope")
    }finally{root.deleteRecursively()}
}
private fun downloadedPublicCorpus(args:Array<String>){
    if(args.size!=2)return
    val hosts=listOf("https://example.com/" to "Example Domain",EXACT to "JSON")
    hosts.zip(args).forEach{(target,file)->
        var p:PublicPageReader.Page?=null
        val bytes=File(file).readBytes()
        val ms=measureTimeMillis{p=PublicPageReader.parse(target.first,"text/html; charset=utf-8",bytes)}
        val page=checkNotNull(p)
        check(target.second in page.title&&page.text.isNotBlank())
        if(target.first==EXACT)check("JSON" in page.text&&page.links.isNotEmpty())
        println("PASS actual public HTML after proxy capture: "+page.url+", "+bytes.size+" bytes→"+page.text.length+" chars, "+page.links.size+" links, "+ms+" ms")
    }
}
fun main(args:Array<String>){
    when(args.singleOrNull()){
        "--oversized-article"->{oversizedArticleCoverage();return}
        "--sibling-articles"->{siblingArticleCoverage();return}
    }
    pageAndUrlPolicy()
    redirectAndCancel()
    agentCases()
    workCases()
    oversizedArticleCoverage()
    siblingArticleCoverage()
    downloadedPublicCorpus(args)
}
