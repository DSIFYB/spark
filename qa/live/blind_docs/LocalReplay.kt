package dev.lumen.chat

import java.io.File
import java.time.ZoneId
import org.json.JSONObject

/** Synthetic local-only proof that the actual app accepts a fifth valid call
 * after the observed four successful calls. Does not recreate the unknown
 * provider's fifth frame and never contacts an API. */
fun main(args:Array<String>){
    val dir=File(args.single())
    SmokeHost().use{h->
        val files=listOf("summary.docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "chain.txt" to "text/plain","protocol.docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document","measurements.csv" to "text/csv")
            .map{(n,m)->h.imported(File(dir,n),m)}
        val settings=ChatSettings(baseUrl="https://lachuga.shop/api/llm/v1",model="deepseek-v4.1-flash-1214",memoryEnabled=false,contextTokens=32768,temperature=null)
        val user="Проведи независимую проверку согласованности приложенных документов перед выпуском сводки. Сопоставь данные, правила и первичные записи по всем четырём файлам. Выдели только подтверждённые существенные несоответствия, объясни их последствия для итогового решения и предложи конкретное исправление. Приведи названия файлов и точные значения из оригиналов, на которые опирается вывод. Если данных не хватает, честно укажи это. Интернет не нужен."
        val thread=ChatThread(title="Сверка комплекта",draft=user,draftAttachments=files)
        val req=GenerationRequest(thread,listOf(ChatMessage("user",user,attachments=files)),thread.title,true,settings,ApiConfig(settings.baseUrl,"synthetic-not-an-api-key"),"high",false,"",modelDirectedTools=true,supportsNativeTools=false)
        val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        val steps=listOf(ModelToolProtocol.Tool.DocumentInspect("d1"),ModelToolProtocol.Tool.DocumentRead("d1",1,9),
            ModelToolProtocol.Tool.DocumentInspect("d3"),ModelToolProtocol.Tool.DocumentRead("d3",1,7),
            ModelToolProtocol.Tool.DocumentRead("d4",1,1),ModelToolProtocol.Tool.DocumentRead("d2",1,1))
        var round=0;val reader=h.documentBackend;val observed=mutableListOf<String>()
        val doc=DocumentToolProtocol.Backend({a->observed+="inspect:${a.name}";reader.describe(a)},
            {a,b,c->observed+="read:${a.name}";reader.read(a,b,c)},{a,b,c->reader.search(a,b,c)})
        GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
            stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,localZone={ZoneId.of("Asia/Yekaterinburg")},
            streamInfo={_,m,_,_,info,emit->
                round++;info(ApiResponseInfo(sentReasoning="high"))
                val remaining=m.asSequence().filter{it.role=="system"}.flatMap{Regex("Remaining local document tool calls: ([0-9]+)").findAll(it.text)}.lastOrNull()?.groupValues?.get(1)
                val response=if(round<=steps.size)ModelToolProtocol.fallbackText(steps[round-1]) else "Локальный проверочный ответ."
                println("REPLAY round=$round remaining=$remaining frame=$response")
                emit(response);null
            },documentAccess=doc,createArtifact={error("No artifact requested")},discardArtifact={ChatArtifact.discard(h.ctx,it)}))
        val s=checkNotNull(ledger.snapshot(thread.id))
        val result=JSONObject().put("rounds",round).put("observed",observed).put("committed",s.committed).put("failure",s.failure?:JSONObject.NULL)
        println("LOCAL_ONLY_REPLAY_RESULT $result")
        check(s.committed&&s.failure==null&&round==7&&observed==listOf("inspect:summary.docx","read:summary.docx","inspect:protocol.docx","read:protocol.docx","read:measurements.csv","read:chain.txt"))
    }
}
