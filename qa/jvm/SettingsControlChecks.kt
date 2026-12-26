package dev.lumen.chat

import kotlin.math.pow
private fun luminance(value:Int):Double{
    fun component(shift:Int):Double{
        val v=((value ushr shift) and 255)/255.0
        return if(v<=.04045)v/12.92 else ((v+.055)/1.055).pow(2.4)
    }
    return .2126*component(16)+.7152*component(8)+.0722*component(0)
}
private fun contrast(a:Int,b:Int):Double{
    val x=luminance(a);val y=luminance(b)
    return (maxOf(x,y)+.05)/(minOf(x,y)+.05)
}
private fun accentChecks(){
    val styles=SparkAccentStyle.entries
    check(styles.size==5&&styles.map{it.id}.distinct().size==5)
    check(SparkAccentStyle.stored(null)==SparkAccentStyle.DEFAULT)
    check(SparkAccentStyle.stored("unexpected")==SparkAccentStyle.DEFAULT)
    var raw:String?=null
    var writes=0
    var fail=false
    fun store()=AccentPreference({raw},{value->writes++;if(fail)false else{raw=value;true}})
    val original=store()
    check(original.current()==SparkAccentStyle.DEFAULT&&writes==0)
    for(s in styles)for(dark in listOf(false,true)){
        s.color(dark,0xFF123456.toInt());s.surface(dark,0xFF654321.toInt())
    }
    check(writes==0)
    for(s in styles.drop(1)){
        val before=writes
        check(original.save(s)&&store().current()==s&&writes==before+1)
        check(original.save(s)&&writes==before+1)
    }
    val beforeFailure=raw
    fail=true
    check(!original.save(SparkAccentStyle.DEFAULT)&&raw==beforeFailure&&store().current()==styles.last())
    fail=false
    check(original.save(SparkAccentStyle.DEFAULT)&&store().current()==SparkAccentStyle.DEFAULT)
    val fallback=0xFF123456.toInt()
    for(dark in listOf(false,true)){
        check(SparkAccentStyle.DEFAULT.color(dark,fallback)==fallback)
        check(SparkAccentStyle.DEFAULT.surface(dark,fallback)==fallback)
        val base=if(dark)listOf(0xFF121212.toInt(),0xFF1C1C1C.toInt(),0xFF272727.toInt(),0xFF151515.toInt())
            else listOf(0xFFFAFAFA.toInt(),0xFFFFFFFF.toInt(),0xFFF0F0EF.toInt())
        val muted=if(dark)listOf(0xFFA7A7A5.toInt(),0xFFA0A0A0.toInt())
            else listOf(0xFF626260.toInt(),0xFF646464.toInt())
        for(s in styles.drop(1)){
            val color=s.color(dark,0);val fill=s.surface(dark,0)
            check((color ushr 24)==255&&(fill ushr 24)==255)
            check((base+fill).all{contrast(color,it)>=4.5}){"contrast: ${s.id} dark=$dark"}
            check(muted.all{contrast(it,fill)>=4.5}){"muted contrast: ${s.id} dark=$dark"}
        }
    }
    check(SparkAccent.darkFromInk(0xFFF2F2F1.toInt())&&!SparkAccent.darkFromInk(0xFF191919.toInt()))
    println("PASS 4 optional accent palettes/2 themes, default exact fallback, active+muted contrast >=4.5:1 and preview/read/save persistence policy")
}

fun main(){
    accentChecks()
    check(!SparkLocale.resolve(SparkLanguage.SYSTEM,"ru"))
    check(SparkLocale.resolve(SparkLanguage.SYSTEM,"en")&&SparkLocale.resolve(SparkLanguage.SYSTEM,"zh"))
    check(!SparkLocale.resolve(SparkLanguage.RUSSIAN,"en")&&SparkLocale.resolve(SparkLanguage.ENGLISH,"ru"))
    check(SparkLanguage.stored("unexpected")==SparkLanguage.SYSTEM&&SparkLanguage.stored("en")==SparkLanguage.ENGLISH)
    check(SettingsLayout.TAP_DP==48&&SettingsLayout.ROW_DP>=SettingsLayout.TAP_DP)
    check(SettingsLayout.width(280,1f)==264&&SettingsLayout.width(320,1f)==296)
    check(SettingsLayout.width(1440,3f)==1368&&SettingsLayout.width(4096,2f)==1040)
    check(SettingsLayout.heightCap(640)==499&&SettingsLayout.heightCap(1)==1)
    val mapping=SettingsControlScale
    check(mapping.temperatureValue(0)==0.0&&mapping.temperatureValue(20)==2.0)
    for(step in 0..20){
        val value=mapping.temperatureValue(step)
        check(mapping.temperatureProgress(value)==step)
        check(mapping.temperatureLabel(value).matches(Regex("[0-2]\\.[0-9]")))
        check(mapping.validTemperature(value))
    }
    check(mapping.temperatureLabel(null)=="Авто"&&mapping.temperatureLabel(.25)=="0.25")
    check(mapping.temperatureLabel(2.5)=="2.5"&&!mapping.validTemperature(2.5))
    val imported=TemperatureDraft(.25)
    check(!imported.auto&&!imported.changed&&imported.value==.25)
    imported.setAuto(true);check(imported.auto&&imported.changed)
    imported.setAuto(false);check(imported.value==.25&&!imported.changed)
    imported.move(3);check(imported.value==.3&&imported.changed)
    imported.setAuto(true);imported.setAuto(false);check(imported.value==.3)
    val invalid=TemperatureDraft(2.5)
    check(invalid.value==2.5&&!invalid.changed&&mapping.temperatureProgress(invalid.value)==20)
    invalid.setAuto(true);invalid.setAuto(false);check(invalid.value==2.5&&!invalid.changed)
    invalid.move(20);check(invalid.value==2.0&&invalid.changed)
    val auto=TemperatureDraft(null);check(auto.auto&&!auto.changed)
    auto.setAuto(false);check(auto.value==1.0&&auto.changed)
    auto.setAuto(true);check(!auto.changed)
    val cases=listOf<Int?>(null,0,500,1023,1024,2000,4096,8191,16384,123456,999999,1000000,1500000)
    for(cap in cases)for(cur in listOf(1024,4096,12345,16384,100000,1000000)){
        val steps=mapping.budgetSteps(cur,cap);val upper=mapping.budgetLimit(cap)
        check(steps==steps.distinct().sorted())
        if(upper<1024)check(steps.isEmpty())
        else{
            check(steps.first()==1024&&steps.last()==upper)
            check(steps.all{it in 1024..upper})
            if(cur<=upper)check(cur in steps)
            for((i,step)in steps.withIndex())check(mapping.nearestBudget(steps,step)==i)
        }
        check(mapping.effectiveBudget(cur,cap)==minOf(cur,upper))
        check(mapping.parseBudget(cur.toString(),cur,cap)==cur)
    }
    check(mapping.parseBudget("1 000 000",16384,null)==1000000)
    check(mapping.parseBudget("16 384",1024,20000)==16384)
    check(mapping.parseBudget("12 345",4096,20000)==12345)
    check(mapping.parseBudget("20001",4096,20000)==null)
    check(mapping.parseBudget("1000000",1000000,20000)==1000000)
    check(mapping.parseBudget("1024",16384,1023)==null)
    check(mapping.parseBudget("1023",16384,null)==null)
    check(mapping.parseBudget("1000001",16384,null)==null)
    for(x in listOf("0","", "-1","1.5","hello","9999999999999999999","  ","2,048"))
        check(mapping.parseBudget(x,4096,null)==null)
    check(mapping.grouped(1000000)=="1 000 000")
    check(mapping.grouped(16384)=="16 384")
    val ordinal=listOf("none","minimal","low","medium","high","xhigh","max")
    for(mask in 0 until (1 shl ordinal.size)){
        val actual=ordinal.filterIndexed{i,_->(mask and (1 shl i))!=0}
        val offered=actual.reversed()+actual.take(1)+listOf("","default","enabled","disabled","ultra","unknown")
        check(mapping.reasoningSteps(offered)==actual)
        check(mapping.reasoningSteps(offered).all{it in offered})
    }
    check(mapping.reasoningSteps(listOf("high","low"))==listOf("low","high"))
    check(mapping.reasoningSteps(listOf("enabled","disabled","default","ultra")).isEmpty())
    val actual=ReasoningProfiles.choices("https://lachuga.shop/api/llm/v1",ModelInfo("kimi-k3.2-flash"),experimental=true)
    val shown=QuickReasoningPolicy.available(actual+actual.take(2))
    check(shown==actual&&shown.first().id.isBlank()&&shown.any{it.id=="max"}&&shown.any{it.id=="ultra"})
    check(QuickReasoningPolicy.current("default")==""&&QuickReasoningPolicy.current("stale")=="stale")
    check(QuickReasoningPolicy.columns(shown.size,360,1f)==2)
    check(QuickReasoningPolicy.columns(shown.size,280,1f)==1&&QuickReasoningPolicy.columns(shown.size,360,1.5f)==1)
    check(QuickReasoningPolicy.columns(shown.size,320,1f)==1&&QuickReasoningPolicy.columns(shown.size,360,1.15f)==2)
    check(QuickReasoningPolicy.columns(shown.size,360,1.2f)==1&&QuickReasoningPolicy.columns(shown.size,480,2f)==1)
    check(QuickReasoningPolicy.columns(2,360,1f)==1)
    for(option in shown){
        check(QuickReasoningPolicy.requiresWarning(option,"")==(option.source==ReasoningSource.EXPERIMENTAL))
        check(!QuickReasoningPolicy.requiresWarning(option,option.id))
    }
    check(QuickReasoningPolicy.shortLabel(shown.first())=="Авто")
    for(mask in 0 until (1 shl ordinal.size)){
        val ids=ordinal.filterIndexed{i,_->(mask and (1 shl i))!=0}
        val candidates=listOf(ReasoningChoice("",ReasoningProfiles.label(""),ReasoningSource.DEFAULT),
            ReasoningChoice("ultra",ReasoningProfiles.label("ultra"),ReasoningSource.EXPERIMENTAL))+
            ids.reversed().mapIndexed{i,id->ReasoningChoice(id,ReasoningProfiles.label(id),
                if(i%2==0)ReasoningSource.EXPERIMENTAL else ReasoningSource.DECLARED)}
        val ordered=QuickReasoningPolicy.ranked(candidates+candidates.take(2))
        check(ordered.map{it.id}==(if(ids.size>=2)ids else emptyList()))
        check(QuickReasoningPolicy.at(ordered,-1)==null&&QuickReasoningPolicy.at(ordered,ordered.size)==null)
        for((i,choice)in ordered.withIndex())check(QuickReasoningPolicy.at(ordered,i)==choice&&choice in candidates)
    }
    val autoOnly=ReasoningProfiles.choices("https://api.anthropic.com/v1",ModelInfo("claude-opus-5"),experimental=true)
    check(QuickReasoningPolicy.available(autoOnly).map{it.id}==listOf(""))
    println("PASS compact sheet viewport cap/insets and 128 real slider subsets: Auto/unrankable modes separate, exact offered IDs, experimental warnings, narrow/large-font alternatives")
    println("PASS 21 exact temperature steps, Auto/manual/import preservation, 78 model cap/current combinations, exact integer budget, 128 ordinal reasoning subsets; never invent levels or rank special modes")
}
