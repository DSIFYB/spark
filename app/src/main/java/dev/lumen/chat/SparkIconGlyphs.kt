package dev.lumen.chat

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/**
 * Original Spark line glyphs, drawn in a centered 24dp viewport (-12 .. +12).
 * The host supplies density scaling and ink color. No launcher/mascot assets touched.
 */
internal object SparkIconGlyphs {
    private val keys = setOf(
        "back", "previous", "next", "more", "code", "plus", "new", "folder", "model", "reasoning", "temperature",
        "system_prompt", "arena", "behavior", "compression", "context_budget",
        "memory", "notification", "accent", "history", "chat", "chats", "work", "speed",
        "globe", "copy", "close", "chevron", "search", "file", "check", "download", "settings"
    )

    /** Returns false for unhandled keys so the existing Glyph fallback remains intact. */
    fun draw(canvas: Canvas, shape: String, pen: Paint): Boolean {
        if (shape !in keys) return false
        val saved = Paint(pen)
        val state = canvas.save()
        try {
            pen.style = Paint.Style.STROKE
            pen.strokeCap = Paint.Cap.ROUND
            pen.strokeJoin = Paint.Join.ROUND
            pen.strokeWidth = SparkDesignTokens.Shape.ICON_STROKE_DP
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) = canvas.drawLine(x1, y1, x2, y2, pen)
            fun poly(vararg coords: Float) {
                val path = Path()
                path.moveTo(coords[0], coords[1])
                for (i in 2 until coords.size step 2) path.lineTo(coords[i], coords[i + 1])
                canvas.drawPath(path, pen)
            }
            fun roundRect(l: Float, t: Float, r: Float, b: Float, radius: Float) =
                canvas.drawRoundRect(l, t, r, b, radius, radius, pen)
            fun stroke(block: Path.() -> Unit) = canvas.drawPath(Path().apply(block), pen)
            fun dot(x: Float, y: Float, radius: Float) {
                pen.style = Paint.Style.FILL
                canvas.drawCircle(x, y, radius, pen)
                pen.style = Paint.Style.STROKE
            }
            when (shape) {
                "back" -> {line(-7f,0f,7.5f,0f);poly(-1f,-6f,-7f,0f,-1f,6f)}
                "previous" -> poly(3f,-6f,-3f,0f,3f,6f)
                "next" -> poly(-3f,-6f,3f,0f,-3f,6f)
                "more" -> {dot(-6f,0f,1.35f);dot(0f,0f,1.35f);dot(6f,0f,1.35f)}
                "code" -> {poly(-4.5f,-4f,-8.5f,0f,-4.5f,4f);poly(4.5f,-4f,8.5f,0f,4.5f,4f);line(1.7f,-7f,-1.7f,7f)}
                "accent" -> {
                    stroke {
                        moveTo(0f,-9f);cubicTo(4f,-4f,7f,-.5f,7f,3.3f)
                        cubicTo(7f,7.2f,3.9f,9f,0f,9f)
                        cubicTo(-3.9f,9f,-7f,7.2f,-7f,3.3f)
                        cubicTo(-7f,-.5f,-4f,-4f,0f,-9f);close()
                    }
                    stroke {moveTo(-3.5f,3.3f);quadTo(-3.2f,5.6f,-.7f,5.9f)}
                }
                "history" -> {
                    line(-7f,-4f,7f,-4f);line(-7f,4f,3f,4f)
                }
                "chat", "chats" -> {
                    stroke {
                        moveTo(0f,-7.5f);cubicTo(4.2f,-7.5f,7.5f,-4.2f,7.5f,0f)
                        cubicTo(7.5f,4.2f,4.2f,7.5f,0f,7.5f);lineTo(-3f,7.5f)
                        lineTo(-7.1f,8.7f);lineTo(-5.7f,4.8f)
                        cubicTo(-10f,-1f,-6.8f,-7.5f,0f,-7.5f);close()
                    }
                    line(-3f,-1.8f,3f,-1.8f);line(-3f,1.7f,.8f,1.7f)
                }
                "work" -> {
                    roundRect(-8f,-4.5f,8f,7.5f,3f)
                    stroke {moveTo(-3f,-4.5f);lineTo(-3f,-6f);quadTo(-3f,-8f,-1f,-8f);lineTo(1f,-8f);quadTo(3f,-8f,3f,-6f);lineTo(3f,-4.5f)}
                    line(-7.8f,1f,7.8f,1f);roundRect(-1f,.5f,1f,2.5f,.2f)
                }
                "plus" -> {line(-6.5f,0f,6.5f,0f);line(0f,-6.5f,0f,6.5f)}
                "new" -> {
                    stroke {moveTo(0f,-7f);lineTo(-4f,-7f);quadTo(-7f,-7f,-7f,-4f);lineTo(-7f,4f)
                        quadTo(-7f,7f,-4f,7f);lineTo(4f,7f);quadTo(7f,7f,7f,4f);lineTo(7f,0f)}
                    stroke {moveTo(-2f,2f);lineTo(-1.2f,-1.7f);lineTo(5.1f,-8f)
                        quadTo(7.8f,-10.1f,7.6f,-5.5f);lineTo(1.3f,.8f);close()}
                    line(2.4f,-5.5f,5.5f,-2.4f)
                }
                "folder" -> {
                    stroke {
                        moveTo(-8.5f,-4f);quadTo(-8.5f,-7f,-5.5f,-7f);lineTo(-2.4f,-7f)
                        lineTo(0f,-4.7f);lineTo(5.5f,-4.7f);quadTo(8.5f,-4.7f,8.5f,-1.7f);lineTo(8.5f,4f)
                        quadTo(8.5f,7f,5.5f,7f);lineTo(-5.5f,7f);quadTo(-8.5f,7f,-8.5f,4f);close()
                    }
                    line(-8f,-1.9f,8f,-1.9f)
                }
                "settings" -> {
                    // Actual gear from the approved v3 geometry. Unlike the
                    // old ring with radiating strokes it cannot read as a
                    // brightness/sun shortcut in the history drawer.
                    pen.strokeWidth=1.65f
                    stroke {
                        moveTo(-2f,-7.9f);lineTo(2f,-7.9f);lineTo(2.5f,-5.5f)
                        lineTo(4.5f,-4.6f);lineTo(6.6f,-5.7f);lineTo(8.6f,-2.3f)
                        lineTo(6.8f,-.7f);lineTo(6.8f,1.6f);lineTo(8.6f,3.3f)
                        lineTo(6.6f,6.7f);lineTo(4.5f,5.8f);lineTo(2.5f,6.6f)
                        lineTo(2f,8.9f);lineTo(-2f,8.9f);lineTo(-2.5f,6.6f)
                        lineTo(-4.5f,5.8f);lineTo(-6.6f,6.7f);lineTo(-8.6f,3.3f)
                        lineTo(-6.8f,1.6f);lineTo(-6.8f,-.7f);lineTo(-8.6f,-2.3f)
                        lineTo(-6.6f,-5.7f);lineTo(-4.5f,-4.6f);lineTo(-2.5f,-5.5f);close()
                    }
                    canvas.drawCircle(0f,.5f,2.7f,pen)
                }
                "globe" -> {
                    canvas.drawCircle(0f,0f,8f,pen)
                    line(-8f,0f,8f,0f)
                    stroke {moveTo(0f,-8f);quadTo(4.5f,0f,0f,8f);quadTo(-4.5f,0f,0f,-8f)}
                }
                "copy" -> {
                    roundRect(-4f,-4.5f,7f,8f,3f)
                    stroke {moveTo(-4.2f,4f);lineTo(-5f,4f);quadTo(-8f,4f,-8f,1f);lineTo(-8f,-5f)
                        quadTo(-8f,-8f,-5f,-8f);lineTo(1f,-8f);quadTo(4f,-8f,4f,-5f);lineTo(4f,-4.5f)}
                }
                "close" -> {line(-5f,-5f,5f,5f);line(5f,-5f,-5f,5f)}
                "chevron" -> poly(-2.5f,-5.5f,3f,0f,-2.5f,5.5f)
                "search" -> {canvas.drawCircle(-1.2f,-1.2f,6.3f,pen);line(3.4f,3.4f,7.5f,7.5f)}
                "file" -> {
                    stroke {moveTo(-6f,-6f);quadTo(-6f,-8.5f,-3.5f,-8.5f);lineTo(1.9f,-8.5f);lineTo(6f,-4.3f)
                        lineTo(6f,6f);quadTo(6f,8.5f,3.5f,8.5f);lineTo(-3.5f,8.5f);quadTo(-6f,8.5f,-6f,6f);close()}
                    poly(1.5f,-8.2f,1.5f,-3.8f,5.7f,-3.8f)
                    line(-2.7f,.5f,2.7f,.5f);line(-2.7f,4f,1.3f,4f)
                }
                "check" -> poly(-7f,0f,-3f,4f,7f,-6f)
                "download" -> {
                    poly(0f,-7.5f,0f,3f);poly(-4f,-1f,0f,3f,4f,-1f)
                    stroke {moveTo(-7f,3.5f);lineTo(-7f,5.3f);quadTo(-7f,7.3f,-5f,7.3f);lineTo(5f,7.3f)
                        quadTo(7f,7.3f,7f,5.3f);lineTo(7f,3.5f)}
                }
                "model" -> {
                    // Chip/core: model identity, distinct from the arena comparison panels.
                    roundRect(-6.6f, -6.6f, 6.6f, 6.6f, 2.2f)
                    roundRect(-2.75f, -2.75f, 2.75f, 2.75f, 1.15f)
                    for (n in listOf(-3.5f, 3.5f)) {
                        line(n, -6.6f, n, -9.4f); line(n, 6.6f, n, 9.4f)
                        line(-6.6f, n, -9.4f, n); line(6.6f, n, 9.4f, n)
                    }
                }
                "reasoning" -> {
                    // Two soft brain lobes with a central fold and inner branches.
                    stroke {
                        moveTo(0f, -7.1f)
                        cubicTo(-2.1f, -10f, -6.3f, -7.8f, -6.5f, -4.9f)
                        cubicTo(-9.5f, -4.4f, -9.8f, -0.8f, -7.5f, 0.6f)
                        cubicTo(-9.4f, 3.8f, -7.2f, 7.1f, -4.6f, 6.9f)
                        cubicTo(-3.4f, 9.2f, 0f, 8.8f, 0f, 6.1f)
                        lineTo(0f, -7.1f)
                        cubicTo(2.1f, -10f, 6.3f, -7.8f, 6.5f, -4.9f)
                        cubicTo(9.5f, -4.4f, 9.8f, -0.8f, 7.5f, 0.6f)
                        cubicTo(9.4f, 3.8f, 7.2f, 7.1f, 4.6f, 6.9f)
                        cubicTo(3.4f, 9.2f, 0f, 8.8f, 0f, 6.1f)
                    }
                    stroke { moveTo(-6.4f, -4.8f); quadTo(-3.8f, -4.3f, -3.5f, -1.8f) }
                    stroke { moveTo(6.4f, -4.8f); quadTo(3.8f, -4.3f, 3.5f, -1.8f) }
                    stroke { moveTo(-7.4f, 0.6f); quadTo(-4.7f, 0.1f, -3.8f, 2.6f) }
                    stroke { moveTo(7.4f, 0.6f); quadTo(4.7f, 0.1f, 3.8f, 2.6f) }
                }
                "temperature" -> {
                    // Physical thermometer rather than a generic tuning slider.
                    stroke {
                        moveTo(-2.4f, 2.35f); lineTo(-2.4f, -6.7f)
                        quadTo(-2.4f, -9.2f, 0f, -9.2f); quadTo(2.4f, -9.2f, 2.4f, -6.7f)
                        lineTo(2.4f, 2.35f)
                        cubicTo(6.8f, 5f, 4.35f, 9.2f, 0f, 9.2f)
                        cubicTo(-4.35f, 9.2f, -6.8f, 5f, -2.4f, 2.35f); close()
                    }
                    line(0f, -3.5f, 0f, 5.3f)
                    dot(0f, 5.3f, 1.7f)
                    line(5.8f, -6f, 8.2f, -6f); line(5.8f, -2.5f, 7.5f, -2.5f)
                }
                "system_prompt" -> {
                    // Folded instruction sheet with an inline command chevron.
                    stroke {
                        moveTo(-6.9f, -9f); lineTo(2.9f, -9f); lineTo(7.2f, -4.7f)
                        lineTo(7.2f, 7f); quadTo(7.2f, 9f, 5.2f, 9f)
                        lineTo(-5.3f, 9f); quadTo(-7.3f, 9f, -7.3f, 7f)
                        lineTo(-7.3f, -7f); quadTo(-7.3f, -9f, -6.9f, -9f); close()
                        moveTo(2.9f, -8.8f); lineTo(2.9f, -4.7f); lineTo(7f, -4.7f)
                    }
                    poly(-4.6f, -0.6f, -1.3f, 2.5f, -4.6f, 5.6f)
                    line(1f, 5.6f, 4.5f, 5.6f)
                }
                "arena" -> {
                    // Two equally weighted independent response cards.
                    roundRect(-9.2f, -7.8f, -1.7f, 7.8f, 2.35f)
                    roundRect(1.7f, -7.8f, 9.2f, 7.8f, 2.35f)
                    line(-7f, -3.5f, -3.9f, -3.5f)
                    line(-7f, 0f, -4.9f, 0f); line(-7f, 3.5f, -3.9f, 3.5f)
                    line(3.9f, -3.5f, 7f, -3.5f)
                    line(3.9f, 0f, 7f, 0f); line(3.9f, 3.5f, 5.9f, 3.5f)
                }
                "behavior" -> {
                    // A speech bubble with a deliberate stepped textual rhythm.
                    stroke {
                        moveTo(-8.8f, -1f); lineTo(-8.8f, -4.7f)
                        quadTo(-8.8f, -7.8f, -5.7f, -7.8f)
                        lineTo(5.6f, -7.8f); quadTo(8.8f, -7.8f, 8.8f, -4.7f)
                        lineTo(8.8f, 2f); quadTo(8.8f, 5.1f, 5.6f, 5.1f)
                        lineTo(-2.1f, 5.1f); lineTo(-6.7f, 8.4f); lineTo(-6.7f, 5f)
                        quadTo(-8.8f, 4.9f, -8.8f, 2f); lineTo(-8.8f, -1f); close()
                    }
                    line(-4.6f, -3.7f, 4.6f, -3.7f)
                    line(-4.6f, 0.25f, 1.9f, 0.25f)
                }
                "compression" -> {
                    // Opposing arrows compress a bounded multiline content region.
                    line(-5.2f, -8.2f, 5.2f, -8.2f)
                    line(-3.2f, -4.5f, 3.2f, -4.5f)
                    line(-3.2f, 4.5f, 3.2f, 4.5f)
                    line(-5.2f, 8.2f, 5.2f, 8.2f)
                    line(-9.4f, 0f, -3.5f, 0f); poly(-6f, -2.7f, -3.5f, 0f, -6f, 2.7f)
                    line(9.4f, 0f, 3.5f, 0f); poly(6f, -2.7f, 3.5f, 0f, 6f, 2.7f)
                }
                "context_budget" -> {
                    // Capacity gauge with readable segments, not three identical sliders.
                    roundRect(-9.2f, -6.4f, 9.2f, 6.4f, 3.1f)
                    line(-5.6f, -2.7f, -5.6f, 2.7f)
                    line(-2.2f, -2.7f, -2.2f, 2.7f)
                    line(1.2f, -2.7f, 1.2f, 2.7f)
                    dot(5.4f, 0f, 1f)
                }
                "speed" -> {
                    // A tiny display-rate dial, not a model quota or loading bar.
                    canvas.drawArc(-8.4f, -8.7f, 8.4f, 8.1f, 180f, 180f, false, pen)
                    poly(-8.4f, -0.3f, -8.4f, 5.3f, 8.4f, 5.3f, 8.4f, -0.3f)
                    line(0f, 1.1f, 3.9f, -3.2f)
                    dot(0f, 1.1f, 1.05f)
                }
                "memory" -> {
                    // Bookmark: a retained local note. Distinct from document actions.
                    stroke {
                        moveTo(-6.5f, -6.9f); quadTo(-6.5f, -8.8f, -4.6f, -8.8f)
                        lineTo(4.6f, -8.8f); quadTo(6.5f, -8.8f, 6.5f, -6.9f)
                        lineTo(6.5f, 8.6f); lineTo(0f, 4.5f); lineTo(-6.5f, 8.6f)
                        lineTo(-6.5f, -6.9f); close()
                    }
                    line(-2.6f, -3.7f, 2.6f, -3.7f)
                    line(-2.6f, -0.2f, 2.6f, -0.2f)
                }
                "notification" -> {
                    stroke {
                        moveTo(-7.6f, 5.4f); lineTo(-6f, 3f)
                        lineTo(-6f, -1.8f); cubicTo(-6f, -5.5f, -3.5f, -8f, 0f, -8f)
                        cubicTo(3.5f, -8f, 6f, -5.5f, 6f, -1.8f)
                        lineTo(6f, 3f); lineTo(7.6f, 5.4f); lineTo(-7.6f, 5.4f); close()
                    }
                    stroke { moveTo(-2.1f, 8.1f); quadTo(0f, 10.1f, 2.1f, 8.1f) }
                    line(0f, -8.2f, 0f, -9.4f)
                }
            }
        } finally {
            pen.set(saved)
            canvas.restoreToCount(state)
        }
        return true
    }
}
