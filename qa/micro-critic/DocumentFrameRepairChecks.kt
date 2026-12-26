package dev.lumen.chat

import java.io.File
import java.time.ZoneId
private const val MARK="[[SPARK_TOOL]]"
private const val SECRET="synthetic-key-do-not-send-to-model"
private const val CORRECTION="Previous document tool frame rejected"
private val read=ModelToolProtocol.Tool.DocumentRead("d1",1,1)
private val inspect=ModelToolProtocol.Tool.DocumentInspect("d1")
private val badInspect="$MARK\n{\"tool\":\"document_inspect\",\"source\":\"d1\",\"start\":1,\"end\":1}"
private val multiple=ModelToolProtocol.fallbackText(inspect)+"\n"+ModelToolProtocol.fallbackText(read)
private val mixed=ModelToolProtocol.fallbackText(inspect)+"\n"+ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Local("profile_fact"))
private data class Trial(val calls:Int,val actions:List<String>,val correctionRounds:List<Int>,val final:GenerationSnapshot,val systems:List<String>)
private fun trial(frames:List<String>,calculator:Boolean=false,truncated:Set<Int> = emptySet(),budget:Int=32768,artifact:Boolean=false,cancelAt:Int?=null):Trial{
    SmokeHost().use{h->
        val f=File(h.root,"original.txt")
        f.writeText("Synthetic data evidence. ".repeat(55)+"FINAL_SENTINEL")
        val at=h.imported(f,"text/plain")
        val user=if(artifact)"Создай DOCX на основе приложенного документа, сохрани точный текст." else "Прочитай приложенный документ и сообщи точный код из оригинала."
        val config=ApiConfig("https://fixture.invalid/v1",SECRET)
        val settings=ChatSettings(baseUrl=config.baseUrl,model="fixture",memoryEnabled=false,contextTokens=budget)
        val thread=ChatThread(title="fixture",draft=user,draftAttachments=listOf(at))
        val req=GenerationRequest(thread,listOf(ChatMessage("user",user,attachments=listOf(at))),thread.title,true,settings,config,"high",false,"",
            modelDirectedTools=true,supportsNativeTools=false)
        val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        val actual=mutableListOf<String>();val correctionRounds=mutableListOf<Int>();val systems=mutableListOf<String>()
        val doc=h.documentBackend
        var n=0
        GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
            stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,localZone={ZoneId.of("Asia/Yekaterinburg")},
            streamInfo={_,msgs,effort,_,info,emit->
                n++;check(effort=="high"){"Reasoning effort changed"}
                val system=msgs.filter{it.role=="system"}.joinToString("\n"){it.text}
                systems+=system
                if(CORRECTION in system){
                    correctionRounds+=n
                    check("Use listed aliases only" in system&&"d1" in system)
                    check("calculator:" !in system&&"Remaining local expressions:" !in system){"Calculator advertised during document repair"}
                    check(msgs.none{badInspect in it.text||multiple in it.text||SECRET in it.text}){"Rejected raw frame or credential leaked into correction"}
                    check(actual.size<=1)
                }
                check(n<=frames.size){"Unexpected extra model round"}
                info(ApiResponseInfo(sentReasoning="high",outputTruncated=n in truncated))
                frames[n-1].forEach{emit(it.toString())}
                if(cancelAt==n)job.call.cancel()
                null
            },calculatorAvailable={calculator},modelCalculate={_,_->actual+="unexpected_calculator";error("Calculator must not execute in this fixture")},
            documentAccess=DocumentToolProtocol.Backend({a->actual+="inspect:${a.name}";doc.describe(a)},
                {a,b,c->actual+="read:${a.name}";doc.read(a,b,c)},{a,b,c->actual+="search:${a.name}";doc.search(a,b,c)}),
            createArtifact={error("Unexpected artifact creation")},discardArtifact={}))
        return Trial(n,actual.toList(),correctionRounds.toList(),checkNotNull(ledger.snapshot(thread.id)),systems.toList())
    }
}
fun main(){
    for(raw in listOf(badInspect,multiple,mixed)){
        val gate=ModelToolProtocol.ResponseGate()
        val visible=raw.map{gate.accept(it.toString())}.joinToString("")
        check(visible.isEmpty()&&gate.finish() is ModelToolProtocol.Reply.Invalid)
        check(gate.rejectedDocumentFrame(listOf("d1"))==(raw!=mixed))
        check(!gate.rejectedDocumentFrame(listOf("d2")))
    }
    check(ModelToolProtocol.parseFrame("""{"tool":"document_inspect","source":"d1","start":1}""")==null)
    println("PASS strict parse still rejects extra fields and multiple calls; no partial execution")
    for(raw in listOf(badInspect,multiple)){
        val x=trial(listOf(raw,ModelToolProtocol.fallbackText(read),"FINAL_SENTINEL"))
        check(x.calls==3&&x.actions==listOf("read:original.txt")&&x.correctionRounds==listOf(2))
        check(x.final.committed&&x.final.failure==null&&x.final.thread.messages.last().text.contains("FINAL_SENTINEL"))
        check("source ONLY (no start/end)" in x.systems[0]&&"No second marker/object" in x.systems[0])
    }
    println("PASS one correction for invalid inspect or double frame; exact same effort; only corrected action executed; final evidence committed")
    val repeat=trial(listOf(multiple,badInspect))
    check(repeat.calls==2&&repeat.actions.isEmpty()&&repeat.correctionRounds==listOf(2)&&repeat.final.failure!=null)
    println("PASS repeated invalid corrected response terminal; zero document actions")
    val wrongScope=trial(listOf(multiple,ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.DocumentRead("d2",1,1))))
    check(wrongScope.calls==2&&wrongScope.actions.isEmpty()&&wrongScope.final.failure!=null)
    val wrongTool=trial(listOf(multiple,ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Local("profile_fact"))))
    check(wrongTool.calls==2&&wrongTool.actions.isEmpty()&&wrongTool.final.failure!=null)
    val wrongAnswer=trial(listOf(ModelToolProtocol.fallbackText(read),multiple,"UNVERIFIED_CORRECTION_ANSWER"))
    check(wrongAnswer.calls==3&&wrongAnswer.actions==listOf("read:original.txt")&&wrongAnswer.final.failure!=null&&wrongAnswer.final.thread.messages.none{"UNVERIFIED_CORRECTION_ANSWER" in it.text})
    println("PASS corrected scope, tool kind, and ordinary prose cannot bypass existing document guards")
    val mixedInvalid=trial(listOf(mixed))
    check(mixedInvalid.calls==1&&mixedInvalid.actions.isEmpty()&&mixedInvalid.correctionRounds.isEmpty()&&mixedInvalid.final.failure!=null)
    val withCalc=trial(listOf(multiple,ModelToolProtocol.fallbackText(read),"FINAL_SENTINEL"),calculator=true)
    check(withCalc.calls==3&&withCalc.actions==listOf("read:original.txt")&&withCalc.correctionRounds==listOf(2)&&withCalc.final.failure==null)
    val rejectedCalc=trial(listOf(multiple,ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Calculator(listOf("2+2")))),calculator=true)
    check(rejectedCalc.calls==2&&rejectedCalc.actions.isEmpty()&&rejectedCalc.correctionRounds==listOf(2)&&rejectedCalc.final.failure!=null)
    val mixedCalc=trial(listOf(ModelToolProtocol.fallbackText(inspect)+"\n"+ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Calculator(listOf("2+2")))),calculator=true)
    check(mixedCalc.calls==1&&mixedCalc.actions.isEmpty()&&mixedCalc.correctionRounds.isEmpty()&&mixedCalc.final.failure!=null)
    println("PASS calculator-enabled phone supports document-only repair without advertising/executing calculator or mixed frame")
    val trunc=trial(listOf(multiple),truncated=setOf(1))
    check(trunc.calls==1&&trunc.actions.isEmpty()&&trunc.correctionRounds.isEmpty()&&trunc.final.failure!=null)
    val invalidAlias=trial(listOf(badInspect.replace("d1","d9")))
    check(invalidAlias.calls==1&&invalidAlias.actions.isEmpty()&&invalidAlias.correctionRounds.isEmpty()&&invalidAlias.final.failure!=null)
    val disallowedValidAlias=trial(listOf(ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.DocumentRead("d2",1,1))))
    check(disallowedValidAlias.calls==1&&disallowedValidAlias.actions.isEmpty()&&disallowedValidAlias.correctionRounds.isEmpty()&&disallowedValidAlias.final.failure!=null)
    val canceled=trial(listOf(multiple),cancelAt=1)
    check(canceled.calls==1&&canceled.actions.isEmpty()&&canceled.correctionRounds.isEmpty()&&canceled.final.stopped)
    val artifactScope=trial(listOf(multiple,ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Search(listOf("public site")))),artifact=true)
    check(artifactScope.calls==2&&artifactScope.actions.isEmpty()&&artifactScope.correctionRounds==listOf(2)&&artifactScope.final.failure!=null)
    check(artifactScope.systems.all{"search: auto-use" !in it&&"weather:" !in it})
    val budgetFrames=(listOf(read)+listOf("Synthetic","data","evidence","FINAL_SENTINEL","Synthetic data","data evidence","evidence.","data evidence.").map{
        ModelToolProtocol.Tool.DocumentSearch("d1",it,1)
    }).map(ModelToolProtocol::fallbackText)+multiple
    val capped=trial(budgetFrames)
    check(capped.calls==10&&capped.actions.size==9&&capped.correctionRounds.isEmpty()&&capped.final.failure!=null)
    println("PASS no correction for mixed/other tool scopes, unknown aliases, cancellation, provider truncation, or exhausted synthesis allowance; artifact context cannot open public tools")
}
