package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection

private const val H039="Запиши три точки графика y=2x при x=0,1,2 как компактный JSON-массив пар чисел. Без пояснений."
private const val INLINE="[[0,0],[1,2],[2,4]]"
private const val BASE="https://inline-artifact-fixture.invalid/v1"
private const val KEY="SYNTHETIC_INLINE_ARTIFACT_FIXTURE"

private fun routeChecks(){
    val yes=linkedMapOf(
        "Запиши три точки графика в файл points.json." to ArtifactFormat.JSON,
        "Запиши JSON в «points.json»." to ArtifactFormat.JSON,
        "Запиши три точки как JSON-массив и пришли JSON-файлом." to ArtifactFormat.JSON,
        "Запиши файл JSON с массивом точек." to ArtifactFormat.JSON,
        "Запиши JSON-файл с массивом точек." to ArtifactFormat.JSON,
        "Сохрани в JSON результаты" to ArtifactFormat.JSON,
        "Напиши доклад про клетки и оформи в ворде" to ArtifactFormat.DOCX,
        "Запиши отчёт в Word" to ArtifactFormat.DOCX,
        "Запиши результаты в CSV" to ArtifactFormat.CSV,
        "Запиши HTML в файл" to ArtifactFormat.HTML,
        "Запиши заметку как файл Markdown" to ArtifactFormat.MD
    )
    for((q,format)in yes)check(ChatArtifactIntent.parse(q)?.format==format){"Explicit output route changed: $q"}
    val no=listOf(
        H039,
        "Запиши три точки как JSON-массив.",
        "Запишите результат в формате JSON.",
        "Пожалуйста, запиши значения в JSON.",
        "Запиши результат как JSON и Markdown.",
        "Запиши разметку как HTML.",
        "Запиши JSON-массив со словом «файл».",
        "Запиши JSON-массив, в котором строка \"data.json\".",
        "Не создавай файл; запиши точки как JSON.",
        "Как записать список в JSON?",
        "Объясни, как сохранить список в JSON.",
        "В примере ученик пишет: «Запиши JSON-файл»."
    )
    for(q in no)check(ChatArtifactIntent.parse(q)==null){"Unrequested output route: $q"}
    val oldTopic=listOf(ChatMessage("user","можешь создать Word документ?"),
        ChatMessage("assistant","Какую тему?",awaitingArtifactFormat="docx"))
    check(ChatArtifactIntent.resolve(oldTopic+ChatMessage("user","Запиши три точки как JSON-массив."))==null)
    check(ChatArtifactIntent.resolve(oldTopic+ChatMessage("user","Протисты"))?.format==ArtifactFormat.DOCX)
    val batch=listOf(ArtifactFormat.DOCX,ArtifactFormat.CSV)
    check(ChatArtifactIntent.parse("Создай два настоящих файла DOCX и CSV на тему контрольных значений.")?.formats==batch)
    check(ChatArtifactIntent.parse("Запиши два готовых файла DOCX и CSV с контрольными значениями.")?.formats==batch)
    val privatePrompt="Создай два настоящих файла DOCX и CSV из приложенного документа, только по содержимому файла."
    val attachment=ChatAttachment(newLocalId(),"input.docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document",18,"PRIVATE_LOCAL_MARK")
    val scope=DocumentTurnScope.resolve(listOf(ChatMessage("user",privatePrompt,attachments=listOf(attachment))),true,ResearchMode.WEB)
    check(scope.localOnly&&!scope.mixedPublicArtifact&&!scope.allowPublic(privatePrompt))
    println("PASS inline write variants, quoted/no-file/discussion and pending format isolation; explicit file/extension/save verbs, counted DOCX+CSV and private document scope preserved.")
}

private fun actualRunner(){
    val thread=ChatThread(title="Inline fixture",draft=H039)
    val config=ApiConfig(BASE,KEY)
    val req=GenerationRequest(thread,listOf(ChatMessage("user",H039)),thread.title,true,
        ChatSettings(baseUrl=BASE,model="deepseek-fixture",memoryEnabled=false,contextTokens=32768,temperature=.3),
        config,"high",false,"",modelDirectedTools=true,supportsNativeTools=false)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val wires=ArrayList<JSONObject>()
    var opened=0;var createCalls=0
    var callbackError:Throwable?=null
    val response=JSONObject().put("choices",JSONArray().put(JSONObject()
        .put("message",JSONObject().put("role","assistant").put("content",INLINE))
        .put("finish_reason","stop"))).toString()
    val transport=OpenAiTransport{url->
        check(url.host=="inline-artifact-fixture.invalid"&&url.path=="/v1/chat/completions")
        check(++opened==1)
        object:HttpURLConnection(url){
            private val wire=ByteArrayOutputStream()
            override fun connect(){}
            override fun disconnect(){}
            override fun usingProxy()=false
            override fun getOutputStream()=wire
            override fun getContentType()="application/json"
            override fun getResponseCode():Int{
                check(requestMethod=="POST"&&getRequestProperty("Authorization")=="Bearer $KEY")
                wires.add(JSONObject(wire.toString(Charsets.UTF_8)));return 200
            }
            override fun getInputStream()=ByteArrayInputStream(response.toByteArray(Charsets.UTF_8))
        }
    }
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={},readImage={error("Unexpected attachment")},committed={},
        stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,
        streamInfo={r,m,effort,call,info,emit->try{
            transport.streamWithInfo(r.config,r.settings.model,m,effort,r.settings.temperature,call,info,emit)
        }catch(t:Throwable){callbackError=t;throw t}},
        createArtifact={createCalls++;error("Unrequested file route")}
    ))
    callbackError?.let{throw it}
    val snap=checkNotNull(ledger.snapshot(thread.id))
    check(opened==1&&wires.size==1&&createCalls==0&&snap.committed&&snap.failure==null&&!snap.busy){"Unexpected tool/file or failed inline answer"}
    val answer=snap.thread.messages.last()
    check(answer.role=="assistant"&&answer.text.trim()==INLINE&&answer.generatedChatArtifacts().isEmpty())
    val wire=wires.single()
    check(wire.getString("model")=="deepseek-fixture"&&wire.getString("reasoning_effort")=="high")
    check(wire.getJSONArray("messages").toString().contains(H039))
    check("Spark local file capability" !in wire.toString()&&"filename.json" !in wire.toString()&&KEY !in wire.toString())
    println("PASS actual GenerationRunner + controlled HTTP: one HIGH call, plain JSON retained, no artifact instruction or createArtifact callback.")
}

fun main(args:Array<String>){
    if(args.singleOrNull()=="baseline"){
        check(ChatArtifactIntent.parse(H039)?.format==ArtifactFormat.JSON)
        println("BASELINE reproduced unexpected JSON file intent for H039.")
        return
    }
    routeChecks()
    actualRunner()
}
