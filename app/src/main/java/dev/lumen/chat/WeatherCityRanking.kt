package dev.lumen.chat

import java.util.Locale
import kotlin.math.*

/** Deterministic place ranking from geocoder metadata, no GPS or guessed country. */
internal data class RankedCityChoice(val selected:WeatherCity?,val suggestions:List<WeatherCity>,val exact:Boolean,val unresolvedSameLabel:Boolean=false,val qualifierMismatch:Boolean=false)
internal object WeatherCityRanking {
    private const val NEAR_METERS=20_000.0
    private fun norm(s:String)=WeatherIntent.normalized(s)
    private fun populated(c:WeatherCity)=c.featureCode.startsWith("PPL")||c.featureCode.isBlank()
    private fun officialCity(c:WeatherCity)=c.featureCode=="PPLC"||c.featureCode.startsWith("PPLA")
    private fun realPopulated(c:WeatherCity)=officialCity(c)||c.featureCode in setOf("PPL","PPLG","PPLL")
    private fun nationalCapital(c:WeatherCity)=c.featureCode=="PPLC"
    private fun knownMajor(c:WeatherCity)=c.featureCode.startsWith("PPLA")||nationalCapital(c)
    private fun tags(c:WeatherCity):Set<String>{
        val labels=mutableListOf(c.region,c.country,c.countryCode,c.admin2,c.admin3)
        if(c.countryCode.isNotBlank()){
            val country=Locale("",c.countryCode)
            labels+=country.getDisplayCountry(Locale.ENGLISH)
            labels+=country.getDisplayCountry(Locale.forLanguageTag("ru"))
        }
        return labels.filter{it.isNotBlank()}.map(::norm).toSet()
    }
    private fun identity(c:WeatherCity):String? {
        // A shared name without both admin region and country is not enough to merge places.
        if(c.name.isBlank()||c.region.isBlank()||c.country.isBlank())return null
        return listOf(c.name,c.region,c.country).joinToString("\u0001", transform=::norm)
    }
    private fun compatible(a:WeatherCity,b:WeatherCity)=a.countryCode.isBlank()||b.countryCode.isBlank()||a.countryCode==b.countryCode
    private fun distance(a:WeatherCity,b:WeatherCity):Double{
        val la=Math.toRadians(a.latitude);val lb=Math.toRadians(b.latitude);val dlon=Math.toRadians(b.longitude-a.longitude)
        val h=sin((lb-la)/2).pow(2)+cos(la)*cos(lb)*sin(dlon/2).pow(2)
        return 2*6371008.8*asin(sqrt(h.coerceIn(0.0,1.0)))
    }
    private val canonicalOrder=compareByDescending<WeatherCity>{realPopulated(it)}
        .thenByDescending{it.population?:-1L}.thenByDescending{officialCity(it)}.thenBy{it.id}
    private fun sorted(cities:List<WeatherCity>)=cities.sortedWith(compareByDescending<WeatherCity>{it.population?:-1L}
        .thenByDescending{nationalCapital(it)}.thenByDescending{knownMajor(it)}.thenBy{it.id})

    private fun mergeable(a:WeatherCity,b:WeatherCity):Boolean{
        val gap=distance(a,b)
        if(gap>NEAR_METERS)return false
        val pa=a.population?:0L;val pb=b.population?:0L
        val differentDistrict=a.admin2.isNotBlank()&&b.admin2.isNotBlank()&&norm(a.admin2)!=norm(b.admin2)
        // If both are substantial, independently identified settlements in different
        // districts and not at the same city center, retain the genuine ambiguity.
        if(gap>5_000.0&&differentDistrict&&realPopulated(a)&&realPopulated(b)&&
            min(pa,pb)>=5_000L&&max(pa,pb)<min(pa,pb)*10L)return false
        return true
    }
    /** Complete-link geographic clusters: no transitive chain merging remote same-name towns. */
    private fun nearDedup(cities:List<WeatherCity>):List<WeatherCity>{
        val groups=ArrayList<MutableList<WeatherCity>>()
        for(city in cities.distinctBy{it.id}.sortedWith(canonicalOrder)){
            val key=identity(city)
            val group=if(key==null)null else groups.firstOrNull{g->
                g.all{identity(it)==key&&compatible(it,city)&&mergeable(it,city)}
            }
            if(group==null)groups.add(mutableListOf(city))else group.add(city)
        }
        return groups.map{it.minWithOrNull(canonicalOrder)!!}
    }
    /** Remote identical-label entries can still be resolved if one official, populated city
     * dominates the known small alternatives. Without evidence, never guess from result order. */
    private fun dominantWithinIdentity(group:List<WeatherCity>):WeatherCity?{
        if(group.size==1)return group.single()
        if(group.any{a->group.any{b->!compatible(a,b)}})return null
        val top=group.sortedWith(canonicalOrder).first();val others=group.filter{it.id!=top.id}
        val pop=top.population?:return null
        if(!realPopulated(top)||others.any{nationalCapital(it)})return null
        val second=others.maxOfOrNull{it.population?:0L}?:0L
        if(pop<maxOf(1L,second)*10L)return null
        val official=officialCity(top)&&pop>=25_000L&&others.none{officialCity(it)}&&
            others.all{it.population!=null||it.featureCode in setOf("PPL","PPLX","PPLL","PPLH","PPLQ","PPLW")}
        val ordinary=pop>=50_000L&&others.all{it.population!=null||it.featureCode in setOf("PPLX","PPLH","PPLQ","PPLW")}
        return if(official||ordinary)top else null
    }
    private fun collapsed(cities:List<WeatherCity>):List<WeatherCity>{
        val near=nearDedup(cities)
        val groups=near.groupBy{identity(it)?:("unknown:"+it.id)}
        return groups.values.flatMap{group->dominantWithinIdentity(group)?.let{listOf(it)}?:group}
    }
    /** Decorate only genuinely ambiguous suggestions with actual provider districts.
     * If identical display labels still can't be distinguished, don't ask the user to
     * repeat the same text; return an explicit unresolved indication instead. */
    private fun suggestions(raw:List<WeatherCity>,exact:Boolean):RankedCityChoice{
        val ranked=sorted(collapsed(raw))
        var unresolved=false
        val output=ArrayList<WeatherCity>()
        for(group in ranked.groupBy{norm(it.label)}.values){
            if(group.size==1){output.add(group.single());continue}
            val decorated=group.map{c->
                val district=listOf(c.admin2,c.admin3).filter{it.isNotBlank()&&norm(it) !in setOf(norm(c.name),norm(c.region),norm(c.country))}
                    .distinctBy(::norm).firstOrNull{d->group.count{other->norm(d) in setOf(norm(other.admin2),norm(other.admin3))}==1}
                c.copy(displayDistrict=district.orEmpty())
            }
            val unique=decorated.groupBy{norm(it.label)}
            for(bucket in unique.values){
                // If a remaining record has no district it can't identify itself
                // unambiguously by repeating the already-provided region/country.
                if(bucket.size==1&&bucket.single().displayDistrict.isNotBlank()&&WeatherIntent.cityParts(bucket.single().label)!=null)output.add(bucket.single())
                else unresolved=true
            }
        }
        return RankedCityChoice(null,sorted(output).take(3),exact,unresolved)
    }
    private fun qualifiersMatch(city:WeatherCity,qualifiers:List<String>)=qualifiers.all{q->
        val key=WeatherIntent.regionQualificationKey(q)
        if(key!=null)key==WeatherIntent.regionQualificationKey(city.region) else norm(q) in tags(city)
    }
    fun exactIdentity(name:String,qualifiers:List<String>,id:Long,raw:List<WeatherCity>):WeatherCity? {
        val sameId=raw.filter{it.id==id}.distinct()
        val city=sameId.singleOrNull()?.takeIf{WeatherIntent.placeNameKey(it.name)==WeatherIntent.placeNameKey(name)&&qualifiersMatch(it,qualifiers)}?:return null
        // A numbered, district-qualified choice must keep that verified
        // district visible in the actual saved schedule and success receipt.
        val district=listOf(city.admin2,city.admin3).firstOrNull{d->d.isNotBlank()&&
            norm(d) !in setOf(norm(city.name),norm(city.region),norm(city.country))&&qualifiers.any{norm(it)==norm(d)}}
        return if(district!=null)city.copy(displayDistrict=district)else city
    }
    fun rank(name:String,qualifiers:List<String>,raw:List<WeatherCity>):RankedCityChoice{
        val filtered=raw.distinctBy{it.id}.filter{city->qualifiersMatch(city,qualifiers)}
        // Never suggest a place outside the explicitly named region/country
        // as if it were the answer. A new user clarification may remove or
        // change the qualifier, but the ranking cannot bypass it.
        if(qualifiers.isNotEmpty()&&filtered.isEmpty())return RankedCityChoice(null,emptyList(),false,qualifierMismatch=true)
        val exact=filtered.filter{WeatherIntent.placeNameKey(it.name)==WeatherIntent.placeNameKey(name)}
        val exactPlaces=exact.filter(::populated)
        // Populated city records take precedence over a like-named administrative polygon.
        val pool=collapsed(if(exactPlaces.isNotEmpty())exactPlaces else exact)
        if(pool.size==1)return RankedCityChoice(pool.single(),emptyList(),true)
        if(pool.isEmpty())return suggestions(filtered,false)
        val ranked=sorted(pool)
        val top=ranked.first()
        val others=ranked.drop(1)
        val pop=top.population
        val second=others.maxOfOrNull{it.population?:0L}?:0L
        val hasUnknownSerious=others.any{it.population==null&&(nationalCapital(it)||it.featureCode=="PPLA"||it.featureCode.isBlank())}
        val otherNationalCapital=others.any(::nationalCapital)
        val dominantCapital=nationalCapital(top)&&pop!=null&&pop>=500_000L&&!otherNationalCapital&&
            !hasUnknownSerious&&pop>=maxOf(1L,second)*10L&&
            (others.all{it.population!=null}||pop>=3_000_000L)
        val dominantCity=pop!=null&&pop>=250_000L&&!otherNationalCapital&&
            others.all{it.population!=null}&&pop>=maxOf(1L,second)*20L
        // A first-level regional capital may have same-country, ordinary
        // homonyms whose population is omitted by the geocoder. Permit that
        // narrow case only after the user explicitly names the country and
        // the filtered exact candidates are all in that country. Neither an
        // unknown official seat nor a substantial known rival is ignored.
        val explicitCountry=top.countryCode.isNotBlank()&&qualifiers.any{q->
            val locale=Locale("",top.countryCode)
            norm(q) in listOf(top.country,top.countryCode,locale.getDisplayCountry(Locale.ENGLISH),
                locale.getDisplayCountry(Locale.forLanguageTag("ru"))).map(::norm)
        }
        val dominantRegionalCapital=explicitCountry&&top.featureCode=="PPLA"&&pop!=null&&pop>=250_000L&&
            others.any{it.population==null}&&pop>=maxOf(1L,second)*20L&&
            others.all{it.countryCode==top.countryCode&&!officialCity(it)&&it.featureCode.isNotBlank()&&
                (it.population!=null||it.featureCode in setOf("PPL","PPLL"))}
        return if(dominantCapital||dominantCity||dominantRegionalCapital)RankedCityChoice(top,emptyList(),true)
        else suggestions(ranked,true)
    }
}
