package dev.lumen.chat

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

private fun near(actual: Double, expected: Double) = check(abs(actual - expected) < 1e-10) {
    "actual=$actual expected=$expected"
}

fun main() {
    val r = 6
    near(CircleGeometry.circumference(r), 12 * PI)
    near(CircleGeometry.area(r), 36 * PI)
    near(CircleGeometry.offset(r, 42), 2.52)
    near(CircleGeometry.chord(r, 42), 2 * sqrt(36.0 - 2.52 * 2.52))
    near(CircleGeometry.chord(r, 0), 12.0)
    near(CircleGeometry.offset(r, 100), 5.4)
    for (radius in 2..10) {
        for (off in 0..90) {
            near(CircleGeometry.chord(radius, off), CircleGeometry.chord(radius, -off))
            if (off > 0) check(CircleGeometry.chord(radius, off) < CircleGeometry.chord(radius, off - 1))
            val d = CircleGeometry.offset(radius, off)
            near((CircleGeometry.chord(radius, off) / 2).let { it * it } + d * d, (radius * radius).toDouble())
        }
    }
    println("PASS: actual geometry functions over 819 radius/offset combinations; secant chord, scale, result values and clamping")
}
