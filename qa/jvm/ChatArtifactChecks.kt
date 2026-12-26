package dev.lumen.chat

import android.content.Context
import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipFile
import org.json.JSONObject

fun main(){
    val yes=linkedMapOf(
        "создай Word документ на тему фотосинтеза" to ArtifactFormat.DOCX,
        "Сделай Word-документ на тему протистов" to ArtifactFormat.DOCX,
        "создай доклад про JSON в Word" to ArtifactFormat.DOCX,
        "создай документ DOCX" to ArtifactFormat.DOCX,
        "создай Word документ на тему PDF" to ArtifactFormat.DOCX,
        "подготовь PDF про генетику" to ArtifactFormat.PDF,
        "сохрани в CSV данные: 1,2" to ArtifactFormat.CSV,
        "сделай CSV с числом" to ArtifactFormat.CSV,
        "создай HTML файл" to ArtifactFormat.HTML,
        "сохрани в JSON результаты" to ArtifactFormat.JSON,
        "сделай текстовый файл" to ArtifactFormat.TXT,
        "сделай Markdown файл" to ArtifactFormat.MD,
        "create a Word document about biology" to ArtifactFormat.DOCX,
        "save as CSV" to ArtifactFormat.CSV,
        "можешь создать Word документ на тему генетики?" to ArtifactFormat.DOCX,
        "can you make a PDF about cells?" to ArtifactFormat.PDF,
        "сделай документ Word на 3 страницы" to ArtifactFormat.DOCX,
        "сделай доклад про клетки и оформи в ворде" to ArtifactFormat.DOCX,
        "расскажи о фотосинтезе, оформи в Word" to ArtifactFormat.DOCX,
        "Реферат про онкологию, оформи в Word" to ArtifactFormat.DOCX,
        "создай документ на тему воды" to ArtifactFormat.DOCX,
        "пришли файлом" to ArtifactFormat.DOCX,
        "можешь мне сделать таблицу по генетике в Word?" to ArtifactFormat.DOCX,
        "создай документ по теме PDF" to ArtifactFormat.DOCX,
    )
    for((raw,format)in yes)check(ChatArtifactIntent.parse(raw)?.format==format){"Missing intent: $raw"}
    val no=listOf("привет","умеешь ли создавать Word?","можешь создать Word документ бесплатно?",
        "как создать PDF","расскажи о формате JSON","покажи пример создания Word документа",
        "создай доклад про JSON","создай доклад про PDF","напиши HTML-код","напиши JSON","покажи CSV",
        "не создавай Word документ","создай Word документ без файла","что такое HTML","напиши скрипт Python",
        "расскажи как создать Word документ", "дай пример создания документа Word", "что такое Word и сохрани файл", "В примере ученик пишет: «напиши доклад, оформи в Word»", "напиши инструкцию, как сохранить файл в Word", "напиши рассказ «сделай Word документ»")
    for(raw in no)check(ChatArtifactIntent.parse(raw)==null){"Unrequested file: $raw"}
    check(ChatArtifactIntent.parse("создай Word и PDF")?.formats==listOf(ArtifactFormat.DOCX,ArtifactFormat.PDF))
    val questionOnly=listOf("можешь создать word документ","можешь сделать PDF?","can you create a Word document?","можешь создать мне Word-документ, пожалуйста?")
    for(q in questionOnly)check(ChatArtifactIntent.parse(q)?.needsTopic==true){"Missing typed capability clarification $q"}
    check(ChatArtifactIntent.parse("можешь создать Word-документ на тему фотосинтеза?")?.needsTopic==false)
    val intent=ChatArtifactIntent(ArtifactFormat.DOCX)
    val rawUser=ChatMessage("user","создай Word документ")
    val request=ChatArtifact.prepare(listOf(rawUser),intent)
    check(request.single().text.startsWith(rawUser.text)&&"filename.docx" in request.single().text)
    check(rawUser.text=="создай Word документ")
    val source="Фотосинтез\n\nЗначение процесса для растений. & < >\nПример: функция."
    fun json(name:String,text:String)=JSONObject().put("kind","file").put("name",name).put("content",text).toString()
    val raw=json("Фотосинтез.docx",source)
    val draft=ChatArtifact.parseResponse(raw,intent) as ChatArtifactReply.Draft
    check(draft.name=="Фотосинтез.docx"&&draft.content==source)
    check(ChatArtifact.parseResponse("```json\n$raw\n```",intent)==draft)
    check(ChatArtifact.parseResponse(raw,intent.copy(needsTopic=true)) is ChatArtifactReply.Invalid)
    val fenced="```spark-document Фотосинтез.docx\n$source\n```"
    check(ChatArtifact.parseResponse(fenced,intent)==draft)
    check(ChatArtifact.parseResponse("```json\r\n$raw\r\n```",intent)==draft)
    check(ChatArtifact.parseResponse("```spark-document Фотосинтез.docx\r\n$source\r\n```",intent)==draft)
    check(ChatArtifact.parseResponse("```spark-document Фотосинтез.docx\n```",intent) is ChatArtifactReply.Invalid)
    val malformed="""{"kind":"file","name":"labs.docx","content":"# ЛР 3\(x\)"}"""
    check(ChatArtifact.parseResponse(malformed,intent) is ChatArtifactReply.Invalid)
    check(ChatArtifact.repairableMalformedDocument(malformed,intent,"fixture-key"))
    check(!ChatArtifact.repairableMalformedDocument(malformed.replace("labs.docx","../labs.docx"),intent,"fixture-key"))
    check(!ChatArtifact.repairableMalformedDocument(malformed,intent,"ЛР"))
    check(!ChatArtifact.repairableMalformedDocument(malformed.dropLast(1),intent,"fixture-key"))
    check(!ChatArtifact.repairableMalformedDocument(malformed,intent.copy(format=ArtifactFormat.TXT),"fixture-key"))
    val multi=JSONObject().put("kind","files").put("files",org.json.JSONArray().put(JSONObject().put("name","lab3.docx").put("content","ЛР 3")).put(JSONObject().put("name","lab6.docx").put("content","ЛР 6"))).toString()
    check(ChatArtifact.parseResponse(multi,intent) is ChatArtifactReply.Invalid)
    check(ChatArtifact.repairableMalformedDocument(multi,intent,"fixture-key"))
    check(!ChatArtifact.repairableMalformedDocument(multi.replace("lab6.docx","lab6.pdf"),intent,"fixture-key"))
    check(!ChatArtifact.repairableMalformedDocument(malformed.replace("# ЛР 3","x".repeat(100001)),intent,"fixture-key"))
    check(ChatArtifactIntent.parse("сделай лабораторные 3 и 6 в word")?.format==ArtifactFormat.DOCX)
    check("EACH requested section" in request.single().text)

    check(ChatArtifact.parseResponse(fenced.replace("Фотосинтез.docx","../Фотосинтез.docx"),intent) is ChatArtifactReply.Invalid)
    check(ChatArtifact.parseResponse(fenced+" trailing",intent) is ChatArtifactReply.Invalid)
    check(ChatArtifact.parseResponse(json("a".repeat(95)+".docx",source),intent) is ChatArtifactReply.Draft)
    check(ChatArtifact.parseResponse(json("a".repeat(96)+".docx",source),intent) is ChatArtifactReply.Invalid)
    for(bad in listOf(json("../Фотосинтез.docx",source),json("/tmp/Фотосинтез.docx",source),
        json("C:\\Users\\a.docx",source),json("файл.pdf",source),json("файл",source),
        json("файл.docx",""),json("файл.docx","x".repeat(100001)),
        json("файл.docx","\u0000"),"""{"kind":"file","name":"a.docx","name":"b.docx","content":"x"}""",
        """{"kind":"file","name":"a.docx","content":"x","path":"/tmp/x"}""",raw+" trailing",
        """{'kind':'file','name':'a.docx','content':'x'}""",
        """{"kind":"file","name":"a.docx","content":"\uD800"}""",
        """{"kind":"question","question":"Файл создан."}""",
        """{"kind":"question","question":"Вот файл, скачать здесь?"}""",
        "Готово, файл создан.", "Модель не создала файл."))
        check(ChatArtifact.parseResponse(bad,intent) is ChatArtifactReply.Invalid){"Accepted malformed/false response ${bad.take(100)}"}
    val question=ChatArtifact.parseResponse("""{"kind":"question","question":"Какую тему документа выбрать?"}""",intent)
    check(question is ChatArtifactReply.Question)
    check(ChatArtifact.parseResponse("Уточни, пожалуйста, тему документа.",intent) is ChatArtifactReply.Question)
    val waiting=ChatMessage("assistant","Какую тему документа выбрать?",awaitingArtifactFormat="docx")
    check(ChatArtifactIntent.resolve(listOf(rawUser,waiting,ChatMessage("user","Фотосинтез")))?.format==ArtifactFormat.DOCX)
    check(ChatArtifactIntent.resolve(listOf(rawUser,waiting,ChatMessage("user","создай PDF о воде")))?.format==ArtifactFormat.PDF)
    for(text in listOf("нет","спасибо","что такое фотосинтез?","покажи погоду"))
        check(ChatArtifactIntent.resolve(listOf(rawUser,waiting,ChatMessage("user",text)))==null)
    check(ChatArtifactIntent.resolve(listOf(rawUser,waiting.copy(awaitingArtifactFormat=null),ChatMessage("user","Фотосинтез")))==null)
    val dir=Files.createTempDirectory("spark-chat-artifact").toFile()
    try{
        val ctx=Context(File(dir,"noBackup"),File(dir,"cache"),object:ContentResolver(){
            override fun getType(uri:Uri):String?=null
            override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
            override fun openInputStream(uri:Uri):InputStream?=null
        })
        val record=ChatArtifact.create(ctx,draft)
        check(validatedChatArtifact(record)==record)
        val file=ChatArtifact.materialize(ctx,record)
        check(file.title==record.name&&file.file.isFile&&file.file.length()==record.sizeBytes)
        check(ChatArtifact.summary(record).contains(record.name))
        val initial=file.file.readBytes()
        ZipFile(file.file).use{zip->
            check(zip.getEntry("[Content_Types].xml")!=null&&zip.getEntry("_rels/.rels")!=null)
            val doc=zip.getInputStream(zip.getEntry("word/document.xml")).bufferedReader().use{it.readText()}
            check("Фотосинтез" in doc&&"&amp; &lt; &gt;" in doc)
        }
        check(file.file.delete())
        val regenerated=ChatArtifact.materialize(ctx,record)
        check(regenerated.file.isFile&&regenerated.file.readBytes().contentEquals(initial))
        val original=File(ctx.cacheDir,"workspace-artifacts/${record.cacheId}.docx")
        checkNotNull(original.parentFile).mkdirs();original.writeBytes(ByteArray(initial.size))
        val repaired=ChatArtifact.materialize(ctx,record)
        check(repaired.file.readBytes().contentEquals(initial)&&repaired.file.path!=original.path)
        check(runCatching{ChatArtifact.materialize(ctx,record.copy(content="tampered"))}.isFailure)
        // Actual text-format file writer, not simulated bytes.
        for((format,body)in listOf(
            ArtifactFormat.TXT to "Текст\nстрока",
            ArtifactFormat.MD to "# Заголовок\nТекст",
            ArtifactFormat.CSV to "name,value\nfoo,-2.5\n\"hello, world\",3",
            ArtifactFormat.JSON to """{"name":"test","value":2}""",
            ArtifactFormat.HTML to "<!doctype html><html><body><h1>Заголовок</h1></body></html>"
        )){
            val d=ChatArtifact.parseResponse(json("file.${format.extension}",body),ChatArtifactIntent(format)) as ChatArtifactReply.Draft
            val r=ChatArtifact.create(ctx,d)
            val saved=ChatArtifact.materialize(ctx,r)
            check(saved.file.readText()==body)
        }
        for(bad in listOf("a,b\n1,=HYPERLINK(\"x\")","a\n\"@SUM(1)\"","a\n+cmd","a\n\"   =1+1\""))
            check(ChatArtifact.parseResponse(json("x.csv",bad),ChatArtifactIntent(ArtifactFormat.CSV)) is ChatArtifactReply.Invalid)
        for(bad in listOf("<script>alert(1)</script>","<img src=x onerror=alert(1)>","<a href='&#106;avascript:alert(1)'>hi</a>","<style>@import 'x';</style>","<iframe srcdoc='x'>"))
            check(ChatArtifact.parseResponse(json("x.html",bad),ChatArtifactIntent(ArtifactFormat.HTML)) is ChatArtifactReply.Invalid)
        val invalidJson=ChatArtifactReply.Draft(ArtifactFormat.JSON,"bad.json","not JSON")
        check(runCatching{ChatArtifact.create(ctx,invalidJson)}.isFailure)
        val store=ChatStore(ctx)
        val assistant=ChatMessage("assistant",ChatArtifact.summary(record),chatArtifact=record)
        val forbidden=ChatMessage("user","user metadata should never persist",chatArtifact=record,awaitingArtifactFormat="pdf")
        val chat=ChatThread(messages=listOf(rawUser,assistant,forbidden,waiting,ChatMessage("user","добавь абзац")))
        store.saveChat(chat)
        val loaded=checkNotNull(store.getChat(chat.id))
        check(loaded.messages[1].chatArtifact==record)
        check(loaded.messages[2].chatArtifact==null&&loaded.messages[2].awaitingArtifactFormat==null)
        check(loaded.messages[3].awaitingArtifactFormat=="docx")
        val context=ContextBuilder.build(loaded.messages,ChatSettings(contextTokens=16384))
        check(context.messages.any{source in it.text})
        check(context.messages.all{it.chatArtifact==null&&it.awaitingArtifactFormat==null&&record.cacheId !in it.text&&record.fileSha256 !in it.text&&record.sourceSha256 !in it.text})
        println("PASS real DOCX zip/XML and all 5 basic text writers, cache eviction and tamper regeneration, source/hash/name validation, assistant-only durable metadata, context content without metadata, safe CSV/HTML and actual writer errors")
    }finally{dir.deleteRecursively()}
    println("PASS ${yes.size} explicit requests, ${no.size} negatives, ${questionOnly.size} capability-only clarifications, filename boundary, strict bounded JSON envelope, clarification and typed pending format; Android PDF writer requires real Android")
}
