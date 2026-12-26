package android.graphics

import java.awt.geom.AffineTransform
import java.awt.geom.Area
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D

/** Host-only geometry bridge for PDFBox-Android text extraction; no rasterizer,
 * glyph substitution, text reconstruction or synthetic parser output. */
class PointF @JvmOverloads constructor(@JvmField var x:Float=0f,@JvmField var y:Float=0f) {
    fun set(x:Float,y:Float){this.x=x;this.y=y}
    fun offset(dx:Float,dy:Float){x+=dx;y+=dy}
}
class RectF @JvmOverloads constructor(@JvmField var left:Float=0f,@JvmField var top:Float=0f,
                                    @JvmField var right:Float=0f,@JvmField var bottom:Float=0f){
    constructor(rect:RectF):this(rect.left,rect.top,rect.right,rect.bottom)
    fun set(l:Float,t:Float,r:Float,b:Float){left=l;top=t;right=r;bottom=b}
    fun set(rect:RectF)=set(rect.left,rect.top,rect.right,rect.bottom)
    fun width()=right-left
    fun height()=bottom-top
    fun isEmpty()=left>=right||top>=bottom
    fun centerX()=(left+right)/2
    fun centerY()=(top+bottom)/2
    fun contains(x:Float,y:Float)=!isEmpty()&&x>=left&&x<right&&y>=top&&y<bottom
    fun union(l:Float,t:Float,r:Float,b:Float){if(l>=r||t>=b)return;if(isEmpty())set(l,t,r,b)else set(minOf(left,l),minOf(top,t),maxOf(right,r),maxOf(bottom,b))}
    fun union(rect:RectF)=union(rect.left,rect.top,rect.right,rect.bottom)
}
class Matrix {
    internal var affine=AffineTransform()
    constructor()
    constructor(other:Matrix){affine=AffineTransform(other.affine)}
    fun reset(){affine.setToIdentity()}
    val isIdentity:Boolean get()=affine.isIdentity
    fun setScale(sx:Float,sy:Float){affine.setToScale(sx.toDouble(),sy.toDouble())}
    fun setRotate(degrees:Float){affine.setToRotation(Math.toRadians(degrees.toDouble()))}
    fun postScale(sx:Float,sy:Float):Boolean{affine.preConcatenate(AffineTransform.getScaleInstance(sx.toDouble(),sy.toDouble()));return true}
    fun setValues(v:FloatArray){require(v.size>=9&&v[6]==0f&&v[7]==0f&&v[8]==1f);affine=AffineTransform(v[0].toDouble(),v[3].toDouble(),v[1].toDouble(),v[4].toDouble(),v[2].toDouble(),v[5].toDouble())}
    fun mapPoints(pts:FloatArray){affine.transform(pts,0,pts,0,pts.size/2)}
}
class Path {
    enum class FillType { WINDING,EVEN_ODD,INVERSE_WINDING,INVERSE_EVEN_ODD }
    enum class Op { DIFFERENCE,INTERSECT,UNION,XOR,REVERSE_DIFFERENCE }
    enum class Direction { CW,CCW }
    private var geometry=Path2D.Float()
    private var fill=FillType.WINDING
    constructor()
    constructor(other:Path){geometry=Path2D.Float(other.geometry);fill=other.fill}
    fun set(other:Path){geometry=Path2D.Float(other.geometry);fill=other.fill}
    fun moveTo(x:Float,y:Float)=geometry.moveTo(x,y)
    fun lineTo(x:Float,y:Float)=geometry.lineTo(x,y)
    fun quadTo(x1:Float,y1:Float,x2:Float,y2:Float)=geometry.quadTo(x1,y1,x2,y2)
    fun cubicTo(x1:Float,y1:Float,x2:Float,y2:Float,x3:Float,y3:Float)=geometry.curveTo(x1,y1,x2,y2,x3,y3)
    fun close()=geometry.closePath()
    fun reset(){geometry.reset()}
    fun rewind()=reset()
    fun isEmpty()=geometry.currentPoint==null
    fun getFillType()=fill
    fun setFillType(value:FillType){
        fill=value
        geometry.windingRule=if(value==FillType.EVEN_ODD||value==FillType.INVERSE_EVEN_ODD) Path2D.WIND_EVEN_ODD else Path2D.WIND_NON_ZERO
    }
    fun addPath(other:Path){geometry.append(other.geometry,false)}
    fun addRect(l:Float,t:Float,r:Float,b:Float,direction:Direction){
        moveTo(l,t)
        if(direction==Direction.CW){lineTo(r,t);lineTo(r,b);lineTo(l,b)}
        else{lineTo(l,b);lineTo(r,b);lineTo(r,t)}
        close()
    }
    fun addRect(rect:RectF,direction:Direction)=addRect(rect.left,rect.top,rect.right,rect.bottom,direction)
    fun transform(matrix:Matrix){geometry.transform(matrix.affine)}
    fun transform(matrix:Matrix,dst:Path){dst.set(this);dst.transform(matrix)}
    fun computeBounds(out:RectF,exact:Boolean){val r=geometry.bounds2D;out.set(r.minX.toFloat(),r.minY.toFloat(),r.maxX.toFloat(),r.maxY.toFloat())}
    fun op(other:Path,op:Op):Boolean=op(this,other,op)
    fun op(first:Path,second:Path,op:Op):Boolean{
        val a=Area(first.geometry);val b=Area(second.geometry)
        val result=when(op){
            Op.DIFFERENCE->{a.subtract(b);a};Op.INTERSECT->{a.intersect(b);a}
            Op.UNION->{a.add(b);a};Op.XOR->{a.exclusiveOr(b);a}
            Op.REVERSE_DIFFERENCE->{b.subtract(a);b}
        }
        geometry=Path2D.Float(result);return true
    }
}
