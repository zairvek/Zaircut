package com.zaircut.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.zaircut.core.anim.Keyframes
import com.zaircut.core.model.Background
import com.zaircut.core.model.BackgroundMode
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Draws gradient and pattern canvas backgrounds (own designs, generated on the device). */
object BackgroundArt {

    fun render(bg: Background, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w.coerceAtLeast(2), h.coerceAtLeast(2), Bitmap.Config.ARGB_8888)
        draw(Canvas(bmp), bg, w.toFloat(), h.toFloat())
        return bmp
    }

    fun draw(c: Canvas, bg: Background, w: Float, h: Float) {
        val c1 = bg.color or 0xFF000000.toInt()
        val c2 = bg.color2 or 0xFF000000.toInt()
        when (bg.mode) {
            BackgroundMode.GRADIENT -> {
                val a = Math.toRadians(bg.angle.toDouble())
                val half = hypot(w, h) / 2f
                val dx = (cos(a) * half).toFloat()
                val dy = (sin(a) * half).toFloat()
                val p = Paint().apply { shader = LinearGradient(w / 2 - dx, h / 2 - dy, w / 2 + dx, h / 2 + dy, c1, c2, Shader.TileMode.CLAMP) }
                c.drawRect(0f, 0f, w, h, p)
            }
            BackgroundMode.PATTERN -> pattern(c, bg.pattern ?: "dots", c1, c2, w, h)
            else -> c.drawColor(c1)
        }
    }

    private fun pattern(c: Canvas, id: String, c1: Int, c2: Int, w: Float, h: Float) {
        c.drawColor(c1)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c2 }
        val u = minOf(w, h) / 12f
        when (id) {
            "stripes" -> {
                p.strokeWidth = u * 0.5f
                var x = -h
                while (x < w + h) { c.drawLine(x, 0f, x + h, h, p); x += u * 1.2f }
            }
            "grid" -> {
                p.strokeWidth = (u * 0.06f).coerceAtLeast(1f)
                var x = 0f
                while (x <= w) { c.drawLine(x, 0f, x, h, p); x += u }
                var y = 0f
                while (y <= h) { c.drawLine(0f, y, w, y, p); y += u }
            }
            "checker" -> {
                var row = 0
                var y = 0f
                while (y < h) {
                    var x = if (row % 2 == 0) 0f else u
                    while (x < w) { c.drawRect(x, y, x + u, y + u, p); x += 2 * u }
                    y += u; row++
                }
            }
            "zigzag" -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = u * 0.22f
                p.strokeJoin = Paint.Join.ROUND
                var y = u / 2
                while (y < h + u) {
                    val path = Path().apply {
                        moveTo(0f, y)
                        var x = 0f
                        var up = true
                        while (x < w + u) { x += u / 2; lineTo(x, if (up) y - u / 3 else y); up = !up }
                    }
                    c.drawPath(path, p)
                    y += u
                }
            }
            "confetti" -> {
                val colors = intArrayOf(c2, 0xFFFFD54F.toInt(), 0xFF4FC3F7.toInt(), 0xFFFF8A80.toInt(), 0xFFA5D6A7.toInt())
                for (i in 0 until 260) {
                    val x = Keyframes.hash01(i * 3L) * w
                    val y = Keyframes.hash01(i * 3L + 1) * h
                    val r = Keyframes.hash01(i * 3L + 2)
                    p.color = colors[i % colors.size]
                    c.save()
                    c.rotate(r * 360f, x, y)
                    c.drawRoundRect(RectF(x - u * 0.25f, y - u * 0.1f, x + u * 0.25f, y + u * 0.1f), u * 0.05f, u * 0.05f, p)
                    c.restore()
                }
            }
            else -> { // dots
                var row = 0
                var y = u / 2
                while (y < h + u) {
                    var x = if (row % 2 == 0) u / 2 else u
                    while (x < w + u) { c.drawCircle(x, y, u * 0.16f, p); x += u }
                    y += u * 0.87f; row++
                }
            }
        }
    }
}
