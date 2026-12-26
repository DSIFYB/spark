package dev.lumen.chat

/** Clear city-to-city routing only. No addresses, GPS, contacts, raw chat, or guessed origin. */
internal data class RouteIntent(val from:String?,val to:String?,val unsupportedReason:String?=null) {
    companion object{
        private val noWeb=Regex("(?iu)без\\s+(?:интернет|поиск|сети)|не\\s+(?:ищи|проверяй|используй|запрашивай)|офлайн|offline|without\\s+(?:internet|web|search)|don't\\s+(?:search|browse|look|use)|do not\\s+(?:search|browse|look|use)|no\\s+(?:internet|web|search)|гипотетич|выдум|представь|fictional|hypothetical|imagine|pretend")
        private val prefix=Regex("(?iu)^(?:(?:построй|рассчитай|покажи|найди|проложи|скажи|подскажи|вычисли)\\s+)?(?:автомобильный\\s+)?(?:маршрут|расстояние|как\\s+доехать|как\\s+добраться|сколько\\s+(?:ехать|километров|км))(?:\\s+(?:на машине|на автомобиле))?\\s+(?:из|от)\\s+(.+?)\\s+(?:в|до)\\s+(.+?)(?:\\s+(?:на машине|на автомобиле))?$")
        private val en=Regex("(?iu)^(?:(?:show|calculate|find|give me)\\s+(?:me\\s+)?)?(?:(?:driving|car)\\s+)?(?:route|distance|directions|how to drive)\\s+from\\s+(.+?)\\s+to\\s+(.+?)(?:\\s+by car)?$")
        private val compact=Regex("(?iu)^(?:маршрут|расстояние)\\s+(.+?)\\s+[–—→]\\s+(.+?)$")
        private val missing=Regex("(?iu)^(?:(?:построй|рассчитай|покажи|найди|проложи|скажи|подскажи)\\s+)?(?:маршрут|как\\s+доехать|как\\s+добраться)\\s+(?:до|в)\\s+(.+)$")
        private val generic=Regex("(?iu)^(?:моего города|моего местоположения|моей точки|дома|здесь|там|my location|my city|home|here|near me)$")
        private val nonCar=Regex("(?iu)(?:^|\\s)(?:на автобусе|на поезде|на метро|на самолете|на самолёте|на велосипеде|пешком|public transport|by train|by bus|by bicycle|walking|by foot)(?:$|\\s)")
        private val modelClauseEnd=Regex("(?iu)[;!?]|\\.\\s+(?=(?:сколько|какое|какая|каков|укажи|покажи|какую|что|how|what|give|show)(?:\\s|$))")
        fun prohibitsModelRoute(raw:String)=noWeb.containsMatchIn(raw)||
            modelClauseEnd.find(raw)?.let{nonCar.containsMatchIn(raw.substring(it.range.first).trimEnd().trimEnd('?','!','.',';'))}==true
        /** Match only the initial explicit route clause; ordinary/direct routing
         * still parses complete requests. The caller validates the entire text. */
        fun parseModelClause(raw:String):RouteIntent?{
            if(prohibitsModelRoute(raw))return null
            val stop=modelClauseEnd.find(raw)?.range?.first?:raw.length
            val clause=raw.substring(0,stop).trim()
            return parseTyped(clause,modelPunctuation=true)
        }
        fun parse(raw:String):RouteIntent?=parseTyped(raw)
        private fun parseTyped(raw:String,modelPunctuation:Boolean=false):RouteIntent?{
            if(raw.length !in 4..180||raw.contains('\n')||raw.contains('\r')||noWeb.containsMatchIn(raw)||raw.any{it=='"'||it=='«'||it=='»'})return null
            val clean=raw.trim().trimEnd('?','!','.').replace(Regex("\\s+")," ")
            val nc=nonCar.find(clean)
            if(nc!=null){
                val rest=clean.removeRange(nc.range).trim().replace(Regex("\\s+")," ")
                if(prefix.matches(rest)||en.matches(rest)||compact.matches(rest)||missing.matches(rest))return RouteIntent(null,null,"Встроенный маршрутизатор сейчас поддерживает только автомобильные маршруты. Расписание транспорта и пешие маршруты пока недоступны.")
                return null
            }
            val match=prefix.matchEntire(clean)?:en.matchEntire(clean)?:compact.matchEntire(clean)
            if(match==null){val m=missing.matchEntire(clean)?:return null;val to=WeatherIntent.cityParts(m.groupValues[1])?.let{listOf(it.first).plus(it.second).joinToString(", ")}?:return null;return RouteIntent(null,to)}
            fun endpoint(value:String)=value.trim().let{if(modelPunctuation)it.removeSuffix(",").trimEnd() else it}
            val a=endpoint(match.groupValues[1]);val b=endpoint(match.groupValues[2])
            val from=if(generic.matches(a))null else WeatherIntent.cityParts(a)?.let{listOf(it.first).plus(it.second).joinToString(", ")}?:return null
            val to=if(generic.matches(b))null else WeatherIntent.cityParts(b)?.let{listOf(it.first).plus(it.second).joinToString(", ")}?:return null
            return RouteIntent(from,to)
        }
    }
}
