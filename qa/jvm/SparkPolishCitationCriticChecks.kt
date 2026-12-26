package dev.lumen.chat

/** The actual stored evidence, compact label and range target are independently
 * checked without constructing an Android TextView or calling a search/API. */
private fun evidence(title:String,url:String)=WebSource(title,url,"Actual excerpt",1234L)
fun main(){
    val a=evidence("Team Spirit выиграла The International very long article title", "https://www.championat.com/cybersport/news?id=one")
    val b=evidence("Другой материал того же домена", "https://www.championat.com/cybersport/news?id=two")
    val c=evidence("Чемпионы The International", "https://www.dota2.com/newsentry/12345")
    val bindings=WebCitationEvidence.bindings(listOf(a,b,c))
    val labels=bindings.mapValues{WebCitationEvidence.label(it.value,bindings)}
    check(bindings.size==3&&labels.values.toSet().size==3)
    check(labels.values.all{it.length<=32&&"Team Spirit" !in it&&"Чемпионы" !in it&&"www." !in it})
    check(labels.getValue(WebCitationEvidence.id(a)).contains("championat.com"))
    check(labels.getValue(WebCitationEvidence.id(c))=="dota2.com")
    val tagA=WebCitationEvidence.marker(a);val tagB=WebCitationEvidence.marker(b);val tagC=WebCitationEvidence.marker(c)
    val unknown="[[src:ffffffffffffffff]]"
    val raw="  # Итог **Фактический результат $tagA**.\r\n\r\n"+
        "Официальная публикация $tagC.\n\n`$tagB` и [2] остаются.\n"+
        "\\(x $tagB\\)\n\n| A | B |\n| --- | --- |\n| $tagB | C |\n\n"+
        "```txt\n$tagB\n```\n\nДругая ссылка $tagB, неизвестная $unknown."
    val p=CitationPresentation.markdown(raw,labels,false,projectUnknown=true)
    check(p.links.map{it.id}==listOf(WebCitationEvidence.id(a),WebCitationEvidence.id(c),WebCitationEvidence.id(b)))
    check(p.links.all{it.start>=0&&it.end<=p.text.length&&p.text.substring(it.start,it.end)=="‹${labels.getValue(it.id)}›"})
    check(p.links.zipWithNext().all{(l,r)->l.end<=r.start})
    check(p.links.map{bindings.getValue(it.id).url}==listOf(a.url,c.url,b.url))
    check("`$tagB`" in p.text&&"[2]" in p.text&&"\\(x $tagB\\)" in p.text&&"| $tagB | C |" in p.text&&"```txt\n$tagB\n```" in p.text)
    check("‹источник недоступен›" in p.text&&unknown !in p.text)
    // Legacy responses without binding must not gain an action. Source syntax
    // is neutralized only in ordinary prose, stored raw answer stays unchanged.
    val noEvidence=CitationPresentation.prose("Факт $tagA. Код `$tagA`", emptyMap(),projectUnknown=true)
    check(noEvidence.used.isEmpty()&&noEvidence.links.isEmpty())
    check("‹источник недоступен›" in noEvidence.text&&"`$tagA`" in noEvidence.text)
    val stale=WebCitationEvidence.bindings(listOf(a.copy(url="http://private.invalid"),b,c))
    val staleLabels=stale.mapValues{WebCitationEvidence.label(it.value,stale)}
    val filtered=CitationPresentation.prose("$tagA и $tagB",staleLabels,projectUnknown=true)
    check(filtered.links.single().id==WebCitationEvidence.id(b)&&stale.getValue(filtered.links.single().id).url==b.url)
    check("‹источник недоступен›" in filtered.text)
    for(n in 6 until tagA.length){
        val tail=tagA.take(n)
        val stream=CitationPresentation.prose("Факт $tagC. $tail",labels,streaming=true,projectUnknown=true)
        check(stream.links.size==1&&tail !in stream.text)
        val final=CitationPresentation.prose("Факт $tagC. $tail",labels,streaming=false,projectUnknown=true)
        check(final.links.size==1&&tail !in final.text&&"‹источник недоступен›" in final.text)
    }
    println("PASS compact same-host marker labels and exact URL/ranges; protected literals, unbound/invalid sources, safe partial streaming without retargeting")
}
