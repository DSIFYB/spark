package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import javax.crypto.KeyGenerator
import kotlin.math.abs

private const val PLOT="Построй интерактивный график y=2x с x от 0 до 4"
private const val PELICAN="Draw an SVG of a pelican riding a bicycle."
private const val SVG="""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 120 90"><g fill="none" stroke="black"><circle cx="26" cy="68" r="15"/><circle cx="94" cy="68" r="15"/><path d="M26 68L46 44 66 68H26M46 44L80 50 94 68H66L80 50"/></g><path fill="silver" stroke="black" d="M42 43Q29 19 63 18L72 7Q80 2 86 13L106 17 86 24Q77 48 42 43Z"/></svg>"""
private object NoImageExternal362:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no resolver")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no resolver")
    override fun openInputStream(uri:Uri):InputStream?=error("no resolver")
}
private fun list(raw:String)=listOf(ChatMessage("user",raw))
private fun localPoints(answer:String):NativeChartProtocol.Line {
    val block=WidgetProtocol.responseBlocks(answer,true).single()
    check(block.closed&&block.header=="spark-chart")
    return NativeChartProtocol.parse(block.code) as NativeChartProtocol.Line
}
fun main(){
    val baseline=checkNotNull(LocalAffineChart.parse(PLOT))
    val answer=baseline.answer()
    val line=localPoints(answer)
    check(line.title=="y=2x"&&line.points.map{it.x.text}==listOf("0","1","2","3","4"))
    check(line.points.map{it.y.text}==listOf("0","2","4","6","8"))
    val y=NativeChartGeometry.y(line);val x=NativeChartGeometry.x(line)
    check(line.points.map{x.at(it.x.value)}==listOf(0.0,.25,.5,.75,1.0))
    check(line.points.map{y.at(it.y.value)}==listOf(0.0,.25,.5,.75,1.0))
    check(NativeChartGeometry.axis(x).map{it.label}==listOf("0","1","2","3","4"))
    check(NativeChartGeometry.axis(y).map{it.label}==listOf("0","2","4","6","8"))
    val decimal=checkNotNull(LocalAffineChart.parse("Построй интерактивный график функции y = −0,3x + 1,2 с x от −2 до 2."))
    check(localPoints(decimal.answer()).points.map{it.y.text}==listOf("1.8","1.5","1.2","0.9","0.6"))
    val en=checkNotNull(LocalAffineChart.parse("Plot an interactive line graph of y = x - 1.25 with x from -1 to 1."))
    check(en.en&&localPoints(en.answer()).points.map{it.y.text}==listOf("-2.25","-1.25","-0.25"))
    for(size in 2..64){
        val points=localPoints(checkNotNull(LocalAffineChart.parse(PLOT.replace("до 4","до ${size-1}"))).answer()).points
        check(points.size==size&&points.withIndex().all{(i,point)->point.x.text==i.toString()&&point.y.text==(2*i).toString()})
    }
    val invalids=listOf(PELICAN,"Сгенерируй изображение пеликана на велосипеде","Построй график y=2x с x от 0 до 4",
        "${PLOT} и объясни","Не $PLOT","«$PLOT»","```$PLOT```","${PLOT}, SVG",
        PLOT.replace("2x","x^2"),PLOT.replace("2x","x/2"),PLOT.replace("от 0","от 0.1"),
        PLOT.replace("до 4","до 64"),PLOT.replace("до 4","до 0"),PLOT.replace("до 4","до -1"),
        PLOT.replace("2x","2e30x"),PLOT.replace("2x","9999999x"),
        "Draw an interactive graph of y=1,000x with x from 0 to 4.",
        "Построй интерактивный график y=x с x от 1 до 4 и ползунком для коэффициента.")
    invalids.forEach{check(LocalAffineChart.parse(it)==null){it}}
    check(LocalAffineChart.matchesReply(list(PLOT),answer))
    check(!LocalAffineChart.matchesReply(list(PLOT),answer.replace("[4,8]","[4,9]")))
    check(!LocalAffineChart.matchesReply(list(PELICAN),answer))
    check(!LocalAffineChart.matchesReply(list(PLOT)+list("Продолжи"),answer))
    check(LocalAffineChart.forTurn(ChatThread(projectId=newLocalId()),list(PLOT),ResearchMode.OFF)==null)
    check(LocalAffineChart.forTurn(ChatThread(temporary=true),list(PLOT),ResearchMode.OFF)==null)
    check(LocalAffineChart.forTurn(ChatThread(modeSelection=ChatModeSelection("study","EXPLAIN")),list(PLOT),ResearchMode.OFF)==null)
    check(LocalAffineChart.forTurn(ChatThread(),list(PLOT),ResearchMode.WEB)==null)
    check(LocalAffineChart.forTurn(ChatThread(),list(PLOT),ResearchMode.DEEP)==null)
    val attached=list(PLOT).map{it.copy(attachments=listOf(ChatAttachment(newLocalId(),"data.txt","text/plain",1,text="x")))}
    check(LocalAffineChart.forTurn(ChatThread(),attached,ResearchMode.OFF)==null)
    println("PASS 1: strict local chart scope, exhaustive 2–64 ranges, real decimal values and rejects image/source/scope/near-match requests.")

    // Check geometry used by actual NativeChartView at narrow content widths,
    // small/large font sizes, without pretending this is Android text rasterization.
    for(width in listOf(48f,72f,110f,144f,180f,246f,288f,320f,411f))for(sp in listOf(12f,15f,24f,36f)){
        val slots=NativeChartGeometry.lineLabels(width,sp,3f)
        check(slots.first().index==0&&slots.last().index==4)
        check(slots.all{it.left>=-.001f&&it.right<=width+.001f&&abs(it.anchor-width*it.index/4)<.001f})
        check(slots.zipWithNext().all{(a,b)->b.left>=a.right+2.99f})
    }
    check(NativeChartGeometry.lineLabels(246f,12f,3f).size==5)
    check(NativeChartGeometry.lineLabels(120f,24f,3f).size<5)
    check(NativeChartGeometry.lineLabels(44f,36f,3f).size==2)
    println("PASS 2: 36 width/font combinations, disjoint axis label bounds, original spacing and exact point data retained.")

    val folder=Files.createTempDirectory("spark-visual-362").toFile()
    try {
        val ctx=Context(File(folder,"no_backup").apply{mkdirs()},File(folder,"cache").apply{mkdirs()},NoImageExternal362)
        val enc=KeyGenerator.getInstance("AES").apply{init(256)}.generateKey()
        fun store()=ChatStore(ctx,enc)
        val db=store()
        val storage=GenerationWorkerStorage(db)
        data class Trial(val current:GenerationSnapshot,val fromDisk:ChatThread,val chatCalls:Int,val imageCalls:Int,val wire:List<RequestMessage>)
        fun trial(text:String,stopOnUser:Boolean=false,stopOnFinal:Boolean=false,failFinal:Boolean=false):Trial {
            val earlier=ChatMessage("assistant","Different chart: old x and y values must not be used.")
            val thread=ChatThread(messages=listOf(earlier),draft=text)
            db.saveChat(thread)
            val messages=thread.messages+ChatMessage("user",text)
            val endpoint=ModelProvider.LACHUGA.baseUrl
            val request=GenerationRequest(thread,messages,thread.title,true,
                ChatSettings(model="fixture",contextTokens=8192,memoryEnabled=false),
                ApiConfig(endpoint,if(text==PLOT)"" else "fixture-not-live"),"high",false,"",
                memoryEndpoint=endpoint,modelDirectedTools=text!=PLOT,supportsNativeTools=false,
                imageSettings=SparkImageSettings(true,SparkImageModel.SUNBURST,true,"fixture"))
            val ledger=GenerationLedger()
            val job=checkNotNull(ledger.begin(request))
            check(ledger.claim(job.id)===job)
            var wire=emptyList<RequestMessage>()
            var chatCalls=0
            var imageCalls=0
            GenerationRunner.run(ledger,job,GenerationBackend(
                save={value->
                    val finishing=value.messages.size==3
                    if(finishing&&failFinal)throw java.io.IOException("fixture")
                    storage.save(value)
                    if(finishing&&stopOnFinal||value.messages.size==2&&stopOnUser)job.call.cancel()
                },committed={},readImage={error("unexpected vision read")},scopeCheck=storage::scopeCheck,elapsedMillis={100L},
                stream={_,_,_,_->error("unexpected old transport")},
                streamInfo={_,frames,effort,_,_,reply->
                    check(effort=="high");wire=frames;chatCalls++
                    check(text==PELICAN){"Unexpected chat call for fixture"}
                    reply("```lumen-widget\n$SVG\n```")
                    null
                },
                generateImage={_,_,_->imageCalls++;error("Unexpected raster route")}
            ))
            return Trial(checkNotNull(ledger.snapshot(thread.id)),checkNotNull(store().getChat(thread.id)),chatCalls,imageCalls,wire)
        }
        val chart=trial(PLOT)
        check(chart.chatCalls==0&&chart.imageCalls==0&&chart.current.failure==null&&!chart.current.stopped)
        check(chart.fromDisk.messages.last().let{it.answerPassport==null&&it.generatedImage==null&&it.text==answer})
        check(LocalAffineChart.matchesReply(chart.fromDisk.messages.dropLast(1),chart.fromDisk.messages.last().text))
        val before=trial(PLOT,stopOnUser=true)
        check(before.current.stopped&&before.fromDisk.messages.last().role=="user"&&before.current.text.isEmpty())
        val after=trial(PLOT,stopOnFinal=true)
        check(!after.current.stopped&&after.fromDisk.messages.last().text==answer)
        val failed=trial(PLOT,failFinal=true)
        check(failed.current.failure!=null&&failed.fromDisk.messages.last().role=="user")
        check(listOf(before,after,failed).all{it.chatCalls==0&&it.imageCalls==0})
        println("PASS 3: production GenerationRunner/ChatStore, no key/model/Image calls for exact chart, reopen, cancel and failed-save receipts.")

        val vector=trial(PELICAN)
        check(vector.chatCalls==1&&vector.imageCalls==0&&vector.current.failure==null&&vector.fromDisk.messages.last().generatedImage==null)
        val block=WidgetProtocol.responseBlocks(vector.fromDisk.messages.last().text,true).single()
        val exported=checkNotNull(WidgetProtocol.exportFile(block.code))
        check(exported.extension=="svg"&&exported.content==SVG)
        check(vector.wire.last().text.contains("complete self-contained SVG"))
        check(vector.wire.none{it.text.contains("generate_image")})
        println("PASS 4: exact SVG pelican uses actual legacy widget route, preserves exported SVG bytes, never offers/calls Images.")
    }finally{folder.deleteRecursively()}
}
