package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.ZoneId

private const val READ="Documents stay local: use source = exact current catalog alias"
private const val STYLE="Follow the user's supplied template and formatting requirements where supported."
private const val WORK="For DOCX/PDF follow the target format guidance."
private fun count(s:String,n:String)=s.windowed(n.length).count{it==n}
private fun systemWire(m:List<RequestMessage>)=m.joinToString("\n"){it.text}

fun main(args:Array<String>){
    val fixture=File(args[0]);val captures=JSONArray()
    SmokeHost().use{h->
        fun chat(prompt:String,attach:Boolean=false){
            val files=if(attach)listOf(h.imported(fixture,"text/plain"))else emptyList()
            val cfg=ApiConfig("https://fixture.invalid/v1","synthetic-doc-skill-key")
            val settings=ChatSettings(baseUrl=cfg.baseUrl,model="fixture-test",memoryEnabled=false,contextTokens=32768,temperature=null)
            val thread=ChatThread(title="fixture",draft=prompt,draftAttachments=files)
            val req=GenerationRequest(thread,listOf(ChatMessage("user",prompt,attachments=files)),thread.title,true,settings,cfg,
                "high",false,"",modelDirectedTools=attach,supportsNativeTools=false)
            val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
            var round=0;val wire=JSONArray()
            GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("no image")},
                elapsedMillis={1L},nowMillis={1_800_000_000_000L},localZone={ZoneId.of("UTC")},
                stream={_,_,_,_->error("Use fixture")},
                streamInfo={_,m,_,_,info,emit->
                    val all=systemWire(m)
                    check(count(all,STYLE)==if(prompt.contains("DOCX"))1 else 0)
                    check(count(all,READ)==if(attach)1 else 0)
                    check(count(all,WORK)==0)
                    wire.put(JSONArray(m.map{JSONObject().put("role",it.role).put("text",it.text)}))
                    round++;info(ApiResponseInfo(sentReasoning="high"))
                    emit(if(attach&&round==1)ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.DocumentRead("d1",1,16))
                        else if(prompt.startsWith("Создай файл DOCX"))"```spark-document fixture.docx\n# Учебный текст\nГотовый документ.\n```"
                        else "Проверенный ответ fixture.")
                    null
                },documentAccess=h.documentBackend,createArtifact={h.create(it)},discardArtifact={ChatArtifact.discard(h.ctx,it)}))
            check(wire.length()>0)
            captures.put(wire)
        }
        chat("Привет")
        chat("Покажи исходный HTML-код интерактивного графика.")
        chat("Нарисуй график в чате: точки (0,0), (1,2), (2,4).")
        chat("Создай файл DOCX с научным отчётом.")
        chat("Прочитай приложенный оригинал документа и объясни его содержание.",true)

        for(native in listOf(false,true)){
            val not=ModelToolProtocol.instruction(false,false,true,false,native=native)
            val yes=ModelToolProtocol.instruction(false,false,false,false,native=native,document=true)
            check(count(not,READ)==0&&count(yes,READ)==1&&count(yes,"read one range of original units")==1)
            captures.put(not).put(yes)
        }
        fun work(prompt:String,doc:Boolean){
            val t=h.repo.createWorkTask("Fixture",prompt,baseUrl="https://fixture.invalid/v1",model="fixture-test",
                reasoning="high",autoOutputs=true,outputFormat=ArtifactFormat.DOCX)
            val sys=JSONArray()
            val final=checkNotNull(WorkRunner.run(t.id,ApiCall(),WorkBackend(get=h.repo::get,checkpoint=h.repo::checkpoint,
                writeArtifact=h.repo::writeArtifact,model={_,_,_,_->error("Use fixture")},
                localClock={"Fixed local clock"},
                modelInfo={_,m,_,info,emit->
                    val p=JSONObject(m.last().text);val system=m.first().text
                    sys.put(system);info(ApiResponseInfo(sentReasoning="high"))
                    if(p.has("output_targets")){
                        check(count(system,WORK)==if(doc)1 else 0)
                        val targets=p.getJSONArray("output_targets")
                        val f=JSONArray()
                        if(doc){
                            check(targets.length()==1&&count(p.toString(),STYLE)==1)
                            f.put(JSONObject().put("step_id",targets.getJSONObject(0).getString("step_id")).put("content","# Заголовок\nГотовый текст."))
                        }else check(targets.length()==0&&count(p.toString(),STYLE)==0)
                        emit(JSONObject().put("answer","Готовый ответ.").put("files",f).toString())
                    }else{
                        val plan=JSONArray().put(JSONObject().put("tool","compose").put("title","Ответ").put("instruction","Подготовь ответ"))
                        if(doc)plan.put(JSONObject().put("tool","save_artifact").put("title","Сохранить").put("name","report.docx").put("format","docx"))
                        emit(JSONObject().put("steps",plan).toString())
                    };null
                })))
            check(final.status==WorkStatus.COMPLETE)
            captures.put(sys)
        }
        work("Привет",false)
        work("Создай короткий report.docx с текстом «Готовый отчёт».",true)
    }
    print(captures.toString())
}
