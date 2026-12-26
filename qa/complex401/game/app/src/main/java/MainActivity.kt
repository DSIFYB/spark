package dev.spark.orbitdemo

import android.app.Activity
import android.graphics.*
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.random.Random

class MainActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(Orbit())
    }

    private inner class Orbit : View(this@MainActivity) {
        private val prefs = getPreferences(MODE_PRIVATE)
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private val mint = 0xff76f5cf.toInt()
        private val white = 0xfff1f3ff.toInt()
        private var best = prefs.getInt("best", 0)
        private var score = 0
        private var end = 0L
        private var u = .5f
        private var v = .5f
        private val unit get() = minOf(width / 320f, height / 420f)
        private val xPos get() = 40*unit + u*(width-80*unit)
        private val yPos get() = 120*unit + v*(height-180*unit)
        private fun move() {
            u = Random.nextFloat()
            v = Random.nextFloat()
        }

        override fun onDraw(canvas: Canvas) {
            val left = end - SystemClock.elapsedRealtime()
            val mid = width / 2f
            val center = height / 2f
            canvas.drawColor(0xff10132a.toInt())
            fun label(s: String, y: Float, size: Int, tint: Int = white) {
                ink.color = tint
                ink.textSize = unit * size
                canvas.drawText(s, mid, y, ink)
            }
            if (left > 0) {
                label("Счёт  $score       ${(left+999)/1000} с", 68*unit, 22)
                ink.color = 0x306afade
                canvas.drawCircle(xPos, yPos, 36*unit, ink)
                ink.color = mint
                canvas.drawCircle(xPos, yPos, 26*unit, ink)
                postInvalidateDelayed(minOf(100L, left))
            } else {
                label(if (end == 0L) "Орбита" else "Счёт  $score", center-66*unit, 36)
                label("Попади в круг за 30 секунд", center-24*unit, 17)
                label("Рекорд  $best", center+12*unit, 16, mint)
                ink.color = mint
                canvas.drawRoundRect(mid-110*unit,center+46*unit,mid+110*unit,center+102*unit,28*unit,28*unit,ink)
                label(if (end == 0L) "Играть" else "Ещё раз",center+80*unit,19,Color.BLACK)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action != MotionEvent.ACTION_DOWN) return true
            val now = SystemClock.elapsedRealtime()
            if (now >= end) {
                if (event.x !in width/2f-110*unit..width/2f+110*unit ||
                    event.y !in height/2f+46*unit..height/2f+102*unit) return true
                end = now + 30000
                score = 0
            } else {
                if (Math.hypot((event.x-xPos).toDouble(),(event.y-yPos).toDouble()) > 36*unit) return true
                score++
                if (score > best) {
                    best = score
                    prefs.edit().putInt("best",best).apply()
                }
            }
            move()
            invalidate()
            return true
        }
    }
}
