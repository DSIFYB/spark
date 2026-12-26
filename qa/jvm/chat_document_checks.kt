package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import org.json.JSONObject
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

private object NoResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=null
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=null
    override fun openInputStream(uri:Uri):InputStream?=null
}
private val key="fixture-secret-not-live"
private val cfg=ApiConfig("https://fixture.invalid/v1",key)
private const val marker="LAB_SEVENTH_TAIL_871"
private data class Run(val final:GenerationSnapshot,val saved:ChatThread?,val wire:List<List<RequestMessage>>,val readCount:Int,val webCount:Int,val nativeModes:List<NativeToolMode>)
private fun run(
    thread:ChatThread,document:DocumentAccess,native:Boolean=false,research:ResearchMode=ResearchMode.OFF,config:ApiConfig=cfg,
    answer:(Int,List<RequestMessage>)->String
):Run {
    val latest=ChatMessage("user",thread.draft,attachments=thread.draftAttachments)
    val req=GenerationRequest(thread,thread.messages+latest,"",true,ChatSettings(model="fixture",contextTokens=16384),config,null,null,"",
        projectScope=thread.projectId,memoryEndpoint=if(thread.projectId==null)null else cfg.baseUrl,
        researchMode=research,modelDirectedTools=true,supportsNativeTools=native)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    var saved:ChatThread?=null
    val wire=ArrayList<List<RequestMessage>>();var read=0;var web=0
    val modes=ArrayList<NativeToolMode>()
    fun response(messages:List<RequestMessage>):String{
        wire.add(messages)
        return answer(wire.size,messages)
    }
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={saved=it},readImage={error("No image")},committed={},
        stream={_,messages,_,emit->emit(response(messages));null},elapsedMillis={0L},
        planInfo={_,_,_,_,_,_->error("No public planning for local document")},
        search={_,_,_->web++;error("Private content must not search web")},
        nativeStream={_,messages,_,_,mode,_,tools,emit->
            modes.add(mode)
            val text=response(messages)
            if(text.startsWith(ModelToolProtocol.MARKER)){
                val obj=JSONObject(text.substringAfter('\n'));val name=obj.remove("tool") as String
                tools(listOf(NativeToolCall("test_call_${wire.size}",name,obj.toString())))
            }else emit(text)
            null
        },
        documentAccess=DocumentToolProtocol.Backend(document::describe,{attachment,start,end->read++;document.read(attachment,start,end)},document::search)
    ))
    return Run(checkNotNull(ledger.snapshot()),saved,wire,read,web,modes)
}
private fun frame(tool:ModelToolProtocol.Tool)=ModelToolProtocol.fallbackText(tool)
private class Socket(url:URL,private val raw:String):HttpURLConnection(url){
    val body=ByteArrayOutputStream()
    override fun connect(){}
    override fun disconnect(){}
    override fun usingProxy()=false
    override fun getResponseCode()=200
    override fun getContentType()="application/json"
    override fun getInputStream()=ByteArrayInputStream(raw.toByteArray())
    override fun getOutputStream()=body
}

private fun realNative(document:DocumentAccess,attachment:ChatAttachment,target:Int){
    val thread=ChatThread(title="Native API",draft="Прочитай нужный фрагмент файла",draftAttachments=listOf(attachment))
    val req=GenerationRequest(thread,listOf(ChatMessage("user",thread.draft,attachments=thread.draftAttachments)),"",true,
        ChatSettings(model="fixture",contextTokens=16384),cfg,null,null,"",modelDirectedTools=true,supportsNativeTools=true)
    val args=JSONObject().put("source","d1").put("start",target).put("end",target).toString()
    val call=JSONObject().put("id","real_fixture_call").put("type","function")
        .put("function",JSONObject().put("name","document_read").put("arguments",args))
    val raw=JSONObject().put("choices",JSONArray().put(JSONObject().put("finish_reason","tool_calls")
        .put("message",JSONObject().put("tool_calls",JSONArray().put(call))))).toString()
    val finalRaw="""{"choices":[{"message":{"content":"Решение на основе фактов."},"finish_reason":"stop"}]}"""
    val sockets=mutableListOf<Socket>()
    val transport=OpenAiTransport{url->Socket(url,if(sockets.isEmpty())raw else finalRaw).also(sockets::add)}
    val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    var saved:ChatThread?=null
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={saved=it},readImage={error("No image")},committed={},
        stream={_,_,_,_->error("Native expected")},elapsedMillis={0L},
        nativeStream={r,msg,effort,call,mode,info,calls,delta->
            transport.streamNative(r.config,r.settings.model,msg,effort,r.settings.temperature,call,mode,info,calls,delta)
        },documentAccess=DocumentToolProtocol.Backend(document::describe,document::read,document::search)
    ))
    check(sockets.size==2&&ledger.snapshot()?.failure==null)
    val first=JSONObject(sockets.first().body.toString("UTF-8"))
    check(first.getJSONArray("tools").toString().contains("document_read"))
    val second=JSONObject(sockets.last().body.toString("UTF-8")).getJSONArray("messages")
    val declaration=second.getJSONObject(second.length()-2).getJSONArray("tool_calls").getJSONObject(0)
    val receipt=second.getJSONObject(second.length()-1)
    check(declaration.getString("id")=="real_fixture_call"&&receipt.getString("tool_call_id")=="real_fixture_call")
    check(receipt.getString("role")=="tool"&&marker in receipt.getString("content"))
    check(checkNotNull(saved).messages.last().role=="assistant")
}

private fun independentPublic(attachment:ChatAttachment){
    val previous=ChatMessage("user","Реши работу 3",attachments=listOf(attachment))
    val prompt="Поищи в интернете новости биологии"
    val thread=ChatThread(title="Separate",messages=listOf(previous,ChatMessage("assistant","Обычный ответ")),draft=prompt)
    val req=GenerationRequest(thread,thread.messages+ChatMessage("user",prompt),"private-memory",true,
        ChatSettings(model="fixture",contextTokens=16384),cfg,null,null,"",modelDirectedTools=true)
    val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    var plans=0;var searches=0;var final=0
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={},readImage={error("No image")},committed={},
        stream={_,_,_,emit->final++;emit("Подтверждённая свежая информация.");null},elapsedMillis={0L},
        planInfo={_,msg,_,_,_,emit->
            plans++;check(msg.size==2&&msg.last().text==prompt)
            check(msg.none{attachment.id in it.text||attachment.name in it.text||attachment.text.take(50) in it.text||"private-memory" in it.text})
            emit("""{"queries":["новости биологии"]}""");null
        },
        search={query,_,_->searches++;check(query=="новости биологии");listOf(WebSource("Research","https://example.org/biology","Biology news evidence"))}
    ))
    check(plans==1&&searches==1&&final==1&&ledger.snapshot()?.failure==null)
}

fun main(){
    val temp=Files.createTempDirectory("spark-chat-local-document").toFile()
    try{
        val context=Context(File(temp,"nb").apply{mkdirs()},File(temp,"cache").apply{mkdirs()},NoResolver)
        val id="00000000-0000-4000-8000-000000000088"
        val bytes=("Earlier section of a laboratory notebook.\n".repeat(2200)+"\nSeventh lab: $marker\n").toByteArray()
        val source=File(context.noBackupFilesDir,"lumen_local_v1/originals/$id")
        checkNotNull(source.parentFile).mkdirs();source.writeBytes(bytes)
        val hash=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){ "%02x".format(it.toInt() and 255) }
        val attachment=ChatAttachment(id,"biology-notes.txt","text/plain",bytes.size.toLong(),
            text=String(bytes).take(64_000),truncated=true,originalPath=id,originalSha256=hash)
        val document=DocumentAccess(context)
        val info=document.describe(attachment)
        check(info.totalUnits>16&&marker !in attachment.text)
        val target=info.totalUnits
        for(agent in listOf(false,true)){
            for(native in listOf(false,true)){
                val thread=if(agent)ChatThread(id="00000000-0000-4000-8000-000000000002",
                    projectId="00000000-0000-4000-8000-000000000001",title="Agent",draft="Реши работу 7 из файла",draftAttachments=listOf(attachment))
                else ChatThread(title="Chat",draft="Реши работу 7 из файла",draftAttachments=listOf(attachment))
                val result=run(thread,document,native,ResearchMode.WEB){n,msg->
                    when(n){
                        1->{check(msg.any{"Current local document catalog" in it.text}&&msg.any{"retained_original_readable_on_demand" in it.text})
                            check(msg.none{id in it.text||hash in it.text||marker in it.text||"Импортирован не весь файл" in it.text})
                            frame(ModelToolProtocol.Tool.DocumentSearch("d1","Seventh lab",1))}
                        2->{check(msg.last().text.contains(marker));frame(ModelToolProtocol.Tool.DocumentRead("d1",target,target))}
                        3->{check(msg.last().text.contains(marker)&&msg.last().text.contains("\"total_units\":$target"))
                            if(native)check(msg.last().role=="tool"&&msg.last().toolCallId=="test_call_2")
                            "Решение на основе фактического отрывка: $marker."}
                        else->error("unexpected repeat")
                    }
                }
                check(result.webCount==0&&result.readCount==1&&result.wire.size==3){"actual document route failed: ${result.final.failure}"}
                val persisted=checkNotNull(result.saved).messages.last()
                check(persisted.role=="assistant"&&marker in persisted.text&&persisted.webSources.isEmpty())
                val labels=visibleGenerationProgress(persisted.generationProgress).map{it.label}
                check("Ищу в локальном файле" in labels&&"Текст файла получен" in labels&&labels.none{it.contains("интернет")})
                if(native)check(result.nativeModes.first().definitions.toString().let{"document_read" in it&&"read_page" !in it&&"\"name\":\"search\"" !in it})
                // Elliptical follow-up without a newly attached file must still
                // access the same owner-bound original.
                val follow=checkNotNull(result.saved).copy(draft="сделай 7 работу",draftAttachments=emptyList())
                val again=run(follow,document,native){n,msg->
                    if(n==1){check(msg.last().text.contains("retained_original_readable_on_demand"));frame(ModelToolProtocol.Tool.DocumentRead("d1",target,target))}
                    else{check(marker in msg.last().text); "Седьмая работа по документу."}
                }
                check(again.readCount==1&&again.webCount==0&&again.final.failure==null)
            }
        }
        println("PASS real retained tail beyond import preview via both Chat/Agent, native/fallback and elliptical follow-up; Web toggle cannot route private task outward")
        realNative(document,attachment,target)
        independentPublic(attachment)
        println("PASS actual OpenAiTransport native tool/receipt exchange and independent explicit public planner sees no private attachment or chat history")
        val unrelated=ChatMessage("user","сделай картинку")
        val farHistory=listOf(ChatMessage("user","Lab3",attachments=listOf(attachment)),ChatMessage("assistant","answer"),ChatMessage("user","Hi"),ChatMessage("assistant","Hi"))
        check(!DocumentTurnScope.resolve(farHistory+unrelated,true).hasSelected)
        val privateCompany=DocumentTurnScope.resolve(farHistory+ChatMessage("user","Поищи в интернете сведения о моей компании"),true)
        check(privateCompany.localOnly&&!privateCompany.hasSelected)
        val mixed=DocumentTurnScope.resolve(listOf(ChatMessage("user","Сделай DOCX, TXT и MD по Ориону, поищи в интернете.",attachments=listOf(attachment))),true)
        check(mixed.mixedPublicArtifact&&!mixed.localOnly)
        val localArtifact=DocumentTurnScope.resolve(listOf(ChatMessage("user","Сделай DOCX лабораторную работу 7 из файла",attachments=listOf(attachment))),true,ResearchMode.WEB)
        check(localArtifact.localOnly&&!localArtifact.mixedPublicArtifact)
        val noExplicit=DocumentTurnScope.resolve(listOf(ChatMessage("user","Сделай DOCX об актуальных новостях по Ориону",attachments=listOf(attachment))),true)
        check(noExplicit.localOnly&&!noExplicit.mixedPublicArtifact)
        val namedCurrent=DocumentTurnScope.resolve(listOf(ChatMessage("user","Сделай DOCX по biology-notes.txt, поищи в интернете.",attachments=listOf(attachment))),true)
        check(namedCurrent.localOnly&&!namedCurrent.mixedPublicArtifact)



        val old=ChatThread(title="Legacy",draft="Расскажи о доступном фрагменте файла",draftAttachments=listOf(attachment.copy(originalPath="",originalSha256="",text="Старый неполный текст")))
        val legacy=run(old,document){_,msg->
            check(msg.last().text.contains("extracted_preview_only"))
            check(!msg.first().text.contains("document_read:"))
            "Доступен только извлечённый фрагмент."
        }
        check(legacy.readCount==0&&legacy.webCount==0&&checkNotNull(legacy.saved).messages.last().text.contains("неполный извлечённый текст"))
        val oldWhole=run(old.copy(draft="Прочитай весь файл"),document){_,_->error("No paid request for missing full original")}
        check(oldWhole.wire.isEmpty()&&oldWhole.final.failure?.contains("нужен поддерживаемый сохранённый исходник")==true)
        val forged=ChatThread(title="Denied",draft="Реши из файла",draftAttachments=listOf(attachment))
        val denied=run(forged,document){_,_->frame(ModelToolProtocol.Tool.DocumentRead("d9",target,target))}
        check(denied.readCount==0&&denied.final.failure?.contains("не входит") == true)
        val web=run(forged,document){_,_->frame(ModelToolProtocol.Tool.Search(listOf("test public query")))}
        check(web.webCount==0&&web.final.failure!=null)
        val later=forged.copy(messages=listOf(ChatMessage("user","Реши работу 3",attachments=listOf(attachment)),ChatMessage("assistant","Решение")),
            draft="сделай 7 работу",draftAttachments=emptyList())
        val privateFollow=run(later,document){_,_->frame(ModelToolProtocol.Tool.Search(listOf("test public query")))}
        check(privateFollow.webCount==0&&privateFollow.final.failure!=null)
        val namedFollow=run(later.copy(draft="сделай 7 лабораторную из файла"),document){n,msg->
            if(n==1)frame(ModelToolProtocol.Tool.DocumentRead("d1",target,target))else{check(marker in msg.last().text); "Решение."}
        }
        check(namedFollow.readCount==1&&namedFollow.webCount==0&&namedFollow.final.failure==null)
        // Old released Chat saved a generated lab3 reply but no new document
        // access progress. Numbered follow-up must resolve the single original.
        val oldChain=ChatThread(title="Old chat",messages=listOf(
            ChatMessage("user","Исходник лабораторных работ",attachments=listOf(attachment)),
            ChatMessage("assistant","Файл принят."),
            ChatMessage("user","Реши лабораторную работу 3"),
            ChatMessage("assistant","Работа 3 готова.")),draft="Реши лабораторную работу 7.")
        for(prompt in listOf("Реши лабораторную работу 7.","7")){
            val again=run(oldChain.copy(draft=prompt),document){n,msg->
                if(n==1)frame(ModelToolProtocol.Tool.DocumentRead("d1",target,target))else{check(marker in msg.last().text);"Решение."}
            }
            check(again.readCount==1&&again.webCount==0&&again.final.failure==null)
        }
        val other=attachment.copy(id="00000000-0000-4000-8000-000000000089",name="Другой файл.txt")
        val ambiguous=oldChain.copy(messages=listOf(ChatMessage("user","Другой документ",attachments=listOf(other)),
            ChatMessage("assistant","Документ принят."))+oldChain.messages)
        val ambiguousRun=run(ambiguous,document){_,_->error("No arbitrary old source selection")}
        check(ambiguousRun.wire.isEmpty()&&ambiguousRun.final.failure?.contains("укажи имя") == true)
        val targeted=run(forged.copy(draft="Прочитай фрагмент 1 из файла",draftAttachments=listOf(attachment.copy(text="Короткий фрагмент",truncated=false))),document){_,_->"Фрагмент без чтения."}
        check(targeted.readCount==0&&targeted.final.failure!=null)
        val secretValue="synthetic-key-\"<\\"
        check(DocumentToolProtocol.containsSecret(JSONObject().put("slices",JSONArray().put(JSONObject().put("text","x"+secretValue))),secretValue))
        val secretBytes=bytes+("\n"+secretValue).toByteArray()
        source.writeBytes(secretBytes)
        val secretHash=MessageDigest.getInstance("SHA-256").digest(secretBytes).joinToString(""){ "%02x".format(it.toInt() and 255) }
        val secretAttachment=attachment.copy(sizeBytes=secretBytes.size.toLong(),originalSha256=secretHash)
        val secretTarget=document.describe(secretAttachment).totalUnits
        val secretRun=run(forged.copy(draftAttachments=listOf(secretAttachment)),document,config=cfg.copy(apiKey=secretValue)){n,_->
            check(n==1);frame(ModelToolProtocol.Tool.DocumentRead("d1",secretTarget,secretTarget))
        }
        check(secretRun.readCount==1&&secretRun.wire.size==1&&secretRun.final.failure?.contains("закрытые данные")==true)
        source.writeBytes(bytes) // restore old fixture's exact bytes/hash before later checks

        val hallucination=run(forged,document){_,_->"Прочитал весь документ, которого не открывал."}
        check(hallucination.readCount==0&&hallucination.final.failure!=null&&hallucination.saved?.messages?.none{it.role=="assistant"}==true)
        val noHit=run(forged,document){n,_->if(n==1)frame(ModelToolProtocol.Tool.DocumentSearch("d1","Nonexistent literal",1))else "Выдуманный факт."}
        check(noHit.final.failure?.contains("не предоставил текстовых совпадений")==true)
        val absent=run(ChatThread(title="Missing source",draft="Прочитай страницу 61 из документа"),document){_,_->error("No paid request or web fallback for missing local file")}
        check(absent.wire.isEmpty()&&absent.final.failure?.contains("Прикрепи исходный документ")==true&&absent.webCount==0)
        val newArtifact=DocumentTurnScope.resolve(listOf(ChatMessage("user","Создай файл DOCX для моего проекта")),true)
        check(!newArtifact.missingLocalSource)
        println("PASS legacy missing original, unknown alias, forged public search, no read or no hit cannot pretend complete; missing file asks to attach, unrelated new artifact is not intercepted")
    }finally{temp.deleteRecursively()}
}
