package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object NoArtifactGenResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
private const val REQUEST="Создай txt файл на тему воды"
private fun req(c:ChatThread=ChatThread(title="Artifact fixture",draft=REQUEST),mode:ResearchMode=ResearchMode.OFF,key:String="synthetic-not-live",model:String="fixture-model")=
    GenerationRequest(c,c.messages+ChatMessage("user",c.draft),c.title,true,
        ChatSettings(model=model,contextTokens=8192),ApiConfig("https://artifact-fixture.invalid/v1",key),
        null,true,"",researchMode=mode,modelDirectedTools=true,supportsNativeTools=true)
private fun fileEnvelope(name:String="report.txt",content:String="Настоящий текст 🌙\nQA")=JSONObject()
    .put("kind","file").put("name",name).put("content",content).toString()

fun main(){
    val home=Files.createTempDirectory("spark-chat-artifact-generation-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoArtifactGenResolver)
    val store=ChatStore(ctx)
    var groups=0
    fun test(label:String, action:()->Unit){action();groups++;println("PASS: $label")}
    fun run(r:GenerationRequest,body:(GenerationLedger,GenerationLedger.Job,List<RequestMessage>,(String)->Unit)->Unit):Triple<GenerationSnapshot,Int,Int>{
        val ledger=GenerationLedger(); val job=ledger.begin(r)!!;check(ledger.claim(job.id)===job)
        var calls=0;var files=0
        GenerationRunner.run(ledger,job,GenerationBackend(
            save=store::saveChat,readImage={error("no attachment")},committed={},
            stream={_,messages,_,delta->calls++;body(ledger,job,messages,delta);null},
            elapsedMillis={System.nanoTime()/1_000_000L},
            search={query,_,_->check(r.researchMode==ResearchMode.WEB&&query=="сведения о фотосинтезе");listOf(WebSource("Public source","https://public.example.org/photosynthesis","Photosynthesis uses light."))},
            planInfo={_,msgs,_,_,_,delta->check(r.researchMode==ResearchMode.WEB&&msgs.last().text==r.messages.last().text);delta("""{"queries":["сведения о фотосинтезе"]}""");null},
            tool={_,_,_->error("artifact misclassified as direct no-model utility")},
            nativeStream={_,_,_,_,_,_,_,_->error("artifact unexpectedly negotiated provider native tool schema")},
            createArtifact={draft->files++;ChatArtifact.create(ctx,draft)}
        ))
        return Triple(checkNotNull(ledger.snapshot(r.thread.id)),calls,files)
    }
    try{
        test("explicit quick chat file: one model envelope, raw JSON hidden while streaming, real local UTF-8 bytes before descriptor and factual summary"){
            val r=req()
            val (out,calls,files)=run(r){ledger,job,msgs,delta->
                check(msgs.last().text.contains("Spark local file capability"))
                check(store.getChat(job.request.thread.id)!!.messages.last().role=="user")
                val payload=fileEnvelope()
                delta(payload.take(20))
                check(ledger.snapshot(job.request.thread.id)!!.text.isEmpty())
                delta(payload.drop(20))
                check(ledger.snapshot(job.request.thread.id)!!.text.isEmpty())
            }
            check(calls==1&&files==1&&out.committed&&out.failure==null)
            val actual=out.thread.messages.last()
            val artifact=checkNotNull(actual.chatArtifact)
            check(actual.text=="Создан файл «report.txt»."&&actual.awaitingArtifactFormat==null)
            check(out.text==actual.text&&"{\"kind\"" !in actual.text)
            val fromDisk=checkNotNull(ChatStore(ctx).getChat(out.chatId)!!.messages.last().chatArtifact)
            check(fromDisk==artifact)
            val saved=ChatArtifact.materialize(ctx,artifact)
            check(saved.file.readText(Charsets.UTF_8)=="Настоящий текст 🌙\nQA"&&saved.file.length()==artifact.sizeBytes)
            check(visibleGenerationProgress(out.progress).map{it.label}==listOf("Готовлю содержимое файла","Создаю файл","Файл готов"))
            val prepared=ContextBuilder.build(out.thread.messages,ChatSettings(model="fixture",contextTokens=8192)).messages
            check(prepared.any{artifact.content in it.text}&&prepared.none{it.chatArtifact!=null||artifact.cacheId in it.text||artifact.sourceSha256 in it.text||artifact.fileSha256 in it.text})
        }
        test("file clarification typed format survives reopen and same-task next user answer; no false artifact on question"){
            val first=req()
            val (question,c1,f1)=run(first){_,_,_,delta->delta("""{"kind":"question","question":"Уточни тему?"}""")}
            check(c1==1&&f1==0&&question.thread.messages.last().text=="Уточни тему?")
            check(question.thread.messages.last().awaitingArtifactFormat=="txt"&&question.thread.messages.last().chatArtifact==null)
            val thread=ChatStore(ctx).getChat(question.chatId)!!.copy(draft="Тема воды")
            check(ChatArtifactIntent.resolve(thread.messages+ChatMessage("user",thread.draft))?.format==ArtifactFormat.TXT)
            val (done,c2,f2)=run(req(thread)){_,_,_,delta->delta(fileEnvelope(content="Уточнённая тема воды"))}
            check(c2==1&&f2==1&&done.chatId==question.chatId&&done.thread.messages.last().chatArtifact!!.content=="Уточнённая тема воды")
            check(done.thread.messages.last().awaitingArtifactFormat==null)
        }
        test("bare polite Word capability request local clarification without API key/model/cost; next topic yields one real DOCX file"){
            val r=req(ChatThread(title="Word request",draft="можешь создать Word документ?"),key="",model="")
            check(ChatArtifactIntent.resolve(r.messages)?.needsTopic==true)
            val (question,c1,f1)=run(r){_,_,_,_->error("bare capability question called paid model")}
            val msg=question.thread.messages.last()
            check(c1==0&&f1==0&&question.committed&&question.failure==null&&msg.awaitingArtifactFormat=="docx"&&msg.chatArtifact==null&&msg.answerPassport==null)
            check(msg.text.contains("На какую тему"))
            val c=store.getChat(question.chatId)!!.copy(draft="Доклад о воде")
            val next=req(c)
            check(ChatArtifactIntent.resolve(next.messages)?.format==ArtifactFormat.DOCX&&ChatArtifactIntent.resolve(next.messages)?.needsTopic==false)
            val (done,c2,f2)=run(next){_,_,messages,delta->
                check(messages.last().text.contains("DOCX")&&messages.last().text.contains("Доклад о воде"))
                delta(fileEnvelope("water.docx","Мини-доклад о воде"))
            }
            check(c2==1&&f2==1&&done.chatId==question.chatId&&done.thread.messages.last().awaitingArtifactFormat==null)
            val artifact=checkNotNull(done.thread.messages.last().chatArtifact)
            check(artifact.format=="docx"&&ChatArtifact.materialize(ctx,artifact).file.readBytes().take(2)==listOf<Byte>(0x50,0x4b))
        }
        test("malformed/file-path claim, cancelled partial and web-sourced real DOCX do not create or display raw model envelopes; no automatic retry"){
            val badResponses=listOf(fileEnvelope("../escape.txt"),"Файл создан.",fileEnvelope()+" trailing")
            badResponses.forEach{bad->
                val (out,calls,files)=run(req()){_,_,_,delta->delta(bad)}
                check(calls==1&&files==0&&out.committed&&out.failure!=null&&out.text.isEmpty()&&out.thread.messages.none{it.chatArtifact!=null})
                check(out.thread.messages.none{it.role=="assistant"}&&"{\"kind\"" !in out.text)
            }
            val (stopped,cs,fs)=run(req()){_,job,_,delta->delta(fileEnvelope().take(17));job.call.cancel();job.call.check()}
            check(cs==1&&fs==0&&stopped.stopped&&stopped.text.isEmpty()&&stopped.thread.messages.none{it.chatArtifact!=null})
            // Explicit web mode retains the file protocol instead of forcing Work.
            val web=req(ChatThread(title="Document with search",draft="Сделай доклад о фотосинтезе и оформи в ворде"),mode=ResearchMode.WEB)
            // The former [1] fixture predates receipt-bound citations. Keep it as
            // a negative, without weakening product validation or the frozen gate.
            val (unbound,uc,uf)=run(web){_,_,messages,delta->
                check(messages.last().text.contains("Photosynthesis uses light."))
                delta("```spark-document report.docx\n# Фотосинтез\n\nЭнергия света используется растениями. [1]\n```")
            }
            check(uc==1&&uf==0&&unbound.failure!=null&&unbound.thread.messages.none{it.chatArtifact!=null})
            val validWeb=req(ChatThread(title="Document with bound search",draft=web.thread.draft),mode=ResearchMode.WEB)
            val source=WebSource("Public source","https://public.example.org/photosynthesis","Photosynthesis uses light.")
            val citation=WebCitationEvidence.marker(source)
            val (done,cc,fc)=run(validWeb){_,_,messages,delta->
                check(messages.last().text.contains("Spark local file capability"))
                check(messages.last().text.contains("Photosynthesis uses light."))
                check(messages.last().text.contains(citation))
                delta("```spark-document report.docx\n# Фотосинтез\n\nЭнергия света используется растениями. $citation\n```")
            }
            check(cc==1&&fc==1&&done.failure==null&&done.text=="Создан файл «report.docx».")
            val fromDisk=checkNotNull(ChatStore(ctx).getChat(done.chatId)!!.messages.last().chatArtifact)
            java.util.zip.ZipFile(ChatArtifact.materialize(ctx,fromDisk).file).use{zip->
                val xml=zip.getInputStream(zip.getEntry("word/document.xml")).bufferedReader().readText()
                check("Энергия света используется растениями." in xml&&source.url in xml&&citation !in xml)
            }
        }
        println("$groups quick chat artifact generation groups passed (production runner/local ArtifactStore; mock model, no network)")
    }finally{home.deleteRecursively()}
}
