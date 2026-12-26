package dev.lumen.chat

/** Exact fallback frame reported by the provider, plus hostile endpoint
 * candidates. The actual route resolver receives mixed-country fixtures
 * from a controlled backend, never a network read. */
fun main(){
    val prompt="Построй автомобильный маршрут из Москвы, Россия, в Тулу, Россия; укажи расстояние и время."
    fun run(from:String,to:String,success:Boolean){
        val frame=ModelToolProtocol.MARKER+"\n"+org.json.JSONObject().put("tool","route")
            .put("from",from).put("to",to).put("finish",true).toString()
        val thread=ChatThread(title="Route scope fixture",draft=prompt)
        val settings=ChatSettings(model="fixture",contextTokens=32768,memoryEnabled=false)
        val req=GenerationRequest(thread,listOf(ChatMessage("user",prompt)),thread.title,true,settings,
            ApiConfig("https://route-critic.invalid/v1","SYNTHETIC_GEO_FIXTURE"),"high",false,"",
            modelDirectedTools=true,supportsNativeTools=false)
        val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        var calls=0;var toolCalls=0;var geocodes=0;var roads=0
        var backendError:Throwable?=null
        GenerationRunner.run(ledger,job,GenerationBackend(
            save={},readImage={error("Unexpected attachment")},committed={},
            stream={_,_,_,emit->calls++;frame.chunked(13).forEach(emit);null},
            elapsedMillis={0L},
            tool={actual,_,_->try{
                toolCalls++
                val intent=(actual as DirectToolIntent.Route).intent
                check(intent==RouteIntent("Москва, Россия","Тула, Россия"))
                val result=RouteChatTool.resolve(intent,search={name->
                    geocodes++
                    when(name){
                        "Москва" -> listOf(
                            WeatherCity(1,"Москва","Test region A","Россия",55.75,37.62,1000,"PPL","RU"),
                            WeatherCity(2,"Москва","Test region B","США",42.1,-74.0,1000,"PPL","US"))
                        "Тула" -> listOf(
                            WeatherCity(3,"Тула","Test region C","Россия",54.2,37.6,1000,"PPL","RU"),
                            WeatherCity(4,"Тула","Test region D","США",42.7,-74.5,1000,"PPL","US"))
                        else -> error("Unexpected geocoder input")
                    }
                },road={a,b->
                    roads++;check(a==RoutePoint(55.75,37.62)&&b==RoutePoint(54.2,37.6))
                    RoadRoute(190_000.0,7000.0,listOf(a,b))
                })
                check(result.card!=null)
                GenerationToolResult(result.text,failed=result.unavailable,routeCard=result.card)
            }catch(t:Throwable){backendError=t;throw t}}
        ))
        backendError?.let{throw it}
        val snap=checkNotNull(ledger.snapshot(thread.id))
        check(calls==1&&!snap.busy&&snap.committed)
        if(success){
            val result=snap.thread.messages.last().routeCard
            check(toolCalls==1&&geocodes==2&&roads==1&&snap.failure==null&&result!=null)
            check(result!!.distanceMeters==190_000.0&&result.points.size==2&&"Россия" in result.from&&"Россия" in result.to)
        }else check(toolCalls==0&&geocodes==0&&roads==0&&snap.failure!=null&&snap.thread.messages.last().routeCard==null)
    }
    run("Москва","Тула",true)
    run("Moscow, Russia","Tula, Russia",true)
    run("Тула","Москва",false)
    run("Москва","Тула, Московская область",false)
    println("PASS: actual GenerationRunner exact live fallback frame preserves explicit country, mixed-country fixtures select intended cities and issue one synthetic route/card; reversed or extra qualifier never reaches backend.")
}
