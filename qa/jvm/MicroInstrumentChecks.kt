package dev.lumen.chat

import kotlin.math.abs

private fun near(actual:Float,expected:Float)=check(abs(actual-expected)<.0002f){"$actual != $expected"}
private fun model(raw:String)= (MarkdownTables.split(raw).single() as MarkdownTableSegment.Table).table

fun main(){
    val timer=SparkTimerCardPresentation
    val start=1000L;val deadline=start+120_000L
    val first=checkNotNull(timer.dial(true,start,deadline,start,true))
    near(first.secondsAngle,0f);near(first.fractionLeft,1f)
    val quarter=checkNotNull(timer.dial(true,start,deadline,start+15_000L,true))
    near(quarter.secondsAngle,90f);near(quarter.fractionLeft,.875f)
    val fast=checkNotNull(timer.dial(true,start,deadline,start+15_040L,true))
    near(fast.secondsAngle,90.24f);check(fast.fractionLeft<quarter.fractionLeft)
    val clock=checkNotNull(timer.dial(true,start,deadline,start+15_040L,false))
    near(clock.secondsAngle,90f);near(clock.fractionLeft,fast.fractionLeft)
    near(checkNotNull(timer.dial(true,start,deadline,start+60_000L,true)).secondsAngle,0f)
    check(timer.timeText(120_000)=="02:00"&&timer.timeText(1)=="00:01"&&timer.timeText(0)=="00:00")
    check(timer.timeText(86_400_000)=="24:00:00")
    check(timer.dial(true,start,deadline,start-1,true)==null)
    check(timer.dial(false,start,deadline,start,true)==null)
    check(timer.dial(true,start,deadline,deadline,true)==null)
    check(timer.dial(true,start,deadline,deadline+100,true)==null)
    check(TimerClock.remaining(start,deadline,4,4,start+15_040L)==104_960L)
    check(TimerClock.remaining(start,deadline,4,5,start+15_040L)==null)
    println("PASS live elapsed-second sweep + truthful remaining ratio, quantized static dial, exact expiry and invalid boot rejection")

    check(timer.nextSweepDelay(true,true,fast,start+15_040L,deadline)==40L)
    check(timer.nextSweepDelay(true,true,first,deadline-18,deadline)==18L)
    check(timer.nextSweepDelay(true,true,first,deadline,deadline)==null)
    check(timer.nextSweepDelay(true,false,first,start,deadline)==null)
    check(timer.nextSweepDelay(false,true,first,start,deadline)==null)
    check(timer.nextSweepDelay(true,true,null,start,deadline)==null)
    check(timer.nextReadDelay(start, -1,null)==0L)
    check(timer.nextReadDelay(start+124,start,null)==876L)
    check(timer.nextReadDelay(deadline-50,deadline-300,deadline)==50L)
    check(timer.nextReadDelay(deadline,deadline-300,deadline)==0L)
    check(timer.nextReadDelay(deadline,deadline,deadline)==1000L)
    check(!timer.eligible(true,true,true,false)&&!timer.eligible(false,true,true,true))
    check(!timer.eligible(true,true,false,true)&&!timer.eligible(true,false,true,true))
    println("PASS one bounded visual schedule, offscreen/reduced gates, 1 Hz engine observations with a single deadline recheck")

    val raw="""
        | Дата | Вес, кг |
        |---|---:|
        | 2026-03-01 | −2.5 |
        | 2026-03-02 | 0 |
        | 2026-03-05 | 7,5 |
    """.trimIndent()
    val table=model(raw)
    val original=table.copy()
    val series=checkNotNull(SparkDateSeries.from(table))
    check(series.firstDate=="2026-03-01"&&series.lastDate=="2026-03-05")
    series.points.zip(listOf(0f to 0f,.25f to .25f,1f to 1f)).forEach{(point,n)->near(point.x,n.first);near(point.y,n.second)}
    check(table==original&&table.rows==listOf(listOf("2026-03-01","−2.5"),listOf("2026-03-02","0"),listOf("2026-03-05","7,5")))
    check(table.align==listOf(MarkdownTableAlign.LEFT,MarkdownTableAlign.RIGHT))
    val constant=checkNotNull(SparkDateSeries.from(table.copy(rows=table.rows.map{listOf(it[0],"3.50")})))
    check(constant.points.all{it.y==.5f})
    val sensitive=checkNotNull(SparkDateSeries.from(table.copy(rows=table.rows.mapIndexed{i,row->listOf(row[0],"99999999999999.00000000${i+1}")})))
    sensitive.points.zip(listOf(0f,.5f,1f)).forEach{(p,y)->near(p.y,y)}
    println("PASS dated plot keeps calendar gaps, original RU values/units, exact decimals, signs and flat series")

    val reject=listOf(
        table.copy(header=listOf("Клиент","Баллы")),table.copy(header=listOf("Дата","")),
        table.copy(omittedRows=1),table.copy(clippedCells=true),table.copy(rows=table.rows.take(2)),
        table.copy(rows=table.rows.reversed()),table.copy(rows=table.rows.take(2)+listOf(table.rows[1])),
        table.copy(rows=table.rows.take(2)+listOf(listOf("2026-03-05","12 %"))),
        table.copy(rows=table.rows.take(2)+listOf(listOf("2026-03-05","1,234"))),
        table.copy(rows=table.rows.take(2)+listOf(listOf("2026-03-05","3 | 4"))),
        table.copy(rows=table.rows.take(2)+listOf(listOf("2026-03-05","NaN"))),
        table.copy(rows=table.rows.take(2)+listOf(listOf("2026-03-05",""))),
        table.copy(rows=table.rows.take(2)+listOf(listOf("2026-03-99","4"))),
        table.copy(rows=table.rows.take(2)+listOf(listOf("tomorrow","4")))
    )
    for(sample in reject)check(SparkDateSeries.from(sample)==null){sample.toString()}
    check(!SparkDateSeries.plotFits(201f,16f)&&SparkDateSeries.plotFits(240f,16f))
    check(!SparkDateSeries.plotFits(320f,25f)&&!SparkDateSeries.plotFits(Float.NaN,16f))
    check(MarkdownTables.split("```markdown\n$raw\n```").none{it is MarkdownTableSegment.Table})
    println("PASS no plot for ambiguous dates, missing/mixed/oversized inputs or narrow/large-font layouts; table data still visible")
}
