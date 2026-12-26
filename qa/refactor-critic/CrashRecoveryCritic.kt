package dev.lumen.chat

import java.io.File

/** Real host process loss deliberately bypasses GenerationRunner.finally.
 * The supplied provider is controlled; no device or real provider is used. */
private const val ENDPOINT = "https://checkpoint-fixture.invalid/v1"
private const val KEY = "synthetic-critic-api-key-never-on-disk"
private const val DEATH_EXIT = 77
private const val PROMPT = "Объясни фотосинтез простыми словами."
private val body = "Фотосинтез превращает энергию света в химическую энергию. 🌱\n" +
    "Растение использует свет, воду и углекислый газ. ".repeat(30)
private val tail = "\nХлорофилл участвует в поглощении света."

private fun crash(home:File, scenario:String) {
    val fixture = CriticStorageFixture(home)
    val store=fixture.store()
    val settings=ChatSettings(baseUrl=ENDPOINT,model="fixture",memoryEnabled=false,contextTokens=8192)
    store.saveSettings(settings)
    val start=if(scenario=="temporary")store.newTemporaryChat() else store.newChat()
    val prompt=if(scenario=="artifact")"Создай документ DOCX на тему фотосинтеза." else PROMPT
    val thread=start.copy(draft=prompt)
    store.saveChat(thread)
    val request=GenerationRequest(thread,thread.messages+ChatMessage("user",prompt),"Fixture",true,settings,
        ApiConfig(ENDPOINT,KEY),null,true,"")
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
    File(home,"chat-id").writeText(thread.id)
    File(home,"assistant-id").writeText(job.assistantId)
    var elapsed=100L
    val backend=GenerationBackend(
        save=store::saveChat,readImage={error("No attachments")},committed={},
        stream={_,_,_,delta->
            File(home,"transport-calls").appendText("once\n")
            delta(if(scenario=="artifact")"ARTIFACT_PROTOCOL_SENTINEL" else body)
            elapsed+=10_000L
            delta(if(scenario=="artifact")"RAW_ARTIFACT_BYTES" else tail)
            // Check the user turn was committed before invoking the controlled provider.
            check(store.getChat(thread.id)?.messages?.lastOrNull()?.role=="user")
            Runtime.getRuntime().halt(DEATH_EXIT)
            error("Halt returned")
        },
        elapsedMillis={elapsed}
        // CANDIDATE_SINK
    )
    GenerationRunner.run(ledger,job,backend)
    error("Generation unexpectedly returned without simulating process death")
}

private fun recover(home:File, scenario:String, candidate:Boolean) {
    val store=CriticStorageFixture(home).store()
    val id=File(home,"chat-id").readText()
    val assistantId=File(home,"assistant-id").readText()
    fun invokeRecovery():Boolean {
        // CANDIDATE_RECOVER
        return false
    }
    if(scenario=="moved") {
        val project=store.newProject("New destination")
        check(store.moveChatToProject(id,project.id)?.projectId==project.id)
    }
    if(scenario=="endpoint")
        store.saveSettings(store.settings().copy(baseUrl="https://other-checkpoint-fixture.invalid/v1"))
    if(scenario=="deleted")store.deleteChat(id)
    val didRecover=invokeRecovery()
    val after=store.getChat(id)
    if(!candidate) {
        check(scenario=="plain")
        check(after?.messages?.size==1&&after.messages.single().role=="user")
        println("BASELINE DEFECT REPRODUCED: abrupt JVM exit lost all emitted answer text.")
        return
    }
    when(scenario) {
        "plain"->{
            check(didRecover){"No durable partial recovered"}
            check(after!=null && after.messages.size==2)
            val msg=after.messages.last()
            check(msg.id==assistantId && msg.role=="assistant")
            check(msg.text.startsWith(body.take(100)) && (body+tail).startsWith(msg.text)){"Recovered non-prefix or incomplete first checkpoint"}
            check(msg.answerPassport?.status in setOf("partial","interrupted")){"Recovery fabricated completion"}
            check(!msg.hasGeneratedChatArtifacts()&&msg.alarmReceipt==null&&msg.timerReceipt==null)
            check(!invokeRecovery()&&store.getChat(id)?.messages?.size==2){"Recovery duplicated a turn"}
        }
        "moved"->check(after?.projectId!=null&&after.messages.size==1&&!didRecover){"Cross-scope recovery"}
        "endpoint"->check(after?.messages?.size==1&&!didRecover){"Cross-provider recovery"}
        "deleted","temporary"->{
            check(after==null&&!didRecover){"Deleted/temporary chat resurrected"}
            val journal=File(home,"lumen_local_v1/generation_partial_v1")
            check(journal.listFiles().orEmpty().none{it.name.startsWith(id+".")}){"Deleted/temporary chat fragment remains on disk"}
        }
        "artifact"->{
            check(after?.messages?.none { "ARTIFACT_PROTOCOL_SENTINEL" in it.text || "RAW_ARTIFACT_BYTES" in it.text || it.hasGeneratedChatArtifacts() }==true)
            check(!invokeRecovery())
        }
        else->error("Unknown scenario")
    }
    check(File(home,"transport-calls").readLines()==listOf("once")){"Unexpected provider replay"}
    check(fixtureFiles(home).none{it.readText(Charsets.UTF_8).contains(KEY)}){"Secret appeared on disk"}
    println("PASS crash-recovery $scenario (fresh process, controlled provider calls=1, no replay)")
}
private fun fixtureFiles(home:File)=home.walkTopDown().filter{it.isFile&&it.length()<1_000_000L}

fun main(args:Array<String>) {
    require(args.size==3||args.size==4)
    val home=File(args[1]).apply{mkdirs()}
    when(args[0]){
        "crash"->crash(home,args[2])
        "recover"->recover(home,args[2],args.getOrNull(3)!="baseline")
        else->error("Unknown mode")
    }
}
