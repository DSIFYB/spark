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
