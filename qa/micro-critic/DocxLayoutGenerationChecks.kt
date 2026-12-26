package dev.lumen.chat

import java.time.ZoneId
import java.util.zip.ZipFile

/** Single controlled model response, real production GenerationRunner + artifact encoder. No provider. */
fun main(){
    val style="[SPARK_DOCX_STYLE title=center body=justify first_line=1.25cm]"
    val requestText="Создай файл DOCX с заголовком Сводка и одним абзацем: Проверенный текст. Заглавие по центру, основной текст по ширине, отступ первой строки 1,25 см."
    val reply="```spark-document summary.docx\n$style\n# Сводка\n\nПроверенный текст.\n```"
    val config=ApiConfig("https://fixture.invalid/v1","synthetic-style-fixture")
    val settings=ChatSettings(baseUrl=config.baseUrl,model="fixture",memoryEnabled=false,contextTokens=32768)
    val thread=ChatThread(title="fixture",draft=requestText)
    val req=GenerationRequest(thread,listOf(ChatMessage("user",requestText)),thread.title,true,settings,config,"high",false,"",
        modelDirectedTools=true,supportsNativeTools=false)
    check(ChatArtifactIntent.parse(requestText)?.format==ArtifactFormat.DOCX)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    var calls=0
    var creations=0
    SmokeHost().use{h->
        GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("unexpected image")},
            stream={_,_,_,_->error("unexpected transport")},elapsedMillis=System::currentTimeMillis,localZone={ZoneId.of("Asia/Yekaterinburg")},
            streamInfo={_,msgs,effort,_,info,emit->
                calls++;check(calls==1&&effort=="high")
                check(msgs.any{style in it.text}){"DOCX instruction absent on actual generation path"}
                info(ApiResponseInfo(sentReasoning="high"))
                reply.chunked(13).forEach(emit);null
            },calculatorAvailable={false},
            createArtifact={draft->creations++;h.create(draft)},discardArtifact={ChatArtifact.discard(h.ctx,it)}))
        val s=checkNotNull(ledger.snapshot(thread.id))
        check(s.committed&&s.failure==null&&calls==1&&creations==1)
        val message=s.thread.messages.last{it.role=="assistant"}
        val artifact=message.generatedChatArtifacts().single()
        check(artifact.content.startsWith(style+"\n")&&style !in message.text)
        val file=h.materialize(artifact)
        ZipFile(file).use{zip->
            val xml=zip.getInputStream(zip.getEntry("word/document.xml")).bufferedReader().use{it.readText()}
            check("SPARK_DOCX_STYLE" !in xml)
            check("<w:jc w:val=\"center\"/>" in xml)
            check("<w:jc w:val=\"both\"/>" in xml)
            check("<w:ind w:firstLine=\"709\"/>" in xml)
            check("Сводка" in xml&&"Проверенный текст." in xml)
        }
    }
    println("PASS actual GenerationRunner requested DOCX guidance, one model fixture, one committed real artifact with 3 exact Word properties and no metadata in visible body")
}
