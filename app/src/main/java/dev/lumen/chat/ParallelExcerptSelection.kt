package dev.lumen.chat

import java.util.Locale

/** Conservative ranking only, not fact verification. Return a single exact
 * substring of one actual provider excerpt. No URL, request, or state changes. */
internal object ParallelExcerptSelection {
    private const val MAX_PASSAGES=12
    private const val MAX_SCAN=8192
    private const val MAX_EXCERPT=600
    private const val STEP=300
    private val words=Regex("[\\p{L}\\p{N}]{3,48}")
    private val stop=setOf("the","and","for","from","with","that","about","find","look","search","web","site","www","com","gov",
        "найди","найти","поищи","поиск","интернет","интернете","сайт","сайте","для","что","как","или","это","при")
    private val link=Regex("""\]\(https?://|https?://""",RegexOption.IGNORE_CASE)
    private val navigation=setOf("navigation","menu","login","signin","home","directory","archive","help","навигация","меню","вход","архив","каталог","справочник","назад")
    private fun terms(text:String)=words.findAll(text.lowercase(Locale.ROOT)).map{it.value}.filter{it !in stop}.toSet()
    private data class Candidate(val text:String,val hits:Int,val titleHits:Int,val menu:Boolean,val substantive:Boolean)
    private fun window(text:String,start:Int):String {
        var from=start.coerceIn(0,text.length)
        // Avoid partial UTF-16 and partial words where a nearby natural boundary exists.
        if(from>0&&text.getOrNull(from)?.isLowSurrogate()==true)from++
        if(from>0&&!text[from-1].isWhitespace()&&text.getOrNull(from)?.isWhitespace()==false){
            val next=(from until minOf(from+32,text.length)).firstOrNull{text[it].isWhitespace()}
            if(next!=null)from=next+1
        }
        var end=minOf(from+MAX_EXCERPT,text.length)
        if(end>from&&text[end-1].isHighSurrogate())end--
        if(end<text.length&&end>from&&!text[end].isWhitespace()&&!text[end-1].isWhitespace()){
            val last=(maxOf(from,end-32) until end).lastOrNull{text[it].isWhitespace()}
            if(last!=null&&last>from)end=last
        }
        return text.substring(from,end).trim()
    }
    fun select(query:String,title:String,excerpts:List<String>):String? {
        val wanted=terms(query.take(1000))
        val titleTerms=terms(title.take(200)).intersect(wanted)
        val passages=excerpts.take(MAX_PASSAGES).map{it.take(MAX_SCAN)}.filter{it.isNotBlank()}
        if(passages.isEmpty())return null
        fun classify(s:String):Candidate {
            val ts=terms(s)
            val hits=ts.count{it in wanted}
            val links=link.findAll(s).take(16).count()
            val navWords=ts.count{it in navigation}
            val nav=(links>=3&&ts.size<=links*12)||(links>=2&&navWords>=1)||
                (navWords>=3&&s.count{it=='|'}>=4&&s.none(Char::isDigit))
            return Candidate(s,hits,ts.count{it in titleTerms},nav,ts.size>=5)
        }
        val first=classify(window(passages.first(),0))
        // Preserve a short meaningful first excerpt instead of chasing a
        // marginally denser keyword match elsewhere.
        if(!first.menu&&passages.first().length<=MAX_EXCERPT&&first.hits>=minOf(2,wanted.size))return first.text
        if(wanted.isEmpty())return first.text
        var best=first
        for(p in passages){
            val starts=sortedSetOf<Int>()
            starts.addAll(0 until p.length step STEP)
            p.indices.asSequence().filter{p[it]=='\n'&&it+1<p.length}.take(64).forEach{starts.add(it+1)}
            for(start in starts){
                val c=classify(window(p,start))
                if(c.menu||!c.substantive||c.hits==0)continue
                val clearlyBetter=if(best.menu)c.hits>=1
                    else c.hits>=best.hits+2 || best.hits==0&&c.hits>=minOf(2,wanted.size)
                if(clearlyBetter)best=c
                // Title/query overlap is a tie-break only *after* leaving the
                // original passage; it cannot by itself displace provider order.
                else if(best!==first&&c.hits==best.hits&&c.titleHits>best.titleHits)best=c
            }
        }
        return best.text.takeIf{it.isNotBlank()}
    }
}
