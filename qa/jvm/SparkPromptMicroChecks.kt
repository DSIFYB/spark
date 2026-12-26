package dev.lumen.chat

private data class Offer(
    val weather:Boolean=false,val search:Boolean=false,val calculator:Boolean=false,val route:Boolean=false,
    val localAction:String?=null,val pageRead:Boolean=false,val explicitPage:Boolean=false,
    val document:Boolean=false,val workspace:Boolean=false
) {
    fun prompt(native:Boolean=false)=ModelToolProtocol.instruction(
        weather,search,calculator,route,localAction,native,pageRead,explicitPage,document,workspace)
    fun definitions()=ModelToolProtocol.definitions(
        weather,search,calculator,route,localAction,pageRead,document,workspace)
}

fun main(args:Array<String>){
    val base=listOf(ChatMessage("system","User settings and project rules","system",0),ChatMessage("user","Actual request"))
    val prepared=PreparedContext(base,base.sumOf(ContextBuilder::estimate),0,"")
    val public=Offer(weather=true,search=true,calculator=true,route=true)
    val agent=public.copy(localAction="profile_fact",pageRead=true)
    val doc=Offer(document=true,calculator=true)
    val work=public.copy(workspace=true)
    fun sampleText(offer:Offer?,native:Boolean=false,permanent:Boolean=false,artifact:Boolean=false):String{
        val hint=SparkHarnessInstructions.chat(prepared,8192,offer!=null,permanent,artifact)
            .messages.first().text.removePrefix(base.first().text+"\n\n")
        return listOfNotNull(offer?.prompt(native),hint).joinToString("\n\n")
    }
    val cases=linkedMapOf(
        "chat/plain" to sampleText(null),
        "chat/calculator/fallback" to sampleText(Offer(calculator=true)),
        "chat/public/native" to sampleText(public,true),
        "chat/public/fallback" to sampleText(public),
        "agent/public/native" to sampleText(agent,true,true),
        "documents/local/fallback" to sampleText(doc,artifact=true),
        "chat/workspace/native" to sampleText(work,true)
    )
    val compose=listOf(RequestMessage("system","Supplied output protocol"),RequestMessage("user","Task and local evidence"))
    for(phase in SparkHarnessInstructions.WorkPhase.entries)
        cases["work/${phase.name.lowercase()}"]=SparkHarnessInstructions.work(compose,phase,2048)
            .first().text.removePrefix(compose.first().text+"\n\n")
    if(args.singleOrNull()=="--measure"){
        for((label,value) in cases) println("$label\t${value.length}\t${value.toByteArray().size}\t${ContextBuilder.estimate(ChatMessage("system",value))}")
        return
    }

    val samples=listOf(
        Offer(weather=true) to "weather",
        Offer(route=true) to "route",
        Offer(search=true) to "search",
        Offer(calculator=true) to "calculator",
        Offer(localAction="profile_fact") to "agent_action",
        Offer(pageRead=true,explicitPage=true) to "read_page",
        Offer(document=true) to "document_read",
        Offer(workspace=true) to "workspace_task",
        public to "calculator"
    )
    for((offer,name) in samples){
        val fallback=offer.prompt()
        val sampleJson=fallback.substringAfter("\n"+ModelToolProtocol.MARKER+"\n","").lineSequence().first()
        check(sampleJson.isNotBlank()) { "No sample for $name" }
        val gate=ModelToolProtocol.ResponseGate()
        check(gate.accept(ModelToolProtocol.MARKER+"\n"+sampleJson).isEmpty())
        val frame=(gate.finish() as ModelToolProtocol.Reply.Call).tool
        val schema=offer.definitions()
        val offered=(0 until schema.length()).map{schema.getJSONObject(it).getJSONObject("function").getString("name")}
        check(org.json.JSONObject(sampleJson).getString("tool")==name&&name in offered)
        if(name=="read_page")check(frame==ModelToolProtocol.Tool.ReadPage("user"))
        check(ModelToolProtocol.MARKER !in offer.prompt(native=true))
    }
    val searchPageOnly=Offer(pageRead=true).prompt()
    check("exact page_id" in searchPageOnly&&"\"tool\"" !in searchPageOnly)
    check("No tools are available" in Offer().prompt()&&ModelToolProtocol.MARKER !in Offer().prompt())
    println("PASS: native instructions have no fallback frame, fallback samples are from actually offered tools and stay hidden")

    val documentOnly=Offer(document=true).prompt()
    check("Documents stay local" in documentOnly&&"partial coverage" in documentOnly&&"next_start" in documentOnly)
    check(listOf("weather:","route:","read_page:","workspace_task:","agent_action:").none{it in documentOnly})
    val searchOnly=Offer(search=true).prompt()
    check("current request" in searchOnly&&"private data, attachments or history" in searchOnly)
    check("real tool results" in searchOnly&&"Don't repeat failed calls unchanged" in searchOnly)
    println("PASS: scoped capability, real receipt, document and public search boundaries retained")
}
