@file:Suppress("UNUSED_PARAMETER")
package android.graphics

// JVM text-only fixture: page-path geometry is not rendered.
class Path @JvmOverloads constructor(source:Path?=null) {
    fun moveTo(x:Float,y:Float) {}
    fun lineTo(x:Float,y:Float) {}
    fun close() {}
}
class PointF @JvmOverloads constructor(@JvmField var x:Float=0f, @JvmField var y:Float=0f) {
    fun set(x:Float,y:Float) { this.x=x; this.y=y }
}
