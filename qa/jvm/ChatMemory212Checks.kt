package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object NoExternalMemoryRead:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external files")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external files")
    override fun openInputStream(uri:Uri):InputStream?=error("no external files")
}
fun main(){
    val home=Files.createTempDirectory("spark212-memory").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoExternalMemoryRead)
    val endpoint="https://memory-fixture.invalid/v1"
    val store=ChatStore(ctx)
    store.saveSettings(store.settings().copy(baseUrl=endpoint,memoryEnabled=true,model="fixture"))
    val agent=store.getOrCreateAgentProfile()
    val city=WeatherCity(80,"Бузулук","Оренбургская область","Россия",52.78,52.26,86000,"PPLA2","RU")
    val wrong=city.copy(id=81,region="Волгоградская область")
    val sample=WeatherForecast(city,1000L,"2026-12-23T12:15",1.0,-2.0,3,80.0,10.0,-3.0,2.0,10.0,"Asia/Yekaterinburg")
    var modelCalls=0
    var captured=emptyList<RequestMessage>()
    val geoQueries=mutableListOf<String>()
    fun run(id:String,text:String,consume:Boolean=true):GenerationSnapshot{
        val thread=store.getChat(id)!!.let{if(consume)it.copy(draft=text)else it}
        val messages=if(consume)thread.messages+ChatMessage("user",text)else thread.messages.take(1)
        val memory=if(thread.temporary)"" else store.requestMemoryFor(endpoint,id).context
        val req=GenerationRequest(thread,messages,thread.title,consume,
            store.settings().copy(memoryEnabled=!thread.temporary),ApiConfig(endpoint,""),
            null,true,memory,projectScope=thread.projectId,
            memoryEndpoint=endpoint,modelDirectedTools=true)
        val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        GenerationRunner.run(ledger,job,GenerationBackend(
            save=store::saveChat,readImage={error("no attachments")},committed={},
            stream={_,out,_,delta->captured=out;modelCalls++;delta("Ответ модели.");null},elapsedMillis={100L},
            agentAction={command,r,call,progress->
                val actual=AgentLocalActions.execute(ctx,store,r,command,call,progress)
                GenerationToolResult(actual.text,weatherCard=actual.weatherCard,failed=!actual.successful)
            },
            tool={intent,_,_->
                val notes=if(isPermanentAgent(thread))store.agentMemoryFor(endpoint).contextText() else store.chatContextMemoryFor(endpoint,id)
                val resolved=ChatRememberPolicy.weather((intent as DirectToolIntent.Weather).intent,notes)
                val actual=WeatherChatTool.resolve(resolved,null,{geoQueries+=it;listOf(wrong,city)},{sample.copy(city=it)})
                GenerationToolResult(actual.text,weatherCard=actual.card,awaitingWeatherCity=actual is WeatherChatResult.Clarify)
            }))
        return ledger.snapshot(id)!!
    }
    try{
        check(run(agent.chatId,"Погода в Бузулуке, Оренбургская область, Россия").thread.messages.last().weatherCard?.location==city.label)
        val prior=store.getChat(agent.chatId)!!.messages
        check(ChatRememberPolicy.weatherFromHistory(WeatherIntent.parse("погода в Бузулуке")!!,"",prior).qualifiers.contains("Оренбургская область"))
        check(ChatRememberPolicy.weatherFromHistory(WeatherIntent.parse("погода в Бузулуке")!!,"",listOf(ChatMessage("assistant","Бузулук, Оренбургская область"))).qualifiers.isEmpty())
        val saveCity=run(agent.chatId,"запомни город")
        check(saveCity.committed&&saveCity.failure==null&&city.label in saveCity.text&&modelCalls==0)
        val restart=ChatStore(ctx)
        check(ChatRememberPolicy.rememberedCity(restart.agentMemoryFor(endpoint).contextText())?.second?.contains("Оренбургская область")==true)
        val forecast=run(agent.chatId,"погода в Бузулуке")
        check(forecast.thread.messages.last().weatherCard?.location==city.label&&modelCalls==0)
        check(geoQueries.all{it=="Бузулук"})
        val notes=restart.agentMemoryFor(endpoint).contextText()
        check(ChatRememberPolicy.weather(WeatherIntent.parse("Погода в Москве")!!,notes).cityQuery=="Москва")
        check(ChatRememberPolicy.weather(WeatherIntent.parse("Погода в Бузулуке, Волгоградская область")!!,notes).qualifiers==listOf("Волгоградская область"))
        check(ChatRememberPolicy.resolve("город",listOf(ChatMessage("assistant","Запомнил: Москва, Россия")))=="")
        check(run(agent.chatId,"запомни город Москва, Россия").failure==null)
        check(run(agent.chatId,"запомни город Бузулук, Оренбургская область, Россия").failure==null)
        val saved=restart.agentMemoryFor(endpoint).entries
        check(saved.count{it.text.startsWith(ChatRememberPolicy.CITY_PREFIX)}==1)
        check(ChatRememberPolicy.rememberedCity(saved.joinToString("\n"){it.text})!!.first=="Бузулук")
        println("PASS 1 — actual Runner + store + local action remember verified city, restart, exact user weather repeat, conflict/new city and model-free durable receipt")
        val chat=store.newChat()
        val other=store.newChat()
        val project=store.newProject("Separate project")
        val projectChat=store.newChat(project.id)
        val temp=store.newTemporaryChat()
        val fact="Я изучаю генную инженерию"
        check(run(chat.id,"запомни $fact").failure==null&&modelCalls==0)
        check(run(projectChat.id,"запомни: PRIVATE_PROJECT_FACT").failure==null&&modelCalls==0)
        val restarted=ChatStore(ctx)
        check(fact in restarted.requestMemoryFor(endpoint,chat.id).context)
        check(fact !in restarted.requestMemoryFor(endpoint,other.id).context)
        check(fact !in restarted.requestMemoryFor(endpoint,agent.chatId).context)
        check("PRIVATE_PROJECT_FACT" !in restarted.requestMemoryFor(endpoint,chat.id).context)
        check(restarted.requestMemoryFor(endpoint,temp.id).context.isBlank())
        check(AgentActionIntent.resolve(temp.copy(draft="запомни: секрет"),listOf(ChatMessage("user","запомни: секрет")),true)==null)
        check(run(chat.id,"Объясни фотосинтез").failure==null&&modelCalls==1)
        check(captured.any{it.text.contains(fact)})
        check(run(chat.id,"Теперь пример").failure==null&&modelCalls==2)
        check(captured.any{it.text=="Объясни фотосинтез"}&&captured.any{it.text=="Ответ модели."})
        check(captured.none{it.text.contains("PRIVATE_PROJECT_FACT")})
        check(restarted.getChat(chat.id)!!.messages.any{it.text=="Объясни фотосинтез"})
        println("PASS 2 — ordinary/project notes durable and isolated; temporary no memory, real Runner sends saved fact and prior ordinary turns, no cross-chat/project leakage")
    }finally{home.deleteRecursively()}
}
