package dev.lumen.chat

import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.*

/** Deterministic coordinates shared by drawing/selection and host tests. */
internal object NativeChartGeometry {
    data class Domain(val low:Double,val high:Double) {
        init{require(low.isFinite()&&high.isFinite()&&low<high)}
        fun at(v:Double):Double=((v-low)/(high-low)).coerceIn(0.0,1.0)
        fun ticks():List<Double> =(0..4).map{if(it==4)high else if(it==0)low else low+(high-low)*it/4}
    }
    fun domain(values:List<Double>,zero:Boolean=false):Domain{
        var lo=values.minOrNull()?:0.0
        var hi=values.maxOrNull()?:0.0
        if(zero){lo=minOf(0.0,lo);hi=maxOf(0.0,hi)}
        if(lo==hi){
            if(lo==0.0){hi=1.0; if(!zero)lo=-1.0}
            else {val pad=abs(lo)*.1;lo-=pad;hi+=pad}
        }
        // Avoid indistinguishable grid labels for data only a few ULP apart.
        val center=maxOf(abs(lo),abs(hi))
        val pad=maxOf(Math.ulp(center)*16,center*1e-8)
        if(hi-lo<pad){lo-=pad;hi+=pad}
        return Domain(lo,hi)
    }
    fun x(line:NativeChartProtocol.Line)=domain(line.points.map{it.x.value})
    fun y(chart:NativeChartProtocol.Chart,percent:Boolean=false):Domain=when(chart){
        is NativeChartProtocol.Line->domain(chart.points.map{it.y.value})
        is NativeChartProtocol.Bar->if(percent&&chart.percentToggle)Domain(0.0,100.0)
            else domain(chart.bars.map{it.value.value},zero=true)
    }
    data class Tick(val value:Double,val fraction:Double,val label:String)
    fun axis(domain:Domain):List<Tick> = domain.ticks().map{Tick(it,domain.at(it),axisLabel(it))}

    /** Canvas aligns end labels inward, and interior labels around the tick.
     * The previous full-spacing widths could overlap the neighbor's half
     * width. Allocate disjoint maximum label intervals instead. Axis
     * readability degrades by dropping *labels*, never data or grid ticks. */
    data class LabelSlot(val index:Int,val anchor:Float,val width:Float,val align:Int) {
        val left:Float get()=anchor-width*when(align){-1->0f;1->1f;else->.5f}
        val right:Float get()=left+width
    }
    fun lineLabels(plotWidth:Float,textSize:Float,gap:Float):List<LabelSlot> {
        if(!plotWidth.isFinite()||plotWidth<=0f||!textSize.isFinite()||textSize<=0f||!gap.isFinite()||gap<0f)
            return emptyList()
        val intervals=when{
            (plotWidth/4-gap)*.65f>=textSize*1.35f->4
            (plotWidth/2-gap)*.65f>=textSize*1.35f->2
            else->1
        }
        val step=plotWidth/intervals
        val available=(step-gap.coerceAtMost(step/4)).coerceAtLeast(0f)
        return (0..intervals).map { i ->
            val align=when(i){0->-1;intervals->1;else->0}
            // With just two end labels they face each other, not an
            // interior half-label; reserve at most half the width each.
            val width=available*if(intervals==1).5f else if(align==0).7f else .65f
            LabelSlot(i*4/intervals,if(i==intervals)plotWidth else i*step,width,align)
        }
    }
    fun axisLabel(v:Double):String{
        if(v==0.0)return "0"
        val n=BigDecimal.valueOf(v).round(MathContext(10)).stripTrailingZeros()
        return if(abs(v)>=1e6||abs(v)<1e-3)n.toEngineeringString() else n.toPlainString()
    }
    fun barCenter(index:Int,count:Int):Double=(index+0.5)/count
    fun barEdges(index:Int,count:Int):Pair<Double,Double>{
        val center=barCenter(index,count);val radius=.34/count
        return center-radius to center+radius
    }
}
