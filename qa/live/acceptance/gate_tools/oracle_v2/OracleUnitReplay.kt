package dev.lumen.chat

import java.io.File
import org.json.JSONObject

fun main(){
    GateOracle.preflight()
    // Exact 25-word excerpt retained from Gate01 (not a fabricated receipt).
    val observed=File("/tmp/spark-gate01-tools/public-evidence.jsonl").readLines().map(::JSONObject)
        .single{it.optString("id")=="T02"}
    val nist=WebSource("Speed of light in vacuum",observed.getString("public_url"),observed.getString("public_excerpt"))
    check(GateOracle.fact("T02",nist))
    val answer=ChatMessage("assistant","299792458 "+WebCitationEvidence.marker(nist),webSources=listOf(nist),boundWebEvidence=true)
    check(GateOracle.search("T02","299792458",answer,listOf(nist)).pass)
    fun fact(value:String)=GateOracle.fact("T02",nist.copy(snippet="Speed of light in vacuum: $value"))
    val positives=listOf("299 792 458 m/s","299792458 m s^-1","299 792 458 m s⁻¹",
        "299 792 458 m s <sup>-1</sup>","299 792 458 m s <sup>\\-1<\\/sup>",
        "**299 792 458 m s <sup>\\-1<\\/sup>** Standard uncertainty","299,792,458 metres per second")
    val negatives=listOf("299 792 458 m/s²","299792458 m/s^2","299 792 458 m/s <sup>2</sup>",
        "299792458 m s⁻²","299792458 m s<sup>-2</sup>","299792458 m s <span>-1</span>",
        "299792458 m s <sup>1</sup>","299792458 metres per second squared",
        "299792458 m s <sup>\\-10<\\/sup>","299792458 kg; another number 100 m/s",
        "299792459 m/s","299792458 m/s/s",
        "1.299792458 m/s","0,299792458 m/s","-299792458 m/s","+299792458 m/s","−299792458 m/s",
        "- 299 792 458 m/s","1 299 792 458 m/s","-**299 792 458 m/s**",
        "1 . 299792458 m/s","299792458.0 m/s","299792458- m/s","299792458+ m/s",
        "1e299792458 m/s","x299792458 m/s","-*299 792 458 m/s*")
    check(positives.all(::fact))
    check(negatives.none(::fact))
    check(!GateOracle.fact("T02",nist.copy(url="https://nist.gov.example.org/")))
    check(!GateOracle.search("T02","299792458",answer.copy(boundWebEvidence=false),listOf(nist)).pass)
    check(!GateOracle.search("T02","299792458",answer.copy(text="299792459 "+WebCitationEvidence.marker(nist)),listOf(nist)).pass)
    check(!GateOracle.search("T02","299792458",answer,emptyList()).pass)
    println("PASS original preflight + observed excerpt + ${positives.size} unit positives + ${negatives.size} negatives + binding/domain/exact-answer negatives")
}
