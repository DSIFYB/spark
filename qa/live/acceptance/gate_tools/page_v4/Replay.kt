package dev.lumen.chat.nist
import dev.lumen.chat.*
import java.io.File
import org.json.JSONObject
fun main(args:Array<String>){
 val actual=File("qa/live/acceptance/replay/gate05-public.jsonl").readLines().map(::JSONObject).single{it.optString("id")=="T02"}
 val source=WebSource("NIST physical constants",actual.getString("public_url"),actual.getString("public_excerpt"))
 val ans=ChatMessage("assistant","299792458 "+WebCitationEvidence.marker(source),webSources=listOf(source),boundWebEvidence=true)
 if(args.firstOrNull()=="baseline"){
    check(!GateOracle.fact("T02",source))
    println("BASELINE exact actual split exponent rejected")
    return
 }
 GateOracle.preflight()
 check(GateOracle.fact("T02",source))
 check(GateOracle.search("T02","299792458",ans,listOf(source)).pass)
 fun fact(v:String)=GateOracle.fact("T02",source.copy(snippet="Speed of light in vacuum c "+v))
 val positives=listOf(
   "299 792 458 m s <sup>−</sup> <sup>1</sup>",
   "299 792 458 m s <sup>−<\\/sup> <sup>1<\\/sup>",
   "299792458 m s <sup>\\-<\\/sup><sup>1<\\/sup>",
   "299792458 m s <sup>-1</sup>",
   "299792458 m s⁻¹",
   "299792458 m/s"
 )
 val negatives=listOf(
   "299792458 m s <sup>−</sup><sup>2</sup>",
   "299792458 m s <sup>+</sup><sup>1</sup>",
   "299792458 m s <sup>−</sup><sup>10</sup>",
   "299792458 m s <sup>−</sup><sup>1</sup><sup>2</sup>",
   "299792458 m s <sup>−</sup><sup>1</sup> / kg",
   "299792458 m s <sup>−</sup><sup>1</sup> squared",
   "299792458 m s <sup>−</sup><span>1</span>",
   "299792458 m s <sup>−</sup> anything <sup>1</sup>",
   "299792458 m s <sup>−1</sup>²",
   "-299792458 m s <sup>−</sup><sup>1</sup>",
   "1.299792458 m s <sup>−</sup><sup>1</sup>",
   "1299792458 m s <sup>−</sup><sup>1</sup>",
   "299792459 m s <sup>−</sup><sup>1</sup>",
   "299792458 kg; 1 m s <sup>−</sup><sup>1</sup>"
 )
 check(positives.all(::fact))
 check(negatives.none(::fact))
 check(!GateOracle.search("T02","299792458",ans.copy(boundWebEvidence=false),listOf(source)).pass)
 check(!GateOracle.search("T02","299792458",ans.copy(text="299792459 "+WebCitationEvidence.marker(source)),listOf(source)).pass)
 check(!GateOracle.search("T02","299792458",ans,listOf(source.copy(url="https://nist.gov.example.org/"))).pass)
 println("PASS exact historical excerpt, ${positives.size} positive equivalent unit spellings, ${negatives.size} negative dimensions/values and bound citation requirements. Historical Gate05 untouched.")
}
