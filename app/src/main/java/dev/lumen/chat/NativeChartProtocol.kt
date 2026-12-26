package dev.lumen.chat

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs

/** Small declarative drawing only. No external resources, expression evaluation,
 * scripts or inferred samples. Parse the entire strict bounded frame or reject. */
internal object NativeChartProtocol {
    const val HEADER="spark-chart"
    const val MAX_POINTS=64
    const val MAX_BARS=24
    private const val MAX_CHARS=16384
    private const val HINT="\n\n[Spark native chart: render one chart using a fenced spark-chart JSON block, not HTML/SVG/code. Line: {\"type\":\"line\",\"xLabel\":\"x\",\"yLabel\":\"y\",\"points\":[[0,0],[1,2]]}. Bar: {\"type\":\"bar\",\"yLabel\":\"Units\",\"bars\":[[\"A\",12],[\"B\",18]],\"percentToggle\":false}. Optional title; bar optional xLabel. Use exact numeric data and axis names/units from this task, never example values or invented samples; line x strictly increasing (2–64 points), at most 24 bars. Set percentToggle=true only when requested and all values nonnegative with positive sum. Client draws axes, ticks and proportional bars, styles and controls. Output valid JSON only inside the fence, no extra keys. Outside the block, be concise; for chart-only/no-prose return only the block. Clarify missing data; never fabricate.]"

    data class NumberValue(val value:Double,val text:String) {
        internal fun decimal()=BigDecimal(text)
    }
    data class Point(val x:NumberValue,val y:NumberValue)
    data class BarItem(val label:String,val value:NumberValue)
    sealed interface Chart { val title:String?; val xLabel:String?; val yLabel:String }
    data class Line(override val title:String?,override val xLabel:String,override val yLabel:String,val points:List<Point>):Chart
    data class Bar(override val title:String?,override val xLabel:String?,override val yLabel:String,val bars:List<BarItem>,val percentToggle:Boolean):Chart {
        private val total by lazy {bars.fold(BigDecimal.ZERO){a,b->a+b.value.decimal()}}
        fun percent(item:BarItem):Double = if(total.signum()>0)item.value.decimal().multiply(BigDecimal(100)).divide(total,15,RoundingMode.HALF_UP).toDouble() else 0.0
        fun percentText(item:BarItem):String {
            check(percentToggle&&total.signum()>0)
            val numerator=item.value.decimal().multiply(BigDecimal(100))
            val rounded=numerator.divide(total,2,RoundingMode.HALF_UP)
            return (if(rounded.multiply(total).compareTo(numerator)!=0)"≈" else "")+rounded.stripTrailingZeros().toPlainString()+"%"
        }
    }

    private val action=Regex("""^\s*(?:(?:пожалуйста|please|можешь|можете|can you|could you)[,\s]+)*(?:нарису\p{L}*|постро\p{L}*|покаж\p{L}*|сдела\p{L}*|созда\p{L}*|изобраз\p{L}*|визуализир\p{L}*|вывед\p{L}*|draw|plot|show|create|make|build|visualize)(?![\p{L}\p{M}\p{N}_])""",RegexOption.IGNORE_CASE)
    private val chart=Regex("""(?<![\p{L}\p{M}])(?:график\p{L}*|столбчат\p{L}*\s+диаграмм\p{L}*|линейн\p{L}*\s+диаграмм\p{L}*|(?:line|bar)\s+(?:chart|graph)|plot)(?![\p{L}\p{M}])""",RegexOption.IGNORE_CASE)
    private val bar=Regex("""столбчат\p{L}*|\bbar\s+(?:chart|graph)\b""",RegexOption.IGNORE_CASE)
    private val exclusions=Regex("""\b(?:svg|html|javascript|css|canvas|png|jpeg|jpg|webp|pdf|docx|xlsx|csv|json|viewbox|python|matplotlib|d3|chart\.js|download|export|file|source|website|schedule|timetable|timeline|dropdown|hover|drilldown|selection|logarithmic|log\s+scale|pie\s+chart|scatter\s+plot|histogram|stacked|grouped|multi[- ]?series|3d|mermaid|zoom|drag|slider|animation)\b|(?:график\s+(?:работ\p{L}*|заняти\p{L}*|смен\p{L}*|пар(?![\p{L}\p{M}\p{N}_])|дежурств\p{L}*)|расписани\p{L}*|файл\p{L}*|документ\p{L}*|скач\p{L}*|экспорт\p{L}*|сайт\p{L}*|кругов\p{L}*|сектор\p{L}*|гистограмм\p{L}*|логарифм\p{L}*|тр[её]хмер\p{L}*|нескольк\p{L}*\s+(?:график|линий|сери)|две\s+(?:линии|серии)|два\s+график|двумя\s+осями|втор\p{L}*\s+ос[ьи]|накоплен\p{L}*|с\s+группировкой|двиг\p{L}*|перетаскива\p{L}*|масштабир\p{L}*|ползун\p{L}*|слайдер\p{L}*|анимаци\p{L}*|цвет\p{L}*|красн\p{L}*|син\p{L}*\s+цвет|зел[её]н\p{L}*|фиолетов\p{L}*|пунктир\p{L}*|штрих\p{L}*|двух\s+осей|много\s+сери|всплыва\p{L}*|(?:при|по)\s+(?:нажати\p{L}*|клик\p{L}*|наведени\p{L}*)|выб(?:ор|ира\p{L}*)\s+(?:категори\p{L}*|столб\p{L}*|точк\p{L}*)|custom\s+colou?r|\bcolors?\b)""",RegexOption.IGNORE_CASE)
    private val controls=Regex("""интерактив\p{L}*|переключ\p{L}*|кноп\p{L}*|регулиров\p{L}*|изменяем\p{L}*|interactive|switch|toggle|button|adjustable""",RegexOption.IGNORE_CASE)
    private val percent=Regex("""(?:процент\p{L}*|дол[яиюе]\p{L}*|percent\p{L}*|share\b|%)""",RegexOption.IGNORE_CASE)
    private val numerical=Regex("""(?:\d|[xy]\s*=|[a-zа-яё]\s*\(\s*x\s*\)\s*=)""",RegexOption.IGNORE_CASE)
    private val evidence=Regex("""(?:данн\p{L}*|точк\p{L}*|значен\p{L}*|результат\p{L}*|выручк\p{L}*|продаж\p{L}*|температур\p{L}*|стоимост\p{L}*|цен\p{L}*|курс\p{L}*|data|points|values|sales|temperature|price|trend)""",RegexOption.IGNORE_CASE)
    private val negated=Regex("""(?:не\s+(?:рисуй|строй|создавай|делай|показывай)\s+(?:мне\s+)?(?:график|диаграмм)|do not\s+(?:draw|plot|create|show))""",RegexOption.IGNORE_CASE)
    // Only the actual latest user message, not system/evidence or old generated frames.
    fun requested(messages:List<ChatMessage>):Boolean {
        val user=messages.lastOrNull()?.takeIf{it.role=="user"}?:return false
        if(user.attachments.isNotEmpty()||user.text.length !in 1..1600||'\u0060' in user.text)return false
        val text=user.text.trim().lowercase(Locale.ROOT)
        if(!action.containsMatchIn(text)||!chart.containsMatchIn(text)||exclusions.containsMatchIn(text)||
            negated.containsMatchIn(text)||ChatCapabilities.sourceOnly(messages)||ChatArtifactIntent.resolve(messages)!=null)return false
        if(!numerical.containsMatchIn(text)&&!evidence.containsMatchIn(text))return false
        if(controls.containsMatchIn(text)&&!(bar.containsMatchIn(text)&&percent.containsMatchIn(text)))return false
        return true
    }
    fun prepare(messages:List<ChatMessage>):List<ChatMessage> = messages.dropLast(1)+messages.last().let{it.copy(text=it.text+HINT)}
    fun isFence(header:String):Boolean=header.trim().equals(HEADER,true)

    fun parse(code:String):Chart?=if(code.length !in 2..MAX_CHARS)null else try{Reader(code).chart()}catch(_:IllegalArgumentException){null}

    private class Reader(private val src:String){
        private var i=0
        private fun peek():Char=src.getOrElse(i){'\u0000'}
        private fun space(){while(peek() in " \n\t\r")i++}
        private fun consume(c:Char):Boolean{space();return if(peek()==c){i++;true}else false}
        private fun expect(c:Char){require(consume(c))}
        private fun string():String{
            expect('"');val out=StringBuilder()
            while(i<src.length){
                val c=src[i++]
                if(c=='"'){
                    val result=out.toString()
                    require(result.isNotBlank()&&result==result.trim()&&result.length<=120&&result.none{it.isISOControl()||it in '\u202A'..'\u202E'||it in '\u2066'..'\u2069'})
                    // Escaped and literal UTF-16 must be valid; no isolated surrogates.
                    var j=0
                    while(j<result.length){if(result[j].isHighSurrogate()){require(result.getOrNull(j+1)?.isLowSurrogate()==true);j+=2}else{require(!result[j].isLowSurrogate());j++}}
                    return result
                }
                require(c>=' ')
                if(c!='\\')out.append(c) else {
                    require(i<src.length)
                    when(val e=src[i++]){
                        '"','\\','/'->out.append(e)
                        'u'->{require(i+4<=src.length);val hex=src.substring(i,i+4);require(hex.all{it in '0'..'9'||it in 'a'..'f'||it in 'A'..'F'});out.append(hex.toInt(16).toChar());i+=4}
                        else->throw IllegalArgumentException("Invalid label escape")
                    }
                }
                require(out.length<=120)
            }
            throw IllegalArgumentException("Unclosed string")
        }
        private fun number():NumberValue{
            space();val start=i
            if(peek()=='-')i++
            if(peek()=='0')i++ else {require(peek() in '1'..'9');while(peek() in '0'..'9')i++}
            if(peek()=='.'){i++;require(peek() in '0'..'9');while(peek() in '0'..'9')i++}
            if(peek()=='e'||peek()=='E'){i++;if(peek()=='+'||peek()=='-')i++;require(peek() in '0'..'9');while(peek() in '0'..'9')i++}
            require(i-start in 1..48)
            val raw=src.substring(start,i)
            val decimal=BigDecimal(raw)
            require(decimal.signum()==0||decimal.abs()>=BigDecimal("1e-12")&&decimal.abs()<=BigDecimal("1e15"))
            val value=decimal.toDouble()
            require(value.isFinite()&&abs(value)<=1e15)
            return NumberValue(if(value==0.0)0.0 else value,if(decimal.signum()==0)"0" else decimal.stripTrailingZeros().toPlainString())
        }
        private fun bool():Boolean{
            space()
            for((s,b) in listOf("true" to true,"false" to false))if(src.startsWith(s,i)){i+=s.length;return b}
            throw IllegalArgumentException("Expected boolean")
        }
        private fun <T> array(max:Int,read:()->T):List<T>{
            expect('[');val result=ArrayList<T>()
            if(consume(']'))return result
            do{require(result.size<max);result.add(read())}while(consume(','))
            expect(']');return result
        }
        fun chart():Chart{
            expect('{');val keys=HashSet<String>()
            var type:String?=null;var title:String?=null;var xLabel:String?=null;var yLabel:String?=null
            var points:List<Point>?=null;var bars:List<BarItem>?=null;var toggle=false
            do{
                val key=string();require(keys.add(key));expect(':')
                when(key){
                    "type"->type=string()
                    "title"->title=string()
                    "xLabel"->xLabel=string().also{require(it.length<=64)}
                    "yLabel"->yLabel=string().also{require(it.length<=64)}
                    "points"->points=array(MAX_POINTS){expect('[');val x=number();expect(',');val y=number();expect(']');Point(x,y)}
                    "bars"->bars=array(MAX_BARS){expect('[');val label=string().also{require(it.length<=64)};expect(',');val v=number();expect(']');BarItem(label,v)}
                    "percentToggle"->toggle=bool()
                    else->throw IllegalArgumentException("Unknown key")
                }
            }while(consume(','))
            expect('}');space();require(i==src.length)
            val y=requireNotNull(yLabel)
            return when(type){
                "line"->{val p=requireNotNull(points);require(bars==null&&"percentToggle" !in keys&&p.size>=2&&p.zipWithNext().all{(a,b)->a.x.value<b.x.value});Line(title,requireNotNull(xLabel),y,p)}
                "bar"->{val b=requireNotNull(bars);require(points==null&&b.isNotEmpty()&&b.map{it.label}.toSet().size==b.size&&(!toggle||b.all{it.value.value>=0}&&b.any{it.value.value>0}));Bar(title,xLabel,y,b,toggle)}
                else->throw IllegalArgumentException("Unsupported chart")
            }
        }
    }
}
