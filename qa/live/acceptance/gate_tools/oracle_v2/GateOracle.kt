package dev.lumen.chat

/** Frozen, deterministic oracles. Only sanitized success flags leave the host. */
internal object GateOracle {
    private val marker = Regex("""\[\[src:([a-f0-9]{16})\]\]""")
    private val date = Regex("""(?iu)\b(?:July\s+20\s*,?\s*1969|20\s+July\s+1969|1969-07-20|20\s+июля\s+1969)\b""")
    /** Match a unit immediately following the exact value. Search adapters can
     * preserve Markdown-escaped minus and closing HTML sup tags. Recognize
     * that one dimensional form, not arbitrary markup or powers. */
    private val lightUnit=Regex("""(?iu)^\s*(?:\*\*)?\s*(?:m\s*/\s*s|m\s+s\s*(?:\^?\s*[-−]\s*1|⁻¹|<sup>\s*\\?[-−]\s*1\s*<\\?/sup>)|met(?:er|re)s? per second|метр\w* в секунду)(?![\p{L}\p{N}^/⁻⁺−-])(?!(?:\s*|\s*\*\*\s*)(?:\^|<sup>|[⁻⁺²³¹⁰⁴⁵⁶⁷⁸⁹]|/|squared\b|cubed\b))""")
    private val velocity = Regex("""(?<![\p{L}\p{N}.,+−\p{Pd}＋])299[\s,\u00A0\u202F]*792[\s,\u00A0\u202F]*458(?![\p{N}.,+−\p{Pd}＋])""")
    /** No substring of a decimal, signed number or larger grouped integer.
     * Permit Markdown emphasis around a value but not a sign outside it. */
    private fun positiveToken(s:String,hit:MatchResult):Boolean{
        val before=s.substring(0,hit.range.first).trimEnd()
        val left=before.trimEnd('*', '_').trimEnd()
        val previous=left.lastOrNull()?:return true
        if(previous.isDigit()||previous=='+'||previous=='＋'||previous=='−'||
            Character.getType(previous)==Character.DASH_PUNCTUATION.toInt())return false
        if(previous=='.'||previous==','){
            val earlier=left.dropLast(1).trimEnd().lastOrNull()
            if(earlier?.isDigit()==true)return false
        }
        return true
    }
    private fun official(s:WebSource,domain:String):Boolean {
        val h=WebCitationEvidence.host(s).lowercase(java.util.Locale.ROOT)
        return h==domain||h.endsWith("."+domain)
    }
    fun fact(id:String,s:WebSource):Boolean{
        val evidence=s.title+" "+s.snippet
        return s.snippet.isNotBlank()&&when(id){
            "T01"->official(s,"nasa.gov")&&date.containsMatchIn(s.snippet)&&
                Regex("(?i)Apollo\\s*11").containsMatchIn(evidence)&&Regex("(?iu)land|touchdown|посадк").containsMatchIn(s.snippet)
            "T02"->official(s,"nist.gov")&&velocity.findAll(s.snippet).any{positiveToken(s.snippet,it)&&lightUnit.containsMatchIn(s.snippet.substring(it.range.last+1))}&&Regex("(?iu)speed of light|скорост[ьи] света").containsMatchIn(evidence)
            else->false
        }
    }
    /** Only the cited, official public snippet is eligible for a short human-audit excerpt.
     * Bounded around the exact factual token; the complete result set stays in memory. */
    fun audit(id:String,response:ChatMessage?,actual:List<WebSource>,key:String):org.json.JSONObject?{
        val ref=marker.findAll(response?.text.orEmpty()).singleOrNull()?.groupValues?.get(1)?:return null
        val s=WebCitationEvidence.bindings(response?.webSources.orEmpty())[ref]?:return null
        if(!official(s,if(id=="T01")"nasa.gov" else "nist.gov")||actual.none{it.url==s.url})return null
        val hit=(if(id=="T01")date else velocity).find(s.snippet)
        val words=Regex("\\S+").findAll(s.snippet).toList()
        val at=hit?.range?.first?.let{offset->words.indexOfFirst{it.range.last>=offset}}?.coerceAtLeast(0)?:0
        val excerpt=words.drop(maxOf(0,at-8)).take(25).joinToString(" "){it.value}.take(400)
        val url=java.net.URI(s.url).let{java.net.URI(it.scheme,null,it.host,it.port,it.path,null,null).toASCIIString()}
        fun redact(v:String)=if(key.isBlank())v else v.replace(key,"[redacted]")
        return org.json.JSONObject().put("id",id).put("public_url",redact(url))
            .put("source_id",ref).put("public_excerpt",redact(excerpt)).put("fact_pattern_match",fact(id,s))
    }
    data class SearchScore(val exact:Boolean,val bound:Boolean,val evidence:Boolean,val pass:Boolean)
    fun search(id:String,expected:String,response:ChatMessage?,actual:List<WebSource>):SearchScore {
        val answer=response?.text.orEmpty()
        val ms=marker.findAll(answer).toList()
        val exact=marker.replace(answer,"").trim()==expected
        val matching=ms.singleOrNull()?.groupValues?.get(1)?.let{ref->
            WebCitationEvidence.bindings(response?.webSources.orEmpty())[ref]
        }
        val bound=response?.boundWebEvidence==true&&matching!=null&&actual.any{it.url==matching.url}
        val evidence=matching!=null&&fact(id,matching)&&actual.any{it.url==matching.url&&fact(id,it)}
        return SearchScore(exact,bound,evidence,exact&&bound&&evidence)
    }
    private fun place(raw:String,vararg tokens:String)=tokens.any{raw.contains(it,true)}
    fun weather(final:ChatMessage?,received:WeatherChatCard?,localText:String?,nowMs:Long=System.currentTimeMillis()):Boolean {
        val c=received?:return false
        val fresh=runCatching {
            val actual=java.time.LocalDateTime.parse(c.observedAt).atZone(java.time.ZoneId.of(c.timeZone)).toInstant()
            kotlin.math.abs(java.time.Duration.between(actual,java.time.Instant.ofEpochMilli(nowMs)).toMinutes())<=120
        }.getOrDefault(false)
        return final?.weatherCard==c&&validatedWeatherCard(c)==c&&
            place(c.location,"Казань","Kazan")&&place(c.location,"Россия","Russia")&&place(c.location,"Татарстан","Tatarstan")&&fresh&&
            c.temperatureC?.isFinite()==true&&c.windKmh?.let{it.isFinite()&&it>=0}==true&&
            c.observedAt?.isNotBlank()==true&&c.timeZone?.isNotBlank()==true&&
            localText?.contains("км/ч")==true&&localText.contains("°")&&final.text.trim()==localText.trim()
    }
    fun route(final:ChatMessage?,received:RouteChatCard?,localText:String?):Boolean {
        val c=received?:return false
        val first=c.points.firstOrNull()?:return false;val last=c.points.lastOrNull()?:return false
        return final?.routeCard==c&&validatedRouteCard(c)==c&&
            place(c.from,"Москва","Moscow")&&place(c.to,"Тверь","Tver")&&
            c.distanceMeters in 120_000.0..350_000.0&&c.straightMeters in 100_000.0..250_000.0&&
            c.distanceMeters>=c.straightMeters*.95&&c.durationSeconds in 1800.0..36_000.0&&
            kotlin.math.abs(first.lat-55.75)<.45&&kotlin.math.abs(first.lon-37.62)<.45&&
            kotlin.math.abs(last.lat-56.86)<.45&&kotlin.math.abs(last.lon-35.91)<.45&&
            localText?.contains("км")==true&&localText.contains("По прямой")&&final.text.trim()==localText.trim()
    }
    fun preflight(){
        val real=WebSource("Apollo 11 Lunar Landing", "https://www.nasa.gov/history/apollo-11-landing/", "Apollo 11 landed July 20, 1969.")
        val answer=ChatMessage("assistant","1969-07-20 "+WebCitationEvidence.marker(real),webSources=listOf(real),boundWebEvidence=true)
        check(search("T01","1969-07-20",answer,listOf(real)).pass)
        check(!search("T01","1969-07-20",answer,listOf(real.copy(snippet="Apollo 11 flight"))).pass)
        check(!search("T01","1969-07-20",answer.copy(boundWebEvidence=false),listOf(real)).pass)
        val nist=WebSource("Speed of light", "https://physics.nist.gov/cuu/Constants/", "Speed of light in vacuum 299 792 458 m/s")
        check(fact("T02",nist)&&!fact("T02",nist.copy(url="https://nist.gov.example.org/")))
        val weather=WeatherChatCard("Казань, Татарстан, Россия", 1.0, "Ясно",0.0,4.0,"2026-12-25T18:00","Europe/Moscow")
        val wm=ChatMessage("assistant","1° C; 4 км/ч",weatherCard=weather)
        val observed=java.time.Instant.parse("2026-12-25T15:00:00Z").toEpochMilli()
        check(weather(wm,weather,wm.text,observed)&&!weather(wm.copy(text="9° C; 4 км/ч"),weather,wm.text,observed))
        check(!weather(wm,weather,wm.text,observed+3*3600_000)&&!weather(wm.copy(weatherCard=weather.copy(location="Казань, Россия")),weather.copy(location="Казань, Россия"),wm.text,observed))
        val route=RouteChatCard("Москва, Россия","Тверь, Россия",170000.0,7200.0,160000.0,listOf(RouteChatPoint(55.75,37.62),RouteChatPoint(56.86,35.91)))
        val rm=ChatMessage("assistant","170 км. По прямой: 160 км.",routeCard=route)
        check(route(rm,route,rm.text)&&!route(rm,route.copy(distanceMeters=0.0),rm.text))
    }
}
