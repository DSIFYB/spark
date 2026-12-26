package dev.lumen.chat

import kotlin.math.abs

private fun grid(value:String)=checkNotNull(SparkSignalMatrix.layout(value))
private fun SparkSignalMatrix.Matrix.row(y:Int)=(0 until columns).joinToString(""){if(lit(it,y))"#" else "."}
private fun near(a:Float,b:Float)=check(abs(a-b)<.0001f){"$a != $b"}

fun main(){
    val temp=grid("-8°")
    check(temp.columns==13&&temp.row(3).startsWith("###."))
    check((0 until SparkSignalMatrix.ROWS).all{temp.row(it)==grid("−8°").row(it)})
    check(temp.lit(11,0)&&temp.lit(10,1)&&temp.lit(12,1)&&temp.lit(11,2))
    check(!temp.lit(-1,0)&&!temp.lit(13,0)&&!temp.lit(0,7))
    val short=grid("05:00")
    check(short.columns==25&&short.lit(12,2)&&short.lit(12,4)&&!short.lit(12,3))
    val long=grid("24:00:00")
    check(long.columns==39)
    check(grid("0123456789").columns==59)
    for(text in listOf("—","Сбой","",":°", "10.5°","~00:01","1111111111111"))
        check(SparkSignalMatrix.layout(text)==null){text}
    near(checkNotNull(SparkSignalMatrix.pitch(short.columns,264f,52f,36f,2.1f)),36f/7f)
    val narrow=checkNotNull(SparkSignalMatrix.pitch(long.columns,144f,88f,72f,2.1f))
    near(narrow,144f/long.columns)
    check(long.columns*narrow<=144.001f&&SparkSignalMatrix.ROWS*narrow<=88f)
    check(SparkSignalMatrix.pitch(long.columns,80f,88f,72f,2.1f)==null)
    check(SparkSignalMatrix.pitch(0,264f,52f,36f,2.1f)==null)
    check(SparkSignalMatrix.pitch(13,Float.NaN,52f,36f,2.1f)==null)
    check(SparkSignalMatrix.pitch(13,65f,0f,34f,2.1f)==null)
    println("Signal matrix: signed temperatures, minutes/hours and narrow/high-scale fit/fallback")
    near(SparkInstrumentScale.cellFraction(.376f,15,40),.04f)
    check(SparkInstrumentScale.cellFraction(.376f,14,40)==1f)
    check(SparkInstrumentScale.cellFraction(.376f,16,40)==0f)
    check(SparkInstrumentScale.cellFraction(Float.NaN,0,40)==0f)
    println("Signal segmented scale: exact partial cell, bounded and no inferred values")
}
