package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import org.json.JSONObject

private object NoProviderResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}

fun main(){
    val home=Files.createTempDirectory("spark-web-provider-settings-").toFile()
    try{
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoProviderResolver)
        var store=ChatStore(ctx)
        check(WebSearchProvider.values().map{it.id}==listOf("parallel","tavily"))
        check(store.settings().webSearchProvider==WebSearchProvider.PARALLEL)
        val chosen=ChatSettings(baseUrl="https://models.invalid/v1",model="model-fixture",reasoning="high",systemPrompt="Keep this",
            memoryEnabled=false,contextTokens=32768,temperature=0.5,theme="dark",webSearchProvider=WebSearchProvider.TAVILY)
        store.saveSettings(chosen)
        store=ChatStore(ctx);check(store.settings()==chosen)
        val path=File(ctx.noBackupFilesDir,"lumen_local_v1/settings.json")
        val exact=path.readText()
        check(JSONObject(exact).getString("webSearchProvider")=="tavily")
        check(!JSONObject(exact).has("apiKey")&&!JSONObject(exact).has("key")&&!JSONObject(exact).has("credential"))
        store.saveSettings(store.settings().copy(theme="light"))
        check(store.settings()==chosen.copy(theme="light"))
        val lookup=JSONObject(path.readText())
        for(raw in listOf<Any?>(null,"unknown","auto","TAVILY","https://untrusted.invalid",true,123)){
            val corrupt=JSONObject(lookup.toString())
            if(raw==null)corrupt.remove("webSearchProvider")else corrupt.put("webSearchProvider",raw)
            path.writeText(corrupt.toString())
            check(store.settings()==chosen.copy(theme="light",webSearchProvider=WebSearchProvider.PARALLEL))
        }
        println("PASS two exact provider IDs; default/legacy/malformed Parallel, Tavily roundtrip, unrelated settings unchanged, no credential field")

        store.saveSettings(chosen)
        val captured=store.settings()
        val repo=WorkspaceRepository(ctx)
        val old=repo.createWorkTask("Legacy default","Work request")
        val task=repo.createWorkTask("Frozen choice","Search public facts",autoOutputs=true,webSearchProvider=captured.webSearchProvider)
        check(old.webSearchProvider==WebSearchProvider.PARALLEL&&task.webSearchProvider==WebSearchProvider.TAVILY)
        store.saveSettings(chosen.copy(webSearchProvider=WebSearchProvider.PARALLEL))
        check(captured.webSearchProvider==WebSearchProvider.TAVILY&&store.settings().webSearchProvider==WebSearchProvider.PARALLEL)
        check(WorkspaceRepository(ctx).getWorkTask(task.id)==task)
        check(runCatching{repo.checkpoint(task.id,task.revision){it.copy(webSearchProvider=WebSearchProvider.PARALLEL)}}.isFailure)
        val started=checkNotNull(repo.checkpoint(task.id,task.revision){it.copy(status=WorkStatus.PLANNING)})
        val stopped=checkNotNull(repo.requestCancellation(started.id,started.revision))
        check(stopped.webSearchProvider==WebSearchProvider.TAVILY&&WorkspaceRepository(ctx).getWorkTask(task.id)==stopped)
        val oldPath=File(ctx.noBackupFilesDir,"spark_workspace_v1/tasks/${old.id}.json")
        val oldJson=JSONObject(oldPath.readText())
        for(raw in listOf<Any?>(null,"wrong","auto",true)){
            val corrupt=JSONObject(oldJson.toString())
            if(raw==null)corrupt.remove("webSearchProvider")else corrupt.put("webSearchProvider",raw)
            oldPath.writeText(corrupt.toString())
            check(repo.getWorkTask(old.id)!!.webSearchProvider==WebSearchProvider.PARALLEL)
        }
        println("PASS immutable Work provider snapshot across global setting change, stop/reopen and CAS; legacy/malformed default Parallel")

        // Model request captures the immutable selected settings when Send is pressed.
        val requestSettings=captured.copy(reasoning="medium")
        val chat=ChatThread(draft="Найди публичные сведения о Луне")
        val request=GenerationRequest(chat,listOf(ChatMessage("user",chat.draft)),chat.title,true,
            requestSettings,ApiConfig(requestSettings.baseUrl,"fixture-not-live"),null,true,"",researchMode=ResearchMode.WEB)
        val ledger=GenerationLedger();val job=ledger.begin(request)!!;check(ledger.claim(job.id)===job)
        val actual=mutableListOf<WebSearchProvider>()
        GenerationRunner.run(ledger,job,GenerationBackend(save={},readImage={error("no images")},committed={},
            stream={_,_,_,delta->delta("Публичный факт [1].");null},elapsedMillis={System.nanoTime()/1_000_000L},
            planInfo={_,messages,_,_,_,delta->check(messages.last().text==chat.draft);delta("""{"queries":["сведения о Луне"]}""");null},
            search={q,n,_->check(q=="сведения о Луне"&&n==20);actual+=job.request.settings.webSearchProvider
                listOf(WebSource("Public source","https://public.example.org/moon","Moon is a natural satellite."))}))
        val done=ledger.snapshot(chat.id)!!
        check(actual==listOf(WebSearchProvider.TAVILY)&&done.failure==null&&done.text=="Публичный факт [1].")
        check(store.settings().webSearchProvider==WebSearchProvider.PARALLEL)
        println("PASS mock real GenerationRunner uses captured request provider after global setting changed, exact public query")
    }finally{home.deleteRecursively()}
}
