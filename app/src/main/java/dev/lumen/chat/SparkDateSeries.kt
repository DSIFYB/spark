package dev.lumen.chat

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate

/** A tiny read-only graph is allowed only for a complete, explicitly dated
 * two-column series. Never scrape arbitrary mixed rows or infer ordering,
 * values, dates, units, gaps, or missing points from model prose. */
internal object SparkDateSeries {
    data class Point(val x:Float,val y:Float)
    data class Value(val points:List<Point>,val firstDate:String,val lastDate:String)
    private val dateHeader=Regex("""(?:дата|день|date|day)(?:\s*\(iso\))?""",RegexOption.IGNORE_CASE)
    private val datePattern=Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2}""")
    private val decimal=Regex("""[+−-]?[0-9]{1,14}(?:[.,][0-9]{1,9})?""")
    internal fun number(raw:String):BigDecimal? {
        if(!decimal.matches(raw))return null
        if(',' in raw){
            // 1,234 can denote either a decimal or thousands. Don't guess.
            val whole=raw.substringBefore(',').trimStart('+','-','−')
            if(raw.substringAfter(',').length==3&&whole.length<=3&&whole.any{it!='0'})return null
        }
        return raw.replace('−','-').replace(',','.').toBigDecimalOrNull()
    }
    fun plotFits(widthDp:Float,textDp:Float):Boolean=widthDp.isFinite()&&textDp.isFinite()&&textDp>0f&&
        widthDp>=maxOf(210f,textDp*13f)
    fun from(table:MarkdownTable):Value? {
        if(table.header.size!=2||!dateHeader.matches(table.header[0].trim())||table.header[1].isBlank()||
            table.omittedRows!=0||table.clippedCells||table.rows.size !in 3..24)return null
        val days=ArrayList<Long>(table.rows.size)
        val values=ArrayList<BigDecimal>(table.rows.size)
        for(row in table.rows){
            if(row.size!=2)return null
            val date=row[0]
            if(!datePattern.matches(date))return null
            val day=runCatching{LocalDate.parse(date).toEpochDay()}.getOrNull()?:return null
            if(days.lastOrNull()?.let{it>=day}==true)return null
            val value=number(row[1])?:return null
            days+=day;values+=value
        }
        val lowest=values.minOrNull()?:return null
        val delta=values.maxOrNull()!!-lowest
        val first=days.first();val span=(days.last()-first).toDouble()
        return Value(days.indices.map{i->
            Point(((days[i]-first)/span).toFloat(),if(delta.signum()==0).5f
                else (values[i]-lowest).divide(delta,MathContext.DECIMAL64).toFloat())
        },table.rows.first()[0],table.rows.last()[0])
    }
}
