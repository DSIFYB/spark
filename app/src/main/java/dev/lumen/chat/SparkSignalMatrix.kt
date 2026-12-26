package dev.lumen.chat

/** Seven rows with fixed strokes. A value that contains anything but the
 * finite instrument alphabet stays native text, without replacing characters. */
internal object SparkSignalMatrix {
    const val ROWS=7
    private data class Glyph(val width:Int,val rows:IntArray)
    private fun digit(vararg rows:Int)=Glyph(5,rows)
    private val digits=arrayOf(
        digit(14,17,17,17,17,17,14),
        digit(4,12,4,4,4,4,14),
        digit(14,17,1,6,8,16,31),
        digit(30,1,1,14,1,1,30),
        digit(2,6,10,18,31,2,2),
        digit(31,16,16,30,1,1,30),
        digit(14,16,16,30,17,17,14),
        digit(31,1,2,4,8,8,8),
        digit(14,17,17,14,17,17,14),
        digit(14,17,17,15,1,1,14)
    )
    private val colon=Glyph(1,intArrayOf(0,0,1,0,1,0,0))
    private val minus=Glyph(3,intArrayOf(0,0,0,7,0,0,0))
    private val degree=Glyph(3,intArrayOf(2,5,2,0,0,0,0))
    internal class Matrix(val columns:Int,private val dots:BooleanArray,private val cells:BooleanArray){
        fun occupiedColumn(x:Int)=x in 0 until columns&&cells[x]
        fun lit(x:Int,y:Int)=x in 0 until columns&&y in 0 until ROWS&&dots[y*columns+x]
    }
    fun layout(value:String):Matrix?{
        if(value.length !in 1..12||value.none{it in '0'..'9'})return null
        val glyphs=value.map{c->
            when(c){
                in '0'..'9'->digits[c-'0']
                ':'->colon
                '-', '−'->minus
                '°'->degree
                else->return null
            }
        }
        val columns=glyphs.sumOf{it.width}+glyphs.size-1
        val dots=BooleanArray(columns*ROWS)
        val cells=BooleanArray(columns)
        var offset=0
        glyphs.forEach{glyph->
            for(x in 0 until glyph.width)cells[offset+x]=true
            for(y in 0 until ROWS)for(x in 0 until glyph.width)
                dots[y*columns+offset+x]=(glyph.rows[y] and (1 shl (glyph.width-x-1)))!=0
            offset+=glyph.width+1
        }
        return Matrix(columns,dots,cells)
    }

    /** Scale down to the actual usable view, never crop a temperature or
     * silently elide a digit in a timer. Below a legible pitch, keep text. */
    fun pitch(columns:Int,width:Float,height:Float,targetHeight:Float,minPitch:Float):Float? {
        if(columns<=0||!width.isFinite()||!height.isFinite()||
            !targetHeight.isFinite()||!minPitch.isFinite()||minPitch<=0f)return null
        val step=minOf(width/columns,height/ROWS,targetHeight/ROWS)
        return step.takeIf{it>=minPitch}
    }
}
