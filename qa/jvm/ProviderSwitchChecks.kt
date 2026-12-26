package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import javax.crypto.KeyGenerator

private object ProviderNoExternal:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no resolver")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no resolver")
    override fun openInputStream(uri:Uri):InputStream?=error("no resolver")
}
private class ProviderFixture(url:URL,private val body:String):HttpURLConnection(url){
    val sent=ByteArrayOutputStream()
    private val requestHeaders=mutableMapOf<String,String>()
    override fun connect(){}
    override fun disconnect(){}
    override fun usingProxy()=false
    override fun getResponseCode()=200
    override fun getContentType()="application/json"
    override fun getInputStream()=ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
    override fun getOutputStream()=sent
    override fun setRequestProperty(key:String,value:String){requestHeaders[key]=value}
    override fun getRequestProperty(key:String):String?=requestHeaders[key]
}

fun main(){
    val a=ModelProvider.LACHUGA.baseUrl;val b=ModelProvider.TOOKEN.baseUrl
    val fakeA="synthetic-test-lachuga-A";val fakeB="synthetic-test-tooken-B"
    val root=Files.createTempDirectory("spark-provider-checks").toFile()
    try{
        val ctx=Context(File(root,"no_backup").apply{mkdirs()},File(root,"cache").apply{mkdirs()},ProviderNoExternal)
        val encryption=KeyGenerator.getInstance("AES").apply{init(256)}.generateKey()
        fun store()=ChatStore(ctx,encryption)
        val db=store();val first=db.settings().copy(baseUrl=a,model="deepseek-v4.1-flash-1214",reasoning="high",temperature=0.25,systemPrompt="fixture global",contextTokens=32768)
        db.saveSettings(first)
        // Real historical ciphertext with the same AES/GCM key and AAD; no Android Keystore assumption on JVM.
        val legacy=ScopedCredentials.encrypt(a,fakeA,encryption)
        val file=File(ctx.noBackupFilesDir,"lumen_local_v1/credential.json")
        file.writeText(legacy.toString())
        check(db.apiKeyFor(a)==fakeA&&db.apiKeyFor("$a/")==fakeA&&db.apiKeyFor(b).isEmpty())
        val target=db.connectionSettingsFor(b)
        check(target.baseUrl==b&&target.model=="gpt-6.2-sol"&&target.reasoning.isEmpty()&&target.temperature==null&&target.systemPrompt==first.systemPrompt&&target.contextTokens==32768)
        db.saveApiKeyFor(b,fakeB)
        val migrated=JSONObject(file.readText())
        check(migrated.getInt("version")==2&&migrated.getJSONObject("records").getJSONObject(a).toString()==legacy.toString())
        check(db.apiKeyFor(a)==fakeA&&db.apiKeyFor(b)==fakeB&&db.apiKey()==fakeA)
        // Interrupt the settings write after the second key has been durably saved.
        val blocked=File(ctx.noBackupFilesDir,"lumen_local_v1/settings.json.new")
        check(blocked.mkdir())
        check(runCatching{db.saveSettings(target)}.isFailure)
        check(store().settings()==first&&store().apiKey()==fakeA&&store().apiKeyFor(b)==fakeB)
        check(blocked.delete())
        // Persist a different endpoint and model/effort; switching only affects the foreground selection.
        db.saveSettings(target.copy(model="gpt-6.3-astra",reasoning="max",temperature=0.7))
        check(store().apiKey()==fakeB&&store().apiKeyFor(a)==fakeA)
        val frozen=ApiConfig(a,db.apiKeyFor(a));check(frozen.baseUrl==a&&frozen.apiKey==fakeA)
        val back=store().connectionSettingsFor(a);check(back==first)
        store().saveSettings(back)
        val again=store().connectionSettingsFor(b);check(again.model=="gpt-6.3-astra"&&again.reasoning=="max"&&again.temperature==0.7)
        check(!file.readText().contains(fakeA)&&!file.readText().contains(fakeB))
        check(!File(ctx.noBackupFilesDir,"lumen_local_v1/settings.json").readText().contains(fakeA))
        println("PASS legacy AES/GCM ciphertext preserved byte-for-byte, independent keys and per-endpoint model/effort/temperature survive reopen")
        db.saveApiKeyFor(b,"");check(store().apiKeyFor(b).isEmpty()&&store().apiKeyFor(a)==fakeA)
        db.saveApiKeyFor(b,fakeB);db.saveApiKeyFor(a,"");check(store().apiKeyFor(a).isEmpty()&&store().apiKeyFor(b)==fakeB)
        // A scope label altered to a sibling URL still fails authenticated decryption.
        val swapped=ScopedCredentials.encrypt(b,fakeB,encryption).put("scope",a)
        check(runCatching{ScopedCredentials.decrypt(swapped,a,encryption)}.isFailure)
        val broken=JSONObject(file.readText());broken.getJSONObject("records").put(a,swapped);file.writeText(broken.toString())
        check(db.apiKeyFor(a).isEmpty()&&db.apiKeyFor(b)==fakeB)
        val corrupt="not-json";file.writeText(corrupt)
        check(db.apiKeyFor(b).isEmpty()&&runCatching{db.saveApiKeyFor(a,fakeA)}.isFailure&&file.readText()==corrupt)
        println("PASS selected deletion cannot delete or resurrect sibling key; cross-scope AAD and corrupted envelope fail closed")
    }finally{root.deleteRecursively()}

    val preset=TookenCatalog.models(b);check(preset.size==17&&preset.map{it.id}.distinct().size==17)
    check(preset.all{it.supportsTools==null&&it.supportsImages==null&&it.contextWindow==1000000})
    check(preset.single{it.id=="gemini-4-hydrogen"}.outputLimit==32768&&preset.single{it.id=="qwen3.8-flash"}.outputLimit==131072)
    check(TookenCatalog.models(a).isEmpty()&&TookenCatalog.models("https://tooken.club.invalid/v1").isEmpty())
    fun levels(base:String,id:String)=ReasoningProfiles.choices(base,ModelInfo(id)).map{it.id}
    check(levels(b,"gpt-6.3-astra")==listOf("","low","medium","high","xhigh","max"))
    check(levels(b,"gpt-6.1-terra")==listOf("","none","low","medium","high","xhigh","max"))
    check(levels(b,"gpt-6-luna")==listOf("","none","low","medium","high","xhigh"))
    check(levels(b,"deepseek/deepseek-v4.1-flash-1214-uncensored")==listOf("","low","high","max"))
    check(levels(b,"deepseek-v4-pro")==listOf("")&&levels(b,"glm-5.3")==listOf(""))
    check(ReasoningProfiles.choices(b,ModelInfo("minimax-m3.1-flash-preview"),true).map{it.id}==listOf(""))
    check(levels(a,"gpt-6.3-astra")==listOf("","low","medium","high","xhigh"))
    check(ReasoningProfiles.choices(b,ModelInfo("gpt-6.3-astra")).last().source==ReasoningSource.PROFILE)
    println("PASS exact 17 supplied model IDs, provider-specific advisory variants/limits, no invented options or capability confirmation")

    val metadata="""{"data":[{"id":"gpt-6.3-astra","variants":[{"id":"max","body":{"reasoning_effort":"max"}},{"id":"high","body":{"reasoning_effort":"high","other_required":true}}],"limit":{"context":900000,"output":100000},"capabilities":{"input":["text","image"],"tools":true,"reasoning":{"supported":true}}},{"id":"gpt-6.2-sol","capabilities":{"tools":false,"input":["text"],"reasoning":{"supported":false}}},{"id":"claude-opus-5-6","variants":[]},{"id":"deepseek/deepseek-v4.1-flash-1214-uncensored"}]}"""
    val requests=mutableListOf<ProviderFixture>()
    val api=OpenAiTransport{url->ProviderFixture(url,if(url.path.endsWith("/models"))metadata else """{"choices":[{"message":{"content":"OK"},"finish_reason":"stop"}]}""").also{requests+=it}}
    val actual=api.listModels(ApiConfig(b,fakeB));check(requests.single().url.toString()=="$b/models"&&requests.single().getRequestProperty("Authorization")=="Bearer $fakeB")
    val astra=actual.single{it.id=="gpt-6.3-astra"};check(astra.supportsTools==true&&astra.supportsImages==true&&astra.contextWindow==900000&&astra.outputLimit==100000)
    check(ReasoningProfiles.choices(b,astra).map{it.id}==listOf("","max")&&ReasoningProfiles.choices(b,astra).last().source==ReasoningSource.DECLARED)
    val sol=actual.single{it.id=="gpt-6.2-sol"};check(sol.supportsImages==false&&sol.supportsTools==false&&ReasoningProfiles.choices(b,sol).map{it.id}==listOf(""))
    check(ReasoningProfiles.choices(b,actual.single{it.id=="claude-opus-5-6"},true).map{it.id}==listOf(""))
    check(actual.last().id=="deepseek/deepseek-v4.1-flash-1214-uncensored"&&actual.last().supportsTools==null)
    val lachuga=api.listModels(ApiConfig(a,fakeA));check(requests.last().url.toString()=="$a/models"&&requests.last().getRequestProperty("Authorization")=="Bearer $fakeA")
    val lachugaAstra=lachuga.single{it.id=="gpt-6.3-astra"}
    check(lachugaAstra.supportsTools==null&&lachugaAstra.supportsImages==null&&lachugaAstra.contextWindow==null&&!lachugaAstra.reasoningEffortsDeclared)
    check(ReasoningProfiles.choices(a,lachugaAstra).map{it.id}==listOf("","low","medium","high","xhigh"))
    val plain=listOf(RequestMessage("user","Say OK"))
    api.stream(ApiConfig(b,fakeB),"deepseek/deepseek-v4.1-flash-1214-uncensored",plain,"high",0.25,ApiCall()){}
    var wire=JSONObject(requests.last().sent.toString("UTF-8"));check(requests.last().url.toString()=="$b/chat/completions"&&requests.last().getRequestProperty("Authorization")=="Bearer $fakeB")
    check(wire.getString("model")=="deepseek/deepseek-v4.1-flash-1214-uncensored"&&wire.getString("reasoning_effort")=="high")
    api.stream(ApiConfig(b,fakeB),"claude-opus-5-6",plain,"max",0.6,ApiCall()){}
    wire=JSONObject(requests.last().sent.toString("UTF-8"));check(wire.getString("reasoning_effort")=="max"&&!wire.has("temperature"))
    val count=requests.size;check(runCatching{api.stream(ApiConfig(b,fakeB),"minimax-m3.1-flash-preview",plain,"high",null,ApiCall()) {}}.isFailure&&requests.size==count)
    println("PASS actual OpenAiTransport fixture: distinct /models and /chat/completions URLs/keys, declared capability precedence, raw model ID, reasoning and temperature policy")
    val nativeJson="""{"choices":[{"message":{"content":"","tool_calls":[{"id":"calc_tooken","type":"function","function":{"name":"calculator","arguments":"{\"expressions\":[\"2+2\"]}"}}]},"finish_reason":"tool_calls"}]}"""
    lateinit var nativeRequest:ProviderFixture
    val nativeApi=OpenAiTransport{url->ProviderFixture(url,nativeJson).also{nativeRequest=it}}
    var calls=listOf<NativeToolCall>()
    nativeApi.streamNative(ApiConfig(b,fakeB),astra.id,plain,"max",null,ApiCall(),NativeToolMode(ModelToolProtocol.definitions(false,false,true,false)),{},{calls=it}){error("native frame surfaced as text")}
    check(calls.single().name=="calculator"&&calls.single().id=="calc_tooken")
    check(ModelToolProtocol.native(calls.single().name,calls.single().arguments)==ModelToolProtocol.Tool.Calculator(listOf("2+2")))
    val nativeWire=JSONObject(nativeRequest.sent.toString("UTF-8"));check(nativeRequest.url.toString()=="$b/chat/completions"&&nativeWire.getString("tool_choice")=="auto"&&nativeWire.getJSONArray("tools").length()==1)
    println("PASS Tooken-compatible native function call on declared capability without leaking frame or changing endpoint")
}
