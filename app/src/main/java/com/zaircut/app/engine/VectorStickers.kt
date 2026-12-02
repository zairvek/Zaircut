package com.zaircut.app.engine

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.zaircut.core.anim.Keyframes
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * ZairCut's own vector stickers, drawn with Canvas paths (no third-party artwork). Each sticker is
 * drawn centered at the origin inside a [w] x [h] box. [tint] replaces the main color (0 = default).
 * Animated stickers use [t] (seconds since the sticker started). [label] is the text of badges,
 * bubbles and buttons.
 */
object VectorStickers {

    enum class Category(val title: Name) {
        SHAPES(Name("Formas", "Shapes")),
        ARROWS(Name("Flechas", "Arrows")),
        BUBBLES(Name("Bocadillos", "Bubbles")),
        BADGES(Name("Etiquetas", "Badges")),
        SOCIAL(Name("Redes", "Social")),
        SPARKLE(Name("Destellos", "Sparkle")),
        FRAMES(Name("Marcos", "Frames")),
    }

    data class Item(
        val id: String,
        val category: Category,
        /** Width / height of the drawing box. */
        val aspect: Float,
        val color: Int,
        val animated: Boolean = false,
        /** Default label, when the sticker shows text. */
        val label: Name? = null,
    )

    private const val RED = 0xFFFF3B5C.toInt()
    private const val YELLOW = 0xFFFFD400.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLUE = 0xFF2F80FF.toInt()

    val ALL: List<Item> = listOf(
        Item("ring", Category.SHAPES, 1f, RED),
        Item("disc", Category.SHAPES, 1f, YELLOW),
        Item("square_frame", Category.SHAPES, 1f, WHITE),
        Item("star", Category.SHAPES, 1f, YELLOW),
        Item("star_outline", Category.SHAPES, 1f, YELLOW),
        Item("heart", Category.SHAPES, 1f, RED),
        Item("heart_outline", Category.SHAPES, 1f, RED),
        Item("burst", Category.SHAPES, 1f, YELLOW),
        Item("triangle", Category.SHAPES, 1f, BLUE),
        Item("diamond", Category.SHAPES, 1f, 0xFF7C4DFF.toInt()),
        Item("highlight", Category.SHAPES, 3f, YELLOW),
        Item("scribble_circle", Category.SHAPES, 1.4f, RED),
        Item("brush_underline", Category.SHAPES, 4f, RED),
        Item("arrow", Category.ARROWS, 2f, YELLOW),
        Item("arrow_thin", Category.ARROWS, 2.5f, WHITE),
        Item("arrow_curved", Category.ARROWS, 1.3f, RED),
        Item("arrow_double", Category.ARROWS, 2.5f, WHITE),
        Item("arrow_sketch", Category.ARROWS, 2f, RED),
        Item("chevrons", Category.ARROWS, 2f, WHITE, animated = true),
        Item("bubble", Category.BUBBLES, 1.4f, WHITE, label = Name("¡Hola!", "Hi!")),
        Item("bubble_square", Category.BUBBLES, 1.4f, WHITE, label = Name("¿Y ahora?", "What now?")),
        Item("bubble_thought", Category.BUBBLES, 1.4f, WHITE, label = Name("Mmm…", "Hmm…")),
        Item("bubble_shout", Category.BUBBLES, 1.3f, YELLOW, label = Name("¡WOW!", "WOW!")),
        Item("badge_pill", Category.BADGES, 2.6f, RED, label = Name("NUEVO", "NEW")),
        Item("badge_tag", Category.BADGES, 2.4f, YELLOW, label = Name("OFERTA", "SALE")),
        Item("badge_burst", Category.BADGES, 1f, YELLOW, label = Name("TOP", "TOP")),
        Item("badge_ribbon", Category.BADGES, 3.2f, BLUE, label = Name("DESTACADO", "FEATURED")),
        Item("badge_circle", Category.BADGES, 1f, 0xFF00C853.toInt(), label = Name("OK", "OK")),
        Item("live", Category.BADGES, 2.4f, RED, animated = true, label = Name("EN VIVO", "LIVE")),
        Item("subscribe", Category.SOCIAL, 3.4f, RED, label = Name("SUSCRÍBETE", "SUBSCRIBE")),
        Item("follow", Category.SOCIAL, 3.2f, BLUE, label = Name("SÍGUEME", "FOLLOW")),
        Item("like", Category.SOCIAL, 1f, RED, animated = true),
        Item("bell", Category.SOCIAL, 1f, YELLOW, animated = true),
        Item("plus", Category.SOCIAL, 1f, RED),
        Item("comment", Category.SOCIAL, 1f, BLUE),
        Item("share", Category.SOCIAL, 1f, 0xFF00C853.toInt()),
        Item("cursor_click", Category.SOCIAL, 1f, WHITE, animated = true),
        Item("sparkle", Category.SPARKLE, 1f, YELLOW, animated = true),
        Item("sparkles", Category.SPARKLE, 1f, WHITE, animated = true),
        Item("rays", Category.SPARKLE, 1f, YELLOW, animated = true),
        Item("lightning", Category.SPARKLE, 0.6f, YELLOW),
        Item("music", Category.SPARKLE, 1f, WHITE, animated = true),
        Item("equalizer", Category.SPARKLE, 1.4f, 0xFF00E5FF.toInt(), animated = true),
        Item("confetti", Category.SPARKLE, 1f, RED, animated = true),
        Item("hearts_float", Category.SPARKLE, 0.8f, RED, animated = true),
        Item("frame_round", Category.FRAMES, 0.8f, WHITE),
        Item("viewfinder", Category.FRAMES, 1.6f, WHITE, animated = true),
        Item("polaroid", Category.FRAMES, 0.85f, WHITE),
        Item("film_strip", Category.FRAMES, 2.5f, 0xFF111111.toInt()),
        Item("corners", Category.FRAMES, 1f, WHITE),
        Item("frame_double", Category.FRAMES, 1f, 0xFFFFD54F.toInt()),
    )

    fun byId(id: String): Item? = ALL.firstOrNull { it.id == id }

    /** "vec:<id>" stored in Clip.sticker. */
    fun idOf(sticker: String?): String? = sticker?.takeIf { it.startsWith("vec:") }?.substring(4)

    /** Box (w, h) that fits in a [size] square. */
    fun box(id: String, size: Float): Pair<Float, Float> {
        val a = byId(id)?.aspect ?: 1f
        return if (a >= 1f) size to size / a else size * a to size
    }

    private val bold: Typeface = Typeface.create("sans-serif-black", Typeface.BOLD)

    fun draw(c: Canvas, id: String, w: Float, h: Float, tint: Int, t: Float, label: String?, alpha: Int) {
        val item = byId(id) ?: return
        val main = if (tint != 0) tint else item.color
        val s = min(w, h)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = main; this.alpha = alpha * Color.alpha(main) / 255 }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = main; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            this.alpha = alpha * Color.alpha(main) / 255
        }
        fun white(a: Float = 1f) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WHITE; this.alpha = (alpha * a).toInt() }
        fun dark(a: Float = 1f) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF111111.toInt(); this.alpha = (alpha * a).toInt() }
        val text = label ?: item.label?.en ?: ""
        val tw = 2f * PI.toFloat()

        when (id) {
            "ring" -> { stroke.strokeWidth = s * 0.08f; c.drawCircle(0f, 0f, s * 0.44f, stroke) }
            "disc" -> c.drawCircle(0f, 0f, s * 0.48f, fill)
            "square_frame" -> { stroke.strokeWidth = s * 0.07f; c.drawRoundRect(RectF(-w * 0.45f, -h * 0.45f, w * 0.45f, h * 0.45f), s * 0.06f, s * 0.06f, stroke) }
            "star" -> c.drawPath(star(5, s * 0.5f, s * 0.21f), fill)
            "star_outline" -> { stroke.strokeWidth = s * 0.06f; c.drawPath(star(5, s * 0.46f, s * 0.2f), stroke) }
            "heart" -> c.drawPath(heart(s * 0.48f), fill)
            "heart_outline" -> { stroke.strokeWidth = s * 0.07f; c.drawPath(heart(s * 0.42f), stroke) }
            "burst" -> c.drawPath(star(14, s * 0.5f, s * 0.36f), fill)
            "triangle" -> c.drawPath(polygon(3, s * 0.5f, -90f), fill)
            "diamond" -> c.drawPath(Path().apply { moveTo(0f, -h / 2); lineTo(w * 0.38f, 0f); lineTo(0f, h / 2); lineTo(-w * 0.38f, 0f); close() }, fill)
            "highlight" -> {
                fill.alpha = (fill.alpha * 0.5f).toInt()
                val p = Path().apply {
                    moveTo(-w * 0.48f, -h * 0.32f)
                    quadTo(0f, -h * 0.42f, w * 0.48f, -h * 0.3f)
                    lineTo(w * 0.46f, h * 0.34f)
                    quadTo(0f, h * 0.42f, -w * 0.47f, h * 0.3f)
                    close()
                }
                c.drawPath(p, fill)
            }
            "scribble_circle" -> {
                stroke.strokeWidth = s * 0.05f
                for (k in 0..1) {
                    c.save(); c.rotate(if (k == 0) -4f else 5f)
                    c.drawOval(RectF(-w * 0.46f + k * s * 0.02f, -h * 0.42f, w * 0.46f, h * 0.42f - k * s * 0.02f), stroke)
                    c.restore()
                }
            }
            "brush_underline" -> {
                val p = Path().apply {
                    moveTo(-w * 0.48f, h * 0.05f)
                    cubicTo(-w * 0.2f, -h * 0.35f, w * 0.2f, -h * 0.3f, w * 0.48f, -h * 0.12f)
                    cubicTo(w * 0.2f, h * 0.05f, -w * 0.2f, h * 0.1f, -w * 0.48f, h * 0.35f)
                    close()
                }
                c.drawPath(p, fill)
            }
            "arrow" -> c.drawPath(arrow(w, h, 0.36f), fill)
            "arrow_thin" -> {
                stroke.strokeWidth = h * 0.12f
                c.drawLine(-w * 0.46f, 0f, w * 0.44f, 0f, stroke)
                c.drawLine(w * 0.44f, 0f, w * 0.44f - h * 0.4f, -h * 0.36f, stroke)
                c.drawLine(w * 0.44f, 0f, w * 0.44f - h * 0.4f, h * 0.36f, stroke)
            }
            "arrow_curved" -> {
                stroke.strokeWidth = s * 0.08f
                val p = Path().apply { moveTo(-w * 0.42f, h * 0.38f); quadTo(-w * 0.35f, -h * 0.4f, w * 0.3f, -h * 0.25f) }
                c.drawPath(p, stroke)
                c.save(); c.translate(w * 0.3f, -h * 0.25f); c.rotate(10f)
                c.drawPath(Path().apply { moveTo(s * 0.16f, 0f); lineTo(-s * 0.06f, -s * 0.13f); lineTo(-s * 0.06f, s * 0.13f); close() }, fill)
                c.restore()
            }
            "arrow_double" -> {
                stroke.strokeWidth = h * 0.12f
                c.drawLine(-w * 0.44f, 0f, w * 0.44f, 0f, stroke)
                for (sg in listOf(-1f, 1f)) {
                    c.drawLine(sg * w * 0.44f, 0f, sg * (w * 0.44f - h * 0.38f), -h * 0.34f, stroke)
                    c.drawLine(sg * w * 0.44f, 0f, sg * (w * 0.44f - h * 0.38f), h * 0.34f, stroke)
                }
            }
            "arrow_sketch" -> {
                stroke.strokeWidth = h * 0.07f
                for (k in 0..1) {
                    val j = if (k == 0) 0f else h * 0.04f
                    val p = Path().apply {
                        moveTo(-w * 0.45f, h * 0.06f + j)
                        quadTo(0f, -h * 0.08f - j, w * 0.42f, j * 0.5f)
                        moveTo(w * 0.42f, 0f); lineTo(w * 0.42f - h * 0.42f, -h * 0.32f + j)
                        moveTo(w * 0.42f, 0f); lineTo(w * 0.42f - h * 0.38f, h * 0.36f - j)
                    }
                    c.drawPath(p, stroke)
                }
            }
            "chevrons" -> {
                stroke.strokeWidth = h * 0.14f
                for (i in 0..2) {
                    val a = 0.25f + 0.75f * max(0f, sin(tw * (t * 1.4f - i * 0.18f)))
                    stroke.alpha = (alpha * a).toInt()
                    val x = -w * 0.3f + i * w * 0.28f
                    c.drawLine(x - h * 0.22f, -h * 0.32f, x + h * 0.12f, 0f, stroke)
                    c.drawLine(x + h * 0.12f, 0f, x - h * 0.22f, h * 0.32f, stroke)
                }
            }
            "bubble", "bubble_square" -> {
                val r = if (id == "bubble") h * 0.3f else h * 0.08f
                val body = RectF(-w * 0.48f, -h * 0.46f, w * 0.48f, h * 0.22f)
                val p = Path().apply {
                    addRoundRect(body, r, r, Path.Direction.CW)
                    moveTo(-w * 0.22f, h * 0.18f); lineTo(-w * 0.32f, h * 0.48f); lineTo(-w * 0.04f, h * 0.2f); close()
                }
                c.drawPath(p, fill)
                drawLabel(c, text, body, darkOn(main), alpha)
            }
            "bubble_thought" -> {
                val body = RectF(-w * 0.48f, -h * 0.46f, w * 0.48f, h * 0.2f)
                c.drawOval(body, fill)
                c.drawCircle(-w * 0.2f, h * 0.3f, s * 0.07f, fill)
                c.drawCircle(-w * 0.3f, h * 0.43f, s * 0.04f, fill)
                drawLabel(c, text, RectF(body.left + w * 0.1f, body.top, body.right - w * 0.1f, body.bottom), darkOn(main), alpha)
            }
            "bubble_shout" -> {
                val p = Path()
                val n = 18
                for (i in 0 until n * 2) {
                    val ang = i * PI / n
                    val rr = if (i % 2 == 0) 0.5f else 0.38f + 0.05f * Keyframes.hash01(i.toLong())
                    val x = (cos(ang) * w * rr).toFloat()
                    val y = (sin(ang) * h * rr).toFloat()
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
                c.drawPath(p, fill)
                drawLabel(c, text, RectF(-w * 0.3f, -h * 0.25f, w * 0.3f, h * 0.25f), darkOn(main), alpha)
            }
            "badge_pill", "live" -> {
                val body = RectF(-w / 2, -h / 2, w / 2, h / 2)
                c.drawRoundRect(body, h / 2, h / 2, fill)
                if (id == "live") {
                    val blink = if ((t * 1.5f) % 1f < 0.6f) 1f else 0.25f
                    c.drawCircle(-w / 2 + h * 0.5f, 0f, h * 0.16f, white(blink))
                    drawLabel(c, text, RectF(-w / 2 + h * 0.8f, -h / 2, w / 2 - h * 0.25f, h / 2), WHITE, alpha)
                } else drawLabel(c, text, body.apply { inset(h * 0.3f, 0f) }, darkOn(main), alpha)
            }
            "badge_tag" -> {
                val p = Path().apply {
                    moveTo(-w / 2 + h * 0.4f, -h / 2); lineTo(w / 2, -h / 2); lineTo(w / 2, h / 2); lineTo(-w / 2 + h * 0.4f, h / 2)
                    lineTo(-w / 2, 0f); close()
                }
                c.drawPath(p, fill)
                c.drawCircle(-w / 2 + h * 0.42f, 0f, h * 0.1f, dark(0.8f))
                drawLabel(c, text, RectF(-w / 2 + h * 0.65f, -h / 2, w / 2 - h * 0.2f, h / 2), darkOn(main), alpha)
            }
            "badge_burst" -> {
                c.drawPath(star(16, s * 0.5f, s * 0.42f), fill)
                drawLabel(c, text, RectF(-s * 0.3f, -s * 0.2f, s * 0.3f, s * 0.2f), darkOn(main), alpha)
            }
            "badge_ribbon" -> {
                val p = Path().apply {
                    moveTo(-w / 2, -h / 2); lineTo(w / 2, -h / 2); lineTo(w / 2 - h * 0.3f, 0f); lineTo(w / 2, h / 2)
                    lineTo(-w / 2, h / 2); lineTo(-w / 2 + h * 0.3f, 0f); close()
                }
                c.drawPath(p, fill)
                drawLabel(c, text, RectF(-w / 2 + h * 0.4f, -h / 2, w / 2 - h * 0.4f, h / 2), darkOn(main), alpha)
            }
            "badge_circle" -> {
                c.drawCircle(0f, 0f, s * 0.48f, fill)
                stroke.color = WHITE; stroke.strokeWidth = s * 0.03f; stroke.alpha = alpha
                c.drawCircle(0f, 0f, s * 0.4f, stroke)
                drawLabel(c, text, RectF(-s * 0.3f, -s * 0.2f, s * 0.3f, s * 0.2f), WHITE, alpha)
            }
            "subscribe", "follow" -> {
                val body = RectF(-w / 2, -h / 2, w / 2, h / 2)
                c.drawRoundRect(body, h * 0.22f, h * 0.22f, fill)
                val ic = h * 0.28f
                val icx = -w / 2 + h * 0.55f
                if (id == "subscribe") {
                    c.drawPath(Path().apply { moveTo(icx - ic * 0.6f, -ic); lineTo(icx + ic, 0f); lineTo(icx - ic * 0.6f, ic); close() }, white())
                } else {
                    val wp = white()
                    c.drawRect(icx - ic, -ic * 0.22f, icx + ic, ic * 0.22f, wp)
                    c.drawRect(icx - ic * 0.22f, -ic, icx + ic * 0.22f, ic, wp)
                }
                drawLabel(c, text, RectF(-w / 2 + h * 1.0f, -h / 2, w / 2 - h * 0.25f, h / 2), WHITE, alpha)
            }
            "like" -> {
                val pop = 1f + 0.12f * max(0f, sin(tw * t * 0.8f)).let { it * it * it * it }
                c.drawCircle(0f, 0f, s * 0.48f, fill)
                c.save(); c.scale(pop, pop)
                c.drawPath(heart(s * 0.26f).apply { offset(0f, s * 0.02f) }, white())
                c.restore()
            }
            "bell" -> {
                val ring = if (t % 2f < 0.8f) sin(tw * t * 3f) * (1f - (t % 2f) / 0.8f) else 0f
                c.save(); c.rotate(18f * ring, 0f, -s * 0.4f)
                val p = Path().apply {
                    moveTo(-s * 0.32f, s * 0.22f)
                    cubicTo(-s * 0.32f, -s * 0.42f, s * 0.32f, -s * 0.42f, s * 0.32f, s * 0.22f)
                    lineTo(s * 0.42f, s * 0.32f); lineTo(-s * 0.42f, s * 0.32f); close()
                }
                c.drawPath(p, fill)
                c.drawCircle(0f, s * 0.4f, s * 0.08f, fill)
                c.drawCircle(0f, -s * 0.36f, s * 0.06f, fill)
                c.restore()
            }
            "plus" -> {
                c.drawCircle(0f, 0f, s * 0.48f, fill)
                val wp = white()
                c.drawRoundRect(RectF(-s * 0.24f, -s * 0.06f, s * 0.24f, s * 0.06f), s * 0.03f, s * 0.03f, wp)
                c.drawRoundRect(RectF(-s * 0.06f, -s * 0.24f, s * 0.06f, s * 0.24f), s * 0.03f, s * 0.03f, wp)
            }
            "comment" -> {
                c.drawCircle(0f, 0f, s * 0.48f, fill)
                val wp = white()
                val b = RectF(-s * 0.26f, -s * 0.2f, s * 0.26f, s * 0.14f)
                c.drawRoundRect(b, s * 0.08f, s * 0.08f, wp)
                c.drawPath(Path().apply { moveTo(-s * 0.12f, s * 0.12f); lineTo(-s * 0.18f, s * 0.26f); lineTo(0f, s * 0.12f); close() }, wp)
                val d = Paint(fill)
                for (i in -1..1) c.drawCircle(i * s * 0.11f, -s * 0.03f, s * 0.035f, d)
            }
            "share" -> {
                c.drawCircle(0f, 0f, s * 0.48f, fill)
                val wp = white()
                val pts = listOf(s * 0.16f to -s * 0.18f, -s * 0.18f to 0f, s * 0.16f to s * 0.18f)
                val ln = Paint(wp).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.05f }
                c.drawLine(pts[0].first, pts[0].second, pts[1].first, pts[1].second, ln)
                c.drawLine(pts[2].first, pts[2].second, pts[1].first, pts[1].second, ln)
                for ((x, y) in pts) c.drawCircle(x, y, s * 0.08f, wp)
            }
            "cursor_click" -> {
                val ph = (t * 1.2f) % 1f
                val rip = Paint(stroke).apply { strokeWidth = s * 0.03f; this.alpha = (alpha * (1f - ph)).toInt() }
                c.drawCircle(-s * 0.18f, -s * 0.2f, s * (0.05f + 0.25f * ph), rip)
                val p = Path().apply {
                    moveTo(-s * 0.18f, -s * 0.2f); lineTo(s * 0.3f, s * 0.12f); lineTo(s * 0.08f, s * 0.15f)
                    lineTo(s * 0.2f, s * 0.38f); lineTo(s * 0.1f, s * 0.42f); lineTo(-s * 0.01f, s * 0.2f); lineTo(-s * 0.16f, s * 0.32f); close()
                }
                c.drawPath(p, fill)
                c.drawPath(p, Paint(dark()).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.025f })
            }
            "sparkle" -> {
                val k = 0.8f + 0.2f * sin(tw * t * 1.2f)
                c.save(); c.rotate(t * 20f); c.scale(k, k)
                c.drawPath(star(4, s * 0.5f, s * 0.12f), fill)
                c.restore()
            }
            "sparkles" -> {
                val pos = listOf(Triple(-0.18f, -0.15f, 0.42f), Triple(0.25f, -0.28f, 0.22f), Triple(0.2f, 0.25f, 0.28f))
                pos.forEachIndexed { i, (x, y, r) ->
                    val k = 0.55f + 0.45f * sin(tw * (t * 1.3f + i * 0.33f))
                    c.save(); c.translate(x * s, y * s); c.scale(k, k)
                    c.drawPath(star(4, s * r * 0.5f, s * r * 0.12f), fill)
                    c.restore()
                }
            }
            "rays" -> {
                c.save(); c.rotate(t * 15f)
                val n = 16
                for (i in 0 until n) {
                    fill.alpha = (alpha * if (i % 2 == 0) 0.9f else 0.45f).toInt()
                    val a0 = i * 360f / n - 6f
                    c.drawPath(Path().apply {
                        moveTo(0f, 0f)
                        val r = s * 0.5f
                        lineTo(r * cos(Math.toRadians(a0.toDouble())).toFloat(), r * sin(Math.toRadians(a0.toDouble())).toFloat())
                        lineTo(r * cos(Math.toRadians((a0 + 12f).toDouble())).toFloat(), r * sin(Math.toRadians((a0 + 12f).toDouble())).toFloat())
                        close()
                    }, fill)
                }
                c.restore()
            }
            "lightning" -> c.drawPath(Path().apply {
                moveTo(w * 0.15f, -h * 0.5f); lineTo(-w * 0.42f, h * 0.06f); lineTo(-w * 0.02f, h * 0.06f)
                lineTo(-w * 0.18f, h * 0.5f); lineTo(w * 0.44f, -h * 0.1f); lineTo(w * 0.04f, -h * 0.1f); close()
            }, fill)
            "music" -> {
                val tp = Paint(fill).apply { textAlign = Paint.Align.CENTER; textSize = s * 0.42f; typeface = Typeface.DEFAULT_BOLD }
                for (i in 0..2) {
                    val ph = (t * 0.45f + i / 3f) % 1f
                    tp.alpha = (alpha * (1f - ph) * min(1f, ph * 5f)).toInt()
                    val x = (-0.22f + i * 0.22f + 0.05f * sin(tw * (t + i))) * s
                    c.drawText(if (i % 2 == 0) "♪" else "♫", x, s * 0.35f - ph * s * 0.7f, tp)
                }
            }
            "equalizer" -> {
                val n = 7
                val bw = w / (n * 1.6f)
                for (i in 0 until n) {
                    val v = 0.25f + 0.75f * abs(sin(tw * (t * (0.9f + 0.17f * i) + i * 0.37f)))
                    val x = -w / 2 + bw * 0.3f + i * bw * 1.6f
                    c.drawRoundRect(RectF(x, h / 2 - h * v, x + bw, h / 2), bw / 2, bw / 2, fill)
                }
            }
            "confetti" -> {
                val colors = intArrayOf(main, YELLOW, 0xFF4FC3F7.toInt(), 0xFF69F0AE.toInt(), 0xFFFF8A80.toInt())
                for (i in 0 until 26) {
                    val sp = 0.25f + 0.35f * Keyframes.hash01(i * 5L + 1)
                    val y = ((Keyframes.hash01(i * 5L + 2) + t * sp) % 1f - 0.5f) * h
                    val x = (Keyframes.hash01(i * 5L + 3) - 0.5f) * w + sin(tw * (t * 0.7f + i * 0.1f)) * s * 0.03f
                    val p = Paint(fill).apply { color = colors[i % colors.size]; this.alpha = alpha }
                    c.save(); c.translate(x, y); c.rotate(t * 180f * (0.5f + Keyframes.hash01(i * 5L + 4)) + i * 37f)
                    c.drawRect(-s * 0.025f, -s * 0.012f, s * 0.025f, s * 0.012f, p)
                    c.restore()
                }
            }
            "hearts_float" -> {
                for (i in 0..4) {
                    val ph = (t * 0.35f + i / 5f) % 1f
                    val p = Paint(fill).apply { this.alpha = (alpha * (1f - ph)).toInt() }
                    val x = (Keyframes.hash01(i.toLong()) - 0.5f) * w * 0.7f + sin(tw * (t * 0.6f + i * 0.2f)) * w * 0.08f
                    val r = s * (0.12f + 0.06f * Keyframes.hash01(i + 10L))
                    c.drawPath(heart(r).apply { offset(x, h * 0.4f - ph * h * 0.8f) }, p)
                }
            }
            "frame_round" -> {
                stroke.strokeWidth = s * 0.05f
                c.drawRoundRect(RectF(-w * 0.46f, -h * 0.46f, w * 0.46f, h * 0.46f), s * 0.12f, s * 0.12f, stroke)
                stroke.strokeWidth = s * 0.012f
                c.drawRoundRect(RectF(-w * 0.4f, -h * 0.41f, w * 0.4f, h * 0.41f), s * 0.08f, s * 0.08f, stroke)
            }
            "viewfinder", "corners" -> {
                stroke.strokeWidth = s * 0.035f
                val l = s * 0.18f
                for (sx in listOf(-1f, 1f)) for (sy in listOf(-1f, 1f)) {
                    val x = sx * w * 0.46f
                    val y = sy * h * 0.44f
                    c.drawLine(x, y, x - sx * l, y, stroke)
                    c.drawLine(x, y, x, y - sy * l, stroke)
                }
                if (id == "viewfinder") {
                    val blink = (t % 1f) < 0.55f
                    if (blink) c.drawCircle(-w * 0.36f, -h * 0.3f, s * 0.035f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = RED; this.alpha = alpha })
                    val tp = Paint(fill).apply { textSize = s * 0.09f; typeface = bold }
                    c.drawText("REC", -w * 0.32f, -h * 0.3f + s * 0.032f, tp)
                    stroke.strokeWidth = s * 0.012f
                    c.drawLine(-s * 0.06f, 0f, s * 0.06f, 0f, stroke); c.drawLine(0f, -s * 0.06f, 0f, s * 0.06f, stroke)
                }
            }
            "polaroid" -> {
                val p = Path().apply {
                    fillType = Path.FillType.EVEN_ODD
                    addRoundRect(RectF(-w / 2, -h / 2, w / 2, h / 2), s * 0.02f, s * 0.02f, Path.Direction.CW)
                    addRect(RectF(-w * 0.43f, -h * 0.44f, w * 0.43f, h * 0.26f), Path.Direction.CW)
                }
                c.drawPath(p, fill)
            }
            "film_strip" -> {
                val p = Path().apply {
                    fillType = Path.FillType.EVEN_ODD
                    addRect(RectF(-w / 2, -h / 2, w / 2, h / 2), Path.Direction.CW)
                    val win = 3
                    val gap = w * 0.02f
                    val ww = (w - gap * (win + 1)) / win
                    for (i in 0 until win) {
                        val x = -w / 2 + gap + i * (ww + gap)
                        addRect(RectF(x, -h * 0.32f, x + ww, h * 0.32f), Path.Direction.CW)
                    }
                }
                c.drawPath(p, fill)
                val hole = white(0.9f)
                val n = 14
                for (i in 0 until n) {
                    val x = -w / 2 + (i + 0.5f) * w / n
                    for (y in listOf(-h * 0.42f, h * 0.42f)) c.drawRoundRect(RectF(x - w * 0.012f, y - h * 0.04f, x + w * 0.012f, y + h * 0.04f), s * 0.01f, s * 0.01f, hole)
                }
            }
            "frame_double" -> {
                stroke.strokeWidth = s * 0.03f
                c.drawRect(-w * 0.46f, -h * 0.46f, w * 0.46f, h * 0.46f, stroke)
                stroke.strokeWidth = s * 0.012f
                c.drawRect(-w * 0.41f, -h * 0.41f, w * 0.41f, h * 0.41f, stroke)
                for (sx in listOf(-1f, 1f)) for (sy in listOf(-1f, 1f)) c.drawCircle(sx * w * 0.46f, sy * h * 0.46f, s * 0.035f, fill)
            }
        }
    }

    /** Dark text on light colors, white text on dark colors. */
    private fun darkOn(c: Int): Int {
        val l = 0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)
        return if (l > 160) 0xFF111111.toInt() else WHITE
    }

    private fun drawLabel(c: Canvas, text: String, box: RectF, color: Int, alpha: Int) {
        if (text.isBlank()) return
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; this.alpha = alpha; typeface = bold; textAlign = Paint.Align.CENTER
            textSize = box.height() * 0.55f
        }
        val wTxt = p.measureText(text)
        if (wTxt > box.width() * 0.95f) p.textSize *= box.width() * 0.95f / wTxt
        val fm = p.fontMetrics
        c.drawText(text, box.centerX(), box.centerY() - (fm.ascent + fm.descent) / 2f, p)
    }

    private fun star(points: Int, outer: Float, inner: Float): Path = Path().apply {
        for (i in 0 until points * 2) {
            val r = if (i % 2 == 0) outer else inner
            val a = -PI / 2 + i * PI / points
            val x = (cos(a) * r).toFloat()
            val y = (sin(a) * r).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }

    private fun polygon(n: Int, r: Float, startDeg: Float): Path = Path().apply {
        for (i in 0 until n) {
            val a = Math.toRadians((startDeg + i * 360f / n).toDouble())
            val x = (cos(a) * r).toFloat()
            val y = (sin(a) * r).toFloat() + r * 0.15f
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }

    private fun heart(r: Float): Path = Path().apply {
        moveTo(0f, r * 0.95f)
        cubicTo(-r * 1.35f, r * 0.05f, -r * 0.95f, -r * 1.1f, 0f, -r * 0.45f)
        cubicTo(r * 0.95f, -r * 1.1f, r * 1.35f, r * 0.05f, 0f, r * 0.95f)
        close()
    }

    private fun arrow(w: Float, h: Float, shaft: Float): Path {
        val head = min(w * 0.38f, h)
        return Path().apply {
            moveTo(-w / 2, -h * shaft / 2)
            lineTo(w / 2 - head, -h * shaft / 2)
            lineTo(w / 2 - head, -h / 2)
            lineTo(w / 2, 0f)
            lineTo(w / 2 - head, h / 2)
            lineTo(w / 2 - head, h * shaft / 2)
            lineTo(-w / 2, h * shaft / 2)
            close()
        }
    }
}
