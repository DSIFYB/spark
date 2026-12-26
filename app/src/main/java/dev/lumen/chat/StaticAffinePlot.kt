package dev.lumen.chat

/** Exact, bounded, offline SVG. Only explicit integer samples and a matching
 * linear equation are accepted. Unsupported instructions stay on the model route. */
internal object StaticAffinePlot {
    private val request=Regex("""(?iu)^(?:нарисуй|построй|покажи|создай)\s+(?:статический\s+)?(?:svg[- ]?)?график(?:\s+в\s+чате)?\s*:\s*(?:([0-9]|две|три|четыре|пять|шесть|семь|восемь|девять)\s+)?(?:точки|точек)\s+((?:\(\s*[-−]?[0-9]{1,2}\s*[;,]\s*[-−]?[0-9]{1,2}\s*\)\s*(?:,\s*)?){2,9})(?:прямую\s+)?y\s*=\s*([+-]?[0-9]{0,2})\s*x(?:\s*([+−-])\s*([0-9]{1,2}))?((?:[\s.,]+(?:и\s+)?(?:оси x и y|оси|деления|подписи|используй viewbox|без анимации|без элементов управления|без внешних ресурсов|без демонстрации кода))*)[.!]?$""")
    private val integer=Regex("-?[0-9]+")
    fun parse(prompt:String):LocalAffineChart.Intent? {
        if(prompt.length>640)return null
        val g=request.matchEntire(prompt.trim().replace('−','-'))?.groupValues?:return null
        val raw=integer.findAll(g[2]).toList().map{it.value.toIntOrNull()?:return null}
        if(raw.size !in 4..18||raw.size%2!=0)return null
        val points=raw.chunked(2)
        val count=g[1].lowercase(java.util.Locale.ROOT)
        val words=listOf("две","три","четыре","пять","шесть","семь","восемь","девять")
        if(count!="" && count!=(points.size).toString() && count!=words[points.size-2])return null
        val m=when(g[3]){"","+"->1;"-"->-1;else->g[3].toIntOrNull()?:return null}
        val b=if(g[4].isEmpty()&&g[5].isEmpty())0 else (g[4]+g[5]).toIntOrNull()?:return null
        if(points.any{(x,y)->y!=m*x+b}||points.zipWithNext().any{(a,z)->a[0]>=z[0]})return null
        val left=minOf(0,points.first()[0]);val right=maxOf(0,points.last()[0])
        val low=minOf(0,points.minOf{it[1]});val high=maxOf(1,points.maxOf{it[1]})
        if(right-left>6||high-low>10)return null
        fun x(i:Int)=60+(i-left)*60
        fun y(i:Int)=58+(high-i)*36
        val w=x(right)+62
        val h=y(low)+54
        val svg=buildString {
            append("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 $w $h" style="display:block;width:100%;height:auto" role="img" aria-label="y=${m}x${if(b>0)"+" else ""}${if(b!=0)b else ""}">""")
            fun line(x1:Int,y1:Int,x2:Int,y2:Int,stroke:String="currentColor",thick:Int=2){
                append("""<line x1="$x1" y1="$y1" x2="$x2" y2="$y2" stroke="$stroke" stroke-width="$thick"/>""")
            }
            fun label(cx:Int,cy:Int,value:String){
                append("""<text x="$cx" y="$cy" text-anchor="middle" fill="currentColor" font-size="17">$value</text>""")
            }
            label(w/2,24,"y=${m}x"+when{b>0->"+$b";b<0->b.toString();else->""})
            line(43,y(0),w-36,y(0));line(x(0),h-41,x(0),38)
            label(w-18,y(0)+5,"x");label(x(0)-15,37,"y")
            for(i in left..right){
                line(x(i),y(0)-4,x(i),y(0)+4)
                label(x(i)-if(i==0)12 else 0,y(0)+23,i.toString())
            }
            for(i in low..high)if(i!=0){
                line(x(0)-4,y(i),x(0)+4,y(i))
                label(x(0)-22,y(i)+5,i.toString())
            }
            val a=points.first();val z=points.last()
            line(x(a[0]),y(a[1]),x(z[0]),y(z[1]),"#4285dc",3)
            for((i,j) in points)append("""<circle cx="${x(i)}" cy="${y(j)}" r="5" fill="#4285dc"/>""")
            append("</svg>")
        }
        return LocalAffineChart.Intent(m.toBigDecimal(),b.toBigDecimal(),points.first()[0],points.last()[0],false,svg)
    }
}
