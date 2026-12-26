package dev.lumen.chat
fun main(){
 val intent=RouteIntent.parse("Построй маршрут из Москвы в Санкт-Петербург")!!
 check(intent.from=="Москва"&&intent.to=="Санкт-Петербург")
 check(RouteIntent.parse("Как доехать до Москвы?")?.from==null)
 check(RouteIntent.parse("Маршрут из Москвы в Казань без интернета")==null)
 check(RouteIntent.parse("Маршрут из Москвы в Казань пешком")?.unsupportedReason!=null)
 val a=WeatherCity(1,"Москва","Москва","Россия",55.0,37.0);val b=WeatherCity(2,"Санкт-Петербург","Санкт-Петербург","Россия",59.0,30.0)
 var count=0;var roads=0
 fun resolve(i:RouteIntent,choices:(String)->List<WeatherCity>)=RouteChatTool.resolve(i,{q->count++;choices(q)},{p,q->check(p==RoutePoint(55.0,37.0)&&q==RoutePoint(59.0,30.0));roads++;RoadRoute(750000.0,28800.0,listOf(p,q))})
 val result=resolve(intent){if(it=="Москва")listOf(a)else listOf(b)};check(result.text.contains("750"));check(result.card?.points?.size==2&&result.card?.distanceMeters==750000.0);check(count==2&&roads==1)
 check(resolve(intent){listOf(a,a.copy(id=4,region="Тест"))}.text.contains("Уточни"));check(count==3&&roads==1)
 check(resolve(RouteIntent(null,"Москва")){emptyList()}.text.contains("Из какого"));check(count==3&&roads==1)
 check(resolve(RouteIntent.parse("Маршрут из Москвы, Москва в Санкт-Петербург")!!){if(it=="Москва")listOf(a,a.copy(id=4,region="Тест"))else listOf(b)}.text.contains("750"));check(count==5&&roads==2)
 val capital=a.copy(population=12000000L,featureCode="PPLC",countryCode="RU")
 val smaller=a.copy(id=8,population=15000L,featureCode="PPL",countryCode="US",country="США")
 check(resolve(intent){if(it=="Москва")listOf(smaller,capital)else listOf(b)}.card!=null)
 val bz=WeatherCity(100,"Бузулук","Оренбургская область","Россия",52.78,52.26,86000L,"PPLA2","RU")
 val dup=bz.copy(id=101,latitude=52.9,longitude=52.27,population=null,featureCode="PPL")
 val br=RouteIntent.parse("Маршрут из Бузулука в Санкт-Петербург")!!
 var roadCount=0
 val bzRoute=RouteChatTool.resolve(br,{q->if(q=="Бузулук")listOf(dup,bz) else listOf(b)}){p,q->roadCount++;check(p==RoutePoint(bz.latitude,bz.longitude));RoadRoute(900000.0,30000.0,listOf(p,q))}
 check(roadCount==1&&bzRoute.card!=null)
 println("Route intent/resolve fixtures PASS")
}
