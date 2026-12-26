package dev.lumen.chat.nasa
import dev.lumen.chat.*
import java.io.File
import org.json.JSONObject
fun main(args:Array<String>){
 val x=File("qa/live/acceptance/replay/gate06-public.jsonl").readLines().map(::JSONObject).single{it.optString("id")=="T01"}
 val source=WebSource("Apollo 11 landing site",x.getString("public_url"),x.getString("public_excerpt"))
 val ans=ChatMessage("assistant","1969-07-20 "+WebCitationEvidence.marker(source),webSources=listOf(source),boundWebEvidence=true)
 if(args.firstOrNull()=="baseline"){check(!GateOracle.fact("T01",source));println("BASELINE exact actual NASA ordinal excerpt rejected");return}
 GateOracle.preflight()
 check(GateOracle.fact("T01",source))
 check(GateOracle.search("T01","1969-07-20",ans,listOf(source)).pass)
 for(n in listOf("01","03","05")){
    val log=File("qa/live/acceptance/replay/gate"+n+"-public.jsonl")
    if(log.isFile){for(line in log.readLines()){val v=JSONObject(line);if(v.optString("id")=="T01"){
      val s=WebSource("Apollo 11 lunar landing",v.getString("public_url"),v.getString("public_excerpt"))
      check(GateOracle.fact("T01",s)){"Historical valid NASA source rejected: $n"}
    }}}
 }
 fun fact(s:String)=GateOracle.fact("T01",source.copy(snippet="Apollo 11. "+s))
 val positives=listOf(
  "Apollo 11 landed on the Moon on July 20th, 1969.",
  "Landed on Moon: 20 July 1969.",
  "Lunar landing date: July 20, 1969.",
  "Touchdown: 20th July 1969.",
  "July 20th, 1969, Apollo 11 landed on the Moon.",
  "Посадка на Луну: 20 июля 1969."
 )
 val negatives=listOf(
  "Apollo 11 launched July 20th, 1969. Landing was on July 21st, 1969.",
  "Launch date: 20th July 1969; lunar landing date: July 19, 1969.",
  "Landed on Moon: July 20st, 1969.",
  "Landed on Moon: July 20th, 19690.",
  "Landed on Moon: July 120th, 1969.",
  "Landed on Moon: July 21st, 1969.",
  "Landed on Moon: July 20th, 1968.",
  "Apollo 11 never landed on Moon on July 20th, 1969.",
  "Apollo 11 launched on July 20, 1969; mission landing site overview.",
  "Lunar landing date: July 20thx, 1969."
 )
 positives.forEach{check(fact(it)){it}}
 negatives.forEach{check(!fact(it)){it}}
 check(!GateOracle.search("T01","1969-07-20",ans.copy(boundWebEvidence=false),listOf(source)).pass)
 check(!GateOracle.search("T01","1969-07-20",ans.copy(text="1969-07-21 "+WebCitationEvidence.marker(source)),listOf(source)).pass)
 check(!GateOracle.search("T01","1969-07-20",ans,listOf(source.copy(url="https://nasa.gov.example.org/"))).pass)
 println("PASS exact historical ordinal excerpt, retained earlier NASA excerpts, ${positives.size} equivalent landing-date forms, ${negatives.size} wrong ordinal/day/year/launch/negation, binding negatives. Gate06 historical untouched.")
}
